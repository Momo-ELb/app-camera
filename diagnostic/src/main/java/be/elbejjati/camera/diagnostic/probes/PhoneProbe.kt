package be.elbejjati.camera.diagnostic.probes

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.MediaActionSound
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.PowerManager
import android.view.Display
import androidx.core.net.toUri
import be.elbejjati.camera.diagnostic.camera.Describe
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.concurrent.TimeUnit

/** Fiche du téléphone : modèle, version, écran, capteurs, encodeurs vidéo. Aucun identifiant personnel n'est lu. */
class PhoneProbe(private val context: Context) {
    private val packages: PackageManager = context.packageManager

    fun measure(): JsonObject = buildJsonObject {
        build()
        memory()
        put("makerCamera", versionOf(MAKER_CAMERA))
        put("shutterSoundForced", MediaActionSound.mustPlayShutterSound())
        put("googleLens", opensLens())
        put("endurance", attempt { endurance() })
        put("display", attempt { display() })
        put("thermal", attempt { thermal() })
        put("features", attempt { features() })
        put("sensors", attempt { sensors() })
        put("encoders", attempt { encoders() })
        put("properties", attempt { properties() })
    }

    private fun JsonObjectBuilder.build() {
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("device", Build.DEVICE)
        put("product", Build.PRODUCT)
        put("sku", Build.SKU)
        put("board", Build.BOARD)
        put("soc", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        put("android", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT_FULL)
        put("patch", Build.VERSION.SECURITY_PATCH)
        put("build", Build.DISPLAY)
        put("performanceClass", Build.VERSION.MEDIA_PERFORMANCE_CLASS)
    }

    private fun JsonObjectBuilder.memory() {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        put("memoryMb", info.totalMem / MEGA)
        put("freeMemoryMb", info.availMem / MEGA)
        put("heapMb", manager.largeMemoryClass)
    }

    private fun versionOf(name: String): String? = try {
        packages.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0)).versionName
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun opensLens(): Boolean =
        Intent(Intent.ACTION_VIEW, "google://lens".toUri()).setPackage(GOOGLE).resolveActivity(packages) != null

    /** L'endurance mode est commandé par un composant du système : on regarde s'il accepte une autre app, sans l'appeler. */
    private fun endurance(): JsonObject = buildJsonObject {
        val receivers = try {
            packages.getPackageInfo(THERMAL, PackageManager.PackageInfoFlags.of(PackageManager.GET_RECEIVERS.toLong())).receivers.orEmpty()
        } catch (_: PackageManager.NameNotFoundException) {
            emptyArray()
        }
        val receiver = receivers.firstOrNull { "endurance" in it.name.lowercase() }
        put("found", receiver != null)
        put("exported", receiver?.exported)
        put("permission", receiver?.permission)
        put("open", receiver != null && receiver.exported && receiver.permission == null)
    }

    private fun display(): JsonObject = buildJsonObject {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        put("hdrTypes", Describe.value(display.mode.supportedHdrTypes))
        put("hdrRatio", display.highestHdrSdrRatio)
        put("wideColor", display.isWideColorGamut)
        putJsonArray("modes") {
            display.supportedModes.forEach { add("${it.physicalWidth}x${it.physicalHeight} @ ${it.refreshRate}") }
        }
    }

    private fun thermal(): JsonObject = buildJsonObject {
        val power = context.getSystemService(PowerManager::class.java)
        put("status", power.currentThermalStatus)
        put("headroom", Describe.value(power.getThermalHeadroom(FORECAST_SECONDS)))
    }

    private fun features(): JsonArray = buildJsonArray {
        packages.systemAvailableFeatures.filter { feature ->
            val name = feature.name.orEmpty()
            FEATURES.any(name::startsWith)
        }.sortedBy { it.name }.forEach { add("${it.name} ${it.version}") }
    }

    private fun sensors(): JsonArray = buildJsonArray {
        context.getSystemService(SensorManager::class.java).getSensorList(Sensor.TYPE_ALL).forEach { sensor ->
            addJsonObject {
                put("type", sensor.stringType)
                put("name", sensor.name)
                put("fastestUs", sensor.minDelay)
            }
        }
    }

    private fun encoders(): JsonArray = buildJsonArray {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.isHardwareAccelerated }
            .forEach { codec ->
                codec.supportedTypes.filter { it.startsWith("video/") || it == MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC }
                    .forEach { type -> add(encoder(codec, type)) }
            }
    }

    private fun encoder(codec: MediaCodecInfo, type: String): JsonObject = buildJsonObject {
        val capabilities = codec.getCapabilitiesForType(type)
        put("name", codec.name)
        put("type", type)
        put("profiles", Describe.value(capabilities.profileLevels.map { it.profile }.distinct()))
        put("hdrEditing", capabilities.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_HdrEditing))
        capabilities.videoCapabilities?.let { video ->
            put("maxBitrate", video.bitrateRange.upper)
            putJsonArray("speeds") { video.supportedPerformancePoints.orEmpty().forEach { add(it.toString()) } }
        }
    }

    /** Propriétés du système liées au modèle et à la caméra, choisies par nom : ni numéro de série, ni compte, ni réseau. */
    private fun properties(): JsonObject = buildJsonObject {
        val process = ProcessBuilder("/system/bin/getprop").redirectErrorStream(true).start()
        process.inputStream.bufferedReader().useLines { lines ->
            lines.mapNotNull(PROPERTY::matchEntire)
                .map { it.destructured }
                .filter { (name, _) -> PROPERTIES.any(name::startsWith) || "camera" in name }
                .forEach { (name, value) -> put(name, value) }
        }
        process.waitFor(PROPERTY_SECONDS, TimeUnit.SECONDS)
    }

    companion object {
        private const val MAKER_CAMERA = "jp.co.sony.mc.cameraapp"
        private const val GOOGLE = "com.google.android.googlequicksearchbox"
        private const val THERMAL = "com.sonymobile.thermalwarningui"
        private const val MEGA = 1024 * 1024
        private const val FORECAST_SECONDS = 10
        private const val PROPERTY_SECONDS = 2L
        private val PROPERTY = Regex("""\[(.+?)]: \[(.*)]""")
        private val FEATURES = listOf("android.hardware.camera", "android.hardware.vulkan", "android.software.vulkan", "android.hardware.opengles", "com.sony")
        private val PROPERTIES = listOf(
            "ro.product.", "ro.vendor.product.", "ro.semc.", "ro.somc.", "ro.sony", "ro.board.", "ro.soc.", "ro.hardware",
            "ro.boot.verifiedbootstate", "ro.boot.flash.locked", "ro.boot.vbmeta.device_state",
        )
    }
}

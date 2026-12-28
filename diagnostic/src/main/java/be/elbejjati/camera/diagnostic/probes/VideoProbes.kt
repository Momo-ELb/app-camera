package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaFormat
import android.util.Range
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Encoded
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.PreviewSink
import be.elbejjati.camera.diagnostic.camera.VideoCase
import be.elbejjati.camera.diagnostic.camera.VideoEncoder
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.flag
import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/** Vidéo : on enregistre vraiment deux secondes, viseur ouvert, puis on compte les images encodées. */
class VideoProbes(private val lab: CameraLab) {

    /** Façon d'obtenir une cadence : par l'exposition automatique, ou en fixant nous-mêmes la durée de chaque image. */
    private enum class Way { RANGE, MANUAL, HIGH_SPEED }

    /** Essaie chaque façon jusqu'à ce que l'une tienne la cadence. Les essais manqués restent dans le rapport, avec leur raison. */
    suspend fun record(lens: Lens, case: VideoCase): JsonObject {
        val info = lab.characteristics(lens.id)
        val missed = ArrayList<JsonObject>()
        for (way in ways(info, case)) {
            for (withPreview in listOf(true, false)) {
                val result = attempt(lens, case, way, withPreview)
                if (result.flag("reached") == true) return complete(result, info, case, missed)
                missed += result
            }
        }
        val best = missed.maxBy { it.number("fps") ?: 0.0 }
        return complete(best, info, case, missed - best)
    }

    private fun complete(result: JsonObject, info: CameraCharacteristics, case: VideoCase, missed: List<JsonObject>) =
        JsonObject(result + mapOf("declared" to JsonPrimitive(isDeclared(info, case)), "missed" to JsonArray(missed)))

    private suspend fun attempt(lens: Lens, case: VideoCase, way: Way, withPreview: Boolean): JsonObject = buildJsonObject {
        put("asked", "${case.size} @ ${case.fps}${if (case.hlg) " HLG" else ""}")
        put("way", way.name)
        put("withPreview", withPreview)
        try {
            val encoded = lab.withCamera(lens.id) { camera -> encode(camera, case, way, withPreview) }
            describe(case, encoded)
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") cause: Exception) {
            currentCoroutineContext().ensureActive()
            put("reached", false)
            put("error", ProbeRunner.describe(cause))
            lab.awaitRecovery(lens.id)
        }
    }

    private fun ways(info: CameraCharacteristics, case: VideoCase): List<Way> = when {
        case.highSpeed -> listOf(Way.HIGH_SPEED, Way.RANGE)
        Outputs.rate(info, case.fps) != null -> listOf(Way.RANGE)
        else -> listOf(Way.MANUAL)
    }

    /** Cette caméra annonce-t-elle ce réglage ? */
    fun isDeclared(info: CameraCharacteristics, case: VideoCase): Boolean {
        val map = Outputs.map(info)
        if (case.hlg && info.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles.orEmpty().none { it == DynamicRangeProfiles.HLG10 }) {
            return false
        }
        if (!case.highSpeed) return Outputs.rate(info, case.fps) != null
        return case.size in map.highSpeedVideoSizes && map.getHighSpeedVideoFpsRangesFor(case.size).any { it.upper == case.fps }
    }

    private suspend fun encode(camera: LabCamera, case: VideoCase, way: Way, withPreview: Boolean): Encoded = coroutineScope {
        val encoder = camera.own(VideoEncoder(case))
        val previewSize = if (way == Way.HIGH_SPEED) case.size else PREVIEW
        val previewFormat = if (case.hlg) ImageFormat.YCBCR_P010 else ImageFormat.PRIVATE
        val preview = if (withPreview) camera.own(PreviewSink(previewSize, previewFormat, camera.frameHandler)) else null
        val surfaces = listOfNotNull(encoder.surface, preview?.surface)
        val type = if (way == Way.HIGH_SPEED) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR
        val session = camera.session(outputs(surfaces, case), parameters = null, type)
        val encoded = encoder.collect(this)
        val request = request(camera, surfaces, case, way)
        val shots = if (way == Way.HIGH_SPEED) session.repeatHighSpeed(request) else session.repeat(request)
        delay(RECORD_MS)
        session.session.stopRepeating()
        if (shots.tryReceive().isFailure) throw CameraFailure("vidéo", "aucune image")
        encoder.finish()
        withTimeoutOrNull(FINISH_MS) { encoded.await() } ?: throw CameraFailure("vidéo", "l'encodeur n'a pas fini")
    }

    private fun outputs(surfaces: List<Surface>, case: VideoCase) = surfaces.map { surface ->
        OutputConfiguration(surface).apply {
            if (case.hlg) dynamicRangeProfile = DynamicRangeProfiles.HLG10
        }
    }

    private fun request(camera: LabCamera, surfaces: List<Surface>, case: VideoCase, way: Way) =
        camera.request(surfaces, CameraDevice.TEMPLATE_RECORD) {
            when (way) {
                Way.HIGH_SPEED -> set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(case.fps, case.fps))
                Way.RANGE -> set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Outputs.rate(camera.info, case.fps) ?: Range(case.fps, case.fps))
                Way.MANUAL -> {
                    val frame = NANOS / case.fps
                    val isos = camera.info.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, frame)
                    // Moitié de la durée d'une image : l'obturation à 180° habituelle en vidéo.
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, frame / 2)
                    set(CaptureRequest.SENSOR_SENSITIVITY, isos?.clamp(MANUAL_ISO) ?: MANUAL_ISO)
                }
            }
        }

    private fun isReached(case: VideoCase, encoded: Encoded): Boolean {
        val cadence = encoded.cadence
        return abs(cadence.fps - case.fps) <= case.fps * TOLERANCE && cadence.lost <= cadence.frames * LOST_SHARE
    }

    private fun JsonObjectBuilder.describe(case: VideoCase, encoded: Encoded) {
        encoded.cadence.toJson().forEach { (name, value) -> put(name, value) }
        put("reached", isReached(case, encoded))
        put("megabits", encoded.megabits.rounded(1))
        put("hlg", encoded.transfer == MediaFormat.COLOR_TRANSFER_HLG)
        put("transfer", encoded.transfer)
    }

    companion object {
        private const val RECORD_MS = 2_200L
        private const val FINISH_MS = 5_000L
        private const val NANOS = 1_000_000_000L
        private const val MANUAL_ISO = 200
        private const val TOLERANCE = 0.04
        private const val LOST_SHARE = 0.05
        private const val MBPS = 1_000_000
        private val PREVIEW = Size(1920, 1080)
        private val ULTRA_HD = Size(3840, 2160)
        private val FULL_HD = Size(1920, 1080)

        /** Essais vidéo, dans l'ordre : du plus courant au plus exigeant. */
        val CASES: List<Pair<String, VideoCase>> = listOf(
            "video4k30" to VideoCase(ULTRA_HD, 30, bitrate = 35 * MBPS),
            "video4k24" to VideoCase(ULTRA_HD, 24, bitrate = 35 * MBPS),
            "video4k25" to VideoCase(ULTRA_HD, 25, bitrate = 35 * MBPS),
            "video4k50" to VideoCase(ULTRA_HD, 50, bitrate = 70 * MBPS),
            "video4k60" to VideoCase(ULTRA_HD, 60, bitrate = 70 * MBPS),
            "videohlg30" to VideoCase(ULTRA_HD, 30, hlg = true, bitrate = 70 * MBPS),
            "videohlg60" to VideoCase(ULTRA_HD, 60, hlg = true, bitrate = 120 * MBPS),
            "videohd120" to VideoCase(FULL_HD, 120, highSpeed = true, bitrate = 40 * MBPS),
            "video4k120" to VideoCase(ULTRA_HD, 120, highSpeed = true, bitrate = 140 * MBPS),
        )
    }
}

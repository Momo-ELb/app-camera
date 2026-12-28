package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Vidéo : on enregistre vraiment deux secondes, viseur ouvert, puis on compte les images encodées. */
class VideoProbes(private val lab: CameraLab) {

    /** Façon d'obtenir une cadence : par l'exposition automatique, ou en fixant nous-mêmes la durée de chaque image. */
    private enum class Way { RANGE, MANUAL }

    /** Avec le viseur, puis sans lui s'il gêne. L'essai manqué reste dans le rapport, avec sa raison. */
    suspend fun record(lens: Lens, case: VideoCase): JsonObject {
        val info = lab.characteristics(lens.id)
        val way = if (Outputs.rate(info, case.fps) != null) Way.RANGE else Way.MANUAL
        val missed = ArrayList<JsonObject>()
        for (withPreview in listOf(true, false)) {
            val result = attempt(lens, case, way, withPreview)
            if (result.flag("reached") == true) return complete(result, info, case, missed)
            missed += result
        }
        val best = missed.maxBy { it.number("fps") ?: 0.0 }
        return complete(best, info, case, missed - best)
    }

    private fun complete(result: JsonObject, info: CameraCharacteristics, case: VideoCase, missed: List<JsonObject>) =
        JsonObject(result + mapOf("declared" to JsonPrimitive(isDeclared(info, case)), "missed" to JsonArray(missed)))

    private suspend fun attempt(lens: Lens, case: VideoCase, way: Way, withPreview: Boolean): JsonObject = buildJsonObject {
        put("asked", case.toString())
        put("way", way.name)
        put("withPreview", withPreview)
        tryOut(onFailure = { failure ->
            put("reached", false)
            put("error", ProbeRunner.describe(failure))
            lab.awaitRecovery(lens.id)
            Unit
        }) {
            val encoded = lab.withCamera(lens.id) { camera -> encode(camera, case, way, withPreview) }
            describe(case, encoded)
        }
    }

    /** Cette caméra annonce-t-elle ce réglage ? */
    fun isDeclared(info: CameraCharacteristics, case: VideoCase): Boolean {
        val profiles = info.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles.orEmpty()
        return Outputs.rate(info, case.fps) != null && (!case.hlg || DynamicRangeProfiles.HLG10 in profiles)
    }

    private suspend fun encode(camera: LabCamera, case: VideoCase, way: Way, withPreview: Boolean): Encoded = coroutineScope {
        val encoder = camera.own(VideoEncoder(case))
        val previewFormat = if (case.hlg) ImageFormat.YCBCR_P010 else ImageFormat.PRIVATE
        val preview = if (withPreview) camera.own(PreviewSink(PREVIEW, previewFormat, camera.frameHandler)) else null
        val surfaces = listOfNotNull(encoder.surface, preview?.surface)
        val session = camera.session(outputs(surfaces, case), parameters = null)
        val encoded = encoder.collect(this)
        val shots = session.repeat(request(camera, surfaces, case, way))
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

    private fun JsonObjectBuilder.describe(case: VideoCase, encoded: Encoded) {
        encoded.toJson(case.fps).forEach { (name, value) -> put(name, value) }
        put("hlg", encoded.transfer == MediaFormat.COLOR_TRANSFER_HLG)
        put("transfer", encoded.transfer)
    }

    companion object {
        private const val RECORD_MS = 2_200L
        private const val FINISH_MS = 5_000L
        private const val NANOS = 1_000_000_000L
        private const val MANUAL_ISO = 200
        private const val MBPS = 1_000_000
        private val PREVIEW = Size(1920, 1080)
        private val ULTRA_HD = Size(3840, 2160)

        /** Essais vidéo, dans l'ordre : du plus courant au plus exigeant. */
        val CASES: List<Pair<String, VideoCase>> = listOf(
            "video4k30" to VideoCase(ULTRA_HD, 30, bitrate = 35 * MBPS),
            "video4k24" to VideoCase(ULTRA_HD, 24, bitrate = 35 * MBPS),
            "video4k25" to VideoCase(ULTRA_HD, 25, bitrate = 35 * MBPS),
            "video4k50" to VideoCase(ULTRA_HD, 50, bitrate = 70 * MBPS),
            "video4k60" to VideoCase(ULTRA_HD, 60, bitrate = 70 * MBPS),
            "videohlg30" to VideoCase(ULTRA_HD, 30, hlg = true, bitrate = 70 * MBPS),
            "videohlg60" to VideoCase(ULTRA_HD, 60, hlg = true, bitrate = 120 * MBPS),
        )
    }
}

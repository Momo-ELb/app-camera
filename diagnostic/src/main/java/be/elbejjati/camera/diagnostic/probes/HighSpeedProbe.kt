package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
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
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.flag
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Ralenti : 120 images par seconde, et 240 si une caméra les annonce.
 *
 * Sur le Xperia 1 VIII, la cadence est une clé de session : elle doit être donnée à l'ouverture. Demandée après coup, elle
 * fige le pilote, et plus aucune app ne peut ouvrir la caméra. Ce test passe donc en tout dernier, et s'arrête au premier
 * blocage.
 */
class HighSpeedProbe(private val lab: CameraLab) {

    suspend fun measure(main: Lens, logical: Lens?, progress: ProbeProgress): JsonObject {
        val results = LinkedHashMap<String, JsonObject>()
        for ((name, case) in CASES) {
            val lens = listOfNotNull(main, logical).firstOrNull { isDeclared(lab.characteristics(it.id), case) } ?: continue
            progress.step(results.size, CASES.size)
            val result = attempt(lens, case)
            results[name] = result
            progress.keep(name, result)
            if (result.flag("hung") == true) return JsonObject(results + ("hung" to JsonPrimitive(name)))
        }
        return JsonObject(results)
    }

    private fun isDeclared(info: CameraCharacteristics, case: VideoCase): Boolean {
        val map = Outputs.map(info)
        return case.size in map.highSpeedVideoSizes && Range(case.fps, case.fps) in map.getHighSpeedVideoFpsRangesFor(case.size)
    }

    private suspend fun attempt(lens: Lens, case: VideoCase): JsonObject = buildJsonObject {
        put("asked", case.toString())
        put("camera", lens.id)
        tryOut(onFailure = { failure ->
            put("reached", false)
            put("error", ProbeRunner.describe(failure))
            // Si la caméra ne revient pas, les essais suivants ne feraient qu'aggraver le blocage.
            put("hung", lab.awaitRecovery(lens.id) == null)
            Unit
        }) {
            val encoded = lab.withCamera(lens.id) { camera -> encode(camera, case) }
            encoded.toJson(case.fps).forEach { (name, value) -> put(name, value) }
        }
    }

    /** Viseur d'abord, enregistrement ensuite : l'ordre dans lequel une app filme vraiment. */
    private suspend fun encode(camera: LabCamera, case: VideoCase): Encoded = coroutineScope {
        val preview = camera.own(PreviewSink(case.size, ImageFormat.PRIVATE, camera.frameHandler))
        val encoder = camera.own(VideoEncoder(case))
        val surfaces = listOf(preview.surface, encoder.surface)
        val recording = Range(case.fps, case.fps)
        val session = camera.session(
            surfaces.map(::OutputConfiguration),
            parameters = request(camera, surfaces, recording),
            type = SessionConfiguration.SESSION_HIGH_SPEED,
        )
        val seen = session.repeatHighSpeed(request(camera, listOf(preview.surface), recording)).take(FIRST_FRAMES, FIRST_MS)
        if (seen.isEmpty()) throw CameraFailure("ralenti", "aucune image dans le viseur")
        val encoded = encoder.collect(this)
        val shots = session.repeatHighSpeed(request(camera, surfaces, recording))
        delay(RECORD_MS)
        session.session.stopRepeating()
        if (shots.tryReceive().isFailure) throw CameraFailure("ralenti", "aucune image enregistrée")
        encoder.finish()
        withTimeoutOrNull(FINISH_MS) { encoded.await() } ?: throw CameraFailure("ralenti", "l'encodeur n'a pas fini")
    }

    private fun request(camera: LabCamera, targets: List<Surface>, rate: Range<Int>) =
        camera.request(targets, CameraDevice.TEMPLATE_RECORD) { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, rate) }

    private companion object {
        const val FIRST_FRAMES = 30
        const val FIRST_MS = 5_000L
        const val RECORD_MS = 2_200L
        const val FINISH_MS = 5_000L
        const val MBPS = 1_000_000

        /** Du plus sûr au plus exigeant. */
        val CASES = listOf(
            "hd120" to VideoCase(Size(1920, 1080), 120, bitrate = 40 * MBPS),
            "uhd120" to VideoCase(Size(3840, 2160), 120, bitrate = 140 * MBPS),
            "hd240" to VideoCase(Size(1920, 1080), 240, bitrate = 80 * MBPS),
        )
    }
}

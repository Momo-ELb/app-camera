package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import android.view.Surface
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.Shot
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Une demande à tenir pendant [frames] images. @param raw flux RAW à remplir en plus du viseur et de l'analyse, s'il y en a un. */
internal class Wish(val zoom: Float, val raw: FrameTap<Unit>?, val shutterNs: Long? = null, val frames: Int = FRAMES) {
    private companion object {
        const val FRAMES = 24
    }
}

/** Le viseur et l'analyse d'une caméra ouverte, tels que l'app les demande dans le mode Auto. */
internal class ZoomStage(private val lab: CameraLab, private val camera: LabCamera) {
    /** Une vitesse a été imposée : il faut dire quand elle ne l'est plus. */
    private var imposed = false
    private var playing: LabSession? = null

    /** Les réponses à la dernière demande : elle continue après l'essai. */
    private var going: ReceiveChannel<Shot>? = null
    private var latest: Long? = null
    private var looked = 0L
    private val view = view(camera)

    /** @param part l'objectif qui remplit ce flux, ou null pour la caméra ouverte. */
    fun raw(part: Lens? = null): FrameTap<Unit> {
        val info = part?.let { lab.characteristics(it.id) } ?: camera.info
        val size = RawProbes.rawSize(info) ?: throw CameraFailure("formats", "aucun RAW")
        return camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = RAW_IMAGES) { }
    }

    /** Laisse tomber les images en route, pour fermer plus vite. */
    fun abort() = playing?.session?.abortCaptures()

    private fun CaptureRequest.Builder.usual() {
        Outputs.rate(camera.info, FPS)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
    }

    private fun CaptureRequest.Builder.shutter(nanos: Long?) {
        if (nanos == null && !imposed) return
        imposed = true
        val mode = if (nanos == null) CameraMetadata.CONTROL_AE_PRIORITY_MODE_OFF else CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY
        set(CaptureRequest.CONTROL_AE_PRIORITY_MODE, mode)
        nanos?.let { set(CaptureRequest.SENSOR_EXPOSURE_TIME, it) }
    }

    /** Ouvre une session, puis enchaîne les demandes jusqu'au bout ou jusqu'au premier silence. */
    suspend fun play(raws: List<OutputConfiguration>, wishes: List<Wish>): JsonObject {
        val asked = SystemClock.elapsedRealtime()
        val session = camera.session(view.map(::OutputConfiguration) + raws, camera.request(emptyList()) { usual() }).also { playing = it }
        val ready = SystemClock.elapsedRealtime() - asked
        latest = null
        val steps = ArrayList<JsonObject>()
        var silent = false
        for (wish in wishes) {
            val (told, heard) = hold(session, wish)
            steps += told
            silent = !heard
            if (silent) break
        }
        return buildJsonObject {
            put("streams", view.size + raws.size)
            put("sessionMs", ready)
            put(SILENT, silent)
            put("steps", JsonArray(steps))
        }
    }

    /** @return ce qui est arrivé, et false si la caméra s'est tue. */
    private suspend fun hold(session: LabSession, wish: Wish): Pair<JsonObject, Boolean> {
        wish.raw?.drain()
        val asked = SystemClock.elapsedRealtime()
        val request = camera.request(view + listOfNotNull(wish.raw?.surface)) {
            usual()
            set(CaptureRequest.CONTROL_ZOOM_RATIO, camera.info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.clamp(wish.zoom) ?: 1f)
            shutter(wish.shutterNs)
        }
        val shots = session.repeat(request).also { going = it }
        val first = shots.take(1, SILENCE_MS)
        val waited = SystemClock.elapsedRealtime() - asked
        val results = (first + shots.take(wish.frames - 1, SILENCE_MS)).results
        // Un trou entre deux demandes compte aussi.
        val gap = gap(results.mapNotNull { it.timestamp })
        val told = buildJsonObject {
            put("zoom", wish.zoom)
            put("waitMs", waited)
            put("frames", results.size)
            put("worstGapMs", gap)
            wish.raw?.let { put("raws", it.drain().size) }
            put("lens", results.lastOrNull()?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
            put("focal", results.lastOrNull()?.get(CaptureResult.LENS_FOCAL_LENGTH))
            put("exposureNs", results.lastOrNull()?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
            // Rang de la première image où la lumière, puis le focus, ne bougent plus : un objectif à peine ouvert les cherche encore.
            put("steadyAt", results.indexOfFirst { it.get(CaptureResult.CONTROL_AE_STATE) in STEADY })
            put("focusedAt", results.indexOfFirst { it.get(CaptureResult.CONTROL_AF_STATE) in FOCUSED })
        }
        looked = SystemClock.elapsedRealtime()
        return told to (results.size == wish.frames)
    }

    /** Ce que la caméra a continué d'envoyer depuis la dernière mesure : a-t-elle souffert de ce qui se passait à côté ? */
    fun meanwhile(): JsonObject {
        val times = generateSequence { going?.tryReceive()?.getOrNull() }.toList().results.mapNotNull { it.timestamp }
        val now = SystemClock.elapsedRealtime()
        return buildJsonObject {
            put("ms", now - looked)
            put("frames", times.size)
            put("worstGapMs", gap(times))
        }.also { looked = now }
    }

    private fun gap(times: List<Long>) = Cadence.of(listOfNotNull(latest) + times).worstGapMs.rounded(1).also { latest = times.lastOrNull() ?: latest }

    companion object {
        /** La caméra s'est tue avant la fin. */
        const val SILENT = "silent"
        const val FPS = 30
        const val SILENCE_MS = 2_000L
        const val RATIO = 4.0 / 3
        private const val VIEWFINDER = 1440
        private const val SIGHT = 960
        private const val RAW_IMAGES = 6
        private val STEADY = setOf(CameraMetadata.CONTROL_AE_STATE_CONVERGED, CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED)
        private val FOCUSED = setOf(CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED, CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED)
        private val SEARCHING = setOf(CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN, CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN)
        private const val SHOWN = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY

        /** Les deux flux que l'app garde toujours : le viseur et l'analyse. */
        fun view(camera: LabCamera): List<Surface> {
            fun size(format: Int, width: Int) = Outputs.closest(camera.info, format, width, RATIO)
            return listOf(
                camera.own(FrameTap(ImageFormat.PRIVATE, size(ImageFormat.PRIVATE, VIEWFINDER), camera.frameHandler, usage = SHOWN) { }),
                camera.tap(ImageFormat.YUV_420_888, size(ImageFormat.YUV_420_888, SIGHT)) { },
            ).map { it.surface }
        }

        /** La lumière est trouvée, et le focus ne cherche plus. */
        fun settled(result: CaptureResult) = result.get(CaptureResult.CONTROL_AE_STATE) in STEADY && result.get(CaptureResult.CONTROL_AF_STATE) !in SEARCHING
    }
}

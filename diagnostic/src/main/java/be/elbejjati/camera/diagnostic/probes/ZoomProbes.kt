package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Le zoom pendant que le RAW tourne, comme dans le mode Auto : viseur, analyse et RAW ensemble. Sur la caméra combinée, Android prévoit que
 * son propre RAW la fixe sur un objectif, et que celui de chaque objectif la laisse en changer sans arrêter l'image. Reste à savoir ce que
 * fait ce téléphone. Une demande qu'il ne supporte pas le rend muet : chaque essai s'arrête au premier silence.
 */
class ZoomProbes(private val lab: CameraLab) {

    /** Une demande à tenir pendant [FRAMES] images. @param raw flux RAW à remplir en plus du viseur et de l'analyse, s'il y en a un. */
    private class Wish(val zoom: Float, val raw: FrameTap<Unit>?, val shutterNs: Long? = null)

    /** Zoome avec le RAW de la caméra elle-même. */
    suspend fun ordinary(lens: Lens): JsonObject = own(lens) { raw ->
        (if (lens.role == LensRole.LOGICAL) COMBINED_ZOOMS else SINGLE_ZOOMS).map { Wish(it, raw) }
    }

    /** Impose une vitesse sans rouvrir la session, comme quand un sujet se met à bouger. */
    suspend fun shutter(lens: Lens): JsonObject = own(lens) { raw -> listOf(null, QUICK_NS, null).map { Wish(1f, raw, it) } }

    private suspend fun own(lens: Lens, wishes: (FrameTap<Unit>) -> List<Wish>): JsonObject = lab.withCamera(lens.id) { camera ->
        val stage = Stage(camera)
        val raw = stage.raw()
        stage.play(listOf(OutputConfiguration(raw.surface)), wishes(raw))
    }

    /**
     * Zoome sur la caméra combinée avec le RAW de certains de ses objectifs. Chacun donne ses images quand il sert ; les autres restent au
     * repos.
     */
    suspend fun parts(logical: Lens, parts: List<Lens>): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = Stage(camera)
        val raws = parts.associateWith { stage.raw(it) }
        val rounds = HOMES.keys.map { role -> Wish(HOMES.getValue(role), raws.entries.firstOrNull { it.key.role == role }?.value) }
        // Chaque objectif deux fois : le retour compte autant que l'aller.
        stage.play(raws.map { (part, raw) -> part.output(raw) }, rounds + rounds.reversed())
    }

    /** Passe d'un objectif à l'autre sur la caméra combinée, avec une session neuve à chaque fois. */
    suspend fun sessions(logical: Lens, parts: List<Lens>): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = Stage(camera)
        val raws = parts.associateWith { stage.raw(it) }
        val rounds = (parts + parts.first()).map { part ->
            stage.play(listOf(part.output(raws.getValue(part))), listOf(Wish(HOMES[part.role] ?: 1f, raws[part])))
        }
        buildJsonObject { put("sessions", JsonArray(rounds)) }
    }

    /** Ferme un objectif et ouvre le suivant, chacun par sa propre caméra : le temps sans image, sans puis avec abandon des images en cours. */
    suspend fun cameras(lenses: List<Lens>): JsonObject {
        val tour = lenses + lenses.first()
        var left: Long? = null
        val changes = (tour.map { it to false } + tour.map { it to true }).map { (lens, abort) ->
            lab.withCamera(lens.id) { camera ->
                val stage = Stage(camera)
                val raw = stage.raw()
                val opened = SystemClock.elapsedRealtime()
                val round = stage.play(listOf(OutputConfiguration(raw.surface)), listOf(Wish(1f, raw)))
                val told = buildJsonObject {
                    put("lens", lens.id)
                    left?.let { put("closeAndOpenMs", opened - it) }
                    put("abortsAfter", abort)
                    round.forEach { (name, value) -> put(name, value) }
                }
                left = SystemClock.elapsedRealtime()
                if (abort) stage.abort()
                told
            }
        }
        return buildJsonObject { put("changes", JsonArray(changes)) }
    }

    private fun Lens.output(raw: FrameTap<Unit>) = OutputConfiguration(raw.surface).also { it.setPhysicalCameraId(id) }

    /** Le viseur et l'analyse, tels que l'app les demande. */
    private inner class Stage(private val camera: LabCamera) {
        /** Une vitesse a été imposée : il faut dire quand elle ne l'est plus. */
        private var imposed = false
        private var playing: LabSession? = null
        private val view = listOf(
            camera.own(FrameTap(ImageFormat.PRIVATE, size(ImageFormat.PRIVATE, VIEWFINDER), camera.frameHandler, usage = SHOWN) { }),
            camera.tap(ImageFormat.YUV_420_888, size(ImageFormat.YUV_420_888, SIGHT)) { },
        ).map { it.surface }

        private fun size(format: Int, width: Int) = Outputs.closest(camera.info, format, width, RATIO)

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
            val steps = ArrayList<Step>()
            for (wish in wishes) {
                steps += hold(session, wish, steps.lastOrNull()?.last)
                if (steps.last().last == null) break
            }
            return buildJsonObject {
                put("streams", view.size + raws.size)
                put("sessionMs", ready)
                put("silent", steps.last().last == null)
                put("steps", JsonArray(steps.map { it.told }))
            }
        }

        /** @param before instant de la dernière image d'avant : un trou entre deux demandes compte aussi. */
        private suspend fun hold(session: LabSession, wish: Wish, before: Long?): Step {
            wish.raw?.drain()
            val asked = SystemClock.elapsedRealtime()
            val request = camera.request(view + listOfNotNull(wish.raw?.surface)) {
                usual()
                set(CaptureRequest.CONTROL_ZOOM_RATIO, camera.info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.clamp(wish.zoom) ?: 1f)
                shutter(wish.shutterNs)
            }
            val shots = session.repeat(request)
            val first = shots.take(1, SILENCE_MS)
            val waited = SystemClock.elapsedRealtime() - asked
            val results = (first + shots.take(FRAMES - 1, SILENCE_MS)).results
            val times = results.mapNotNull { it.timestamp }
            val cadence = Cadence.of(listOfNotNull(before) + times)
            val told = buildJsonObject {
                put("zoom", wish.zoom)
                put("waitMs", waited)
                put("frames", results.size)
                put("worstGapMs", cadence.worstGapMs.rounded(1))
                wish.raw?.let { put("raws", it.drain().size) }
                put("lens", results.lastOrNull()?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
                put("focal", results.lastOrNull()?.get(CaptureResult.LENS_FOCAL_LENGTH))
                put("exposureNs", results.lastOrNull()?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
            }
            return Step(told, times.lastOrNull().takeIf { times.size == FRAMES })
        }
    }

    /** @param last instant de la dernière image, ou null si la caméra s'est tue. */
    private class Step(val told: JsonObject, val last: Long?)

    private companion object {
        const val FPS = 30
        const val FRAMES = 24
        const val SILENCE_MS = 2_000L
        const val RATIO = 4.0 / 3
        const val VIEWFINDER = 1440
        const val SIGHT = 960
        const val RAW_IMAGES = 6
        const val QUICK_NS = 4_000_000L
        const val SHOWN = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY
        val COMBINED_ZOOMS = listOf(1f, 2f, 2.9f, 3.2f, 8.3f, 1f, 0.8f, 1f)
        val SINGLE_ZOOMS = listOf(1f, 1.9f, 2.1f, 3f, 4.9f, 1f)

        /** Zoom de la caméra combinée où chaque objectif sert. */
        val HOMES = mapOf(LensRole.MAIN to 1.5f, LensRole.TELE to 3.5f, LensRole.ULTRA_WIDE to 0.8f)
    }
}

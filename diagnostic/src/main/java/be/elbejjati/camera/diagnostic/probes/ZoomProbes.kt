package be.elbejjati.camera.diagnostic.probes

import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Le zoom pendant que le RAW tourne, comme dans le mode Auto : viseur, analyse et RAW ensemble. Sur la caméra combinée, Android prévoit que
 * son propre RAW la fixe sur un objectif, et que celui de chaque objectif la laisse en changer sans arrêter l'image. Reste à savoir ce que
 * fait ce téléphone. Une demande qu'il ne supporte pas le rend muet : chaque essai s'arrête au premier silence.
 */
class ZoomProbes(private val lab: CameraLab) {

    /** Zoome avec le RAW de la caméra elle-même. */
    suspend fun ordinary(lens: Lens): JsonObject = own(lens) { raw ->
        (if (lens.role == LensRole.LOGICAL) COMBINED_ZOOMS else SINGLE_ZOOMS).map { Wish(it, raw) }
    }

    /** Impose une vitesse sans rouvrir la session, comme quand un sujet se met à bouger. */
    suspend fun shutter(lens: Lens): JsonObject = own(lens) { raw -> listOf(null, QUICK_NS, null).map { Wish(1f, raw, it) } }

    /** Zoome sur la caméra combinée en laissant son RAW au repos pendant les changements d'objectif : il ne reprend qu'une fois sur place. */
    suspend fun rest(logical: Lens): JsonObject = own(logical) { raw ->
        ROUND_TRIP.flatMap { zoom -> listOf(Wish(zoom, null, frames = FEW), Wish(zoom, raw), Wish(zoom, null, frames = FEW)) }
    }

    private suspend fun own(lens: Lens, wishes: (FrameTap<Unit>) -> List<Wish>): JsonObject = lab.withCamera(lens.id) { camera ->
        val stage = ZoomStage(lab, camera)
        val raw = stage.raw()
        stage.play(listOf(OutputConfiguration(raw.surface)), wishes(raw))
    }

    /**
     * Zoome sur la caméra combinée avec le RAW de certains de ses objectifs. Chacun donne ses images quand il sert ; les autres restent au
     * repos.
     */
    suspend fun parts(logical: Lens, parts: List<Lens>): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = ZoomStage(lab, camera)
        val raws = parts.associateWith { stage.raw(it) }
        val rounds = HOMES.keys.map { role -> Wish(HOMES.getValue(role), raws.entries.firstOrNull { it.key.role == role }?.value) }
        // Chaque objectif deux fois : le retour compte autant que l'aller.
        stage.play(raws.map { (part, raw) -> part.output(raw) }, rounds + rounds.reversed())
    }

    /** Passe d'un objectif à l'autre sur la caméra combinée, avec une session neuve à chaque fois. */
    suspend fun sessions(logical: Lens, parts: List<Lens>): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = ZoomStage(lab, camera)
        val raws = parts.associateWith { stage.raw(it) }
        val rounds = (parts + parts.first()).map { part ->
            stage.play(listOf(part.output(raws.getValue(part))), listOf(Wish(HOMES[part.role] ?: 1f, raws[part])))
        }
        buildJsonObject { put("sessions", JsonArray(rounds)) }
    }

    /** La même chose avec le RAW de la caméra combinée elle-même : ouverte déjà zoomée, elle n'a pas à changer d'objectif en route. */
    suspend fun restarts(logical: Lens, progress: ProbeProgress): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = ZoomStage(lab, camera)
        val raw = stage.raw()
        val rounds = ArrayList<JsonObject>()
        for (zoom in ROUND_TRIP) {
            rounds += stage.play(listOf(OutputConfiguration(raw.surface)), listOf(Wish(zoom, raw)))
            progress.keep("sessions", JsonArray(rounds))
            if (rounds.last().silent) break
        }
        buildJsonObject { put("sessions", JsonArray(rounds)) }
    }

    /** Ferme un objectif et ouvre le suivant, chacun par sa propre caméra : le temps sans image, sans puis avec abandon des images en cours. */
    suspend fun cameras(lenses: List<Lens>): JsonObject {
        val tour = lenses + lenses.first()
        var left: Long? = null
        val changes = (tour.map { it to false } + tour.map { it to true }).map { (lens, abort) ->
            lab.withCamera(lens.id) { camera ->
                val stage = ZoomStage(lab, camera)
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

    private val JsonObject.silent: Boolean get() = this[ZoomStage.SILENT] != JsonPrimitive(false)

    private companion object {
        const val QUICK_NS = 4_000_000L
        const val FEW = 12
        val COMBINED_ZOOMS = listOf(1f, 2f, 2.9f, 3.2f, 8.3f, 1f, 0.8f, 1f)
        val SINGLE_ZOOMS = listOf(1f, 1.9f, 2.1f, 3f, 4.9f, 1f)

        /** Zoom de la caméra combinée où chaque objectif sert. */
        val HOMES = mapOf(LensRole.MAIN to 1.5f, LensRole.TELE to 3.5f, LensRole.ULTRA_WIDE to 0.8f)

        /** Du principal au téléobjectif, puis à l'ultra grand-angle, en repassant chaque fois par le premier. */
        val ROUND_TRIP = listOf(1.5f, 3.5f, 1.5f, 0.8f, 1.5f)
    }
}

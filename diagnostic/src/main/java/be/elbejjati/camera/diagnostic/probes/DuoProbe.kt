package be.elbejjati.camera.diagnostic.probes

import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.engine.CameraBlocked
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Lens
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Deux objectifs ouverts en même temps. Android ne le promet que pour certaines paires de caméras ; si le téléphone l'accepte quand même,
 * l'app peut préparer le suivant pendant que le premier filme encore, et passer de l'un à l'autre sans arrêter l'image.
 */
class DuoProbe(private val lab: CameraLab) {
    /** Une caméra ouverte qui filme. */
    private inner class Rolling(val lens: Lens, val camera: LabCamera) {
        val stage = ZoomStage(lab, camera)
        private val raw = stage.raw()

        suspend fun start(vararg then: Wish): JsonObject = stage.play(listOf(OutputConfiguration(raw.surface)), listOf(Wish(1f, raw), *then))
    }

    /**
     * Passe du premier objectif au second, puis revient.
     *
     * @param busy celui qu'on quitte continue de tout envoyer, RAW compris. Sinon il ne garde que le viseur et l'analyse, comme le ferait l'app.
     */
    suspend fun measure(first: Lens, second: Lens, busy: Boolean, progress: ProbeProgress): JsonObject {
        val changes = ArrayList<JsonObject>()
        fun note(change: JsonObject) {
            changes += change
            progress.keep("changes", JsonArray(changes))
        }
        lab.withCamera(first.id) { camera -> pass(Rolling(first, camera).apply { start(*rest(busy)) }, listOf(second, first), busy, ::note) }
        return buildJsonObject { put("changes", JsonArray(changes)) }
    }

    private fun rest(busy: Boolean) = if (busy) emptyArray() else arrayOf(Wish(1f, null, frames = FEW))

    /** Ouvre le prochain objectif de [path] pendant que [leaving] filme, ferme celui-ci, et continue. */
    private suspend fun pass(leaving: Rolling, path: List<Lens>, busy: Boolean, note: (JsonObject) -> Unit) {
        val next = path.firstOrNull() ?: return
        val names = mapOf("from" to JsonPrimitive(leaving.lens.id), "to" to JsonPrimitive(next.id), "busy" to JsonPrimitive(busy))
        leaving.stage.meanwhile()
        val asked = SystemClock.elapsedRealtime()
        try {
            lab.withCamera(next.id, tries = 1) { camera ->
                val opened = SystemClock.elapsedRealtime() - asked
                val coming = Rolling(next, camera)
                val round = attempted { coming.start() }
                val beside = leaving.stage.meanwhile()
                val closing = SystemClock.elapsedRealtime()
                leaving.camera.shutdown()
                val closed = SystemClock.elapsedRealtime() - closing
                delay(AFTER_MS)
                // Refusé à deux, il marche peut-être une fois seul : être déjà ouvert lui ferait gagner du temps.
                val after = if (round[ZoomStage.SILENT] == JsonPrimitive(false)) coming.stage.meanwhile() else attempted { coming.start() }
                note(JsonObject(names + round + mapOf("openMs" to JsonPrimitive(opened), "beside" to beside, "closeMs" to JsonPrimitive(closed), "after" to after)))
                if (!busy) coming.start(*rest(busy = false))
                pass(coming, path.drop(1), busy, note)
            }
        } catch (refused: CameraBlocked) {
            // Une réponse comme une autre : le téléphone n'en veut pas deux.
            note(JsonObject(names + mapOf("refused" to JsonPrimitive(refused.message), "beside" to leaving.stage.meanwhile())))
        }
    }

    /** Un refus se note, et la suite a lieu. */
    private suspend fun attempted(start: suspend () -> JsonObject): JsonObject =
        tryOut({ failure -> buildJsonObject { put("error", ProbeRunner.describe(failure)) } }, start)

    private companion object {
        const val FEW = 12
        const val AFTER_MS = 500L
    }
}

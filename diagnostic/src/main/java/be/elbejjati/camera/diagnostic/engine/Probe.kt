package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.Lens
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Nom affiché pendant un test. */
enum class ProbeTitle {
    PHONE, CAMERAS, OPENING, RAW_STREAM, MANUAL, BRACKETING, BURST, RENDERING, LENS_CORRECTION, LENS_SWITCH, TORCH,
    FORMATS, VIDEO, HIGH_SPEED, STABILIZATION, MICROPHONES, VENDOR_COMMANDS, VENDOR_PHOTO, VENDOR_VIDEO, NIGHT, FULL_RESOLUTION,
    LONG_EXPOSURE, ZOOM_RAW, ZOOM_FULL, FULL_QUALITY, FACE,
}

/** Ce qu'un test signale pendant qu'il tourne. */
interface ProbeProgress {
    /** Avancement : « 9 sur 15 ». */
    fun step(done: Int, total: Int)

    /** Mesure déjà acquise : elle reste dans le rapport même si la suite du test échoue. */
    fun keep(name: String, value: JsonElement)
}

/** La caméra ne s'ouvre plus. Répondre « fermé » serait faux : le test échoue, et le diagnostic s'arrête s'il le faut. */
class CameraBlocked(detail: String) : Exception(detail)

/**
 * Un test : il interroge le téléphone et rend des mesures brutes, sans les juger. Le jugement est dans Verdicts.
 *
 * @property expectedSeconds durée habituelle, pour estimer le temps restant.
 * @property revision à augmenter quand la façon de mesurer change : les réponses de l'ancienne sont alors redemandées.
 * @property risky ce test peut bloquer la caméra : on vérifie après lui qu'elle s'ouvre encore.
 * @property timeoutMs au-delà, le test est abandonné et le diagnostic continue.
 */
class Probe(
    val id: String,
    val title: ProbeTitle,
    val lensId: String? = null,
    val expectedSeconds: Int,
    val revision: Int = 1,
    val risky: Boolean = false,
    val timeoutMs: Long = expectedSeconds * TIMEOUT_FACTOR * MILLIS + TIMEOUT_MARGIN_MS,
    val measure: suspend (ProbeProgress) -> JsonObject,
) {
    private companion object {
        const val TIMEOUT_FACTOR = 4L
        const val MILLIS = 1_000L
        const val TIMEOUT_MARGIN_MS = 10_000L
    }
}

/** Les tests à mener sur ce téléphone. L'écran ne connaît que cette liste, ce qui permet de l'essayer sans caméra. */
interface ProbePlan {
    fun lenses(): List<Lens>

    /** Tests qui tournent seuls. */
    fun automatic(lenses: List<Lens>): List<Probe>

    /** La caméra accepte-t-elle encore de s'ouvrir ? Demandé après un test raté ou risqué. */
    suspend fun cameraAnswers(): Boolean

    /** Test du visage, lancé quand l'utilisateur est devant la caméra frontale ; null s'il n'y en a pas. */
    fun face(lenses: List<Lens>): Probe?
}

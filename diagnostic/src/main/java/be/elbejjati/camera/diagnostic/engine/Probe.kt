package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.Lens
import kotlinx.serialization.json.JsonObject

/** Nom affiché pendant un test. */
enum class ProbeTitle {
    PHONE, CAMERAS, OPENING, RAW_STREAM, MANUAL, BRACKETING, BURST, RENDERING, LENS_CORRECTION, LENS_SWITCH, TORCH,
    FORMATS, VIDEO, STABILIZATION, MICROPHONES, VENDOR_COMMANDS, VENDOR_PHOTO, VENDOR_VIDEO, FULL_RESOLUTION, LONG_EXPOSURE, FACE,
}

/** Avancement à l'intérieur d'un test : « 9 sur 15 ». */
fun interface ProbeProgress {
    fun step(done: Int, total: Int)
}

/**
 * Un test : il interroge le téléphone et rend des mesures brutes, sans les juger. Le jugement est dans Verdicts.
 *
 * @property expectedSeconds durée habituelle, pour estimer le temps restant.
 * @property timeoutMs au-delà, le test est abandonné et le diagnostic continue.
 */
class Probe(
    val id: String,
    val title: ProbeTitle,
    val lensId: String? = null,
    val expectedSeconds: Int,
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

    /** Test du visage, lancé quand l'utilisateur est devant la caméra frontale ; null s'il n'y en a pas. */
    fun face(lenses: List<Lens>): Probe?
}

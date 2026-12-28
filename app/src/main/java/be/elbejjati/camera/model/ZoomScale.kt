package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Une focale gravée sur la réglette. Les principales donnent la meilleure qualité : un objectif entier, ou son centre.
 *
 * @param label nombre affiché. Il peut différer un peu de la focale : l'ultra grand-angle de 16 mm commence à 16,7 mm.
 */
data class ZoomMark(val focal: Float, val label: Int, val main: Boolean)

/**
 * La réglette du zoom : une position de 0 à 1 pour chaque focale. Doubler la focale déplace toujours le repère de la même
 * distance, comme sur la bague d'un objectif.
 */
class ZoomScale(val range: ClosedFloatingPointRange<Float>, lenses: List<Lens>) {
    private val low = ln(range.start)
    private val span = (ln(range.endInclusive) - low).coerceAtLeast(MIN_SPAN)

    val marks: List<ZoomMark> = marks(lenses)
    val ticks: List<Float> = TICKS.filter { it > range.start && it < range.endInclusive && marks.none { mark -> mark.focal == it } }

    fun position(mm: Float): Float = ((ln(mm.coerceIn(range)) - low) / span).coerceIn(0f, 1f)

    fun focalAt(position: Float): Float = exp(low + position.coerceIn(0f, 1f) * span).coerceIn(range)

    /** Focale après un glissement de [distance], en part de la réglette. */
    fun drag(mm: Float, distance: Float): Float = focalAt(position(mm) + distance)

    /** Le repère s'arrête un instant sur chaque focale gravée. */
    fun snap(mm: Float, tolerance: Float): Float {
        val here = position(mm)
        return marks.minByOrNull { abs(position(it.focal) - here) }?.focal?.takeIf { abs(position(it) - here) < tolerance } ?: mm
    }

    /** Focale gravée la plus proche de l'endroit touché. */
    fun nearest(position: Float): ZoomMark = marks.minBy { abs(position(it.focal) - position) }

    /** Focale gravée suivante, dans un sens ou dans l'autre : pour les touches de volume et TalkBack. */
    fun next(mm: Float, up: Boolean): Float {
        val here = position(mm)
        val beyond = marks.filter { if (up) position(it.focal) > here + STEP else position(it.focal) < here - STEP }
        return (if (up) beyond.firstOrNull() else beyond.lastOrNull())?.focal ?: mm.coerceIn(range)
    }

    private fun marks(lenses: List<Lens>): List<ZoomMark> {
        val kept = lenses.mapNotNullTo(ArrayList()) { lens -> reachable(lens.focal.toFloat())?.let { ZoomMark(it, lens.focal, main = true) } }
        fun add(focal: Float, main: Boolean) {
            if (kept.none { abs(position(it.focal) - position(focal)) < SPACING }) kept += ZoomMark(focal, focal.roundToInt(), main)
        }
        // Le double du plus long objectif : le centre du capteur, encore net.
        val double = (lenses.maxOfOrNull { it.focal } ?: 0) * 2f
        (CLASSICS.firstOrNull { abs(it - double) < double * CLOSE_ENOUGH } ?: double).takeIf { it in range }?.let { add(it, main = true) }
        add(range.start, main = false)
        add(range.endInclusive, main = false)
        CLASSICS.filter { it in range }.forEach { add(it, main = false) }
        return kept.sortedBy { it.focal }
    }

    /** La focale elle-même, ou le bord de la plage quand elle le dépasse de peu. */
    private fun reachable(focal: Float): Float? = focal.coerceIn(range).takeIf { abs(it - focal) <= focal * EDGE }

    private companion object {
        const val MIN_SPAN = 0.01f
        const val EDGE = 0.08f
        const val CLOSE_ENOUGH = 0.05f
        const val STEP = 0.004f

        /** Écart minimal entre deux nombres, pour qu'ils restent lisibles. */
        const val SPACING = 0.075f
        val CLASSICS = listOf(35f, 50f, 100f, 200f, 300f)
        val TICKS = listOf(18f, 20f, 22f, 28f, 32f, 40f, 45f, 60f, 80f, 90f, 120f, 160f, 180f, 250f, 350f, 400f)
    }
}

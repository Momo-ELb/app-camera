package be.elbejjati.camera.model

import kotlin.math.abs

/**
 * Une caméra combinée se fige si elle change d'objectif pendant qu'une image entière est en route (docs/XPERIA-1-VIII.md). Cette garde dit
 * quand en demander : une fois le zoom posé. Et elle retient le zoom devant un autre objectif jusqu'à l'arrivée de la dernière.
 *
 * @param edges zooms où la caméra change d'objectif, du plus petit au plus grand. Aucun : elle n'en a qu'un, et rien n'est retenu.
 */
class LensGate(private val edges: List<Float>) {
    /** Une image entière est demandée, ou en route. */
    var busy = false

    /** Dernier zoom demandé. */
    var zoom = 1f
        private set
    private var lens: String? = null

    /** Rang du dernier zoom demandé. Une image demandée avant lui n'en dit rien, même si elle a le même cadrage. */
    var round = 0
        private set

    /** Images de suite à ce zoom, par le même objectif. */
    private var calm = 0

    /** Une image entière ne risque rien. */
    val open: Boolean get() = edges.isEmpty() || calm >= CALM

    /** Le zoom à demander quand l'écran veut celui-ci. */
    fun toward(wanted: Float): Float = if (!busy || wanted == zoom) wanted else wanted.coerceIn(least(), most())

    fun ask(now: Float) {
        if (now == zoom) return
        zoom = now
        round++
        calm = 0
    }

    /** @param by objectif qui a donné l'image, ou null si la caméra n'en dit rien. @param asked le [round] de sa demande. */
    fun seen(shown: Float, by: String?, asked: Int) {
        calm = if (asked == round && by == lens && abs(shown / zoom - 1) < SAME) calm + 1 else 0
        lens = by
    }

    /** Bords de ce que l'objectif en place montre à coup sûr. Le zoom peut déjà être un peu au-delà : il n'en revient pas. */
    private fun least() = minOf(edges.lastOrNull { it <= zoom } ?: 0f, zoom)

    private fun most() = maxOf(edges.firstOrNull { it > zoom }?.times(BEFORE) ?: Float.MAX_VALUE, zoom)

    private companion object {
        /** Un quart de seconde à 30 images par seconde : la caméra a fini de changer d'objectif. */
        const val CALM = 8
        const val SAME = 0.002f

        /** Juste avant son bord, un objectif pourrait déjà céder la place. */
        const val BEFORE = 0.97f
    }
}

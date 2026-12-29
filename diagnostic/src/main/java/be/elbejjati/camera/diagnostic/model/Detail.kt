package be.elbejjati.camera.diagnostic.model

import kotlin.math.abs

/** Un coin d'image. @param x son bord gauche, en part de la largeur. @param y son bord haut, en part de la hauteur. */
data class Spot(val x: Float, val y: Float)

/** Où regarder dans une image pour juger d'un rendu : là où il y a du détail, ni trop sombre ni brûlé. */
object Detail {
    /** Coins essayés dans chaque sens. */
    private const val PLACES = 7

    /** Points lus par coin, dans chaque sens, et écart entre deux voisins comparés. */
    private const val POINTS = 40
    private const val NEAR = 2

    /** Assez clair : en dessous, le bruit passe de plus en plus pour du détail. Presque blanc : il n'y a plus rien à voir. */
    private const val LIT = 90f
    private const val BURNT = 225

    /** @param light clarté du point (x, y), de 0 à 255. */
    fun spot(width: Int, height: Int, wide: Int, high: Int, light: (x: Int, y: Int) -> Int): Spot {
        fun score(left: Int, top: Int): Float {
            var change = 0f
            var lit = 0f
            for (row in 0 until POINTS) for (column in 0 until POINTS) {
                val x = left + column * (wide - NEAR) / POINTS
                val y = top + row * (high - NEAR) / POINTS
                val here = light(x, y)
                if (here > BURNT) continue
                val worth = (here / LIT).coerceAtMost(1f)
                lit += worth
                change += worth * (abs(light(x + NEAR, y) - here) + abs(light(x, y + NEAR) - here))
            }
            return change * lit
        }
        val corners = List(PLACES * PLACES) { (width - wide) * (it % PLACES) / (PLACES - 1) to (height - high) * (it / PLACES) / (PLACES - 1) }
        val (left, top) = corners.maxBy { (left, top) -> score(left, top) }
        return Spot(left / width.toFloat(), top / height.toFloat())
    }
}

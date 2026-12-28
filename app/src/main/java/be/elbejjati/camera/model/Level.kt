package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Ce que montre le niveau. */
sealed interface Tilt {
    val aligned: Boolean

    /**
     * L'horizon, avec son angle dans l'écran : positif dans le sens des aiguilles d'une montre.
     *
     * @param turn quart de tour entre l'écran et l'horizon, quand la rotation est bloquée et le téléphone couché.
     */
    data class Horizon(val degrees: Float, val turn: Int = 0) : Tilt {
        override val aligned: Boolean get() = abs(degrees) < STRAIGHT
    }

    /** Téléphone à plat, au-dessus d'un document : écart sur deux axes, de −1 à 1. */
    data class Flat(val x: Float, val y: Float) : Tilt {
        override val aligned: Boolean get() = abs(x) < CENTERED && abs(y) < CENTERED
    }

    companion object {
        private const val STRAIGHT = 0.6f
        private const val CENTERED = 0.06f

        /** Au-delà, le téléphone est penché exprès : le niveau s'efface. */
        private const val USEFUL_DEGREES = 12f
        private const val FLAT_SHARE = 0.92f

        /** Un angle de 15° suffit pour amener la bulle au bord. */
        private const val BUBBLE_RANGE = 0.26f

        /**
         * @param x gravité vers la droite du téléphone, @param y vers le haut, @param z vers le visage.
         * @param windowRotation rotation de la fenêtre, en degrés.
         * @return null si le niveau n'aide pas dans cette position.
         */
        fun of(x: Float, y: Float, z: Float, windowRotation: Int): Tilt? {
            val strength = sqrt(x * x + y * y + z * z)
            if (strength < 1f) return null
            if (abs(z) > strength * FLAT_SHARE) return flat(x / strength, y / strength, windowRotation)
            val screen = Math.toDegrees(atan2(x, y).toDouble()).toFloat() - windowRotation
            val turn = (screen / QUARTER_TURN).roundToInt() * SensorView.QUARTER_TURN
            val degrees = screen - turn
            return Horizon(degrees, turn.mod(SensorView.FULL_TURN)).takeIf { abs(degrees) <= USEFUL_DEGREES }
        }

        /** La bulle monte vers le côté le plus haut, dans le sens où l'écran est tenu. */
        private fun flat(x: Float, y: Float, windowRotation: Int): Flat {
            val (right, up) = when (windowRotation) {
                SensorView.QUARTER_TURN -> -y to x
                SensorView.HALF_TURN -> -x to -y
                SensorView.THREE_QUARTERS -> y to -x
                else -> x to y
            }
            return Flat((right / BUBBLE_RANGE).coerceIn(-1f, 1f), (-up / BUBBLE_RANGE).coerceIn(-1f, 1f))
        }

        private const val QUARTER_TURN = 90f
    }
}

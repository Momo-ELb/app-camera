package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Direction du haut, dans les axes du téléphone : [x] vers sa droite, [y] vers son haut, [z] vers le visage. */
data class Gravity(val x: Float, val y: Float, val z: Float) {
    val strength: Float get() = sqrt(x * x + y * y + z * z)

    /** Téléphone à plat, au-dessus d'un document. */
    val flat: Boolean get() = abs(z) > strength * FLAT_SHARE

    /** Angle du téléphone debout, en degrés dans le sens inverse des aiguilles d'une montre. */
    val angle: Float get() = Math.toDegrees(atan2(x, y).toDouble()).toFloat()

    private companion object {
        const val FLAT_SHARE = 0.92f
    }
}

/** Ce que montre le niveau. */
sealed interface Tilt {
    val aligned: Boolean

    /** Nettement de travers. Entre droit et de travers, la main tremble. */
    val off: Boolean

    /**
     * L'horizon, avec son angle dans l'écran : positif dans le sens des aiguilles d'une montre.
     *
     * @param turn quart de tour entre l'écran et l'horizon, quand la rotation est bloquée et le téléphone couché.
     */
    data class Horizon(val degrees: Float, val turn: Int = 0) : Tilt {
        override val aligned: Boolean get() = abs(degrees) < STRAIGHT
        override val off: Boolean get() = abs(degrees) > STRAIGHT * MARGIN
    }

    /** Téléphone à plat, au-dessus d'un document : écart sur deux axes, de −1 à 1. */
    data class Flat(val x: Float, val y: Float) : Tilt {
        override val aligned: Boolean get() = maxOf(abs(x), abs(y)) < CENTERED
        override val off: Boolean get() = maxOf(abs(x), abs(y)) > CENTERED * MARGIN
    }

    companion object {
        private const val STRAIGHT = 0.6f
        private const val CENTERED = 0.06f
        private const val MARGIN = 2

        /** Au-delà, le téléphone est penché exprès : le niveau s'efface. */
        private const val USEFUL_DEGREES = 12f

        /** Un angle de 15° suffit pour amener la bulle au bord. */
        private const val BUBBLE_RANGE = 0.26f

        /**
         * @param windowRotation rotation de la fenêtre, en degrés.
         * @param zero angle lu quand le téléphone est droit, trouvé par [LevelZero].
         * @return null si le niveau n'aide pas dans cette position.
         */
        fun of(up: Gravity, windowRotation: Int, zero: Float = 0f): Tilt? {
            if (up.strength < 1f) return null
            if (up.flat) return flat(up.x / up.strength, up.y / up.strength, windowRotation)
            val screen = up.angle - zero - windowRotation
            val turn = quarter(screen)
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
    }
}

/** Dit une fois que le téléphone vient d'arriver droit. Sans marge, une main qui tremble le ferait dire sans arrêt. */
class Straight {
    private var inside = false

    fun reached(tilt: Tilt?): Boolean {
        val now = if (inside) tilt?.off == false else tilt?.aligned == true
        return (now && !inside).also { inside = now }
    }
}

/** Le zéro du niveau : l'angle que lit le capteur quand le téléphone est posé bien droit, sur un de ses quatre côtés. */
object LevelZero {
    /** Au-delà, ce n'est plus un défaut du capteur : le téléphone est mal posé. */
    private const val MOST = 5f

    /** Un téléphone posé ne bouge pas de plus. */
    private const val STEADY = 0.4f

    /** @return l'angle en degrés, ou null si le téléphone bouge, penche trop ou est à plat. */
    fun of(seen: List<Gravity>): Float? {
        if (seen.isEmpty() || seen.any { it.flat || it.strength < 1f }) return null
        val leans = seen.map { it.angle - quarter(it.angle) }
        val middle = leans.average().toFloat()
        return middle.takeIf { abs(middle) <= MOST && leans.all { lean -> abs(lean - middle) <= STEADY } }
    }
}

private fun quarter(angle: Float): Int = (angle / SensorView.QUARTER_TURN).roundToInt() * SensorView.QUARTER_TURN

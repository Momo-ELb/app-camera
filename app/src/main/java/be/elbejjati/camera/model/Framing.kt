package be.elbejjati.camera.model

/** Un point ou une zone du capteur, en part de sa largeur et de sa hauteur, capteur couché. */
data class SensorPoint(val x: Float, val y: Float)

/** Un point du viseur, en part de sa largeur et de sa hauteur, tel qu'on le voit. */
data class ViewPoint(val x: Float, val y: Float)

data class ViewBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val center: ViewPoint get() = ViewPoint((left + right) / 2, (top + bottom) / 2)
}

data class SensorBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val center: SensorPoint get() = SensorPoint((left + right) / 2, (top + bottom) / 2)

    /** Part commune avec une autre zone, de 0 à 1 : sert à savoir si un visage a vraiment bougé. */
    fun overlap(other: SensorBox): Float {
        val width = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f)
        val height = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
        val common = width * height
        val all = this.width * this.height + other.width * other.height - common
        return if (all <= 0f) 0f else common / all
    }
}

/**
 * Format de la photo. Le capteur est en 4:3 : les autres formats en sont un recadrage, montré par un cadre dans le viseur.
 *
 * @param ratio long côté divisé par le petit.
 */
enum class Format(val ratio: Float) {
    FOUR_THIRDS(4f / 3), THREE_HALVES(3f / 2), SIXTEEN_NINTHS(16f / 9), SQUARE(1f);

    /** Zone gardée, dans un viseur 4:3 tenu debout ou couché. */
    fun frame(portrait: Boolean): ViewBox {
        // Part gardée sur le petit côté, puis sur le long.
        val short = (SENSOR_RATIO / ratio).coerceAtMost(1f)
        val long = (ratio / SENSOR_RATIO).coerceAtMost(1f)
        val width = if (portrait) short else long
        val height = if (portrait) long else short
        return ViewBox((1 - width) / 2, (1 - height) / 2, (1 + width) / 2, (1 + height) / 2)
    }

    companion object {
        const val SENSOR_RATIO = 4f / 3
    }
}

/**
 * Passe du viseur au capteur et retour. Le capteur est monté couché : son image tourne d'un quart de tour quand le
 * téléphone est debout, et la caméra selfie est montrée comme dans un miroir.
 *
 * @param windowRotation rotation de la fenêtre, en degrés.
 */
class SensorView(private val sensorOrientation: Int, private val facing: Facing, private val windowRotation: Int) {
    private val turn: Int = when (facing) {
        Facing.BACK -> sensorOrientation - windowRotation
        Facing.FRONT -> sensorOrientation + windowRotation
    }.mod(FULL_TURN)

    /** Le viseur est-il plus haut que large ? */
    val portrait: Boolean get() = turn % HALF_TURN != 0

    fun toSensor(point: ViewPoint): SensorPoint {
        val u = if (facing == Facing.FRONT) 1 - point.x else point.x
        val v = point.y
        return when (turn) {
            QUARTER_TURN -> SensorPoint(v, 1 - u)
            HALF_TURN -> SensorPoint(1 - u, 1 - v)
            THREE_QUARTERS -> SensorPoint(1 - v, u)
            else -> SensorPoint(u, v)
        }
    }

    fun toView(point: SensorPoint): ViewPoint {
        val (u, v) = when (turn) {
            QUARTER_TURN -> 1 - point.y to point.x
            HALF_TURN -> 1 - point.x to 1 - point.y
            THREE_QUARTERS -> point.y to 1 - point.x
            else -> point.x to point.y
        }
        return ViewPoint(if (facing == Facing.FRONT) 1 - u else u, v)
    }

    fun toView(box: SensorBox): ViewBox {
        val a = toView(SensorPoint(box.left, box.top))
        val b = toView(SensorPoint(box.right, box.bottom))
        return ViewBox(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }

    companion object {
        const val FULL_TURN = 360
        const val HALF_TURN = 180
        const val QUARTER_TURN = 90
        const val THREE_QUARTERS = 270

        /**
         * Rotation à inscrire dans la photo pour qu'elle s'affiche droite.
         *
         * @param deviceRotation angle du téléphone, dans le sens des aiguilles d'une montre.
         */
        fun photoRotation(sensorOrientation: Int, facing: Facing, deviceRotation: Int): Int {
            val device = roundToQuarter(deviceRotation)
            return (sensorOrientation + if (facing == Facing.FRONT) -device else device).mod(FULL_TURN)
        }

        fun roundToQuarter(degrees: Int): Int = ((degrees + QUARTER_TURN / 2) / QUARTER_TURN * QUARTER_TURN).mod(FULL_TURN)
    }
}

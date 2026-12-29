package be.elbejjati.camera.model

import kotlin.math.roundToInt

/**
 * Un capteur tel que ses images RAW le montrent.
 *
 * @param mosaic couleur des quatre pixels du motif, ligne par ligne : 0 rouge, 1 vert, 2 bleu.
 */
data class RawSensor(val size: Pixels, val mosaic: List<Int>, val black: Float, val white: Float)

/** Partie d'une image, en pixels du capteur. */
data class RawCrop(val left: Int, val top: Int, val width: Int, val height: Int) {
    companion object {
        private const val EVEN = 2

        /**
         * Le milieu de l'image, au format de la photo. Le capteur donne toujours tout son champ : le zoom et le format se découpent
         * après.
         *
         * @param zoom agrandissement par rapport au champ entier de l'objectif.
         */
        fun of(sensor: Pixels, format: Format, zoom: Float): RawCrop {
            val scale = 1 / zoom.coerceAtLeast(1f)
            val ratio = format.ratio
            val wide = minOf(sensor.width.toFloat(), sensor.height * ratio)
            val width = (wide * scale).even()
            val height = (wide / ratio * scale).even()
            return RawCrop(((sensor.width - width) / 2).even(), ((sensor.height - height) / 2).even(), width, height)
        }

        private fun Float.even() = (this / EVEN).roundToInt() * EVEN
        private fun Int.even() = this / EVEN * EVEN
    }
}

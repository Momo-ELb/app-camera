package be.elbejjati.camera.model

import kotlin.math.abs

/** Taille d'une image en pixels, capteur couché : la largeur est le long côté. */
data class Pixels(val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height
    val ratio: Float get() = width.toFloat() / height
}

/** Choix des tailles d'image parmi celles que la caméra annonce. */
object Sizes {
    private const val SAME_RATIO = 0.01f

    /** La plus grande image dans ce format, ou null si la caméra ne sait pas le produire. */
    fun largest(all: List<Pixels>, format: Format): Pixels? = all.filter { it.fits(format) }.maxByOrNull { it.area }

    /**
     * Les formats que la caméra produit sur toute la largeur ou toute la hauteur du capteur. Une petite image au bon format ne
     * compte pas : la photo y perdrait des pixels sans que rien ne le dise.
     */
    fun formats(all: List<Pixels>): List<Format> {
        val full = largest(all, Format.FOUR_THIRDS) ?: return listOf(Format.FOUR_THIRDS)
        return Format.entries.filter { format ->
            largest(all, format)?.let { it.width >= full.width * WHOLE || it.height >= full.height * WHOLE } ?: false
        }
    }

    /** L'image 4:3 la plus fine sans dépasser [width] pixels de large, sinon la plus petite. */
    fun within(all: List<Pixels>, width: Int): Pixels? {
        val same = all.filter { it.fits(Format.FOUR_THIRDS) }.ifEmpty { all }
        return same.filter { it.width <= width }.maxByOrNull { it.area } ?: same.minByOrNull { it.area }
    }

    private fun Pixels.fits(format: Format) = abs(ratio - format.ratio) <= format.ratio * SAME_RATIO

    private const val WHOLE = 0.97f
}

package be.elbejjati.camera.model

import kotlin.math.abs

/**
 * La courbe de tons que le téléphone a donnée à une image, telle qu'il l'annonce avec elle. L'app la défait, et retrouve la lumière reçue :
 * sur le Xperia, l'annonce est juste à un centième près (docs/XPERIA-1-VIII.md).
 *
 * @param points la lumière puis le niveau de chaque point, de 0 à 1. Le téléphone les relie par des droites.
 */
class ToneCurve private constructor(private val points: FloatArray) {
    /** La courbe à l'envers : la lumière de chaque seizième de niveau. */
    val undone: FloatArray by lazy {
        FloatArray(LEVELS).also { all ->
            var point = 0
            for (fine in all.indices) {
                val level = minOf(fine.toFloat() / WHITE, 1f)
                while (point < points.size / 2 - 2 && points[2 * point + 3] < level) point++
                all[fine] = between(point, level)
            }
        }
    }

    /** La lumière de ce niveau, sur la droite qui part de ce point. */
    private fun between(point: Int, level: Float): Float {
        val at = 2 * point
        val rise = points[at + 3] - points[at + 1]
        val share = if (rise > 0) (level - points[at + 1]) / rise else 0f
        return (points[at] + (points[at + 2] - points[at]) * share).coerceIn(0f, 1f)
    }

    companion object {
        /** Un seizième de niveau : les couleurs d'une image YUV tombent entre deux de ses 256 niveaux. */
        private const val FINE = 16
        private const val WHITE = 255 * FINE
        const val LEVELS = 256 * FINE
        private const val SAME = 0.01f

        /**
         * @param colors la courbe du rouge, du vert et du bleu.
         * @return null si la lumière ne peut pas être retrouvée : courbe absente, qui redescend, ou différente d'une couleur à l'autre.
         */
        fun of(colors: List<FloatArray>): ToneCurve? {
            val green = colors.getOrNull(1)?.takeIf { it.size >= 4 && it.size % 2 == 0 } ?: return null
            val rising = (2 until green.size).all { green[it] >= green[it - 2] } && green.last() > green[1] && green.all { it.isFinite() }
            val same = colors.all { other -> other.size == green.size && other.indices.all { abs(other[it] - green[it]) < SAME } }
            return if (rising && same) ToneCurve(green) else null
        }
    }
}

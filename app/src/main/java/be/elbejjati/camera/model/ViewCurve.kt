package be.elbejjati.camera.model

import kotlin.math.pow

/**
 * La courbe que l'app demande au téléphone quand elle fait ses photos à partir d'images qu'il a déjà développées. L'app la connaît : elle
 * peut donc la défaire, et retrouver la lumière reçue.
 *
 * C'est celle du rendu Naturel, sans ce qu'il ajoute par endroits. Le viseur la porte aussi : il montre déjà les tons de la photo, et il est aussi
 * clair que d'habitude.
 */
object ViewCurve {
    /** Points que le téléphone relie par des droites. */
    const val POINTS = 64

    /** Les nombres du rendu Naturel (`GRAY` et `finish` dans render.cpp). */
    private const val GRAY = 0.18
    private const val CONTRAST = 1.48
    private val bend = GRAY.pow(CONTRAST) * (1 / GRAY - 1)

    /** Écart des premiers points, en part de l'écart moyen : plus serrés dans l'ombre, sans être plus fins que la table du téléphone. */
    private const val CROWD = 0.25

    /** Un seizième de niveau : les couleurs d'une image YUV tombent entre deux de ses 256 niveaux. */
    private const val FINE = 16
    private const val WHITE = 255 * FINE
    private const val LEVELS = 256 * FINE

    /** Pour chaque point, la lumière puis le niveau, de 0 à 1. */
    val points: FloatArray = FloatArray(2 * POINTS) { index ->
        val part = index / 2 / (POINTS - 1.0)
        val light = part * (CROWD + (1 - CROWD) * part)
        (if (index % 2 == 0) light else level(light)).toFloat()
    }

    /** La courbe à l'envers : la lumière de chaque seizième de niveau. */
    val undone: FloatArray = FloatArray(LEVELS).also { all ->
        var point = 0
        for (fine in all.indices) {
            val level = minOf(fine.toFloat() / WHITE, 1f)
            while (point < POINTS - 2 && points[2 * point + 3] < level) point++
            val (x0, y0, x1, y1) = points.slice(2 * point..2 * point + 3)
            all[fine] = x0 + (x1 - x0) * (level - y0) / (y1 - y0)
        }
    }

    private fun level(light: Double): Double = light.pow(CONTRAST).let { code(it / (it + bend) * (1 + bend)) }

    /** De la lumière au code de l'écran (sRGB). */
    private fun code(light: Double) = if (light <= 0.0031308) 12.92 * light else 1.055 * light.pow(1 / 2.4) - 0.055
}

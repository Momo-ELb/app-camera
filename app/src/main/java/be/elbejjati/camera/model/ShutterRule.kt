package be.elbejjati.camera.model

import kotlin.math.pow

/**
 * Choisit la vitesse quand quelque chose bouge. Le téléphone, lui, ne regarde que la lumière : dans un salon, il pose 1/60 s, et
 * un enfant qui court est flou. L'assemblage retire le bruit que l'ISO ajoute, donc une pose plus courte ne coûte presque rien.
 */
class ShutterRule {
    private var chosen: Long? = null
    private var calm = 0

    /**
     * @param subject vitesse du sujet, en largeurs d'image par seconde.
     * @param brightness lumière de la scène, en EV à 100 ISO.
     * @param lowestIso sensibilité la plus basse de l'objectif.
     * @return la durée de pose à imposer, ou null pour laisser faire le téléphone.
     */
    fun next(subject: Float, brightness: Float?, aperture: Float, lowestIso: Int): Long? {
        val wanted = if (brightness == null || aperture <= 0 || subject < SLOWEST) null else pick(subject, brightness, aperture, lowestIso)
        val before = chosen
        when {
            wanted == null -> if (++calm >= PATIENCE) chosen = null
            // Un sujet ralentit et repart sans cesse : la pose raccourcit tout de suite, et ne s'allonge que s'il s'est vraiment calmé.
            before == null || wanted < before -> {
                chosen = wanted
                calm = 0
            }
            wanted > before -> if (++calm >= PATIENCE) {
                chosen = wanted
                calm = 0
            }
            else -> calm = 0
        }
        return chosen
    }

    private fun pick(subject: Float, brightness: Float, aperture: Float, lowestIso: Int): Long? {
        // Durée qui expose bien la scène à cette sensibilité.
        fun seconds(iso: Int) = BASE_ISO * aperture * aperture / (iso * 2.0.pow(brightness.toDouble()))
        val sharp = BLUR / subject
        val dimmest = seconds(HIGHEST_ISO)
        val speed = SPEEDS.firstOrNull { 1.0 / it <= sharp } ?: SPEEDS.last()
        // Trop sombre pour cette vitesse : la plus rapide que la lumière permet.
        val possible = SPEEDS.lastOrNull { it <= speed && 1.0 / it >= dimmest } ?: return null
        // En plein soleil, le téléphone pose déjà plus court que ça.
        return if (1.0 / possible >= seconds(lowestIso) * ALREADY) null else NANOS / possible
    }

    companion object {
        /** Vitesses proposées. 1/100 s ne fait pas clignoter les lampes. */
        private val SPEEDS = listOf(100L, 250L, 500L, 1000L, 2000L)

        /** Flou toléré, en part de la largeur : quatre pixels sur une photo de 12 MP. */
        private const val BLUR = 0.001

        /** En dessous, le sujet ne bouge pas vraiment. */
        const val SLOWEST = 0.03f
        private const val BASE_ISO = 100.0
        private const val HIGHEST_ISO = 1600
        private const val ALREADY = 0.9
        private const val NANOS = 1_000_000_000L

        /** Mesures calmes d'affilée avant de rallonger la pose : une seconde et demie environ. */
        private const val PATIENCE = 15
    }
}

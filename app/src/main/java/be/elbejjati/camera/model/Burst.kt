package be.elbejjati.camera.model

/** Vitesse de rafale, choisie en glissant le déclencheur : plus on va loin, plus elle est rapide. */
enum class BurstSpeed(val perSecond: Int, private val startsAt: Float) {
    SLOW(10, 16f), MEDIUM(20, 39f), FAST(30, 64f);

    companion object {
        /** Décalage du déclencheur à chaque vitesse, en dp. */
        val NOTCHES = listOf(27f, 52f, 77f)

        /** Distance glissée vers la galerie, en dp. En dessous du premier cran, c'est une photo simple. */
        fun at(distance: Float): BurstSpeed? = entries.lastOrNull { distance >= it.startsAt }
    }
}

/** Choisit les images à garder dans un flux plus rapide que la rafale demandée. */
class Cadence {
    private var next = Long.MIN_VALUE

    /** @param timeNs horodatage de l'image. */
    fun keeps(timeNs: Long, perSecond: Int): Boolean {
        if (perSecond <= 0) return false
        val step = NANOS / perSecond
        if (next == Long.MIN_VALUE) next = timeNs
        // Une image arrivée un peu tôt compte : les capteurs ne sont pas réguliers à la microseconde.
        if (timeNs < next - step / TOLERANCE) return false
        next = maxOf(next + step, timeNs + step / 2)
        return true
    }

    private companion object {
        const val NANOS = 1_000_000_000L
        const val TOLERANCE = 4
    }
}

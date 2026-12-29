package be.elbejjati.camera.engine

import kotlinx.coroutines.withTimeoutOrNull

/**
 * Une image en mémoire, avant de savoir si elle servira.
 *
 * @param focused le focus ne cherchait pas.
 * @param steady la caméra avait déjà trouvé sa lumière.
 */
data class Candidate(val time: Long, val focused: Boolean, val steady: Boolean)

/**
 * Choisit les images d'une photo du mode Auto : celles de l'appui, nettes et bien exposées. S'il en manque, une courte attente vaut mieux
 * qu'une photo floue, sombre ou pleine de bruit ; passé ce délai, la photo se fait avec ce qu'il y a.
 */
class Moment<T>(private val ring: Ring<T>, private val candidates: () -> List<Candidate>) {
    /**
     * @param fresh la lumière vient de changer : seules les images qui suivent l'appui la montrent.
     * @return leurs instants, du plus ancien au plus récent. Rien si la caméra n'a rien donné.
     */
    suspend fun choose(fresh: Boolean): List<Long> {
        val pressed = ring.times().lastOrNull() ?: Long.MIN_VALUE
        // La caméra vient peut-être de s'ouvrir : sa première image arrive, puis elle règle sa lumière.
        wait(FIRST_MS) { candidates().isNotEmpty() }
        wait(STEADY_MS) { candidates().any { it.steady } }
        fun usable() = candidates().filter { it.steady && (!fresh || it.time > pressed) }
        fun sharp() = usable().filter { it.focused }
        wait(SHARP_MS) { sharp().isNotEmpty() }
        // Une image seule garde tout son bruit : quelques autres suffisent à le réduire.
        if (sharp().isNotEmpty()) wait(ENOUGH_MS) { sharp().size >= ENOUGH }
        return sharp().ifEmpty { usable() }.ifEmpty { candidates() }.map { it.time }
    }

    private suspend fun wait(most: Long, done: () -> Boolean) {
        if (!done()) withTimeoutOrNull(most) { ring.await(done) }
    }

    private companion object {
        const val FIRST_MS = 2_000L
        const val STEADY_MS = 600L
        const val SHARP_MS = 500L
        const val ENOUGH_MS = 300L
        const val ENOUGH = 4
    }
}

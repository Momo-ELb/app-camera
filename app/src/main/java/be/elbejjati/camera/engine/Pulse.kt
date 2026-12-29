package be.elbejjati.camera.engine

import android.os.SystemClock
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

/**
 * Les signes de vie d'une session. Le téléphone peut l'accepter, puis ne plus rien envoyer sans le dire : l'app attendrait toujours, et
 * l'écran resterait vide.
 *
 * @param kept nom des images que la session donne aussi pour les photos, ou null si elle n'en a pas.
 * @param always elle les donne sans arrêt : elle ne marche que si elles arrivent. Sinon, seulement le temps d'une photo.
 * @param clock temps d'éveil, en millisecondes : le sommeil du téléphone ne compte pas.
 */
class Pulse(private val kept: String?, private val always: Boolean = true, private val clock: () -> Long = SystemClock::uptimeMillis) {
    private val born = clock()
    private var first: Long? = null
    private var last = born
    private var beats = 0
    private var misses = 0

    /** Le plus long silence entre deux images du viseur. */
    private var longest = 0L

    /** Depuis quand la session doit aussi donner ces images-là, ou null si elle ne le doit pas. */
    private var keptWanted: Long? = null
    private var keptAsked: Long? = null

    // Elles arrivent sur un autre fil, et celles de l'analyse aussi.
    private val looks = AtomicInteger()

    @Volatile
    private var firstKept: Long? = null

    @Volatile
    private var lastKept = 0L
    private val keptBeats = AtomicInteger()

    /** Une image du viseur est arrivée. */
    fun beat() {
        val now = clock()
        if (first == null) first = now else longest = maxOf(longest, now - last)
        last = now
        beats++
    }

    /** Une demande n'a rien donné. */
    fun miss() {
        misses++
    }

    /** Une image est arrivée à l'analyse. */
    fun look() {
        looks.incrementAndGet()
    }

    fun keep() {
        lastKept = clock()
        if (firstKept == null) firstKept = lastKept
        keptBeats.incrementAndGet()
    }

    fun expectKept(wanted: Boolean) {
        keptWanted = if (wanted) keptWanted ?: clock() else null
        keptAsked = keptAsked ?: keptWanted
    }

    /**
     * Veille tant que la session dure.
     *
     * @param patience temps laissé aux premières images, en millisecondes. Ensuite, un silence bien plus court suffit à inquiéter.
     * @param onProven appelé une fois, quand chaque flux attendu a donné une image.
     * @throws CameraFailure quand le silence dure.
     */
    suspend fun watch(patience: Long, onProven: () -> Unit) {
        var doubts = 0
        var proven = false
        while (true) {
            delay(PACE_MS)
            val missing = missing(patience)
            // Le fil de la caméra était peut-être occupé, et des réponses attendent leur tour : on regarde deux fois.
            doubts = if (missing == null) 0 else doubts + 1
            if (doubts > 1) throw CameraFailure(Trouble.FAILED, "$missing ($this)")
            if (!proven && first != null && (kept == null || !always || firstKept != null)) {
                proven = true
                onProven()
            }
        }
    }

    private fun missing(patience: Long): String? {
        val now = clock()
        val usual = tolerated(patience)
        val wanted = keptWanted
        val late = if (wanted != null && lastKept < wanted) patience else usual
        return when {
            now - last > usual -> "aucune image du viseur en $usual ms"
            wanted != null && now - maxOf(wanted, lastKept) > late -> "aucune image $kept en $late ms"
            else -> null
        }
    }

    /** Le silence qu'une session lancée peut se permettre, d'après son rythme : dans le noir, ou sur un téléphone lent, il est plus long. */
    private fun tolerated(patience: Long): Long {
        val start = first ?: return patience
        return if (beats < SURE) patience else ((last - start) / (beats - 1) * MISSED).coerceIn(minOf(SHORTEST_MS, patience), patience)
    }

    /** Délais des premières images, pour le journal. */
    val start: String
        get() = "première image en ${first?.minus(born)} ms" + keptAsked?.let { asked -> firstKept?.let { ", première $kept en ${it - asked} ms" } }.orEmpty()

    /** Ce qui est arrivé depuis le début, pour le journal. */
    override fun toString() =
        "${(clock() - born) / SECOND_MS} s, images : $beats, analyse : ${looks.get()}${kept?.let { ", $it : ${keptBeats.get()}" }.orEmpty()}, ratées : $misses, plus long silence : $longest ms"

    private companion object {
        const val PACE_MS = 250L
        const val SECOND_MS = 1_000L

        /** À 30 images par seconde, une seconde et demie de silence en fait 45 de manquées : aucun réglage n'en demande autant. */
        const val MISSED = 45
        const val SHORTEST_MS = 1_500L

        /** Images à partir desquelles le rythme est connu. */
        const val SURE = 10
    }
}

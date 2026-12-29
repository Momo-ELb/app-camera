package be.elbejjati.camera.engine

import android.os.SystemClock
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

/**
 * Les signes de vie d'une session. Le téléphone peut l'accepter, puis ne plus rien envoyer sans le dire : l'app attendrait toujours, et
 * l'écran resterait vide.
 *
 * @param raws la session a aussi des images RAW à donner.
 * @param clock temps d'éveil, en millisecondes : le sommeil du téléphone ne compte pas.
 */
class Pulse(private val raws: Boolean, private val clock: () -> Long = SystemClock::uptimeMillis) {
    private val born = clock()
    private var first: Long? = null
    private var last = born
    private var beats = 0
    private var misses = 0

    /** Depuis quand le viseur demande des images RAW, ou null s'il n'en demande pas. */
    private var rawWanted: Long? = null
    private var rawAsked: Long? = null

    // Les images RAW et celles de l'analyse arrivent sur d'autres fils.
    private val looks = AtomicInteger()

    @Volatile
    private var firstRaw: Long? = null

    @Volatile
    private var lastRaw = 0L
    private val rawBeats = AtomicInteger()

    /** Une image du viseur est arrivée. */
    fun beat() {
        last = clock()
        if (first == null) first = last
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

    fun raw() {
        lastRaw = clock()
        if (firstRaw == null) firstRaw = lastRaw
        rawBeats.incrementAndGet()
    }

    fun expectRaw(wanted: Boolean) {
        rawWanted = if (wanted) rawWanted ?: clock() else null
        rawAsked = rawAsked ?: rawWanted
    }

    /**
     * Veille tant que la session dure.
     *
     * @param patience silence toléré, en millisecondes.
     * @param onProven appelé une fois, quand chaque flux attendu a donné une image.
     * @throws CameraFailure quand le silence dure.
     */
    suspend fun watch(patience: Long, onProven: () -> Unit) {
        var doubts = 0
        var proven = false
        while (true) {
            delay(PACE_MS)
            val missing = missing(clock() - patience)
            // Le fil de la caméra était peut-être occupé, et des réponses attendent leur tour : on regarde deux fois.
            doubts = if (missing == null) 0 else doubts + 1
            if (doubts > 1) throw CameraFailure(Trouble.FAILED, "$missing en $patience ms ($this)")
            if (!proven && first != null && (!raws || firstRaw != null)) {
                proven = true
                onProven()
            }
        }
    }

    private fun missing(limit: Long): String? {
        val wanted = rawWanted
        return when {
            last < limit -> "aucune image du viseur"
            wanted != null && maxOf(wanted, lastRaw) < limit -> "aucune image RAW"
            else -> null
        }
    }

    /** Délais des premières images, pour le journal. */
    val start: String
        get() = "première image en ${first?.minus(born)} ms" + rawAsked?.let { asked -> firstRaw?.let { ", première RAW en ${it - asked} ms" } }.orEmpty()

    /** Ce qui est arrivé depuis le début, pour le journal. */
    override fun toString() = "${(clock() - born) / SECOND_MS} s, images : $beats, analyse : ${looks.get()}, RAW : ${rawBeats.get()}, ratées : $misses"

    private companion object {
        const val PACE_MS = 250L
        const val SECOND_MS = 1_000L
    }
}

package be.elbejjati.camera.engine

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import be.elbejjati.camera.model.FrameBook
import be.elbejjati.camera.model.Glance
import be.elbejjati.camera.model.Journal
import be.elbejjati.camera.model.ViewFrame
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Le géomètre : il compare de temps en temps une image RAW à ce que montre le viseur au même instant. La photo garde ainsi le
 * cadrage du viseur, et les lignes que l'objectif courbe redeviennent droites, comme à l'écran. Le Xperia n'annonce rien de tout
 * cela : son modèle de distorsion est vide.
 */
class Surveyor(private val fusion: Fusion, private val watchman: Watchman, private val journal: Journal) {
    private val measuring = Handler(HandlerThread("survey", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper).asCoroutineDispatcher("survey")
    private val book = FrameBook()

    /** Ce que le journal sait déjà : une mesure réussie et une ratée par objectif lui suffisent. */
    private val told = HashSet<String>()

    /** Le cadre d'une photo prise avec cet objectif, à ce zoom. */
    fun frame(lens: String, zoom: Float): ViewFrame = book.frame(lens, zoom)

    /** Mesure tant que la session dure. Sur le fil de la caméra, sauf le calcul. */
    suspend fun survey(shooter: Shooter) {
        try {
            while (true) {
                delay(PACE_MS)
                val now = shooter.aimed
                val wanted = now != null && book.due(now.lens, now.zoom, SystemClock.elapsedRealtime())
                watchman.viewing = wanted
                if (wanted) watchman.view?.let { view -> shooter.frameAt(view.timeNs)?.let { measure(it, view) } }
            }
        } finally {
            watchman.viewing = false
        }
    }

    private suspend fun measure(raw: Sighted, view: Glance) {
        val (frame, trust) = try {
            withContext(measuring) { fusion.survey(raw.image.value, raw.sensor, view, book.guess(raw.lens, raw.zoom)) }
        } catch (wrong: IllegalArgumentException) {
            // Une image d'une taille inattendue : la photo suivra les focales annoncées.
            Log.w(TAG, "Objectif ${raw.lens} : mesure impossible", wrong)
            return
        } finally {
            raw.image.release()
        }
        val learned = book.learn(raw.lens, raw.zoom, frame, trust, SystemClock.elapsedRealtime())
        val result = "Cadre de l'objectif ${raw.lens}, zoom ${raw.zoom} : $frame, confiance $trust${if (learned) "" else ", ignoré"}"
        if (told.add("${raw.lens} $learned")) journal.note(result) else Log.d(TAG, result)
    }

    private companion object {
        const val TAG = "Geometre"
        const val PACE_MS = 120L
    }
}

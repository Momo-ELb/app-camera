package be.elbejjati.camera.ui

import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.model.SensorPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Le point touché : focus, exposition, verrouillage, et retour à l'automatique. */
class FocusHandler(
    private val screen: ScreenStore,
    private val engine: CameraEngine,
    private val motion: MotionSource,
    private val notes: Notes,
    private val scope: CoroutineScope,
    /** Dit si le flou vient d'un sujet trop proche. */
    private val tooClose: () -> NoteKind?,
) {
    private var focusing: Job? = null
    private var hiding: Job? = null
    private var watching: Job? = null

    /** Le premier cran de la touche photo a posé ce point : le relâcher l'enlève. */
    private var fromKey = false

    /** Focus et exposition sur ce point. Il tient tant que le téléphone vise la même chose. */
    fun tap(at: SensorPoint, then: suspend () -> Unit = {}) {
        fromKey = false
        aim(FocusMark(at, before = before()), then)
    }

    /** Le même, verrouillé : on peut recadrer sans rien perdre. */
    fun hold(at: SensorPoint) {
        fromKey = false
        screen.cue(Cue.HOLD)
        aim(FocusMark(at, locks = Locks(focus = true, exposure = true), before = before()))
    }

    /** Premier cran de la touche photo : focus sur le visage, ou au centre, jusqu'à ce qu'elle remonte. */
    fun halfPress() {
        if (screen.now.mark != null) return
        fromKey = true
        val at = screen.now.face?.gaze?.center ?: CENTER
        aim(FocusMark(at, locks = Locks(focus = true, exposure = true)))
    }

    fun halfRelease() {
        if (fromKey) release()
    }

    private fun before() = screen.now.mark?.before ?: screen.now.exposure

    private fun aim(mark: FocusMark, then: suspend () -> Unit = {}) {
        focusing?.cancel()
        watching?.cancel()
        screen.edit { copy(mark = mark, panel = null, exposure = mark.before) }
        focusing = scope.launch {
            val sharp = try {
                engine.focus(mark.at)
            } catch (_: CameraFailure) {
                // La caméra se rouvre : le point est perdu, l'automatique reprend.
                release()
                return@launch
            }
            screen.edit { copy(mark = this.mark?.copy(settled = true)) }
            if (sharp) screen.cue(Cue.FOCUS) else notes.show(Note(tooClose() ?: NoteKind.NOT_SHARP))
            if (screen.now.mark?.locks == null) watch()
            then()
        }
        hideLater()
    }

    /** Le soleil à côté du cadre éclaircit ou assombrit. */
    fun brighten(thirds: Int) {
        val most = screen.now.aimed?.exposureThirds ?: 0
        val wanted = thirds.coerceIn(-most, most)
        if (wanted == screen.now.exposure) return
        screen.edit { copy(exposure = wanted, mark = mark?.copy(shown = true)) }
        screen.cue(Cue.NOTCH)
        hideLater()
    }

    fun toggleLock(focus: Boolean) {
        val mark = screen.now.mark ?: return
        val locks = mark.locks ?: return
        val next = if (focus) locks.copy(focus = !locks.focus) else locks.copy(exposure = !locks.exposure)
        if (!next.focus && !next.exposure) return release()
        screen.edit { copy(mark = mark.copy(locks = next)) }
        if (!focus) return
        if (next.focus) scope.launch { engine.focusOrNot(mark.at) } else engine.unfocus()
    }

    /** Tout revient à l'automatique, et la lumière à ce qu'elle était avant le toucher. */
    fun release() {
        val mark = screen.now.mark ?: return
        fromKey = false
        focusing?.cancel()
        hiding?.cancel()
        watching?.cancel()
        screen.edit { copy(mark = null, exposure = mark.before) }
        engine.unfocus()
    }

    /** Le cadre s'efface quand on n'y touche plus ; le focus, lui, reste en place. */
    private fun hideLater() {
        hiding?.cancel()
        hiding = scope.launch {
            delay(SHOWN_MS)
            screen.edit { if (mark?.locks == null) copy(mark = mark?.copy(shown = false)) else this }
        }
    }

    /** Viser ailleurs rend la main à l'automatique : le point touché n'est plus dans l'image. */
    private fun watch() {
        watching = scope.launch {
            val start = motion.pose.first()
            motion.pose.first { it.angleTo(start) > ELSEWHERE_DEGREES }
            release()
        }
    }

    private suspend fun CameraEngine.focusOrNot(at: SensorPoint) = try {
        focus(at)
    } catch (_: CameraFailure) {
        false
    }

    companion object {
        private const val SHOWN_MS = 4_000L
        private const val ELSEWHERE_DEGREES = 18f
        private val CENTER = SensorPoint(0.5f, 0.5f)

        /** Correction en tiers d'EV après un glissement de [distance] dp vers le haut. */
        fun thirds(start: Int, distance: Float): Int = start + (distance / DP_PER_EV * 3).roundToInt()

        private const val DP_PER_EV = 70f
    }
}

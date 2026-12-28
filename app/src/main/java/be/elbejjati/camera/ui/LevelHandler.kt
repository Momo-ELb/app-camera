package be.elbejjati.camera.ui

import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.model.Gravity
import be.elbejjati.camera.model.LevelSignal
import be.elbejjati.camera.model.LevelZero
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.Straight
import be.elbejjati.camera.model.Tilt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Le niveau : ce qu'il montre, son signal quand le téléphone arrive droit, et son calibrage. */
class LevelHandler(
    private val screen: ScreenStore,
    private val motion: MotionSource,
    private val notes: Notes,
    private val scope: CoroutineScope,
    private val change: (Settings.() -> Settings) -> Unit,
) {
    private var measuring: Job? = null

    /** Il bouge cinquante fois par seconde : il ne passe pas par l'état de l'écran. */
    fun tilt(windowRotation: Int): Flow<Tilt?> = flow {
        val straight = Straight()
        val tilts = motion.gravity.map { up ->
            Tilt.of(up, windowRotation, screen.now.settings.memory.levelZero).also { if (straight.reached(it) && !screen.now.busy) tell() }
        }
        emitAll(tilts.distinctUntilChanged())
    }

    /** Le signal se fait sentir ou entendre dès qu'on le choisit. */
    fun choose(signal: LevelSignal) {
        change { copy(levelSignal = signal) }
        tell()
    }

    private fun tell() {
        when (screen.now.settings.levelSignal) {
            LevelSignal.NONE -> Unit
            LevelSignal.VIBRATION -> screen.cue(Cue.LEVEL_BUZZ)
            LevelSignal.SOUND -> screen.cue(Cue.LEVEL_TONE)
        }
    }

    /** Le téléphone est posé sur un côté : l'angle qu'il lit là devient le zéro. */
    fun calibrate() {
        measuring?.cancel()
        measuring = scope.launch {
            notes.show(Note(NoteKind.LEVEL_WAIT))
            // Le doigt vient de toucher l'écran : le téléphone bouge encore.
            delay(SETTLE_MS)
            val seen = mutableListOf<Gravity>()
            withTimeoutOrNull(MEASURE_MS) { motion.gravity.collect { seen += it } }
            val zero = LevelZero.of(seen)
            if (zero != null) change { copy(memory = memory.copy(levelZero = zero)) }
            notes.show(Note(if (zero != null) NoteKind.LEVEL_SET else NoteKind.LEVEL_FAILED))
        }
    }

    /** Retour au zéro du fabricant. */
    fun forget() = change { copy(memory = memory.copy(levelZero = 0f)) }

    private companion object {
        const val SETTLE_MS = 800L
        const val MEASURE_MS = 1_000L
    }
}

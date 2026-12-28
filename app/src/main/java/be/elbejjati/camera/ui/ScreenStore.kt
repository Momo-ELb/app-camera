package be.elbejjati.camera.ui

import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.Feedback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** L'état de l'écran, partagé par ceux qui le font avancer : focus, zoom, déclencheur, messages. */
class ScreenStore(private val feedback: Feedback) {
    private val _state = MutableStateFlow(ScreenState(shutterForced = feedback.shutterForced))
    val state: StateFlow<ScreenState> = _state
    val now: ScreenState get() = _state.value

    fun edit(change: ScreenState.() -> ScreenState) = _state.update(change)

    fun cue(cue: Cue) = feedback.play(cue, now.settings.sounds, now.settings.vibrations)

    /** Une image vient d'être prise : l'écran cligne, et le déclencheur s'entend. */
    fun shot() {
        edit { copy(shots = shots + 1) }
        cue(Cue.SHUTTER)
    }
}

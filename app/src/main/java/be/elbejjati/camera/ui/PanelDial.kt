package be.elbejjati.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.ui.controls.Dial
import be.elbejjati.camera.ui.controls.ExposureDial
import be.elbejjati.camera.ui.controls.Glide
import be.elbejjati.camera.ui.controls.Section
import be.elbejjati.camera.ui.controls.Stop

/** Le réglage ouvert, sur la réglette. */
@Composable
fun PanelDial(panel: Panel, state: ScreenState, model: CameraViewModel, glide: Glide, lay: Lay, modifier: Modifier = Modifier) = when (panel) {
    Panel.FLASH -> Dial(flashSections(state, model), lay, glide, modifier, model::notch, model::closePanel)
    Panel.TIMER -> Dial(timerSections(state, model), lay, glide, modifier, model::notch, model::closePanel)
    Panel.FORMAT -> Dial(listOf(formatSection(state, model)), lay, glide, modifier, model::notch, model::closePanel)
    Panel.EXPOSURE -> ExposureDial(state.exposure, state.aimed?.exposureThirds ?: 0, lay, glide, model::exposure, model::notch, model::closePanel, modifier)
}

/** La lampe n'est proposée que là où il y en a une : en selfie, c'est l'écran qui éclaire. */
@Composable
private fun flashSections(state: ScreenState, model: CameraViewModel): List<Section> {
    val groups = Flash.entries.groupBy { it.isTorch }
    val flash = Section(stringResource(R.string.flash), groups.getValue(false).map { stop(it, state, model) })
    val torch = Section(stringResource(R.string.torch), groups.getValue(true).map { stop(it, state, model) })
    return if (state.front || state.camera?.hasFlash != true) listOf(flash) else listOf(flash, torch)
}

@Composable
private fun stop(flash: Flash, state: ScreenState, model: CameraViewModel) =
    Stop(stringResource(flash.label), stringResource(flash.say), state.flash == flash) { model.flash(flash) }

@Composable
private fun timerSections(state: ScreenState, model: CameraViewModel): List<Section> {
    val timer = state.timer
    val delays = Timer.DELAYS.map { seconds ->
        val label = if (seconds == 0) stringResource(R.string.off) else stringResource(R.string.seconds_short, seconds)
        val say = if (seconds == 0) stringResource(R.string.say_no_timer) else pluralStringResource(R.plurals.say_seconds, seconds, seconds)
        Stop(label, say, timer.seconds == seconds) { model.timer(timer.copy(seconds = seconds)) }
    }
    val series = Timer.SERIES.map { photos ->
        Stop(photos.toString(), pluralStringResource(R.plurals.say_series, photos, photos), timer.photos == photos) { model.timer(timer.copy(photos = photos)) }
    }
    // Le glissement ne tourne que le délai : la série est un autre choix.
    return listOf(Section(stringResource(R.string.timer), delays), Section(stringResource(R.string.series), series, turns = false))
}

@Composable
private fun formatSection(state: ScreenState, model: CameraViewModel): Section {
    val formats = Format.entries.filter { it in state.aimed?.formats.orEmpty() }
    return Section(stringResource(R.string.format), formats.map { Stop(it.label, stringResource(it.say), state.format == it) { model.format(it) } })
}

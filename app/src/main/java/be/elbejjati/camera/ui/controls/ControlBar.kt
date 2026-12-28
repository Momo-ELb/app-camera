package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.Panel
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.Side
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.Timer
import be.elbejjati.camera.ui.exposureText
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.short
import be.elbejjati.camera.ui.timerText
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Un bouton de la barre : le pictogramme dit quoi, le mot dit où on en est. En bleu quand ce n'est pas la valeur habituelle. */
private class Cell(val tag: String, val name: String, val value: String, val icon: String, val usual: Boolean, val open: Boolean, val pick: () -> Unit)

/** Les quatre réglages de la photo et les réglages de l'app, toujours au même endroit. */
@Composable
fun ControlBar(state: ScreenState, lay: Lay, onPanel: (Panel) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val cells = listOf(
        cell(state, Panel.FLASH, stringResource(R.string.flash), stringResource(state.flash.short), Glyphs.FLASH, state.flash == Flash.OFF, onPanel),
        cell(state, Panel.TIMER, stringResource(R.string.timer), timerText(state.timer), Glyphs.TIMER, state.timer == Timer(), onPanel),
        cell(
            state, Panel.FORMAT, stringResource(R.string.format), state.format.label, Glyphs.FORMATS[state.format.ordinal],
            state.format == Format.FOUR_THIRDS, onPanel,
        ),
        cell(state, Panel.EXPOSURE, stringResource(R.string.exposure), exposureText(state.exposure), Glyphs.SUN, state.exposure == 0, onPanel),
        Cell(TestTags.SETTINGS, stringResource(R.string.settings), stringResource(R.string.settings), Glyphs.SLIDERS, usual = true, open = false, pick = onSettings),
    )
    Box(modifier) {
        val length = lay.length / cells.size
        cells.forEachIndexed { index, cell -> BarCell(cell, lay, lay.place(length * index, 0.dp, length, lay.depth)) }
    }
}

private fun cell(state: ScreenState, panel: Panel, name: String, value: String, icon: String, usual: Boolean, onPanel: (Panel) -> Unit) =
    Cell(TestTags.panel(panel), name, value, icon, usual, open = state.panel == panel) { onPanel(panel) }

@Composable
private fun BarCell(cell: Cell, lay: Lay, modifier: Modifier) {
    val ink = if (cell.usual && !cell.open) Tones.Ink else Tones.Mark
    val name = cell.name
    val value = cell.value
    // Ouvert, le bouton rejoint la réglette : on voit d'où elle vient.
    val shape = when (lay.side) {
        Side.UPRIGHT -> RoundedCornerShape(0.dp, 0.dp, 14.dp, 14.dp)
        Side.RIGHT -> RoundedCornerShape(0.dp, 14.dp, 14.dp, 0.dp)
        Side.LEFT -> RoundedCornerShape(14.dp, 0.dp, 0.dp, 14.dp)
    }
    Column(
        modifier
            .testTag(cell.tag)
            .background(if (cell.open) Tones.Recess else Tones.Ground, shape)
            .clickable(role = Role.Button, onClick = cell.pick)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                if (value != name) stateDescription = value
            },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(cell.icon, ink, size = 23.dp)
        Text(cell.value, Modifier.clearAndSetSemantics {}, style = Type.Cell, color = ink, maxLines = 1, softWrap = false)
    }
}

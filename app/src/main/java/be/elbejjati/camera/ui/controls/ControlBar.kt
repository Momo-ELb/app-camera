package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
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

/** Un réglage de la barre, ou les réglages de l'app quand [panel] est null. */
private class Entry(val panel: Panel?, name: String, value: String, icon: String, usual: Boolean) {
    val cell = Cell(panel?.let(TestTags::panel) ?: TestTags.SETTINGS, name, value, icon, usual)
}

/**
 * Un bouton de la barre : le pictogramme dit quoi, le mot dit où on en est. En bleu quand ce n'est pas la valeur habituelle.
 *
 * @param fill part pleine du pictogramme. @param enabled false quand il n'y a rien à faire en ce moment : il s'efface.
 */
class Cell(val tag: String, val name: String, val value: String, val icon: String, val usual: Boolean, val fill: String? = null, val enabled: Boolean = true)

/** Ce que l'utilisateur fait avec la barre. */
interface BarActions {
    fun tap(panel: Panel)

    /** Ouvre ce réglage pour le tourner, ou rend false quand ce n'est pas le moment. */
    fun glide(panel: Panel): Boolean

    /** Appui long : ce réglage reprend sa valeur habituelle. */
    fun reset(panel: Panel)
    fun settings()
}

/**
 * Les quatre réglages de la photo et les réglages de l'app, toujours au même endroit. Un réglage s'ouvre au toucher, se change
 * d'un seul geste en glissant depuis son bouton, et revient à la normale par un appui long.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ControlBar(state: ScreenState, lay: Lay, glide: Glide, actions: BarActions, modifier: Modifier = Modifier) {
    val cells = listOf(
        Entry(Panel.FLASH, stringResource(R.string.flash), stringResource(state.flash.short), Glyphs.FLASH, state.flash == state.usualFlash),
        Entry(Panel.TIMER, stringResource(R.string.timer), timerText(state.timer), Glyphs.TIMER, state.timer == Timer()),
        Entry(Panel.FORMAT, stringResource(R.string.format), state.format.label, Glyphs.FORMATS[state.format.ordinal], state.format == Format.FOUR_THIRDS),
        Entry(Panel.EXPOSURE, stringResource(R.string.exposure), exposureText(state.exposure), Glyphs.SUN, state.exposure == 0),
        Entry(null, stringResource(R.string.settings), stringResource(R.string.settings), Glyphs.SLIDERS, usual = true),
    )
    val usual = stringResource(R.string.back_to_usual)
    val exposure by rememberUpdatedState(state.exposure)
    val current by rememberUpdatedState(actions)
    Box(modifier.systemGestureExclusion()) {
        val length = lay.length / cells.size
        cells.forEachIndexed { index, entry ->
            val panel = entry.panel
            val touch = if (panel == null) {
                Modifier.clickable(role = Role.Button, onClick = actions::settings)
            } else {
                Modifier
                    // La vibration de l'app suffit, et elle obéit à son réglage.
                    .combinedClickable(role = Role.Button, onLongClickLabel = usual, onLongClick = { actions.reset(panel) }, hapticFeedbackEnabled = false) {
                        actions.tap(panel)
                    }
                    .glides(lay, glide, { exposure }) { current.glide(panel) }
            }
            BarCell(entry.cell, open = panel != null && state.panel == panel, lay, lay.place(length * index, 0.dp, length, lay.depth), touch)
        }
    }
}

@Composable
fun BarCell(cell: Cell, open: Boolean, lay: Lay, modifier: Modifier, touch: Modifier) {
    val ink = if (cell.usual && !open) Tones.Ink else Tones.Mark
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
            .alpha(if (cell.enabled) 1f else IDLE)
            .background(if (open) Tones.Recess else Tones.Ground, shape)
            .then(touch)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                if (value != name) stateDescription = value
            },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(cell.icon, ink, size = 23.dp, fill = cell.fill)
        Text(cell.value, Modifier.clearAndSetSemantics {}, style = Type.Cell, color = ink, maxLines = 1, softWrap = false)
    }
}

private const val IDLE = 0.35f

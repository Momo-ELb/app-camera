package be.elbejjati.camera.ui.sheets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/**
 * Un réglage. Il se change là où on le lit : aucune page de plus.
 *
 * @param words synonymes, pour la recherche.
 */
sealed class SettingRow(val id: String, val name: String, val help: String?, private val words: String?) {
    /** Tout ce que la recherche peut lire : le nom d'abord. */
    open val texts: List<String> get() = listOfNotNull(name, help, words)
}

/** @param grow place de chaque choix, selon la longueur de son nom. */
class ChoiceRow(
    id: String,
    name: String,
    val options: List<String>,
    val chosen: Int,
    help: String? = null,
    words: String? = null,
    val grow: List<Float>? = null,
    val pick: (Int) -> Unit,
) : SettingRow(id, name, help, words) {
    override val texts: List<String> get() = super.texts + options
}

class SwitchRow(id: String, name: String, val on: Boolean, help: String? = null, words: String? = null, val flip: (Boolean) -> Unit) :
    SettingRow(id, name, help, words)

/** Plusieurs choix à la fois. */
class SeveralRow(id: String, name: String, val options: List<String>, val chosen: Set<Int>, help: String? = null, words: String? = null, val flip: (Int) -> Unit) :
    SettingRow(id, name, help, words) {
    override val texts: List<String> get() = super.texts + options
}

/** Ouvre autre chose, avec la valeur actuelle à droite. */
class ActionRow(id: String, name: String, val value: String = "", help: String? = null, words: String? = null, val act: () -> Unit) :
    SettingRow(id, name, help, words)

/** Demande quoi faire avant d'agir : deux boutons s'ouvrent sous le nom. */
class AskRow(id: String, name: String, val choices: List<Pair<String, () -> Unit>>, val question: String? = null, words: String? = null) :
    SettingRow(id, name, null, words)

@Composable
fun SettingRowView(row: SettingRow, modifier: Modifier = Modifier) {
    val tagged = modifier.testTag(TestTags.row(row.id))
    when (row) {
        is ChoiceRow -> ChoiceRowView(row, tagged)
        is SwitchRow -> SwitchRowView(row, tagged)
        is SeveralRow -> SeveralRowView(row, tagged)
        is ActionRow -> ActionRowView(row, tagged)
        is AskRow -> AskRowView(row, tagged)
    }
}

@Composable
private fun Names(row: SettingRow, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(1.dp)) {
    Text(row.name, style = Type.Body, color = Tones.Ink)
    row.help?.let { Text(it, style = Type.Help, color = Tones.Quiet) }
}

@Composable
private fun ChoiceRowView(row: ChoiceRow, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(9.dp)) {
        Names(row)
        // Texte agrandi : côte à côte, les choix seraient coupés. Ils passent l'un sous l'autre.
        if (LocalDensity.current.fontScale > LARGE_TEXT) ChoiceColumn(row) else ChoiceRuler(row)
    }
}

@Composable
private fun ChoiceRuler(row: ChoiceRow) {
    Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(Tones.Recess).selectableGroup()) {
        row.options.forEachIndexed { index, option -> Choice(row, index, option) }
    }
}

@Composable
private fun RowScope.Choice(row: ChoiceRow, index: Int, option: String) {
    val chosen = index == row.chosen
    Box(
        Modifier
            .weight(row.grow?.get(index) ?: 1f)
            .fillMaxHeight()
            .testTag(TestTags.option(row.id, index))
            .selectable(chosen, role = Role.RadioButton) { row.pick(index) }
            .drawBehind { if (chosen) mark(Offset(size.width / 2, 0f)) else notch(Offset(size.width / 2, 0f)) }
            .padding(top = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(option, style = if (chosen) Type.ChoiceStrong else Type.Choice, color = if (chosen) Tones.Ink else Tones.Body, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ChoiceColumn(row: ChoiceRow) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Tones.Recess).selectableGroup()) {
        row.options.forEachIndexed { index, option ->
            val chosen = index == row.chosen
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag(TestTags.option(row.id, index))
                    .selectable(chosen, role = Role.RadioButton) { row.pick(index) }
                    .drawBehind { if (chosen) markSideways(Offset(0f, size.height / 2)) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(option, style = if (chosen) Type.ChoiceStrong else Type.Choice, color = if (chosen) Tones.Ink else Tones.Body)
            }
        }
    }
}

/** Le repère bleu des réglettes : ici aussi, c'est lui qui montre le choix. */
private fun DrawScope.mark(at: Offset) {
    val path = Path().apply {
        moveTo(at.x - 5.5f * density, at.y)
        lineTo(at.x + 5.5f * density, at.y)
        lineTo(at.x, at.y + 8 * density)
        close()
    }
    drawPath(path, Tones.Mark)
}

private fun DrawScope.markSideways(at: Offset) {
    val path = Path().apply {
        moveTo(at.x, at.y - 5.5f * density)
        lineTo(at.x, at.y + 5.5f * density)
        lineTo(at.x + 8 * density, at.y)
        close()
    }
    drawPath(path, Tones.Mark)
}

private fun DrawScope.notch(at: Offset) = drawLine(Tones.Tick, at, at + Offset(0f, 7 * density), 1.5f * density)

@Composable
private fun SwitchRowView(row: SwitchRow, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 58.dp).toggleable(row.on, role = Role.Switch, onValueChange = row.flip).padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Names(row, Modifier.weight(1f))
        SwitchMark(row.on)
    }
}

/** Interrupteur : plein et coché quand c'est actif, vide sinon. La coche dit la même chose que la couleur. */
@Composable
fun SwitchMark(on: Boolean, modifier: Modifier = Modifier) = Canvas(modifier.size(52.dp, 32.dp)) {
    val line = 2 * density
    val round = CornerRadius(15 * density)
    val at = Offset(density, density)
    val box = Size(50 * density, 30 * density)
    if (on) {
        drawRoundRect(Tones.Mark, at, box, round)
        drawCircle(Tones.OnMark, 11.5f * density, Offset(36 * density, 16 * density))
        val check = Path().apply {
            moveTo(31.5f * density, 16.5f * density)
            lineTo(34.5f * density, 19.5f * density)
            lineTo(40 * density, 13 * density)
        }
        drawPath(check, Tones.Ink, style = Stroke(2.4f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        drawRoundRect(Tones.Edge, at, box, round, Stroke(line))
        drawCircle(Tones.Body, 8 * density, Offset(16 * density, 16 * density))
    }
}

@Composable
private fun SeveralRowView(row: SeveralRow, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp)) {
        Names(row)
        row.options.forEachIndexed { index, option ->
            val on = index in row.chosen
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(TestTags.option(row.id, index))
                    .toggleable(on, role = Role.Checkbox) { row.flip(index) },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CheckMark(on)
                Text(option, style = Type.Lead, color = Tones.Body)
            }
        }
    }
}

@Composable
private fun CheckMark(on: Boolean) = Canvas(Modifier.size(24.dp)) {
    val at = Offset(2 * density, 2 * density)
    val box = Size(20 * density, 20 * density)
    val round = CornerRadius(5 * density)
    if (on) {
        drawRoundRect(Tones.Mark, at, box, round)
        val check = Path().apply {
            moveTo(7 * density, 12.5f * density)
            lineTo(10.7f * density, 16 * density)
            lineTo(17 * density, 8.5f * density)
        }
        drawPath(check, Tones.OnMark, style = Stroke(2.4f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        drawRoundRect(Tones.Edge, at, box, round, Stroke(2 * density))
    }
}

@Composable
private fun ActionRowView(row: ActionRow, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button, onClick = row.act).padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Names(row, Modifier.weight(1f))
        if (row.value.isNotEmpty()) Text(row.value, style = Type.Lead, color = Tones.Quiet, textAlign = TextAlign.End)
        Glyph(Glyphs.NEXT, Tones.Quiet, size = 16.dp, stroke = 2.4f)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AskRowView(row: AskRow, modifier: Modifier) {
    var open by rememberSaveable(row.id) { mutableStateOf(false) }
    // En bas de la liste, les boutons s'ouvriraient hors de l'écran : la liste remonte pour les montrer.
    val buttons = remember { BringIntoViewRequester() }
    LaunchedEffect(open) {
        if (open) {
            withFrameNanos { }
            buttons.bringIntoView()
        }
    }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(buttons)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .toggleable(open, role = Role.Button) { open = it }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Names(row, Modifier.weight(1f)) }
        if (open) {
            row.question?.let { Text(it, Modifier.padding(bottom = 10.dp), style = Type.Help, color = Tones.Body) }
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
                row.choices.forEachIndexed { index, (name, act) ->
                    Box(
                        Modifier
                            .testTag(TestTags.option(row.id, index))
                            .clip(RoundedCornerShape(12.dp))
                            .background(Tones.Raised)
                            .clickable(role = Role.Button) {
                                open = false
                                act()
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                            .semantics { contentDescription = "${row.name}, $name" },
                        contentAlignment = Alignment.Center,
                    ) { Text(name, style = Type.Strong, color = Tones.Ink) }
                }
            }
        }
    }
}

private const val LARGE_TEXT = 1.3f

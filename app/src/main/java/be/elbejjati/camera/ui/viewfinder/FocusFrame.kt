package be.elbejjati.camera.ui.viewfinder

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.ViewPoint
import be.elbejjati.camera.ui.FocusMark
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/**
 * Le cadre du focus, et le soleil qui règle la lumière à côté. Des coins quand le focus est libre, un cadre fermé quand il
 * est verrouillé : la forme le dit autant que la couleur.
 *
 * @param at l'endroit, en part du viseur.
 * @param light correction, de −1 (la plus sombre) à 1 (la plus claire).
 */
@Composable
fun FocusFrame(mark: FocusMark, at: ViewPoint, light: Float, modifier: Modifier = Modifier) {
    val says = stringResource(if (mark.locks == null) R.string.focus_here else R.string.focus_locked_here)
    val sun by animateFloatAsState(light, label = "soleil")
    Canvas(modifier.testTag(TestTags.MARK).clearAndSetSemantics { contentDescription = says }) {
        val center = Offset(at.x * size.width, at.y * size.height)
        val ink = if (mark.locks != null) Tones.Mark else Tones.Ink
        val box = Rect(center - Offset(WIDTH / 2, HEIGHT / 2) * density, Size(WIDTH, HEIGHT) * density)
        if (mark.locks != null) fullFrame(box, ink, 2.25f * density) else corners(box, ARM * density, ink, 2.25f * density)
        // Le soleil passe à gauche quand il sortirait de l'image.
        val right = center.x + SUN_AT * density < size.width - MARGIN * density
        sun(Offset(center.x + (if (right) SUN_AT else -SUN_AT) * density, center.y), sun, mark)
    }
}

private fun DrawScope.sun(rail: Offset, light: Float, mark: FocusMark) {
    val ink = if (mark.locks != null) Tones.Mark else Tones.Ink
    val y = rail.y - light * SUN_TRAVEL * density
    val shade = Tones.Recess.copy(alpha = 0.5f)
    fun line(from: Float, to: Float) {
        if (to <= from) return
        drawLine(shade, Offset(rail.x, from), Offset(rail.x, to), 5 * density, StrokeCap.Round)
        drawLine(ink, Offset(rail.x, from), Offset(rail.x, to), 2 * density, StrokeCap.Round)
    }
    line(rail.y - RAIL_HALF * density, y - SUN_GAP * density)
    line(y + SUN_GAP * density, rail.y + RAIL_HALF * density)
    drawCircle(shade, 8 * density, Offset(rail.x, y))
    drawCircle(ink, 5 * density, Offset(rail.x, y))
}

/** Deux verrous, un par réglage : on peut garder la lumière et refaire le focus, ou l'inverse. */
@Composable
fun LockChips(mark: FocusMark, onToggle: (focus: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val locks = mark.locks ?: return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LockChip(stringResource(R.string.focus), locks.focus, TestTags.LOCK_FOCUS) { onToggle(true) }
        LockChip(stringResource(R.string.exposure), locks.exposure, TestTags.LOCK_EXPOSURE) { onToggle(false) }
    }
}

@Composable
private fun LockChip(name: String, locked: Boolean, tag: String, onToggle: () -> Unit) {
    val ink = if (locked) Tones.Mark else Tones.Ink
    val state = stringResource(if (locked) R.string.locked else R.string.free)
    Row(
        Modifier
            .testTag(tag)
            .clip(RoundedCornerShape(22.dp))
            .background(Tones.Veil)
            .toggleable(locked, role = Role.Switch) { onToggle() }
            .semantics { stateDescription = state }
            .height(44.dp)
            .padding(start = 13.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(if (locked) Glyphs.LOCKED else Glyphs.UNLOCKED, ink, size = 18.dp, stroke = 2.1f)
        Text(name, style = Type.Pill, color = ink)
    }
}

private const val WIDTH = 76f
private const val HEIGHT = 72f
private const val ARM = 20f
private const val SUN_AT = 72f
private const val SUN_TRAVEL = 52f
private const val SUN_GAP = 12f
private const val RAIL_HALF = 56f
private const val MARGIN = 14f

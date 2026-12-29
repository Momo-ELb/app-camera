package be.elbejjati.camera.ui.viewfinder

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Area
import be.elbejjati.camera.model.SelfieLight
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Note
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.action
import be.elbejjati.camera.ui.text
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type
import kotlinx.coroutines.delay

/**
 * Le message du moment, avec sa solution sur un bouton. TalkBack le lit dès qu'il arrive, et il reste plus longtemps pour qui
 * a demandé plus de temps dans les réglages d'accessibilité.
 *
 * @param ground fond du message : il se détache de l'image comme d'un volet.
 */
@Composable
fun NoteCard(note: Note?, onAnswer: (Note) -> Unit, onExpire: (Note) -> Unit, modifier: Modifier = Modifier, ground: Color = Tones.Veil) {
    // Le dernier message reste affiché pendant qu'il s'efface.
    var shown by remember { mutableStateOf(note) }
    if (note != null) shown = note
    val patience = LocalAccessibilityManager.current
    LaunchedEffect(note) {
        val lasts = note?.kind?.lasts ?: return@LaunchedEffect
        delay(patience?.calculateRecommendedTimeoutMillis(lasts, containsText = true, containsControls = note.action() != null) ?: lasts)
        onExpire(note)
    }
    AnimatedVisibility(note != null, modifier, enter = fadeIn(tween(QUICK_MS)) + slideInVertically(tween(QUICK_MS)) { it / 6 }, exit = fadeOut(tween(QUICK_MS))) {
        shown?.let { current ->
            Column(
                Modifier
                    .testTag(TestTags.NOTE)
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ground)
                    .padding(start = 16.dp, top = 13.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(current.text(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Type.Body, color = Tones.Ink)
                current.action()?.let { NoteButton(stringResource(it)) { onAnswer(current) } }
            }
        }
    }
}

@Composable
private fun NoteButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .testTag(TestTags.NOTE_ACTION)
            .clip(RoundedCornerShape(12.dp))
            .background(Tones.Ink)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.Strong, color = Tones.Recess)
    }
}

/** La macro est en marche. Un toucher la coupe. */
@Composable
fun MacroChip(onStop: () -> Unit, modifier: Modifier = Modifier) {
    val says = stringResource(R.string.macro_on)
    val does = stringResource(R.string.macro_stop)
    Row(
        modifier
            .testTag(TestTags.MACRO)
            .clip(RoundedCornerShape(22.dp))
            .background(Tones.Veil)
            .clickable(onClickLabel = does, role = Role.Button, onClick = onStop)
            .semantics(mergeDescendants = true) { contentDescription = says }
            .height(44.dp)
            .padding(start = 13.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(Glyphs.MACRO, Tones.Mark, size = 19.dp, stroke = 2f)
        Text(stringResource(R.string.macro), style = Type.Pill, color = Tones.Ink)
    }
}

/** Le compte à rebours, en très grand : on le lit à trois mètres, devant l'appareil. */
@Composable
fun Countdown(left: Int?, modifier: Modifier = Modifier) {
    if (left == null) return
    Box(modifier.testTag(TestTags.COUNTDOWN), contentAlignment = Alignment.Center) {
        Text(
            left.toString(),
            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            style = Type.Countdown.copy(shadow = Shadow(Color(0x8C141414), blurRadius = 60f)),
            color = Tones.Ink,
        )
    }
}

/** L'image s'éteint un instant à chaque photo, comme le miroir d'un reflex. */
@Composable
fun Blink(shots: Int, modifier: Modifier = Modifier) {
    val dark = remember { Animatable(0f) }
    val first = remember { shots }
    LaunchedEffect(shots) {
        if (shots == first) return@LaunchedEffect
        dark.snapTo(1f)
        dark.animateTo(0f, tween(BLINK_MS))
    }
    Box(modifier.drawBehind { if (dark.value > 0f) drawRect(Tones.Recess, alpha = dark.value) })
}

/** Couvre l'image tant que la caméra n'en envoie pas : une image figée ferait croire qu'elle marche. */
@Composable
fun Cover(pictured: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(!pictured, modifier, enter = fadeIn(tween(QUICK_MS)), exit = fadeOut(tween(QUICK_MS))) {
        Box(Modifier.fillMaxSize().background(Tones.Recess))
    }
}

/**
 * L'écran éclaire le visage : tout devient lumineux, sauf une fenêtre au milieu du viseur pour se voir.
 *
 * @param window cette fenêtre, en dp.
 */
@Composable
fun SelfieGlow(light: SelfieLight?, window: Area, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf(SelfieLight.NEUTRAL) }
    if (light != null) last = light
    AnimatedVisibility(light != null, modifier, enter = fadeIn(tween(QUICK_MS)), exit = fadeOut(tween(QUICK_MS))) {
        Box(
            Modifier.fillMaxSize().testTag(TestTags.GLOW).drawBehind {
                val hole = Rect(window.left * density, window.top * density, window.right * density, window.bottom * density)
                val glow = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addRoundRect(RoundRect(hole, CornerRadius(28 * density)))
                }
                drawPath(glow, last.tint)
            },
        )
    }
}

private val SelfieLight.tint: Color
    get() = when (this) {
        SelfieLight.COOL -> Color(0xFFE4EEFF)
        SelfieLight.NEUTRAL -> Color(0xFFFFF7EC)
        SelfieLight.WARM -> Color(0xFFFFE0BD)
    }

private const val QUICK_MS = 140
private const val BLINK_MS = 130

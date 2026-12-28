package be.elbejjati.camera.ui.sheets

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/**
 * Un volet par-dessus le viseur. L'image reste visible : on voit tout de suite l'effet d'une grille ou d'un niveau. Il se
 * ferme par la croix, le geste de retour, un toucher sur l'image, ou en le tirant vers le bas.
 *
 * @param note réponse à ce qu'on vient de toucher, posée en bas du contenu.
 */
@Composable
fun BoxScope.SlidingSheet(
    open: Boolean,
    title: String,
    portrait: Boolean,
    hand: Hand,
    onClose: () -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    note: @Composable (Modifier) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = open, onBack = onClose)
    if (open) Outside(onClose)
    val side = if (hand == Hand.RIGHT) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft
    val outward = if (hand == Hand.RIGHT) 1 else -1
    AnimatedVisibility(
        open,
        Modifier.align(if (portrait) Alignment.BottomCenter else side),
        enter = fadeIn(tween(MOVE_MS)) + if (portrait) slideInVertically(tween(MOVE_MS)) { it / 4 } else slideInHorizontally(tween(MOVE_MS)) { outward * it / 4 },
        exit = fadeOut(tween(MOVE_MS)) + if (portrait) slideOutVertically(tween(MOVE_MS)) { it / 4 } else slideOutHorizontally(tween(MOVE_MS)) { outward * it / 4 },
    ) {
        val shape = when {
            portrait -> RoundedCornerShape(topStart = CORNER.dp, topEnd = CORNER.dp)
            hand == Hand.RIGHT -> RoundedCornerShape(topStart = CORNER.dp, bottomStart = CORNER.dp)
            else -> RoundedCornerShape(topEnd = CORNER.dp, bottomEnd = CORNER.dp)
        }
        Column(
            Modifier
                .testTag(TestTags.SHEET)
                .then(if (portrait) Modifier.fillMaxWidth().fillMaxHeight(SHARE) else Modifier.width(WIDTH.dp).fillMaxHeight())
                .clip(shape)
                .background(Tones.Ground)
                // Un toucher sur le volet ne traverse pas jusqu'au viseur.
                .pointerInput(Unit) {}
                .imePadding()
                .semantics { paneTitle = title },
        ) {
            Header(title, portrait, onClose)
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize(), content = content)
                note(Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
            footer?.invoke(this)
        }
    }
}

@Composable
private fun Outside(onClose: () -> Unit) {
    val name = stringResource(R.string.close)
    Box(
        Modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClose)
            .semantics { contentDescription = name },
    )
}

@Composable
private fun Header(title: String, portrait: Boolean, onClose: () -> Unit) {
    var pulled by remember { mutableFloatStateOf(0f) }
    val name = stringResource(R.string.close)
    Column(
        Modifier.fillMaxWidth().pointerInput(onClose) {
            detectVerticalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = { if (pulled > PULL.dp.toPx()) onClose() }) { _, amount -> pulled += amount }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (portrait) Box(Modifier.padding(top = 9.dp).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Tones.Tick))
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = if (portrait) 5.dp else 12.dp).height(52.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.semantics { heading() }, style = Type.Sheet, color = Tones.Ink)
            Box(
                Modifier
                    .testTag(TestTags.SHEET_CLOSE)
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) { Glyph(Glyphs.CLOSE, Tones.Ink, size = 20.dp, stroke = 2.2f) }
        }
    }
}

private const val MOVE_MS = 180
private const val CORNER = 22
private const val SHARE = 0.63f
private const val WIDTH = 420
private const val PULL = 70

package be.elbejjati.camera.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.ui.BurstState
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Ce que l'utilisateur fait avec le déclencheur. */
interface ShutterActions {
    fun press()
    fun slide(speed: BurstSpeed)
    fun release()

    /** Rafale d'une seconde, pour qui ne peut pas glisser. */
    fun shortBurst()
}

/**
 * La dernière photo, le déclencheur et le changement de caméra. Le déclencheur glisse vers la galerie pour une rafale : le
 * rail le montre, avec ses trois vitesses.
 *
 * @param mirrored galerie à droite, pour les gauchers.
 */
@Composable
fun ShutterRow(
    state: ScreenState,
    lay: Lay,
    mirrored: Boolean,
    actions: ShutterActions,
    onGallery: () -> Unit,
    onFlip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val middle = lay.length.value / 2
    val toGallery = if (mirrored) 1f else -1f
    val gallery = middle + toGallery * (middle - SIDE)
    val slid by animateFloatAsState(state.burst?.let { BurstSpeed.NOTCHES[it.speed.ordinal] } ?: 0f, label = "déclencheur")
    Box(modifier) {
        RulerCanvas(lay, Modifier.fillMaxSize()) {
            rail(middle, middle + toGallery * RAIL)
            BurstSpeed.NOTCHES.forEach { dot(middle + toGallery * it) }
        }
        Gallery(state, onGallery, lay.place((gallery - BUTTON / 2).dp, ((lay.depth.value - BUTTON) / 2).dp, BUTTON.dp, BUTTON.dp))
        if (state.hasFront) {
            Flip(onFlip, lay.place((2 * middle - gallery - BUTTON / 2).dp, ((lay.depth.value - BUTTON) / 2).dp, BUTTON.dp, BUTTON.dp))
        }
        Shutter(
            state, lay, toGallery, { slid }, actions,
            lay.place((middle - SHUTTER / 2).dp, ((lay.depth.value - SHUTTER) / 2).dp, SHUTTER.dp, SHUTTER.dp),
        )
    }
}

/** Le bouton glisse sous le doigt, mais c'est sa place fixe qui écoute : le doigt et le bouton ne se courent pas après. */
@Composable
private fun Shutter(state: ScreenState, lay: Lay, toGallery: Float, slid: () -> Float, actions: ShutterActions, modifier: Modifier) {
    val name = stringResource(R.string.shutter)
    val burst = stringResource(R.string.shutter_burst)
    val counting = state.countdown?.let { stringResource(R.string.shutter_cancels) }
    val fill by animateFloatAsState(if (state.burst != null) FILL_BURST else FILL, label = "bouton")
    val current by rememberUpdatedState(actions)
    Box(
        modifier
            .testTag(TestTags.SHUTTER)
            .shutterGestures(lay, toGallery) { current }
            .clearAndSetSemantics {
                contentDescription = name
                role = Role.Button
                counting?.let { stateDescription = it }
                onClick {
                    current.press()
                    true
                }
                customActions = listOf(
                    CustomAccessibilityAction(burst) {
                        current.shortBurst()
                        true
                    },
                )
            },
    ) {
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val shift = lay.point(toGallery * slid(), 0f, density) - lay.point(0f, 0f, density)
                translationX = shift.x
                translationY = shift.y
            },
        ) {
            drawCircle(Tones.Ground)
            drawCircle(Tones.Ink, radius = RING * density, style = Stroke(3 * density))
            drawCircle(Tones.Ink, radius = fill * density)
        }
    }
}

/** La photo part quand le doigt se lève ; la rafale, dès qu'il glisse vers la galerie. */
private fun Modifier.shutterGestures(lay: Lay, toGallery: Float, actions: () -> ShutterActions) = pointerInput(lay, toGallery) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val start = lay.along(down.position, density)
        var sliding = false
        var pressed = true
        while (pressed) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            pressed = change.pressed
            val speed = BurstSpeed.at((lay.along(change.position, density) - start) * toGallery)
            if (speed != null && pressed) {
                sliding = true
                actions().slide(speed)
            }
            change.consume()
        }
        if (sliding) actions().release() else actions().press()
    }
}

@Composable
private fun Gallery(state: ScreenState, onOpen: () -> Unit, modifier: Modifier) {
    val name = stringResource(if (state.last == null) R.string.gallery_empty else R.string.gallery)
    val shape = RoundedCornerShape(12.dp)
    val image = state.last?.image
    Box(
        modifier
            .testTag(TestTags.GALLERY)
            .clip(shape)
            .background(Tones.Recess)
            .border(2.dp, if (image != null) Tones.Ink else Tones.Line, shape)
            .clickable(enabled = state.last != null, role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = name },
    ) {
        image?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun Flip(onFlip: () -> Unit, modifier: Modifier) {
    val name = stringResource(R.string.flip)
    Box(
        modifier
            .testTag(TestTags.FLIP)
            .clip(CircleShape)
            .background(Tones.Raised)
            .clickable(role = Role.Button, onClick = onFlip)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(Glyphs.FLIP, Tones.Ink, size = 27.dp)
    }
}

/** Pendant la rafale, la réglette montre la vitesse sous le pouce et compte les photos. */
@Composable
fun BurstRuler(burst: BurstState, lay: Lay, mirrored: Boolean, modifier: Modifier = Modifier) {
    val toGallery = if (mirrored) 1f else -1f
    val middle = lay.length.value / 2
    val here by animateFloatAsState(middle + toGallery * BurstSpeed.NOTCHES[burst.speed.ordinal], label = "vitesse")
    val perSecond = stringResource(R.string.per_second, burst.speed.perSecond)
    val photos = stringResource(R.string.burst_photos)
    val says = "$perSecond, ${burst.taken} $photos"
    Box(modifier.background(Tones.Recess).testTag(TestTags.BURST).clearAndSetSemantics { contentDescription = says }) {
        RulerCanvas(lay, Modifier.fillMaxSize()) {
            BurstSpeed.entries.forEach {
                val along = middle + toGallery * BurstSpeed.NOTCHES[it.ordinal]
                val chosen = it == burst.speed
                tick(along)
                label(it.perSecond.toString(), along, RulerDraw.NUMBERS, if (chosen) Type.NumberStrong else Type.Number, if (chosen) Tones.Ink else Tones.Faint)
            }
            needle(here)
            if (lay.upright) label(perSecond, here, RulerDraw.VALUE, Type.Pill, Tones.Ink)
        }
        if (lay.upright) {
            Row(
                Modifier.align(if (mirrored) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight).padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(burst.taken.toString(), style = Type.Counter, color = Tones.Ink)
                Text(photos, style = Type.Strong, color = Tones.Ink)
            }
        } else {
            Column(Modifier.align(Alignment.TopCenter).padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(burst.taken.toString(), style = Type.Sheet, color = Tones.Ink)
                Text(photos, style = Type.Help, color = Tones.Ink)
            }
        }
    }
}

private const val SIDE = 60f
private const val BUTTON = 56f
private const val SHUTTER = 84f
private const val RING = 37.5f
private const val FILL = 32f
private const val FILL_BURST = 27f
private const val RAIL = 110f

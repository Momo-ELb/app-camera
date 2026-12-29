package be.elbejjati.camera.ui.controls

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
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
import be.elbejjati.camera.ui.Making
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Ce que l'utilisateur fait avec le déclencheur. */
interface ShutterActions {
    /** Le doigt se pose, puis se lève. */
    fun touch(down: Boolean)
    fun press()
    fun slide(speed: BurstSpeed)
    fun release()

    /** Rafale d'une seconde, pour qui ne peut pas glisser. */
    fun shortBurst()
}

/** Les deux boutons à côté du déclencheur : devant l'image de la caméra, puis devant une photo. */
interface SideActions {
    /** Ouvre la dernière photo. */
    fun open()
    fun flip()

    /** Revient au viseur. */
    fun back()

    /** Passe à la photo d'avant. */
    fun previous()
}

/**
 * La dernière photo, le déclencheur et le changement de caméra. Le déclencheur glisse vers la dernière photo pour une rafale : le
 * rail le montre, avec ses trois vitesses. Devant une photo ouverte, il ramène au viseur et photographie.
 *
 * @param mirrored dernière photo à droite, pour les gauchers.
 */
@Composable
fun ShutterRow(state: ScreenState, lay: Lay, mirrored: Boolean, actions: ShutterActions, sides: SideActions, modifier: Modifier = Modifier) {
    val middle = lay.length.value / 2
    val toGallery = if (mirrored) 1f else -1f
    val gallery = middle + toGallery * (middle - SIDE)
    val slid by animateFloatAsState(state.burst?.let { BurstSpeed.NOTCHES[it.speed.ordinal] } ?: 0f, label = "déclencheur")
    val review = state.review
    fun side(along: Float) = lay.place((along - BUTTON / 2).dp, ((lay.depth.value - BUTTON) / 2).dp, BUTTON.dp, BUTTON.dp)
    Box(modifier) {
        if (review == null) {
            RulerCanvas(lay, Modifier.fillMaxSize()) {
                rail(middle, middle + toGallery * RAIL)
                BurstSpeed.NOTCHES.forEach { dot(middle + toGallery * it) }
            }
            Gallery(state, sides::open, side(gallery))
            if (state.hasFront) Round(TestTags.FLIP, R.string.flip, Glyphs.FLIP, CircleShape, sides::flip, side(2 * middle - gallery))
        } else {
            Round(TestTags.BACK, R.string.back_to_viewfinder, Glyphs.VIEWFINDER, Corners, sides::back, side(gallery))
            review.previous?.let { Previous(it.image, sides::previous, side(2 * middle - gallery)) }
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
        actions().touch(down = true)
        try {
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
        } finally {
            actions().touch(down = false)
        }
    }
}

/** La dernière photo, visible dès qu'elle est prise. Son cadre se remplit pendant le traitement, un tour par photo. */
@Composable
private fun Gallery(state: ScreenState, onOpen: () -> Unit, modifier: Modifier) {
    val making = state.making
    val name = stringResource(if (state.last == null && making.isEmpty()) R.string.gallery_empty else R.string.gallery)
    val busy = if (making.isEmpty()) null else pluralStringResource(R.plurals.photos_making, making.size, making.size)
    val image = making.lastOrNull { it.glimpse != null }?.glimpse ?: state.last?.image
    Box(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .testTag(TestTags.GALLERY)
                .clip(Corners)
                .background(Tones.Recess)
                .clickable(enabled = state.last != null || making.isNotEmpty(), role = Role.Button, onClick = onOpen)
                .semantics {
                    contentDescription = name
                    busy?.let { stateDescription = it }
                },
        ) {
            image?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Edge(making.firstOrNull(), if (image != null) Tones.Ink else Tones.Line, Modifier.fillMaxSize())
        if (making.size > 1) Badge(making.size, Modifier.align(AbsoluteAlignment.TopRight).absoluteOffset(BADGE_OUT.dp, (-BADGE_OUT).dp))
    }
}

/** @param color celle du cadre au repos. */
@Composable
private fun Edge(making: Making?, color: Color, modifier: Modifier) {
    val turn = remember(making?.id) { Animatable(0f) }
    LaunchedEffect(turn, making?.part) {
        val part = making?.part ?: return@LaunchedEffect
        turn.animateTo(part, tween(if (making.merged == making.images) DEVELOP_MS else MERGE_MS, easing = LinearEasing))
    }
    val whole = remember { PathMeasure() }
    Canvas(modifier) {
        val line = EDGE * density
        val frame = edge(size, line / 2, CORNER * density)
        drawPath(frame, if (making == null) color else Tones.Span, style = Stroke(line))
        if (making == null) return@Canvas
        whole.setPath(frame, forceClosed = true)
        val done = Path().also { whole.getSegment(0f, whole.length * turn.value, it) }
        drawPath(done, Tones.Mark, style = Stroke(line * 1.6f, cap = StrokeCap.Round))
    }
}

/** Le tour d'un carré aux coins ronds, à partir du milieu du haut et dans le sens d'une montre. */
private fun edge(size: Size, inset: Float, corner: Float) = Path().apply {
    val right = size.width - inset
    val bottom = size.height - inset
    val round = 2 * (corner - inset)
    fun turn(left: Float, top: Float, from: Float) = arcTo(Rect(Offset(left, top), Size(round, round)), from, QUARTER, forceMoveTo = false)
    moveTo(size.width / 2, inset)
    turn(right - round, inset, -QUARTER)
    turn(right - round, bottom - round, 0f)
    turn(inset, bottom - round, QUARTER)
    turn(inset, inset, 2 * QUARTER)
    close()
}

@Composable
private fun Badge(count: Int, modifier: Modifier) {
    Box(
        modifier.clip(CircleShape).background(Tones.Mark).defaultMinSize(BADGE.dp, BADGE.dp).padding(horizontal = 6.dp).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(count.toString(), style = Type.NumberStrong, color = Tones.OnMark)
    }
}

/** La photo d'avant celle qui est ouverte. */
@Composable
private fun Previous(image: Bitmap?, onOpen: () -> Unit, modifier: Modifier) {
    val name = stringResource(R.string.photo_previous)
    Box(
        modifier
            .testTag(TestTags.PREVIOUS)
            .clip(Corners)
            .background(Tones.Raised)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = name },
    ) {
        image?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = BEHIND) }
    }
}

@Composable
private fun Round(tag: String, @StringRes name: Int, icon: String, shape: Shape, onClick: () -> Unit, modifier: Modifier) {
    val says = stringResource(name)
    Box(
        modifier
            .testTag(tag)
            .clip(shape)
            .background(Tones.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, Tones.Ink, size = 27.dp)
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
private const val CORNER = 12f
private const val EDGE = 2f
private const val QUARTER = 90f
private const val BADGE = 24f
private const val BADGE_OUT = 9f
private const val BEHIND = 0.82f

/** Durées habituelles sur le Xperia : le cadre avance sans s'arrêter ni dépasser. */
private const val MERGE_MS = 120
private const val DEVELOP_MS = 900
private val Corners = RoundedCornerShape(CORNER.dp)

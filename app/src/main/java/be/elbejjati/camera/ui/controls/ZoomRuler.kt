package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.ZoomScale
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.ZoomHandler
import be.elbejjati.camera.ui.ZoomState
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type
import kotlin.math.abs
import kotlin.math.roundToInt

/** Marge aux deux bouts de la réglette, en dp. */
private const val MARGIN = 28f
private const val SLOP = 4f

/**
 * La réglette du zoom, graduée en focales comme la bague d'un objectif. On la fait glisser, ou on touche un nombre. Le trait
 * bleu montre quel objectif travaille.
 */
@Composable
fun ZoomRuler(camera: CameraInfo, zoom: ZoomState, lay: Lay, actions: ZoomHandler, modifier: Modifier = Modifier) {
    val scale = remember(camera) { ZoomScale(camera.focals, camera.lenses) }
    val name = stringResource(R.string.zoom)
    val value = stringResource(R.string.zoom_value, zoom.mm.roundToInt(), zoom.lens?.role?.let { stringResource(it.label) }.orEmpty())
    val unit = stringResource(R.string.millimetres)
    RulerCanvas(
        lay,
        modifier
            .background(Tones.Recess)
            .testTag(TestTags.ZOOM)
            .systemGestureExclusion()
            .zoomGestures(lay, actions)
            .clearAndSetSemantics {
                contentDescription = name
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo(scale.position(zoom.mm), 0f..1f)
                setProgress { target ->
                    actions.step(up = target > scale.position(zoom.mm))
                    true
                }
            },
    ) { zoomScale(scale, camera, zoom, lay, unit) }
}

private fun RulerDraw.zoomScale(scale: ZoomScale, camera: CameraInfo, zoom: ZoomState, lay: Lay, unit: String) {
    val length = lay.length.value - 2 * MARGIN
    fun along(mm: Float) = MARGIN + scale.position(mm) * length
    scale.ticks.forEach { small(along(it)) }
    scale.marks.forEach { mark ->
        tick(along(mark.focal))
        val style = if (mark.main) Type.NumberStrong else Type.Number
        label(mark.label.toString(), along(mark.focal), RulerDraw.NUMBERS, style, if (mark.main) Tones.Ink else Tones.Faint)
    }
    spans(camera, zoom, ::along)
    val here = along(zoom.mm)
    needle(here)
    val number = zoom.mm.roundToInt().toString()
    if (lay.upright) {
        label("$number $unit", here.coerceIn(VALUE_EDGE, lay.length.value - VALUE_EDGE), RulerDraw.VALUE, Type.Value, Tones.Ink)
    } else {
        val middle = here.coerceIn(MARGIN, lay.length.value - MARGIN)
        label(number, middle + LINE_HALF, RulerDraw.VALUE + 1, Type.Value, Tones.Ink)
        label(unit, middle - LINE_HALF, RulerDraw.VALUE + 1, Type.Number, Tones.Ink)
    }
}

/** La part de chaque objectif, celle de l'objectif actif en bleu. En pointillé, ce qu'il couvre à la place d'un autre. */
private fun RulerDraw.spans(camera: CameraInfo, zoom: ZoomState, along: (Float) -> Float) {
    val spans = camera.spans()
    if (spans.size > 1) spans.forEach { span(along(it.from) + 2, along(it.to) - 2, Tones.Span, 2f) }
    val used = spans.firstOrNull { it.lens.id == zoom.lens?.id } ?: return
    span(along(used.from) + 2, along(used.to) - 2, Tones.Mark, 4f)
    if (zoom.mm > used.to) span(along(used.to) + 2, along(zoom.mm) + 2, Tones.Mark, 4f, dashed = true)
    if (zoom.mm < used.from) span(along(zoom.mm) - 2, along(used.from) - 2, Tones.Mark, 4f, dashed = true)
}

private const val VALUE_EDGE = 40f
private const val LINE_HALF = 8.5f

/** Glisser déplace la focale d'autant que le doigt, d'où qu'il parte ; un simple toucher va au nombre le plus proche. */
private fun Modifier.zoomGestures(lay: Lay, actions: ZoomHandler) = pointerInput(lay, actions) {
    val length = lay.length.value - 2 * MARGIN
    awaitEachGesture {
        val down = awaitFirstDown()
        val start = lay.along(down.position, density)
        var last = start
        var dragging = false
        var pressed = true
        while (pressed) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            val here = lay.along(change.position, density)
            pressed = change.pressed
            if (!dragging && abs(here - start) > SLOP) {
                dragging = true
                actions.dragStart()
                last = here
            }
            if (dragging) actions.drag((here - last) / length) else if (!pressed) actions.touch((start - MARGIN) / length)
            last = here
            change.consume()
        }
    }
}

/**
 * L'objectif actif, choisi par l'app. Un toucher l'impose ; un autre rend le choix à l'app.
 *
 * @param canForce le téléphone laisse ouvrir cet objectif seul.
 */
@Composable
fun LensPill(lens: Lens, forced: Boolean, canForce: Boolean, upright: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val ink = if (forced) Tones.Mark else Tones.Body
    val name = stringResource(lens.role.label)
    val says = stringResource(if (forced) R.string.lens_forced else R.string.lens_chosen, name)
    val does = stringResource(if (forced) R.string.lens_release else R.string.lens_force)
    Box(
        modifier
            .testTag(TestTags.LENS)
            .clickable(enabled = canForce, onClickLabel = does, role = Role.Button, onClick = onToggle)
            .clearAndSetSemantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            if (upright) Modifier.padding(horizontal = 14.dp) else Modifier.requiredSize(PILL_LENGTH.dp, 24.dp).rotate(-90f),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(if (forced) Glyphs.LOCKED else Glyphs.LENS, ink, size = 16.dp, stroke = 2.2f)
            Text(name, style = Type.Cell, color = ink, maxLines = 1, softWrap = false)
        }
    }
}

const val PILL_LENGTH = 150

/** Fond de la réglette pendant que la caméra s'ouvre : la place est déjà prise, rien ne bouge ensuite. */
@Composable
fun EmptyRuler(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize().background(Tones.Recess))

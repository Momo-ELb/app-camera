package be.elbejjati.camera.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.ui.Glyph
import be.elbejjati.camera.ui.Glyphs
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.Side
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.exposureText
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.roundToInt

/** @param say ce que lit TalkBack : « 3 secondes » plutôt que « 3 s ». */
class Stop(val label: String, val say: String, val chosen: Boolean, val pick: () -> Unit)

/** @param turns ces crans défilent quand le doigt glisse depuis le bouton de la barre. */
class Section(val title: String, val stops: List<Stop>, val turns: Boolean = true)

/** Les crans qu'un glissement fait défiler, à partir du choix actuel. */
private class Turning(sections: List<Section>, private val notch: Float) {
    private val stops = sections.filter { it.turns }.flatMap { it.stops }
    private val chosen = stops.indexOfFirst { it.chosen }.coerceAtLeast(0)

    fun index(distance: Float): Int = (chosen + (distance / notch).roundToInt()).coerceIn(stops.indices)
    fun reached(distance: Float): Stop = stops[index(distance)]
}

/**
 * Un réglage à crans, à la place du zoom : le repère montre le choix, comme sur une molette d'appareil photo.
 *
 * @param onNotch le doigt qui glisse vient de passer un cran.
 * @param onClose revient au zoom, ou null quand cette réglette n'a rien à fermer.
 */
@Composable
fun Dial(sections: List<Section>, lay: Lay, glide: Glide, modifier: Modifier = Modifier, onNotch: () -> Unit = {}, onClose: (() -> Unit)? = null) {
    val plan = DialPlan(lay, sections.map { it.stops.size })
    val turning = Turning(sections, plan.width.coerceAtMost(LONGEST_NOTCH))
    val reached = glide.distance?.let(turning::reached)
    fun shown(section: Section, stop: Stop) = if (reached != null && section.turns) stop === reached else stop.chosen
    TurnDial(glide, turning, onNotch) { onClose?.invoke() }
    val chosen = sections.mapIndexedNotNull { index, section ->
        section.stops.indexOfFirst { shown(section, it) }.takeIf { it >= 0 }?.let { plan.stop(index, it) }
    }
    val needles = chosen.mapIndexed { index, along -> animateFloatAsState(along, label = "repère $index") }
    Box(modifier.background(Tones.Recess).testTag(TestTags.DIAL)) {
        RulerCanvas(lay, Modifier.fillMaxSize()) {
            sections.forEachIndexed { index, section ->
                section.stops.indices.forEach { tick(plan.stop(index, it)) }
                // Couché, c'est le titre du groupe qui le sépare du précédent.
                if (index > 0 && lay.upright) tick(plan.start(index) - plan.gap / 2, RulerDraw.NEEDLE_TOP, DIVIDER_END, Tones.Tick, 1.25f)
            }
            needles.forEach { needle(it.value) }
        }
        sections.forEachIndexed { index, section ->
            DialTitle(section.title, plan.title(index), lay)
            Box(Modifier.selectableGroup()) {
                section.stops.forEachIndexed { place, stop -> DialStop(stop, shown(section, stop), plan.stop(index, place), plan.width, lay) }
            }
        }
        onClose?.let { CloseDial(lay, it) }
    }
}

/** Un cran se sent en passant, et se choisit quand le doigt se lève. Sans changement, la réglette reste ouverte, comme après un toucher. */
@Composable
private fun TurnDial(glide: Glide, turning: Turning, onNotch: () -> Unit, onClose: () -> Unit) {
    val current by rememberUpdatedState(turning)
    val notch by rememberUpdatedState(onNotch)
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(glide) {
        snapshotFlow { glide.distance?.let { current.index(it) } }.filterNotNull().distinctUntilChanged().drop(1).collect { notch() }
    }
    LaunchedEffect(glide) {
        glide.onEnd { distance ->
            val stop = current.reached(distance)
            if (!stop.chosen) {
                stop.pick()
                close()
            }
        }
    }
}

/** Où va chaque cran. Couché, il faut en plus loger les titres au-dessus de leur groupe, et la croix tout en haut. */
private class DialPlan(private val lay: Lay, private val counts: List<Int>) {
    val gap = if (lay.upright) GAP else TITLE_SPACE
    private val total = lay.length.value - 2 * EDGE - gap * (counts.size - 1) - if (lay.upright) 0f else TITLE_SPACE + CLOSE_SPACE
    val width = total / counts.sum()

    fun start(section: Int): Float = EDGE + counts.take(section).sum() * width + gap * section
    fun stop(section: Int, index: Int): Float = start(section) + (index + HALF) * width
    fun title(section: Int): Float = if (lay.upright) start(section) + TITLE_INSET else start(section) + counts[section] * width

    private companion object {
        const val EDGE = 8f
        const val GAP = 22f
        const val TITLE_SPACE = 26f
        const val CLOSE_SPACE = 34f
        const val TITLE_INSET = 12f
        const val HALF = 0.5f
    }
}

@Composable
fun DialTitle(title: String, along: Float, lay: Lay) {
    val place = if (lay.upright) lay.place(along.dp, 2.dp, 150.dp, 20.dp) else lay.place(along.dp, 0.dp, 24.dp, lay.depth)
    Box(place.padding(horizontal = if (lay.upright) 0.dp else 12.dp), contentAlignment = lay.inward) {
        Text(title, style = Type.Pill, color = Tones.Ink, maxLines = 1, softWrap = false, modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun DialStop(stop: Stop, shown: Boolean, along: Float, width: Float, lay: Lay) {
    val say = stop.say
    val height = lay.depth.value - RulerDraw.NEEDLE_TOP
    // Couché, le mot va jusqu'au bord : les plus longs en ont besoin.
    val apart = when (lay.side) {
        Side.UPRIGHT -> Modifier.padding(top = LABEL_TOP.dp)
        Side.RIGHT -> Modifier.absolutePadding(left = LABEL_BESIDE.dp)
        Side.LEFT -> Modifier.absolutePadding(right = LABEL_BESIDE.dp)
    }
    Box(
        lay.place((along - width / 2).dp, RulerDraw.NEEDLE_TOP.dp, width.dp, height.dp)
            .selectable(selected = stop.chosen, role = Role.RadioButton, onClick = stop.pick)
            .semantics { contentDescription = say },
        contentAlignment = if (lay.upright) Alignment.TopCenter else lay.inward,
    ) {
        Text(
            stop.label,
            Modifier.clearAndSetSemantics {}.then(apart),
            style = if (shown) Type.ChoiceStrong else Type.Choice,
            color = if (shown) Tones.Ink else Tones.Body,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun CloseDial(lay: Lay, onClose: () -> Unit) {
    val name = stringResource(R.string.back_to_zoom)
    val place = if (lay.upright) lay.place(lay.length - 52.dp, (-12).dp, 48.dp, 44.dp) else lay.place(lay.length - 46.dp, lay.depth - 50.dp, 44.dp, 48.dp)
    Box(place.clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        Glyph(Glyphs.CLOSE, Tones.Ink, size = 17.dp, stroke = 2.4f)
    }
}

/**
 * L'exposition se règle au tiers d'EV, en glissant ou en touchant une graduation. L'image change en même temps.
 *
 * @param onNotch le doigt qui glisse depuis la barre vient de passer un tiers.
 */
@Composable
fun ExposureDial(
    thirds: Int,
    most: Int,
    lay: Lay,
    glide: Glide,
    onChange: (Int) -> Unit,
    onNotch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spread = lay.length.value - 2 * EXPOSURE_EDGE
    val middle = lay.length.value / 2
    val step = spread / (2 * most.coerceAtLeast(1))
    val needle = animateFloatAsState(middle + thirds * step, label = "exposition")
    TurnExposure(glide, step, onChange, onNotch, onClose)
    val name = stringResource(R.string.exposure)
    val value = exposureText(thirds)
    val whole = (-most / THIRDS..most / THIRDS).associate { it * THIRDS to exposureText(it * THIRDS) }
    Box(modifier.background(Tones.Recess).testTag(TestTags.DIAL)) {
        RulerCanvas(
            lay,
            Modifier.fillMaxSize().exposureGestures(lay, middle, step, onChange).clearAndSetSemantics {
                contentDescription = name
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo(thirds.toFloat(), -most.toFloat()..most.toFloat(), 2 * most - 1)
                setProgress { target ->
                    onChange(if (target > thirds) thirds + 1 else thirds - 1)
                    true
                }
            },
        ) {
            for (third in -most..most) {
                val along = middle + third * step
                val number = whole[third]
                if (number == null) small(along) else {
                    tick(along)
                    label(number, along, RulerDraw.NUMBERS, if (third == thirds) Type.ChoiceStrong else Type.Choice, if (third == thirds) Tones.Ink else Tones.Body)
                }
            }
            needle(needle.value)
        }
        DialTitle(name, if (lay.upright) TITLE_AT else lay.length.value - TITLE_AT - 8, lay)
        CloseDial(lay, onClose)
    }
}

@Composable
private fun TurnExposure(glide: Glide, step: Float, onChange: (Int) -> Unit, onNotch: () -> Unit, onClose: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val notch by rememberUpdatedState(onNotch)
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(glide, step) {
        snapshotFlow { glide.distance?.let { (it / step).roundToInt() } }.filterNotNull().distinctUntilChanged().drop(1).collect {
            change(glide.from + it)
            notch()
        }
    }
    LaunchedEffect(glide, step) {
        glide.onEnd { distance ->
            val moved = (distance / step).roundToInt()
            if (moved != 0) {
                change(glide.from + moved)
                close()
            }
        }
    }
}

private fun Modifier.exposureGestures(lay: Lay, middle: Float, step: Float, onChange: (Int) -> Unit) = pointerInput(lay, middle, step) {
    awaitEachGesture {
        fun read(along: Float) = onChange(((along - middle) / step).roundToInt())
        val down = awaitFirstDown()
        read(lay.along(down.position, density))
        var pressed = true
        while (pressed) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            pressed = change.pressed
            read(lay.along(change.position, density))
            change.consume()
        }
    }
}

private const val DIVIDER_END = 60f
private const val LABEL_TOP = 19f
private const val LABEL_BESIDE = 23f
private const val EXPOSURE_EDGE = 46f
private const val TITLE_AT = 20f
private const val THIRDS = 3

/** Chemin du doigt d'un cran au suivant : jamais plus long qu'un pouce ne va sans effort. */
private const val LONGEST_NOTCH = 44f

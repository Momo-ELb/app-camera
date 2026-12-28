package be.elbejjati.camera.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.model.ScreenPlan
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

/** Trois gestes, montrés à leur place sur le vrai écran. Tant qu'ils sont là, rien d'autre ne répond. */
@Composable
fun BoxScope.Tips(plan: ScreenPlan, hand: Hand, onRead: () -> Unit) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) {})
    val focus = stringResource(R.string.tip_focus)
    val zoom = stringResource(R.string.tip_zoom)
    val burst = stringResource(if (!plan.portrait) R.string.tip_burst else if (hand == Hand.RIGHT) R.string.tip_burst_left else R.string.tip_burst_right)
    if (plan.portrait && plan.viewfinder.width >= WIDE) {
        val middle = plan.viewfinder.left + plan.viewfinder.width / 2
        Bubble(focus, middle, plan.viewfinder.top + plan.viewfinder.height * FOCUS_AT, plan, middle)
        Bubble(zoom, plan.scale.left + ZOOM_LEFT, plan.scale.top - 2, plan, plan.scale.left + ZOOM_POINT)
        Bubble(burst, middle - BURST_LEFT, plan.shutter.top + 8, plan, middle)
        BigButton(stringResource(R.string.tips_read), TestTags.TIPS_READ, onRead, Modifier.align(Alignment.BottomCenter).background(Tones.Ground).padding(20.dp, 6.dp, 20.dp, 26.dp))
    } else {
        // Couché, les bulles se gêneraient : les trois phrases tiennent sur une carte, au milieu de l'image.
        val card = plan.viewfinder
        Box(Modifier.absoluteOffset(card.left.dp, card.top.dp).width(card.width.dp).align(Alignment.TopStart).padding(20.dp)) {
            Column(
                Modifier.widthIn(max = 480.dp).align(Alignment.Center).clip(RoundedCornerShape(18.dp)).background(Tones.Ground).verticalScroll(rememberScrollState()).padding(20.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                listOf(focus, zoom, burst).forEach { Text(it, style = Type.Body, color = Tones.Ink) }
                BigButton(stringResource(R.string.tips_read), TestTags.TIPS_READ, onRead, Modifier.padding(top = 6.dp))
            }
        }
    }
}

/**
 * Une bulle posée au-dessus de ce dont elle parle.
 *
 * @param x bord gauche voulu, ou centre pour la première.
 * @param bottom pointe de la bulle.
 * @param point endroit désigné par la pointe.
 */
@Composable
private fun Bubble(text: String, x: Float, bottom: Float, plan: ScreenPlan, point: Float) {
    val width = plan.viewfinder.right
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placed = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (BUBBLE * density).toInt(), minHeight = 0))
                val left = (if (x == point) x * density - placed.width / 2f else x * density).coerceIn(EDGE * density, width * density - placed.width - EDGE * density)
                layout(constraints.maxWidth, constraints.maxHeight) { placed.place(left.toInt(), (bottom * density).toInt() - placed.height) }
            }
            .padding(bottom = ARROW.dp),
    ) {
        Text(
            text,
            Modifier
                .drawBehind {
                    // La pointe suit l'endroit désigné, même quand la bulle a été repoussée du bord.
                    val left = (if (x == point) (point * density - size.width / 2) else x * density).coerceIn(EDGE * density, width * density - size.width - EDGE * density)
                    val tip = point * density - left
                    drawPath(
                        Path().apply {
                            moveTo(tip - ARROW * density, size.height - 1)
                            lineTo(tip + ARROW * density, size.height - 1)
                            lineTo(tip, size.height + ARROW * density)
                            close()
                        },
                        Tones.Ink,
                    )
                }
                .background(Tones.Ink, RoundedCornerShape(12.dp))
                .padding(start = 14.dp, top = 9.dp, end = 14.dp, bottom = 10.dp),
            style = Type.Body,
            color = Tones.Recess,
        )
    }
}

private const val WIDE = 340f
private const val FOCUS_AT = 0.3f
private const val ZOOM_LEFT = 20f
private const val ZOOM_POINT = 110f
private const val BURST_LEFT = 186f
private const val BUBBLE = 290f
private const val EDGE = 16f
private const val ARROW = 10f

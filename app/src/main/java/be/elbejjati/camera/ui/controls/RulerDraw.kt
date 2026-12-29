package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.theme.Tones

/** Dessin d'une réglette graduée, debout ou couchée. Toutes les mesures sont en dp, dans le repère de [Lay]. */
class RulerDraw(private val scope: DrawScope, private val lay: Lay, private val measurer: TextMeasurer) {
    private fun at(along: Float, across: Float): Offset = lay.point(along, across, scope.density)

    fun tick(along: Float, from: Float = TICK_TOP, to: Float = TICK_BOTTOM, color: Color = Tones.Ink, width: Float = 1.75f) =
        scope.drawLine(color, at(along, from), at(along, to), width * scope.density)

    fun small(along: Float) = tick(along, SMALL_TOP, TICK_BOTTOM, Tones.Tick, 1.25f)

    /** Trait sous les nombres : la part de la réglette que couvre un objectif. */
    fun span(from: Float, to: Float, color: Color, width: Float, dashed: Boolean = false) = scope.drawLine(
        color, at(from, SPAN), at(to, SPAN), width * scope.density,
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(DASH * scope.density, DASH * scope.density)) else null,
    )

    fun needle(along: Float) {
        val head = Path().apply {
            moveTo(at(along - HEAD_HALF, NEEDLE_TOP))
            lineTo(at(along + HEAD_HALF, NEEDLE_TOP))
            lineTo(at(along, NEEDLE_TOP + HEAD_HEIGHT))
            close()
        }
        scope.drawPath(head, Tones.Mark)
        scope.drawLine(Tones.Mark, at(along, NEEDLE_TOP + HEAD_HALF), at(along, NEEDLE_BOTTOM), 2.5f * scope.density, StrokeCap.Round)
    }

    /** Le chemin déjà fait, au pied des graduations. */
    fun trail(from: Float, to: Float) = scope.drawLine(Tones.Mark, at(from, NEEDLE_BOTTOM), at(to, NEEDLE_BOTTOM), TRAIL * scope.density, StrokeCap.Round)

    /** Le rail du déclencheur, au milieu de sa rangée. */
    fun rail(from: Float, to: Float) =
        scope.drawLine(Tones.Recess, at(from, lay.depth.value / 2), at(to, lay.depth.value / 2), RAIL * scope.density, StrokeCap.Round)

    fun dot(along: Float) = scope.drawCircle(Tones.Tick, radius = DOT * scope.density, center = at(along, lay.depth.value / 2))

    /** Texte droit, centré sur ce point. */
    fun label(text: String, along: Float, across: Float, style: TextStyle, color: Color) {
        val measured = measurer.measure(text, style, softWrap = false)
        val center = at(along, across)
        scope.drawText(measured, color, Offset(center.x - measured.size.width / 2f, center.y - measured.size.height / 2f))
    }

    private fun Path.moveTo(point: Offset) = moveTo(point.x, point.y)

    private fun Path.lineTo(point: Offset) = lineTo(point.x, point.y)

    companion object {
        const val VALUE = 12f
        const val NEEDLE_TOP = 22f
        const val NEEDLE_BOTTOM = 43f
        const val TICK_TOP = 27f
        const val TICK_BOTTOM = 39f
        const val NUMBERS = 51f
        private const val SMALL_TOP = 32f
        private const val SPAN = 66f
        private const val HEAD_HALF = 5.5f
        private const val HEAD_HEIGHT = 8f
        private const val DASH = 3.5f
        private const val RAIL = 7f
        private const val TRAIL = 4f
        private const val DOT = 2f
    }
}

@Composable
fun RulerCanvas(lay: Lay, modifier: Modifier = Modifier, draw: RulerDraw.() -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = CACHED_LABELS)
    Canvas(modifier) { RulerDraw(this, lay, measurer).draw() }
}

private const val CACHED_LABELS = 24

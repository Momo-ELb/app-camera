package be.elbejjati.camera.ui.viewfinder

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.SensorView
import be.elbejjati.camera.model.Tilt
import be.elbejjati.camera.ui.theme.Tones

/** Ombre sous chaque trait clair : il se lit sur un ciel blanc comme dans la nuit. */
private val Shade = Tones.Recess.copy(alpha = 0.5f)

private fun DrawScope.px(dp: Float) = dp * density

/** Le cadre du format, et la grille à l'intérieur de ce qui sera gardé. */
@Composable
fun FrameAndGrid(format: Format, grid: Grid, portrait: Boolean, modifier: Modifier = Modifier) {
    val frame = format.frame(portrait)
    val left by animateFloatAsState(frame.left, tween(FRAME_MS), label = "gauche")
    val top by animateFloatAsState(frame.top, tween(FRAME_MS), label = "haut")
    Canvas(modifier) {
        val kept = Rect(left * size.width, top * size.height, (1 - left) * size.width, (1 - top) * size.height)
        if (left > 0f || top > 0f) {
            val dim = Tones.Recess.copy(alpha = 0.74f)
            drawRect(dim, Offset.Zero, Size(size.width, kept.top))
            drawRect(dim, Offset(0f, kept.bottom), Size(size.width, size.height - kept.bottom))
            drawRect(dim, Offset(0f, kept.top), Size(kept.left, kept.height))
            drawRect(dim, Offset(kept.right, kept.top), Size(size.width - kept.right, kept.height))
            drawRect(Tones.Ink, kept.topLeft, kept.size, style = Stroke(px(1.5f)))
        }
        lines(grid, kept).forEach { (from, to) ->
            drawLine(Shade.copy(alpha = 0.25f), from, to, px(2.4f))
            drawLine(Tones.Ink.copy(alpha = 0.8f), from, to, px(1f))
        }
    }
}

private fun lines(grid: Grid, box: Rect): List<Pair<Offset, Offset>> = when (grid) {
    Grid.NONE -> emptyList()
    Grid.THIRDS -> cross(box, 1f / 3, 2f / 3)
    Grid.GOLDEN -> cross(box, 1 - GOLDEN, GOLDEN)
    Grid.SQUARE -> cross(box, 1f / 4, 1f / 2, 3f / 4)
    Grid.DIAGONALS -> {
        // Les diagonales à 45° partent de chaque coin : l'œil suit ces lignes, pas celles du rectangle.
        val side = minOf(box.width, box.height)
        listOf(
            box.topLeft to box.topLeft + Offset(side, side),
            box.topRight to box.topRight + Offset(-side, side),
            box.bottomLeft to box.bottomLeft + Offset(side, -side),
            box.bottomRight to box.bottomRight + Offset(-side, -side),
        )
    }
}

private fun cross(box: Rect, vararg parts: Float) = parts.flatMap {
    val x = box.left + box.width * it
    val y = box.top + box.height * it
    listOf(Offset(x, box.top) to Offset(x, box.bottom), Offset(box.left, y) to Offset(box.right, y))
}

/** Le niveau : une ligne d'horizon, ou une bulle quand le téléphone est à plat. Bleu et plein quand c'est droit. */
@Composable
fun Level(tilt: State<Tilt?>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        when (val now = tilt.value) {
            is Tilt.Horizon -> horizon(now)
            is Tilt.Flat -> bubble(now)
            null -> Unit
        }
    }
}

private fun DrawScope.horizon(tilt: Tilt.Horizon) = rotate(tilt.turn.toFloat(), center) {
    val ink = if (tilt.aligned) Tones.Mark else Tones.Ink
    val half = px(68f)
    fun side(from: Float, to: Float) {
        for (sign in listOf(-1, 1)) twice(Offset(center.x + sign * from, center.y), Offset(center.x + sign * to, center.y), ink)
    }
    // Les repères fixes restent ; la ligne du milieu suit l'horizon, et les rejoint quand c'est droit.
    side(half + px(14f), half + px(30f))
    rotate(tilt.degrees, center) {
        if (tilt.aligned) twice(Offset(center.x - half, center.y), Offset(center.x + half, center.y), ink) else side(px(14f), half)
    }
}

private fun DrawScope.bubble(tilt: Tilt.Flat) {
    val ink = if (tilt.aligned) Tones.Mark else Tones.Ink
    val ring = px(30f)
    drawCircle(Shade, ring, style = Stroke(px(5f)))
    drawCircle(ink, ring, style = Stroke(px(2.25f)))
    val place = center + Offset(tilt.x, tilt.y) * (ring * BUBBLE_REACH)
    if (tilt.aligned) {
        twice(center - Offset(px(9f), 0f), center + Offset(px(9f), 0f), ink)
        twice(center - Offset(0f, px(9f)), center + Offset(0f, px(9f)), ink)
    } else {
        drawCircle(Shade, px(8f), place)
        drawCircle(ink, px(5.5f), place)
    }
}

/** Un trait et son ombre. */
private fun DrawScope.twice(from: Offset, to: Offset, color: Color) {
    drawLine(Shade, from, to, px(6f), StrokeCap.Round)
    drawLine(color, from, to, px(2.5f), StrokeCap.Round)
}

/** Le visage suivi, et le contour d'un code reconnu. Leurs places viennent du capteur : elles tournent avec l'écran. */
@Composable
fun Found(face: Face?, code: CodeHit?, view: SensorView, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        face?.let {
            val box = view.toView(it.box)
            val rect = Rect(box.left * size.width, box.top * size.height, box.right * size.width, box.bottom * size.height)
            corners(rect, px(FACE_ARM).coerceAtMost(rect.minDimension / 3), Tones.Ink, px(2f))
        }
        code?.let {
            val path = Path()
            it.corners.map(view::toView).forEachIndexed { index, point ->
                val x = point.x * size.width
                val y = point.y * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, Shade, style = Stroke(px(6f), join = StrokeJoin.Round))
            drawPath(path, Tones.Mark, style = Stroke(px(3f), join = StrokeJoin.Round))
        }
    }
}

/** Quatre coins arrondis, avec leur ombre. */
fun DrawScope.corners(box: Rect, arm: Float, color: Color, width: Float) {
    val round = arm / 3
    val path = Path().apply {
        for ((corner, x, y) in listOf(
            Triple(box.topLeft, 1f, 1f), Triple(box.topRight, -1f, 1f), Triple(box.bottomRight, -1f, -1f), Triple(box.bottomLeft, 1f, -1f),
        )) {
            moveTo(corner.x, corner.y + y * arm)
            lineTo(corner.x, corner.y + y * round)
            quadraticTo(corner.x, corner.y, corner.x + x * round, corner.y)
            lineTo(corner.x + x * arm, corner.y)
        }
    }
    drawPath(path, Shade, style = Stroke(width * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Cadre entier, pour un point verrouillé. */
fun DrawScope.fullFrame(box: Rect, color: Color, width: Float) {
    val round = CornerRadius(px(6f))
    drawRoundRect(Shade, box.topLeft, box.size, round, Stroke(width * 2.2f))
    drawRoundRect(color, box.topLeft, box.size, round, Stroke(width))
}

private const val FRAME_MS = 160
private const val GOLDEN = 0.618034f
private const val BUBBLE_REACH = 0.72f
private const val FACE_ARM = 16f

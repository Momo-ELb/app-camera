package be.elbejjati.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Pictogrammes de l'app, dessinés au trait dans un carré de 24. */
object Glyphs {
    const val FLASH = "M13.2 2.5 5.5 13.7H11l-1 7.8 7.7-11.2h-5.5l1-7.8z"
    const val TIMER = "M12 5.5a8 8 0 1 0 0 16 8 8 0 0 0 0-16zM12 9.5v4l2.6 1.6M9.5 2.5h5"
    const val SUN = "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4" +
        "M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4"
    const val SLIDERS = "M4 7h7M16 7h4M4 12h2M11 12h9M4 17h8.5M17.5 17H20M13.5 4.7a2.3 2.3 0 1 0 0 4.6 2.3 2.3 0 0 0 0-4.6z" +
        "M8.5 9.7a2.3 2.3 0 1 0 0 4.6 2.3 2.3 0 0 0 0-4.6zM15 14.7a2.3 2.3 0 1 0 0 4.6 2.3 2.3 0 0 0 0-4.6z"
    const val FLIP = "M4.2 10.2A8 8 0 0 1 18.6 7.5M19 3.8v4.1h-4.1M19.8 13.8A8 8 0 0 1 5.4 16.5M5 20.2v-4.1h4.1"
    const val CLOSE = "M5 5l14 14M19 5 5 19"
    const val LOOK = "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13zM15.5 15.5 20.5 20.5"
    const val NEXT = "M9 5l7 7-7 7"
    const val LENS = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z"
    const val LOCKED = "M8 10.5V7.5a4 4 0 0 1 8 0v3M7.5 10.5h9a2.5 2.5 0 0 1 2.5 2.5v5.5a2.5 2.5 0 0 1-2.5 2.5h-9A2.5 2.5 0 0 1 5 18.5V13a2.5 2.5 0 0 1 2.5-2.5z"
    const val UNLOCKED = "M8 10.5V7.5a4 4 0 0 1 7.7-1.5M7.5 10.5h9a2.5 2.5 0 0 1 2.5 2.5v5.5a2.5 2.5 0 0 1-2.5 2.5h-9A2.5 2.5 0 0 1 5 18.5V13" +
        "a2.5 2.5 0 0 1 2.5-2.5z"
    const val MACRO = "M12 21.5v-9M12 12.5A4.8 4.8 0 0 1 7.2 7.7V3.2l2.4 2L12 2.5l2.4 2.7 2.4-2v4.5a4.8 4.8 0 0 1-4.8 4.8z" +
        "M12 19.8c-3.2 0-5.3-1.7-5.9-4.7 3.2 0 5.3 1.7 5.9 4.7z"
    const val PHONE = "M8.5 2.5h7A2.5 2.5 0 0 1 18 5v14a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 19V5a2.5 2.5 0 0 1 2.5-2.5zM10.5 18.5h3"
    const val CARD = "M9 2.5h7A2 2 0 0 1 18 4.5v15a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V6zM10 6v3M12.5 6v3M15 6v3"
    const val PLACE = "M12 21.5s-6.5-6-6.5-11.2a6.5 6.5 0 0 1 13 0c0 5.2-6.5 11.2-6.5 11.2zM12 8a2.3 2.3 0 1 0 0 4.6A2.3 2.3 0 0 0 12 8z"
    const val GOOGLE_LENS = "M4 9V7a3 3 0 0 1 3-3h2M20 9V7a3 3 0 0 0-3-3h-2M4 15v2a3 3 0 0 0 3 3h2M12 8.8a3.2 3.2 0 1 0 0 6.4 3.2 3.2 0 0 0 0-6.4zM17.5 17.5h.01"
    const val PIN = "M9 3.5h6l-.8 5.8 3.3 3.7h-11l3.3-3.7zM12 13v7.5"
    const val PIN_HEAD = "M9 3.5h6l-.8 5.8 3.3 3.7h-11l3.3-3.7z"
    const val HDR = "M12 4.2a7.8 7.8 0 1 0 0 15.6 7.8 7.8 0 0 0 0-15.6z"
    const val HDR_HALF = "M12 4.2a7.8 7.8 0 0 1 0 15.6z"
    const val MOTION = "M3 7.5h7M2.5 12h5.5M3 16.5h7M16.5 7.2a4.8 4.8 0 1 0 0 9.6 4.8 4.8 0 0 0 0-9.6z"
    const val VIEWFINDER = "M4 9V6.5A2.5 2.5 0 0 1 6.5 4H9M20 9V6.5A2.5 2.5 0 0 0 17.5 4H15M4 15v2.5A2.5 2.5 0 0 0 6.5 20H9M20 15v2.5a2.5 2.5 0 0 1-2.5 2.5H15" +
        "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"
    const val BEFORE = "M5.5 4.5h13A1.5 1.5 0 0 1 20 6v12a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18V6a1.5 1.5 0 0 1 1.5-1.5zM12 2.5v19"
    const val BEFORE_HALF = "M12 5.4h6.4a.7.7 0 0 1 .7.7v11.8a.7.7 0 0 1-.7.7H12z"
    const val SHARE = "M12 14.5V3.5M7.8 7.4 12 3.2l4.2 4.2M6.5 11H5.5A1.5 1.5 0 0 0 4 12.5v6A1.5 1.5 0 0 0 5.5 20h13a1.5 1.5 0 0 0 1.5-1.5v-6a1.5 1.5 0 0 0-1.5-1.5h-1"
    const val DELETE = "M4 6.5h16M9.5 6.5V4.8A1.3 1.3 0 0 1 10.8 3.5h2.4a1.3 1.3 0 0 1 1.3 1.3v1.7M6 6.5l.9 12.2a1.7 1.7 0 0 0 1.7 1.6h6.8a1.7 1.7 0 0 0 1.7-1.6L18 6.5" +
        "M10 10.5v6M14 10.5v6"
    const val GALLERY = "M7.5 3.5h11A1.5 1.5 0 0 1 20 5v11a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 6 16V5a1.5 1.5 0 0 1 1.5-1.5zM6.2 15l4-4.2 3 3 2.2-2.2 4.4 4.2" +
        "M3.5 7.5v11A2 2 0 0 0 5.5 20.5h11"
    const val FRAMES = "M8.5 3.5h10A2 2 0 0 1 20.5 5.5v10a2 2 0 0 1-2 2h-10a2 2 0 0 1-2-2v-10a2 2 0 0 1 2-2zM3.5 7.5v11a2 2 0 0 0 2 2h11"
    val FORMATS = listOf(
        "M7.5 5h9A1.5 1.5 0 0 1 18 6.5v11a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 6 17.5v-11A1.5 1.5 0 0 1 7.5 5z",
        "M8.5 4.5h7A1.5 1.5 0 0 1 17 6v12a1.5 1.5 0 0 1-1.5 1.5h-7A1.5 1.5 0 0 1 7 18V6a1.5 1.5 0 0 1 1.5-1.5z",
        "M9 3.5h6A1.5 1.5 0 0 1 16.5 5v14a1.5 1.5 0 0 1-1.5 1.5H9A1.5 1.5 0 0 1 7.5 19V5A1.5 1.5 0 0 1 9 3.5z",
        "M7 5.5h10A1.5 1.5 0 0 1 18.5 7v10a1.5 1.5 0 0 1-1.5 1.5H7A1.5 1.5 0 0 1 5.5 17V7A1.5 1.5 0 0 1 7 5.5z",
    )
}

private const val VIEWPORT = 24f

/** Un pictogramme décoratif : le mot à côté, ou la description du bouton, dit la même chose. */
@Composable
fun Glyph(path: String, color: Color, modifier: Modifier = Modifier, size: Dp = VIEWPORT.dp, stroke: Float = 1.75f, fill: String? = null) {
    val lines = rememberPath(path)
    val filled = fill?.let { rememberPath(it) }
    Canvas(modifier.size(size)) {
        filled?.let { inViewport { drawPath(it, color) } }
        inViewport { drawPath(lines, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

@Composable
fun rememberPath(data: String): Path = remember(data) { PathParser().parsePathString(data).toPath() }

private fun DrawScope.inViewport(draw: DrawScope.() -> Unit) = scale(size.width / VIEWPORT, pivot = Offset.Zero, block = draw)

package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.ui.Lay
import be.elbejjati.camera.ui.Side
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.label
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type

private class Mode(val tag: String, val name: String, val current: Boolean, val open: () -> Unit)

/** Les modes, et ce que l'utilisateur a épinglé à côté. @param onPhoto revient au viseur du mode en cours. */
@Composable
fun ModesRow(pinned: Set<Extra>, lay: Lay, onPhoto: () -> Unit, onExtra: (Extra) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val modes = buildList {
        add(Mode(TestTags.PHOTO, stringResource(R.string.mode_photo), current = true, open = onPhoto))
        pinned.forEach { add(Mode(TestTags.extra(it), stringResource(it.label), current = false) { onExtra(it) }) }
        add(Mode(TestTags.MORE, stringResource(R.string.more), current = false, open = onMore))
    }
    Box(modifier) {
        val inner = lay.length - EDGE.dp * 2
        val length = inner / modes.size
        modes.forEachIndexed { index, mode -> ModeName(mode, lay, lay.place(EDGE.dp + length * index, 0.dp, length, lay.depth)) }
    }
}

@Composable
private fun ModeName(mode: Mode, lay: Lay, modifier: Modifier) {
    Box(
        modifier
            .testTag(mode.tag)
            .clickable(role = Role.Tab, onClick = mode.open)
            .semantics { selected = mode.current }
            .drawBehind { if (mode.current) drawPath(pointer(lay.side, size, density), Tones.Mark) }
            .padding(top = if (lay.upright) TEXT_TOP.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(mode.name, style = if (mode.current) Type.Strong else Type.Mode, color = if (mode.current) Tones.Ink else Tones.Body, maxLines = 1, softWrap = false)
    }
}

/** Le même repère que sur les réglettes, tourné vers le nom du mode. */
private fun pointer(side: Side, size: Size, density: Float): Path {
    val base = TOP * density
    val tip = (TOP + HEIGHT) * density
    val half = HALF * density
    val x = size.width / 2
    val y = size.height / 2
    val corners = when (side) {
        Side.UPRIGHT -> listOf(Offset(x - half, base), Offset(x + half, base), Offset(x, tip))
        Side.RIGHT -> listOf(Offset(base, y - half), Offset(base, y + half), Offset(tip, y))
        Side.LEFT -> listOf(Offset(size.width - base, y - half), Offset(size.width - base, y + half), Offset(size.width - tip, y))
    }
    return Path().apply {
        moveTo(corners[0].x, corners[0].y)
        lineTo(corners[1].x, corners[1].y)
        lineTo(corners[2].x, corners[2].y)
        close()
    }
}

private const val EDGE = 24f
private const val HALF = 5.5f
private const val TOP = 3f
private const val HEIGHT = 7f
private const val TEXT_TOP = 8

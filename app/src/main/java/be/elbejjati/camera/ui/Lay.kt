package be.elbejjati.camera.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Immutable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.model.Area
import be.elbejjati.camera.model.Hand

/** Façon dont une commande est couchée, avec le téléphone. */
enum class Side { UPRIGHT, RIGHT, LEFT }

/**
 * Chaque commande est pensée debout, de gauche à droite ([along]) et du viseur vers le bas ([across]). Couchée, elle tourne
 * d'un quart de tour avec le téléphone : sa gauche passe en bas. Les textes, eux, restent droits.
 *
 * @param length longueur de la commande.
 * @param depth son épaisseur.
 */
@Immutable
data class Lay(val side: Side, val length: Dp, val depth: Dp) {
    val upright: Boolean get() = side == Side.UPRIGHT

    /** Côté des graduations : un texte couché s'aligne sur elles. */
    val inward: Alignment get() = if (side == Side.LEFT) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft

    /** Place un élément dans la commande. */
    @SuppressLint("ModifierFactoryExtensionFunction") // C'est la commande qui place, pas le Modifier.
    fun place(along: Dp, across: Dp, length: Dp, depth: Dp): Modifier = when (side) {
        Side.UPRIGHT -> Modifier.absoluteOffset(along, across).size(length, depth)
        Side.RIGHT -> Modifier.absoluteOffset(across, this.length - along - length).size(depth, length)
        Side.LEFT -> Modifier.absoluteOffset(this.depth - across - depth, this.length - along - length).size(depth, length)
    }

    /** Le même repère en pixels, pour dessiner. */
    fun point(along: Float, across: Float, density: Float): Offset {
        val x = along * density
        val y = across * density
        return when (side) {
            Side.UPRIGHT -> Offset(x, y)
            Side.RIGHT -> Offset(y, length.value * density - x)
            Side.LEFT -> Offset(depth.value * density - y, length.value * density - x)
        }
    }

    /** Distance le long de la commande, en dp, d'un point touché. */
    fun along(touched: Offset, density: Float): Float = if (upright) touched.x / density else length.value - touched.y / density

    companion object {
        fun of(area: Area, portrait: Boolean, hand: Hand): Lay = when {
            portrait -> Lay(Side.UPRIGHT, area.width.dp, area.height.dp)
            hand == Hand.RIGHT -> Lay(Side.RIGHT, area.height.dp, area.width.dp)
            else -> Lay(Side.LEFT, area.height.dp, area.width.dp)
        }
    }
}

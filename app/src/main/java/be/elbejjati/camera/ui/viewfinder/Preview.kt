package be.elbejjati.camera.ui.viewfinder

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import be.elbejjati.camera.model.Pixels
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * L'image de la caméra. Android la redresse lui-même dans une SurfaceView, sans copie : c'est le chemin le plus rapide et le
 * plus économe.
 */
@Composable
fun Preview(size: Pixels, picture: Picture, onSurface: (Surface?) -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.setFixedSize(size.width, size.height)
                holder.addCallback(SurfaceWatch(size, onSurface))
                picture.view = this
            }
        },
        modifier = modifier,
    )
}

/** Ce que montre [Preview], pour en garder une image. */
@Stable
class Picture {
    internal var view: SurfaceView? = null

    /** @return l'image affichée en ce moment, ou null s'il n'y en a pas. */
    suspend fun copy(): ImageBitmap? {
        val view = view?.takeIf { it.width > 0 && it.height > 0 && it.holder.surface.isValid } ?: return null
        val copy = createBitmap(view.width, view.height)
        val copied = suspendCancellableCoroutine { waiting -> view.copy(copy) { if (waiting.isActive) waiting.resume(it) } }
        return copy.takeIf { copied }?.asImageBitmap()
    }

    private fun SurfaceView.copy(to: Bitmap, onDone: (Boolean) -> Unit) = try {
        PixelCopy.request(this, to, { onDone(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        // La surface vient de disparaître.
        onDone(false)
    }
}

private class Kept(val image: ImageBitmap, val mm: Float)

/**
 * La dernière image de l'objectif qu'on quitte. Elle suit le zoom, puis s'efface sur celle du suivant : il lui faut une demi-seconde pour
 * arriver, et l'écran ne montre pas de trou.
 *
 * @param left focale que montre cette image, ou null quand il n'y a rien à garder. @param mm focale demandée depuis.
 */
@Composable
fun Still(picture: Picture, left: Float?, mm: Float, modifier: Modifier = Modifier) {
    var kept by remember { mutableStateOf<Kept?>(null) }
    val strength = remember { Animatable(1f) }
    LaunchedEffect(left) {
        if (left != null) {
            kept = picture.copy()?.let { Kept(it, left) }
            strength.snapTo(1f)
        } else if (kept != null) {
            strength.animateTo(0f, tween(FADE_MS))
            kept = null
        }
    }
    kept?.let {
        val layer = Modifier.graphicsLayer {
            alpha = strength.value
            scaleX = mm / it.mm
            scaleY = scaleX
        }
        Image(it.image, contentDescription = null, modifier.then(layer), contentScale = ContentScale.FillBounds)
    }
}

private const val FADE_MS = 200

/** Prévient quand la surface est prête à la bonne taille, et avant qu'elle disparaisse. */
private class SurfaceWatch(private val wanted: Pixels, private val onSurface: (Surface?) -> Unit) : SurfaceHolder.Callback {
    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width == wanted.width && height == wanted.height) onSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = onSurface(null)
}

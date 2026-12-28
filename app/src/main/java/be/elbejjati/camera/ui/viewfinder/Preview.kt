package be.elbejjati.camera.ui.viewfinder

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import be.elbejjati.camera.model.Pixels

/**
 * L'image de la caméra. Android la redresse lui-même dans une SurfaceView, sans copie : c'est le chemin le plus rapide et le
 * plus économe.
 */
@Composable
fun Preview(size: Pixels, onSurface: (Surface?) -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.setFixedSize(size.width, size.height)
                holder.addCallback(SurfaceWatch(size, onSurface))
            }
        },
        modifier = modifier,
    )
}

/** Prévient quand la surface est prête à la bonne taille, et avant qu'elle disparaisse. */
private class SurfaceWatch(private val wanted: Pixels, private val onSurface: (Surface?) -> Unit) : SurfaceHolder.Callback {
    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width == wanted.width && height == wanted.height) onSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = onSurface(null)
}

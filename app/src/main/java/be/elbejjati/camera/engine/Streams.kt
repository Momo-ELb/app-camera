package be.elbejjati.camera.engine

import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.media.ImageReader
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.model.Format
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Ce que la session remplit en plus du viseur. */
enum class Layout(val sight: Boolean, val photo: Boolean, val burst: Boolean) {
    /** Tout à la fois : la rafale part sans attendre. */
    ALL(sight = true, photo = true, burst = true),
    PHOTO(sight = true, photo = true, burst = false),
    BURST(sight = false, photo = false, burst = true),
}

/**
 * Les flux d'une session. Les fermer trop tôt peut faire tomber le pilote, ou perdre les photos d'une rafale : ils se ferment
 * quand le dernier qui s'en sert a fini.
 */
class Streams(val layout: Layout, val preview: Surface, spec: CameraSpec, format: Format) : AutoCloseable {
    val sight: ImageReader? = spec.sightSize?.takeIf { layout.sight }?.let { reader(it, ImageFormat.YUV_420_888, SIGHT_IMAGES) }
    val photo: ImageReader? = if (layout.photo) reader(spec.photoSize(format), ImageFormat.JPEG, PHOTO_IMAGES) else null
    val burst: ImageReader? = spec.burstSize(format)?.takeIf { layout.burst }?.let { reader(it, ImageFormat.YUV_420_888, BURST_IMAGES) }

    fun outputs(): List<OutputConfiguration> =
        listOfNotNull(preview, sight?.surface, photo?.surface, burst?.surface).map(::OutputConfiguration)

    private val users = AtomicInteger(1)

    fun retain() = apply { users.incrementAndGet() }

    /** La même chose depuis un autre fil que celui de la caméra. @return null si les flux sont déjà fermés. */
    fun hold(): Streams? = takeIf { users.getAndUpdate { if (it > 0) it + 1 else 0 } > 0 }

    override fun close() {
        if (users.decrementAndGet() == 0) listOfNotNull(sight, photo, burst).forEach { it.close() }
    }

    private fun reader(size: Size, format: Int, images: Int) = ImageReader.newInstance(size.width, size.height, format, images)

    companion object {
        private const val SIGHT_IMAGES = 3
        private const val PHOTO_IMAGES = 4

        /** Images de rafale en attente de compression : une demi-seconde d'avance à 30 par seconde. */
        const val BURST_WAITING = 14
        private const val BURST_IMAGES = BURST_WAITING + 2
    }
}

/** La caméra sait-elle remplir ces flux ensemble ? Sans réponse, on suppose que non. */
fun CameraDevice.accepts(streams: Streams, executor: Executor, parameters: CaptureRequest?): Boolean = try {
    isSessionConfigurationSupported(configuration(streams.outputs(), executor, parameters, Ignored))
} catch (_: UnsupportedOperationException) {
    false
} catch (_: IllegalArgumentException) {
    false
} catch (_: CameraAccessException) {
    false
}

private object Ignored : CameraCaptureSession.StateCallback() {
    override fun onConfigured(session: CameraCaptureSession) = Unit
    override fun onConfigureFailed(session: CameraCaptureSession) = Unit
}

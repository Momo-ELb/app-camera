package be.elbejjati.camera.engine

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.Cadence
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.ShotInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Une rafale. Le téléphone ne compresse que cinq photos par seconde ; l'app prend donc les images entières du viseur et les
 * compresse elle-même, sur plusieurs cœurs à la fois.
 *
 * @param focal focale de la rafale, en équivalent 24 × 36.
 */
class BurstRun(
    private val shooter: Shooter,
    private val request: PhotoRequest,
    private val focal: Int,
    private val exif: ExifWriter,
    private val camera: CoroutineDispatcher,
) {
    private class Frame(val image: Image, val timestamp: Long)

    private val id = UUID.randomUUID().toString()
    private val held = AtomicInteger()
    private val frames = Channel<Frame>(Streams.BURST_WAITING, onUndeliveredElement = { it.image.close() })
    private val begun = System.currentTimeMillis()

    @Volatile
    private var first = 0L

    suspend fun run(speed: StateFlow<BurstSpeed?>, onFrame: () -> Unit, out: SendChannel<Taken>) = coroutineScope {
        val cadence = Cadence()
        try {
            withContext(camera) {
                shooter.startBurst { image ->
                    // Sur le fil des images : garder ou rendre, sans rien faire de long.
                    val kept = speed.value?.let { cadence.keeps(image.timestamp, it.perSecond) } == true && keep(image)
                    if (kept) onFrame() else image.close()
                }
            }
            repeat(WORKERS) { launch(Dispatchers.Default) { compress(out) } }
            speed.first { it == null }
        } finally {
            frames.close()
        }
        withContext(camera) { shooter.stopBurst() }
    }

    /** Quand la compression ne suit plus, l'image est sautée et ne compte pas : le compteur dit vrai. */
    private fun keep(image: Image): Boolean {
        if (held.get() >= Streams.BURST_WAITING) return false
        if (first == 0L) first = image.timestamp
        held.incrementAndGet()
        return frames.trySend(Frame(image, image.timestamp)).isSuccess.also { sent -> if (!sent) held.decrementAndGet() }
    }

    private suspend fun compress(out: SendChannel<Taken>) {
        var pixels = ByteArray(0)
        for (frame in frames) {
            val planes = frame.image.yuv()
            if (pixels.size != planes.nv21Size) pixels = ByteArray(planes.nv21Size)
            planes.nv21(pixels)
            val line = planes.nv21Stride
            // L'image retourne tout de suite à la caméra, qui en a besoin pour la suite.
            frame.image.close()
            held.decrementAndGet()
            val jpeg = ByteArrayOutputStream(USUAL_BYTES)
            YuvImage(pixels, ImageFormat.NV21, planes.width, planes.height, intArrayOf(line, line))
                .compressToJpeg(Rect(0, 0, planes.width, planes.height), QUALITY, jpeg)
            val info = describe(frame.timestamp, planes.width, planes.height)
            out.send(Taken(exif.insert(jpeg.toByteArray(), info, id), info.millis))
        }
    }

    private suspend fun describe(timestamp: Long, width: Int, height: Int): ShotInfo {
        val reading = withContext(camera) { shooter.reading(timestamp) }
        return ShotInfo(
            millis = begun + (timestamp - first) / NANOS_PER_MILLI,
            rotation = request.rotation,
            width = width,
            height = height,
            exposureNs = reading?.exposureNs,
            iso = reading?.iso,
            aperture = reading?.aperture,
            focalMm = reading?.focalMm,
            focal = focal,
            place = request.place,
        )
    }

    private companion object {
        const val WORKERS = 4
        const val QUALITY = 95
        const val USUAL_BYTES = 6_000_000
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

package be.elbejjati.camera.diagnostic.camera

import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reçoit les images d'un flux, en tire une mesure, puis les rend au téléphone.
 *
 * @param hold nombre d'images gardées en mémoire, comme le fera le mode Auto ; les plus anciennes sont rendues d'abord.
 * @param usage à quoi servent les images, quand l'app ne les lit pas elle-même.
 */
class FrameTap<T>(
    format: Int,
    val size: Size,
    handler: Handler,
    maxImages: Int = DEFAULT_IMAGES,
    private val hold: Int = 0,
    usage: Long? = null,
    private val measure: (Image) -> T,
) : AutoCloseable {
    data class Frame<T>(val timestamp: Long, val arrivedNs: Long, val value: T)

    private val reader = if (usage == null) {
        ImageReader.newInstance(size.width, size.height, format, maxImages)
    } else {
        ImageReader.newInstance(size.width, size.height, format, maxImages, usage)
    }
    private val held = ArrayDeque<Image>()
    private var closed = false

    val surface: Surface get() = reader.surface
    val frames = Channel<Frame<T>>(Channel.UNLIMITED)

    /** Le plus grand nombre d'images tenues en même temps. */
    val mostHeld = AtomicInteger()

    init {
        reader.setOnImageAvailableListener({ receive() }, handler)
    }

    @Synchronized
    private fun receive() {
        if (closed) return
        val image = try {
            reader.acquireNextImage()
        } catch (_: IllegalStateException) {
            // Toutes les images sont prises : le téléphone garde celle-ci, on la lira au prochain passage.
            null
        } ?: return
        frames.trySend(Frame(image.timestamp, SystemClock.elapsedRealtimeNanos(), measure(image)))
        if (hold == 0) {
            image.close()
            return
        }
        held.addLast(image)
        if (held.size > hold) held.removeFirst().close()
        mostHeld.updateAndGet { maxOf(it, held.size) }
    }

    /** Attend l'image prise à cet instant précis, en ignorant les autres. */
    suspend fun at(timestamp: Long, timeoutMs: Long): Frame<T>? = withTimeoutOrNull(timeoutMs) {
        var frame = frames.receive()
        while (frame.timestamp != timestamp) frame = frames.receive()
        frame
    }

    /** Prend les images déjà arrivées, sans attendre. */
    fun drain(): List<Frame<T>> = generateSequence { frames.tryReceive().getOrNull() }.toList()

    @Synchronized
    override fun close() {
        closed = true
        held.forEach { it.close() }
        held.clear()
        reader.close()
        frames.close()
    }

    companion object {
        const val DEFAULT_IMAGES = 4
    }
}

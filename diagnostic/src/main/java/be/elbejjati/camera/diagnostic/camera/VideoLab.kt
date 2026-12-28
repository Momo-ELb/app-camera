package be.elbejjati.camera.diagnostic.camera

import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/** Un réglage vidéo à essayer. */
data class VideoCase(val size: Size, val fps: Int, val hlg: Boolean = false, val bitrate: Int) {
    override fun toString() = "$size @ $fps${if (hlg) " HLG" else ""}"
}

/** Ce que l'encodeur a réellement produit. */
class Encoded(val cadence: Cadence, val bytes: Long, val transfer: Int?, val seconds: Double) {
    val megabits: Double get() = if (seconds > 0) bytes * BITS / seconds / MEGA else 0.0

    /** @param asked images par seconde demandées ; « reached » dit si l'enregistrement les a tenues. */
    fun toJson(asked: Int): JsonObject = buildJsonObject {
        cadence.toJson().forEach { (name, value) -> put(name, value) }
        put("reached", abs(cadence.fps - asked) <= asked * TOLERANCE && cadence.lost <= cadence.frames * LOST_SHARE)
        put("megabits", megabits.rounded(1))
    }

    private companion object {
        const val TOLERANCE = 0.04
        const val LOST_SHARE = 0.05
        const val BITS = 8
        const val MEGA = 1e6
    }
}

/** Encodeur H.265 alimenté directement par la caméra, comme dans un vrai enregistrement, mais sans rien écrire. */
class VideoEncoder(case: VideoCase) : AutoCloseable {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
    val surface: Surface

    init {
        try {
            codec.configure(format(case), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (@Suppress("TooGenericExceptionCaught") failure: RuntimeException) {
            val name = codec.name
            codec.release()
            // Souvent sans message : sans ces détails, on accuserait la caméra à la place de l'encodeur.
            throw CameraFailure("encodeur $name", "refuse ${case.size} à ${case.fps} fps", failure)
        }
    }

    private fun format(case: VideoCase) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, case.size.width, case.size.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, case.bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, case.fps)
        setInteger(MediaFormat.KEY_OPERATING_RATE, case.fps)
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        if (case.hlg) {
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        }
    }

    /** Lit les images encodées jusqu'à la fin du flux, annoncée par [finish]. */
    fun collect(scope: CoroutineScope): Deferred<Encoded> = scope.async(Dispatchers.IO) {
        val info = MediaCodec.BufferInfo()
        val times = ArrayList<Long>()
        var bytes = 0L
        var transfer: Int? = null
        var ended = false
        while (isActive && !ended) {
            val index = codec.dequeueOutputBuffer(info, WAIT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                transfer = codec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_COLOR_TRANSFER) }?.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
            }
            if (index < 0) continue
            val configuration = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (info.size > 0 && !configuration) {
                times += info.presentationTimeUs * NANOS_PER_MICRO
                bytes += info.size
            }
            ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(index, false)
        }
        val kept = times.drop(WARM_UP)
        val seconds = if (times.size > 1) (times.max() - times.min()) / NANOS else 0.0
        Encoded(Cadence.of(kept), bytes, transfer, seconds)
    }

    fun finish() = codec.signalEndOfInputStream()

    override fun close() {
        try {
            codec.stop()
        } catch (_: IllegalStateException) {
            // Déjà arrêté par une erreur du téléphone.
        }
        codec.release()
        surface.release()
    }

    private companion object {
        const val WAIT_US = 10_000L
        const val NANOS_PER_MICRO = 1_000L
        const val NANOS = 1e9

        /** Les premières images d'un enregistrement sont irrégulières sur tous les téléphones. */
        const val WARM_UP = 5
    }
}

/** Viseur pendant l'enregistrement : le téléphone l'affiche, l'app n'en lit pas les pixels. */
class PreviewSink(size: Size, format: Int, handler: Handler) : AutoCloseable {
    private val reader = ImageReader.newInstance(size.width, size.height, format, IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
    val surface: Surface get() = reader.surface

    init {
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
    }

    override fun close() = reader.close()

    private companion object {
        const val IMAGES = 4
    }
}

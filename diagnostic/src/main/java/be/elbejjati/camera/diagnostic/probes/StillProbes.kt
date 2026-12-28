package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.params.OutputConfiguration
import android.media.Image
import android.util.Size
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.JpegMath
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.OutputStream

/** Photos : rafale, formats de fichier, pleine résolution du capteur. */
class StillProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    /** Cadence d'une rafale de JPEG pleine taille, puis d'images YUV pleine taille. */
    suspend fun burst(lens: Lens, progress: ProbeProgress): JsonObject = lab.withCamera(lens.id) { camera ->
        val jpeg = jpegBurst(camera, progress)
        val yuv = yuvStream(camera)
        buildJsonObject {
            put("jpeg", jpeg)
            put("yuv", yuv)
        }
    }

    private suspend fun jpegBurst(camera: LabCamera, progress: ProbeProgress): JsonObject {
        val size = Outputs.largest(camera.info, ImageFormat.JPEG) ?: return buildJsonObject { put("fps", 0) }
        val preview = previewTap(camera)
        val photos = FrameTap(ImageFormat.JPEG, size, lab.frameHandler, maxImages = BURST_IMAGES) { it.planes[0].buffer.remaining() }
        preview.use {
            photos.use {
                val session = camera.session(listOf(preview.surface, photos.surface))
                Bench(camera, session, preview).converge()
                val request = camera.request(listOf(photos.surface), CameraDevice.TEMPLATE_STILL_CAPTURE)
                val shots = session.burst(List(BURST) { request }, BURST_MS)
                val frames = photos.frames.take(BURST, BURST_MS)
                progress.step(frames.size, BURST)
                val taken = Cadence.of(frames.map { it.timestamp })
                val delivered = Cadence.of(frames.map { it.arrivedNs })
                return buildJsonObject {
                    put("size", "$size")
                    put("asked", BURST)
                    put("received", frames.size)
                    put("failed", shots.count { it.failure != null })
                    // La rafale tient la plus lente des deux cadences : prendre les images, et les livrer.
                    put("fps", minOf(taken.fps, averageFps(frames.map { it.arrivedNs })).rounded(1))
                    put("taken", taken.toJson())
                    put("delivered", delivered.toJson())
                    put("averageBytes", frames.map { it.value }.average().rounded(0))
                }
            }
        }
    }

    private fun averageFps(arrivals: List<Long>): Double {
        if (arrivals.size < 2) return 0.0
        return (arrivals.size - 1) * NANOS / (arrivals.max() - arrivals.min()).coerceAtLeast(1)
    }

    private suspend fun yuvStream(camera: LabCamera): JsonObject {
        val size = Outputs.largest(camera.info, ImageFormat.YUV_420_888) ?: return buildJsonObject { put("fps", 0) }
        return FrameTap(ImageFormat.YUV_420_888, size, lab.frameHandler, measure = { }).use { tap ->
            val session = camera.session(listOf(tap.surface))
            session.repeat(camera.request(listOf(tap.surface))).take(YUV_FRAMES, STREAM_MS)
            val frames = tap.drain().drop(WARM_UP)
            buildJsonObject {
                put("size", "$size")
                Cadence.of(frames.map { it.timestamp }).toJson().forEach { (name, value) -> put(name, value) }
            }
        }
    }

    /** Formats de photo : Ultra HDR du téléphone, HEIF, DNG. */
    suspend fun formats(lens: Lens): JsonObject = buildJsonObject {
        val info = lab.characteristics(lens.id)
        val formats = Outputs.map(info).outputFormats.toList()
        put("offered", Describe.value(formats.map(Describe::formatName)))
        put("ultraHdr", attempt(ImageFormat.JPEG_R in formats) { ultraHdr(lens) })
        put("heif", attempt(ImageFormat.HEIC in formats) { photo(lens, ImageFormat.HEIC) })
        put("heifUltraHdr", attempt(ImageFormat.HEIC_ULTRAHDR in formats) { photo(lens, ImageFormat.HEIC_ULTRAHDR) })
        put("dng", attempt(ImageFormat.RAW_SENSOR in formats) { dng(lens) })
    }

    /** Un format qui échoue n'empêche pas d'essayer les autres. */
    private suspend fun attempt(offered: Boolean, block: suspend () -> JsonObject): JsonObject {
        if (!offered) return buildJsonObject { put("captured", false) }
        return try {
            block()
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            currentCoroutineContext().ensureActive()
            buildJsonObject {
                put("captured", false)
                put("error", ProbeRunner.describe(failure))
            }
        }
    }

    private suspend fun ultraHdr(lens: Lens): JsonObject {
        val jpeg = capture(lens, ImageFormat.JPEG_R)
        val gain = jpeg?.let(JpegMath::gainMap)
        return buildJsonObject {
            put("captured", jpeg != null)
            put("bytes", jpeg?.size)
            put("gainMap", gain != null)
            put("useful", gain?.useful == true)
            gain?.let {
                put("gainMapSize", "${it.width}x${it.height}")
                put("lowest", it.lowest)
                put("highest", it.highest)
                put("maxRatio", it.maxRatio)
            }
        }
    }

    private suspend fun photo(lens: Lens, format: Int): JsonObject {
        val bytes = capture(lens, format)
        return buildJsonObject {
            put("captured", bytes != null && bytes.isNotEmpty())
            put("bytes", bytes?.size)
        }
    }

    private suspend fun capture(lens: Lens, format: Int): ByteArray? = lab.withCamera(lens.id) { camera ->
        val size = Outputs.largest(camera.info, format) ?: return@withCamera null
        val preview = previewTap(camera)
        val photo = FrameTap(format, size, lab.frameHandler, measure = ImageMath::compressed)
        preview.use {
            photo.use {
                val session = camera.session(listOf(preview.surface, photo.surface))
                Bench(camera, session, preview).converge()
                session.capture(camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE))
                photo.frames.take(1, PHOTO_MS).firstOrNull()?.value
            }
        }
    }

    /** Un DNG complet est écrit, puis compté sans être gardé : il pèserait 24 Mo. */
    private suspend fun dng(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val size = RawProbes.rawSize(camera.info) ?: return@withCamera buildJsonObject { put("captured", false) }
        val preview = previewTap(camera)
        // L'image doit rester ouverte jusqu'à l'écriture du DNG : elle est gardée par le robinet, puis rendue à sa fermeture.
        var kept: Image? = null
        val raw = FrameTap(ImageFormat.RAW_SENSOR, size, lab.frameHandler, maxImages = 2, hold = 1) { kept = it }
        preview.use {
            raw.use {
                val session = camera.session(listOf(preview.surface, raw.surface))
                Bench(camera, session, preview).converge()
                val shot = session.capture(camera.request(listOf(raw.surface), CameraDevice.TEMPLATE_STILL_CAPTURE))
                raw.frames.take(1, PHOTO_MS)
                val image = kept
                val result = shot.result
                if (image == null || result == null) return@withCamera buildJsonObject { put("captured", false) }
                val counter = CountingStream()
                DngCreator(camera.info, result).use { it.writeImage(counter, image) }
                buildJsonObject {
                    put("captured", true)
                    put("bytes", counter.count)
                }
            }
        }
    }

    /**
     * Pleine résolution du capteur. Sur le modèle précédent, la photo réussissait puis le service caméra tombait une
     * seconde plus tard : on attend donc après la photo, puis on vérifie que la caméra répond.
     */
    suspend fun fullResolution(lens: Lens): JsonObject {
        val info = lab.characteristics(lens.id)
        val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        val size = map?.getOutputSizes(ImageFormat.JPEG).orEmpty().maxByOrNull { it.width.toLong() * it.height }
            ?: return buildJsonObject {
                put("captured", false)
                put("offered", false)
            }
        var captured = false
        return buildJsonObject {
            put("offered", true)
            put("size", "$size")
            put("megapixels", (size.width.toLong() * size.height / MEGAPIXEL).rounded(1))
            try {
                lab.withCamera(lens.id) { camera ->
                    val jpeg = fullPhoto(camera, size)
                    captured = jpeg != null
                    photoDetails(lens, jpeg)
                    delay(WATCH_MS)
                }
                put("survived", captured)
            } catch (stop: CancellationException) {
                throw stop
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                currentCoroutineContext().ensureActive()
                put("survived", false)
                put("crash", ProbeRunner.describe(failure))
                put("recoveryMs", lab.awaitRecovery(lens.id))
            }
            put("captured", captured)
        }
    }

    private suspend fun fullPhoto(camera: LabCamera, size: Size): ByteArray? {
        val preview = previewTap(camera)
        val photo = FrameTap(ImageFormat.JPEG, size, lab.frameHandler, maxImages = 1, measure = ImageMath::compressed)
        preview.use {
            photo.use {
                val output = OutputConfiguration(photo.surface).apply {
                    addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                }
                val session = camera.session(listOf(OutputConfiguration(preview.surface), output), parameters = null)
                Bench(camera, session, preview).converge()
                session.capture(
                    camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
                        set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                    },
                )
                return photo.frames.take(1, FULL_PHOTO_MS).firstOrNull()?.value
            }
        }
    }

    private fun JsonObjectBuilder.photoDetails(lens: Lens, jpeg: ByteArray?) {
        put("bytes", jpeg?.size)
        jpeg?.let { files.save("full-${lens.id}-crop${MeasureFiles.PHOTO}", JpegMath.crop(it)) }
    }

    private fun previewTap(camera: LabCamera) =
        FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = ImageMath::look)

    private class CountingStream : OutputStream() {
        var count = 0L
            private set

        override fun write(value: Int) {
            count++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            count += length
        }
    }

    private companion object {
        const val BURST = 24
        const val BURST_IMAGES = 10
        const val BURST_MS = 12_000L
        const val YUV_FRAMES = 60
        const val WARM_UP = 5
        const val STREAM_MS = 6_000L
        const val PHOTO_MS = 6_000L
        const val FULL_PHOTO_MS = 12_000L
        const val WATCH_MS = 3_500L
        const val MEGAPIXEL = 1e6
        const val NANOS = 1e9
    }
}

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
import be.elbejjati.camera.diagnostic.model.flag
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.delay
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
        val preview = camera.previewTap()
        val photos = camera.tap(ImageFormat.JPEG, size, maxImages = BURST_IMAGES) { it.planes[0].buffer.remaining() }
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

    private fun averageFps(arrivals: List<Long>): Double {
        if (arrivals.size < 2) return 0.0
        return (arrivals.size - 1) * NANOS / (arrivals.max() - arrivals.min()).coerceAtLeast(1)
    }

    private suspend fun yuvStream(camera: LabCamera): JsonObject {
        val size = Outputs.largest(camera.info, ImageFormat.YUV_420_888) ?: return buildJsonObject { put("fps", 0) }
        val tap = camera.tap(ImageFormat.YUV_420_888, size, measure = { })
        val session = camera.session(listOf(tap.surface))
        session.repeat(camera.request(listOf(tap.surface))).take(YUV_FRAMES, STREAM_MS)
        val frames = tap.drain().drop(WARM_UP)
        return buildJsonObject {
            put("size", "$size")
            Cadence.of(frames.map { it.timestamp }).toJson().forEach { (name, value) -> put(name, value) }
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
        return tryOut(onFailure = { failure ->
            buildJsonObject {
                put("captured", false)
                put("error", ProbeRunner.describe(failure))
            }
        }, block)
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
        val preview = camera.previewTap()
        val photo = camera.tap(format, size, measure = ImageMath::compressed)
        val session = camera.session(listOf(preview.surface, photo.surface))
        Bench(camera, session, preview).converge()
        session.capture(camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE))
        photo.frames.take(1, PHOTO_MS).firstOrNull()?.value
    }

    /** Un DNG complet est écrit, puis compté sans être gardé : il pèserait 24 Mo. */
    private suspend fun dng(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val size = RawProbes.rawSize(camera.info) ?: return@withCamera buildJsonObject { put("captured", false) }
        val preview = camera.previewTap()
        // L'image doit rester ouverte jusqu'à l'écriture du DNG : le robinet la garde, et la rend en se fermant.
        var kept: Image? = null
        val raw = camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = 2, hold = 1) { kept = it }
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

    /**
     * Pleine résolution du capteur, en JPEG puis en RAW. Sur le modèle précédent, la photo réussissait puis le service
     * caméra tombait une seconde plus tard : on attend donc après la photo, puis on vérifie que la caméra répond.
     */
    suspend fun fullResolution(lens: Lens, progress: ProbeProgress): JsonObject {
        val map = lab.characteristics(lens.id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        fun largest(format: Int) = map?.getOutputSizes(format).orEmpty().maxByOrNull { it.width.toLong() * it.height }
        val size = largest(ImageFormat.JPEG) ?: return buildJsonObject {
            put("captured", false)
            put("offered", false)
        }
        val jpeg = fullPhoto(lens, size, ImageFormat.JPEG)
        progress.keep("jpeg", jpeg)
        // Inutile d'insister si le JPEG a déjà fait tomber la caméra.
        val rawSize = largest(ImageFormat.RAW_SENSOR)?.takeIf { jpeg.flag("survived") == true }
        val raw = rawSize?.let { fullPhoto(lens, it, ImageFormat.RAW_SENSOR) }
        return buildJsonObject {
            put("offered", true)
            put("megapixels", (size.width.toLong() * size.height / MEGAPIXEL).rounded(1))
            jpeg.forEach { (name, value) -> put(name, value) }
            put("raw", raw ?: JsonObject(emptyMap()))
        }
    }

    private suspend fun fullPhoto(lens: Lens, size: Size, format: Int): JsonObject {
        var bytes: Int? = null
        fun result(survived: Boolean, more: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
            put("size", "$size")
            put("captured", bytes != null)
            put("bytes", bytes)
            put("survived", survived)
            more()
        }
        return tryOut(onFailure = { failure ->
            val recovery = lab.awaitRecovery(lens.id)
            result(survived = false) {
                put("crash", ProbeRunner.describe(failure))
                put("recoveryMs", recovery)
            }
        }) {
            lab.withCamera(lens.id) { camera ->
                bytes = capture(camera, size, format)?.also { keepCrop(lens, format, it) }?.size
                delay(WATCH_MS)
            }
            result(survived = bytes != null)
        }
    }

    private suspend fun capture(camera: LabCamera, size: Size, format: Int): ByteArray? {
        val preview = camera.previewTap()
        val photo = camera.tap(format, size, maxImages = 1) { image ->
            // Un RAW de 48 MP pèse 96 Mo : seule sa taille est retenue.
            if (format == ImageFormat.JPEG) ImageMath.compressed(image) else ByteArray(1)
        }
        val output = OutputConfiguration(photo.surface).apply {
            addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
        }
        val session = camera.session(listOf(OutputConfiguration(preview.surface), output), parameters = null)
        Bench(camera, session, preview).converge()
        session.capture(
            camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
                set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
            },
            FULL_PHOTO_MS,
        )
        return photo.frames.take(1, FULL_PHOTO_MS).firstOrNull()?.value
    }

    private fun keepCrop(lens: Lens, format: Int, photo: ByteArray) {
        if (format == ImageFormat.JPEG) files.save("full-${lens.id}-crop${MeasureFiles.PHOTO}", JpegMath.crop(photo))
    }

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

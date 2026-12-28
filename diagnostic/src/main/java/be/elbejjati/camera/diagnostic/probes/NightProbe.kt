package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import android.util.Size
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.JpegMath
import be.elbejjati.camera.diagnostic.camera.PreviewSink
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.model.Lens
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Le mode nuit du téléphone, demandé par la voie officielle d'Android : fonctionne-t-il pour une autre app, et en combien de temps ? */
class NightProbe(private val lab: CameraLab, private val files: MeasureFiles) {

    suspend fun measure(lens: Lens): JsonObject {
        val extensions = lab.manager.getCameraExtensionCharacteristics(lens.id)
        val sizes = if (NIGHT in extensions.supportedExtensions) extensions.getExtensionSupportedSizes(NIGHT, ImageFormat.JPEG) else emptyList()
        val size = sizes.maxByOrNull { it.width * it.height } ?: return buildJsonObject {
            put("offered", false)
            put("captured", false)
        }
        val preview = extensions.getExtensionSupportedSizes(NIGHT, SurfaceTexture::class.java)
            .filter { it.width <= PREVIEW_WIDTH }
            .maxByOrNull { it.width * it.height } ?: PREVIEW
        return buildJsonObject {
            put("offered", true)
            put("size", "$size")
            put("expectedMs", Describe.value(extensions.getEstimatedCaptureLatencyRangeMillis(NIGHT, size, ImageFormat.JPEG)))
            photo(lens, size, preview).forEach { (name, value) -> put(name, value) }
        }
    }

    private suspend fun photo(lens: Lens, size: Size, previewSize: Size): JsonObject = lab.withCamera(lens.id) { camera ->
        val preview = camera.own(PreviewSink(previewSize, ImageFormat.PRIVATE, camera.frameHandler))
        val photo = camera.tap(ImageFormat.JPEG, size, measure = ImageMath::compressed)
        val session = camera.extension(NIGHT, listOf(OutputConfiguration(preview.surface), OutputConfiguration(photo.surface)))
        session.repeat(camera.request(listOf(preview.surface)))
        delay(SETTLE_MS)
        val pressed = SystemClock.elapsedRealtime()
        session.capture(camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) { set(CaptureRequest.JPEG_QUALITY, QUALITY) })
        val jpeg = photo.frames.take(1, PHOTO_MS).firstOrNull()?.value
        val waited = SystemClock.elapsedRealtime() - pressed
        session.stop()
        jpeg?.let { files.save("night-${lens.id}${MeasureFiles.PHOTO}", JpegMath.crop(it)) }
        buildJsonObject {
            put("captured", jpeg != null)
            put("bytes", jpeg?.size)
            put("waitedMs", waited)
            jpeg?.let { put("sample", JpegMath.sample(it).toJson()) }
        }
    }

    private companion object {
        const val NIGHT = CameraExtensionCharacteristics.EXTENSION_NIGHT
        const val PREVIEW_WIDTH = 1920
        const val SETTLE_MS = 1_500L
        const val PHOTO_MS = 25_000L
        const val QUALITY: Byte = 95
        val PREVIEW = Size(1920, 1080)
    }
}

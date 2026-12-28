package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.JpegMath
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.pow

/** Ouvre une caméra comme n'importe quelle app : viseur, puis une photo. */
class OpenProbe(private val lab: CameraLab, private val files: MeasureFiles) {

    suspend fun measure(lens: Lens): JsonObject = buildJsonObject {
        put("role", lens.role.name)
        var opened = false
        val start = SystemClock.elapsedRealtime()
        try {
            lab.withCamera(lens.id) { camera ->
                opened = true
                put("openMs", SystemClock.elapsedRealtime() - start)
                viewfinder(camera, lens, start)
            }
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            currentCoroutineContext().ensureActive()
            put("error", ProbeRunner.describe(failure))
        }
        put("opened", opened)
    }

    private suspend fun JsonObjectBuilder.viewfinder(camera: LabCamera, lens: Lens, start: Long) {
        val photoSize = Outputs.largest(camera.info, ImageFormat.JPEG) ?: return
        val preview = FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = ImageMath::look)
        val photo = FrameTap(ImageFormat.JPEG, photoSize, lab.frameHandler, measure = ImageMath::compressed)
        preview.use {
            photo.use {
                val session = camera.session(listOf(preview.surface, photo.surface))
                val request = camera.request(listOf(preview.surface)) {
                    Outputs.rate(camera.info, FPS)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                }
                val shots = session.repeat(request)
                val first = shots.take(1, TIMEOUT_MS)
                put("firstFrameMs", SystemClock.elapsedRealtime() - start)
                val results = (first + shots.take(FRAMES, TIMEOUT_MS)).results
                put("viewfinder", Cadence.of(results.mapNotNull { it.timestamp }).toJson())
                results.lastOrNull()?.let { scene(it) }

                val still = camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE)
                val pressed = SystemClock.elapsedRealtime()
                val shot = session.capture(still)
                val jpeg = photo.frames.take(1, TIMEOUT_MS).firstOrNull()?.value
                put("photoMs", SystemClock.elapsedRealtime() - pressed)
                put("photoBytes", jpeg?.size)
                put("photoError", shot.failure)
                jpeg?.let { files.save("photo-${lens.id}-${lens.role.name.lowercase()}${MeasureFiles.PHOTO}", JpegMath.small(it)) }
            }
        }
    }

    /** Ce que la caméra a choisi seule : utile pour savoir si la pièce était assez éclairée. */
    private fun JsonObjectBuilder.scene(result: CaptureResult) {
        val exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
        val aperture = result.get(CaptureResult.LENS_APERTURE)
        put("exposureNs", exposure)
        put("iso", iso)
        put("aperture", aperture)
        if (exposure != null && iso != null && aperture != null && exposure > 0 && iso > 0) {
            put("lux", (LUX * aperture.toDouble().pow(2) / (exposure / NANOS) * ISO_BASE / iso).rounded(0))
        }
        put("exposureState", result.get(CaptureResult.CONTROL_AE_STATE))
        put("focusState", result.get(CaptureResult.CONTROL_AF_STATE))
        put("focusDistance", result.get(CaptureResult.LENS_FOCUS_DISTANCE))
        put("activeLens", result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
        put("result", Describe.result(result))
    }

    /** Où la caméra logique change d'objectif quand on zoome, et lequel elle choisit vraiment. */
    suspend fun lensSwitch(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val range = camera.info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = ImageMath::look).use { tap ->
            val bench = Bench(camera, camera.session(listOf(tap.surface)), tap)
            bench.converge()
            val steps = ZOOMS.filter { range?.contains(it) == true }.map { zoom ->
                bench.sample(settle = ZOOM_SETTLE) { set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom) }
                zoomStep(zoom, checkNotNull(bench.last))
            }
            buildJsonObject {
                put("logical", lens.role == LensRole.LOGICAL)
                put("range", Describe.value(range))
                put("steps", JsonArray(steps))
            }
        }
    }

    private fun zoomStep(zoom: Float, result: CaptureResult) = buildJsonObject {
        put("zoom", zoom)
        put("activeLens", result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
        put("focal", result.get(CaptureResult.LENS_FOCAL_LENGTH))
        put("applied", result.get(CaptureResult.CONTROL_ZOOM_RATIO))
        put("sony", Describe.result(result, only = "com.sonymobile.logicalMultiCamera"))
    }

    /** Visage et yeux, devant la caméra frontale. */
    suspend fun face(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val modes = Outputs.modes(camera.info, CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
        FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = { }).use { tap ->
            val session = camera.session(listOf(tap.surface))
            val request = camera.request(listOf(tap.surface)) {
                set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, modes.maxOrNull() ?: CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
            }
            val results = session.repeat(request).take(FACE_FRAMES, FACE_MS).results
            val seen = results.mapNotNull { result -> result.get(CaptureResult.STATISTICS_FACES)?.firstOrNull() }
            buildJsonObject {
                put("modes", Describe.value(modes))
                put("frames", results.size)
                put("framesWithFace", seen.size)
                put("face", seen.size > results.size / FACE_SHARE)
                put("eyes", seen.any { it.leftEyePosition != null && it.rightEyePosition != null })
                put("example", seen.lastOrNull()?.let(Describe::value) ?: Describe.value(null))
                results.lastOrNull()?.let { put("sony", Describe.result(it, only = "com.sonymobile.statistics")) }
            }
        }
    }

    private companion object {
        const val FPS = 30
        const val FRAMES = 45
        const val FACE_FRAMES = 120
        const val FACE_MS = 6_000L
        const val FACE_SHARE = 4
        const val TIMEOUT_MS = 5_000L
        const val ZOOM_SETTLE = 14
        const val NANOS = 1e9
        const val LUX = 250.0
        const val ISO_BASE = 1.0
        val ZOOMS = listOf(0.6f, 0.67f, 0.8f, 1f, 1.5f, 2f, 2.5f, 2.9f, 3f, 3.5f, 5f, 5.8f, 7f, 10f, 15f)
    }
}

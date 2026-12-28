package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.SensorLevels
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.RawStats
import be.elbejjati.camera.diagnostic.model.rawNoise
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Le RAW en continu pendant le viseur : la base du mode Auto. */
class RawProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    private class RawFrame(val stats: RawStats, val crop: ShortArray?)

    suspend fun stream(lens: Lens): JsonObject {
        val info = lab.characteristics(lens.id)
        val size = rawSize(info) ?: return buildJsonObject { put("supported", false) }
        val levels = SensorLevels.of(info)
        return lab.withCamera(lens.id) { camera ->
            // Seules les dernières images sont copiées : ce sont elles qui partent dans le rapport.
            val seen = AtomicInteger()
            val stream = streamOnce(camera, size, STREAM_FRAMES, hold = 0) { image ->
                val crop = if (seen.incrementAndGet() > STREAM_FRAMES) ImageMath.rawCrop(image, CROP) else null
                RawFrame(ImageMath.raw(image, levels), crop)
            }
            val ring = streamOnce(camera, size, RING_FRAMES, hold = RING) { RawFrame(ImageMath.raw(it, levels), crop = null) }
            val pair = stream.frames.takeLast(2).mapNotNull { it.value.crop }
            pair.forEachIndexed { index, crop -> files.save("raw-${lens.id}-$index-${CROP}x$CROP.raw16", ImageMath.bytes(crop)) }
            buildJsonObject {
                put("supported", true)
                put("size", "$size")
                put("black", Describe.value(levels.black))
                put("white", levels.white)
                stream.cadence.toJson().forEach { (name, value) -> put(name, value) }
                put("delayMs", stream.delayMs(info))
                put("levels", stream.frames.lastOrNull()?.value?.stats?.toJson() ?: JsonObject(emptyMap()))
                if (pair.size == 2) put("noise", rawNoise(pair[0], pair[1]).rounded(2))
                put("noiseModel", Describe.value(stream.result?.get(CaptureResult.SENSOR_NOISE_PROFILE)))
                put("neutral", Describe.value(stream.result?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)))
                put("shading", Describe.value(stream.result?.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP)?.toString()?.take(SHADING_TEXT)))
                put("exposureNs", stream.result?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
                put("iso", stream.result?.get(CaptureResult.SENSOR_SENSITIVITY))
                putJsonObject("ring") {
                    put("held", ring.held)
                    ring.cadence.toJson().forEach { (name, value) -> put(name, value) }
                }
            }
        }
    }

    private class Stream(val frames: List<FrameTap.Frame<RawFrame>>, val held: Int, val result: TotalCaptureResult?) {
        val cadence = Cadence.of(frames.map { it.timestamp })

        /** Temps entre l'exposition et l'arrivée de l'image dans l'app ; connu seulement si les deux horloges sont la même. */
        fun delayMs(info: CameraCharacteristics): Double? {
            if (!hasSameClock(info) || frames.isEmpty()) return null
            val delays = frames.map { it.arrivedNs - it.timestamp }.sorted()
            return (delays[delays.size / 2] / NANOS_PER_MILLI).rounded(1)
        }
    }

    private suspend fun streamOnce(camera: LabCamera, size: Size, count: Int, hold: Int, measure: (Image) -> RawFrame): Stream {
        val preview = camera.tap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), measure = { })
        val raw = camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = hold + SPARE, hold = hold, measure = measure)
        val session = camera.session(listOf(preview.surface, raw.surface))
        val request = camera.request(listOf(preview.surface, raw.surface)) {
            Outputs.rate(camera.info, FPS)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        }
        val results = session.repeat(request).take(count + WARM_UP, STREAM_MS).results
        return Stream(raw.drain().drop(WARM_UP), raw.mostHeld.get(), results.lastOrNull())
    }

    /**
     * Rafale RAW à expositions différentes, vérifiée sur les pixels et pas seulement sur ce que le téléphone déclare :
     * sur un modèle précédent, il rendait une image déjà en mémoire en annonçant les réglages demandés.
     */
    suspend fun bracket(lens: Lens, progress: ProbeProgress): JsonObject {
        val info = lab.characteristics(lens.id)
        val size = rawSize(info) ?: return buildJsonObject { put("supported", false) }
        val levels = SensorLevels.of(info)
        return lab.withCamera(lens.id) { camera ->
            val preview = camera.previewTap()
            val raw = camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = BURST_IMAGES) { ImageMath.raw(it, levels) }
            val session = camera.session(listOf(preview.surface, raw.surface))
            val base = Bench(camera, session, preview).converge()
            val burst = RawBurst(camera, session, raw, base)
            buildJsonObject {
                put("preview", burst.steps(CameraDevice.TEMPLATE_PREVIEW))
                put("still", burst.steps(CameraDevice.TEMPLATE_STILL_CAPTURE))
                put("burst", burst.fast(progress))
                put("instant", burst.instant())
            }
        }
    }

    private class RawBurst(
        private val camera: LabCamera,
        private val session: LabSession,
        private val raw: FrameTap<RawStats>,
        base: TotalCaptureResult,
    ) {
        private val times = camera.info.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        private val iso = base.get(CaptureResult.SENSOR_SENSITIVITY) ?: DEFAULT_ISO

        // Deux fois plus sombre que l'exposition automatique : aucun pixel ne doit saturer, sinon la comparaison est faussée.
        private val exposure = (base.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: DEFAULT_EXPOSURE_NS) / 2

        private fun manual(template: Int, nanos: Long, vararg targets: Surface) = camera.request(targets.toList(), template) {
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, nanos)
            set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(nanos, FRAME_NS))
        }

        suspend fun steps(template: Int): JsonObject {
            raw.drain()
            val asked = DIVISORS.map { times?.clamp(exposure / it) ?: (exposure / it) }
            val results = session.burst(asked.map { manual(template, it, raw.surface) }).results
            val frames = raw.frames.take(asked.size, FRAME_MS).associateBy { it.timestamp }
            val levels = results.map { result -> result.timestamp?.let(frames::get)?.value?.mean }
            val brightest = levels.firstOrNull()
            val ratios = levels.map { level -> if (level == null || brightest == null || brightest <= 0) null else level / brightest }
            return buildJsonObject {
                putJsonArray("steps") {
                    asked.forEachIndexed { index, nanos ->
                        addJsonObject {
                            put("askedNs", nanos)
                            put("reportedNs", results.getOrNull(index)?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
                            put("level", levels.getOrNull(index)?.rounded(1))
                            put("ratio", ratios.getOrNull(index)?.rounded(3))
                        }
                    }
                }
                put("exact", ratios.size == asked.size && ratios.withIndex().all { (index, ratio) -> isExpected(ratio, asked[index].toDouble() / asked[0]) })
            }
        }

        private fun isExpected(ratio: Double?, expected: Double) = ratio != null && abs(ratio - expected) <= expected * TOLERANCE

        suspend fun fast(progress: ProbeProgress): JsonObject {
            raw.drain()
            val nanos = times?.clamp(exposure) ?: exposure
            val requests = List(BURST) { manual(CameraDevice.TEMPLATE_PREVIEW, nanos, raw.surface) }
            session.burst(requests)
            val frames = raw.frames.take(BURST, FRAME_MS)
            progress.step(frames.size, BURST)
            return Cadence.of(frames.map { it.timestamp }).toJson()
        }

        /** Écart entre l'appui et l'image rendue. Négatif : le téléphone a rendu une image déjà prise (zero shutter lag). */
        suspend fun instant(): JsonObject = buildJsonObject {
            put("sameClock", hasSameClock(camera.info))
            put("offered", camera.info.availableCaptureRequestKeys.contains(CaptureRequest.CONTROL_ENABLE_ZSL))
            val request = camera.request(listOf(raw.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
                set(CaptureRequest.CONTROL_ENABLE_ZSL, true)
            }
            val pressed = SystemClock.elapsedRealtimeNanos()
            val shot = session.capture(request)
            val taken = shot.result?.timestamp ?: throw CameraFailure("photo", shot.failure ?: "sans horodatage")
            put("lagMs", ((taken - pressed) / NANOS_PER_MILLI).rounded(1))
        }
    }

    companion object {
        private const val FPS = 30
        private const val STREAM_FRAMES = 75
        private const val RING_FRAMES = 60
        private const val RING = 10
        private const val SPARE = 3
        private const val WARM_UP = 5
        private const val STREAM_MS = 9_000L
        private const val FRAME_MS = 6_000L
        private const val CROP = 512
        private const val SHADING_TEXT = 200
        private const val BURST = 15
        private const val BURST_IMAGES = 8
        private const val TOLERANCE = 0.25
        private const val FRAME_NS = 33_333_333L
        private const val DEFAULT_ISO = 100
        private const val DEFAULT_EXPOSURE_NS = 10_000_000L
        private const val NANOS_PER_MILLI = 1e6
        private val DIVISORS = listOf(1L, 2L, 4L)

        /** Les horodatages du capteur suivent-ils la même horloge que l'app ? Sinon, un délai entre les deux n'a pas de sens. */
        private fun hasSameClock(info: CameraCharacteristics) =
            info.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME

        fun rawSize(info: CameraCharacteristics): Size? = Outputs.largest(info, ImageFormat.RAW_SENSOR)
    }
}

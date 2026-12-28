package be.elbejjati.camera.diagnostic.probes

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Look
import be.elbejjati.camera.diagnostic.camera.VendorTags
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.flag
import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/** Pose, ISO et distance de mise au point réglés à la main : ce que l'objectif tient vraiment. */
class ManualProbe(private val lab: CameraLab) {

    suspend fun measure(lens: Lens, progress: ProbeProgress): JsonObject = onBench(lens) { camera, session, tap ->
        val base = Bench(camera, session, tap).converge()
        val shots = ManualShots(camera, session, tap, base)
        buildJsonObject {
            put("exposure", shots.exposures(progress))
            put("iso", shots.sensitivities())
            put("focus", focus(camera, session, tap))
        }
    }

    private suspend fun <T> onBench(lens: Lens, block: suspend (LabCamera, LabSession, FrameTap<Look>) -> T): T =
        lab.withCamera(lens.id) { camera ->
            val tap = camera.previewTap()
            block(camera, camera.session(listOf(tap.surface)), tap)
        }

    private class ManualShots(
        private val camera: LabCamera,
        private val session: LabSession,
        private val tap: FrameTap<Look>,
        base: TotalCaptureResult,
    ) {
        private val times = camera.info.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        private val isos = camera.info.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)

        // Lumière de la scène : pose × ISO de l'exposition automatique, à garder constante d'un essai à l'autre.
        private val light = (base.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L).toDouble() * (base.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0)

        suspend fun exposures(progress: ProbeProgress): JsonObject {
            val range = times ?: return buildJsonObject { put("supported", false) }
            val ladder = (LADDER_NS.filter { it in range } + range.upper.coerceAtMost(LONGEST_NS)).distinct().sorted()
            val steps = ladder.mapIndexed { index, nanos ->
                progress.step(index, ladder.size)
                step(nanos, balanced(nanos))
            }
            return buildJsonObject {
                put("declared", Describe.value(range))
                put("steps", JsonArray(steps))
                put("longestNs", steps.filter { it.flag("honoured") == true }.maxOfOrNull { it.number("gotNs") ?: 0.0 } ?: 0.0)
                put("shortestNs", steps.filter { it.flag("honoured") == true }.minOfOrNull { it.number("gotNs") ?: 0.0 } ?: 0.0)
            }
        }

        private fun balanced(nanos: Long): Int {
            val wanted = (light / nanos).toInt()
            return isos?.clamp(wanted) ?: wanted
        }

        suspend fun step(nanos: Long, iso: Int): JsonObject {
            tap.drain()
            val start = SystemClock.elapsedRealtime()
            val shot = session.capture(manual(nanos, iso), timeoutMs = nanos / NANOS_PER_MILLI + LabSession.SHOT_MS)
            val wall = SystemClock.elapsedRealtime() - start
            val got = shot.result?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val luma = shot.result?.timestamp?.let { tap.at(it, IMAGE_MS) }?.value?.stats?.luma
            // Une vraie pose d'une seconde prend au moins une seconde : le chronomètre confirme ce que le téléphone déclare.
            val waited = wall >= nanos / NANOS_PER_MILLI * WALL_SHARE
            return buildJsonObject {
                put("askedNs", nanos)
                put("gotNs", got)
                put("iso", shot.result?.get(CaptureResult.SENSOR_SENSITIVITY))
                put("wallMs", wall)
                put("luma", luma?.rounded(1))
                put("honoured", got != null && isClose(got.toDouble(), nanos.toDouble()) && waited)
                put("error", shot.failure)
            }
        }

        private fun manual(nanos: Long, iso: Int) = camera.request(listOf(tap.surface), CameraDevice.TEMPLATE_PREVIEW) {
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, nanos)
            set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(nanos, FRAME_NS))
        }

        /** Le même temps de pose aux ISO extrêmes : l'image doit s'éclaircir. */
        suspend fun sensitivities(): JsonObject {
            val range = isos ?: return buildJsonObject { put("supported", false) }
            val nanos = times?.clamp((light / range.upper).toLong()) ?: return buildJsonObject { put("supported", false) }
            val steps = listOf(range.lower, range.upper).map { step(nanos, it) }
            return buildJsonObject {
                put("declared", Describe.value(range))
                put("analogMax", camera.info.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY))
                put("boost", Describe.value(camera.info.get(CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE)))
                put("steps", JsonArray(steps))
                put("works", (steps.last().number("luma") ?: 0.0) > (steps.first().number("luma") ?: 0.0) + LUMA_MARGIN)
            }
        }
    }

    private suspend fun focus(camera: LabCamera, session: LabSession, tap: FrameTap<Look>): JsonObject {
        val nearest = camera.info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        if (nearest <= 0f) return buildJsonObject { put("fixed", true) }
        val bench = Bench(camera, session, tap)
        suspend fun at(diopters: Float) = bench.sample(settle = FOCUS_SETTLE) {
            set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        }.stats.sharpness to bench.last?.get(CaptureResult.LENS_FOCUS_DISTANCE)

        val (nearSharpness, nearReached) = at(nearest)
        val (farSharpness, farReached) = at(0f)
        return buildJsonObject {
            put("fixed", false)
            put("nearestDiopters", nearest)
            put("nearestCm", (CM_PER_METRE / nearest).rounded(1))
            put("nearReached", nearReached)
            put("farReached", farReached)
            put("nearSharpness", nearSharpness.rounded(1))
            put("farSharpness", farSharpness.rounded(1))
            put("honoured", nearReached != null && isClose(nearReached.toDouble(), nearest.toDouble()))
            put("autofocus", autofocus(camera, session, tap))
        }
    }

    /** Temps de mise au point sur demande, comme à la demi-course de la touche photo. */
    private suspend fun autofocus(camera: LabCamera, session: LabSession, tap: FrameTap<Look>): JsonObject {
        val request = camera.request(listOf(tap.surface)) {
            set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
        }
        val trigger = camera.request(listOf(tap.surface)) {
            set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
        }
        val shots = session.repeat(request)
        shots.take(FOCUS_SETTLE, FOCUS_MS)
        val start = SystemClock.elapsedRealtime()
        session.capture(trigger)
        var state: Int? = null
        while (state !in FOCUS_ENDED && SystemClock.elapsedRealtime() - start < FOCUS_MS) {
            state = shots.take(1, FOCUS_MS).results.firstOrNull()?.get(CaptureResult.CONTROL_AF_STATE) ?: break
        }
        return buildJsonObject {
            put("locked", state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED)
            put("state", state)
            put("ms", SystemClock.elapsedRealtime() - start)
        }
    }

    /**
     * Poses plus longues que la limite annoncée, avec les commandes privées puis avec celles d'Android. Le téléphone peut
     * refuser en coupant la caméra : ce test passe donc parmi les derniers, et vérifie qu'elle revient.
     */
    suspend fun beyond(lens: Lens): JsonObject {
        val declared = lab.characteristics(lens.id).get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.upper ?: 0L
        val attempts = ArrayList<JsonObject>()
        for (vendor in listOf(true, false)) {
            for (nanos in BEYOND_NS.filter { it > declared }) {
                val attempt = attempt(lens, nanos, vendor)
                attempts += attempt
                if (attempt.flag("honoured") != true) break
            }
        }
        return buildJsonObject {
            put("declaredNs", declared)
            put("attempts", JsonArray(attempts))
            put("honouredNs", attempts.filter { it.flag("honoured") == true }.maxOfOrNull { it.number("askedNs") ?: 0.0 } ?: 0.0)
        }
    }

    private suspend fun attempt(lens: Lens, nanos: Long, vendor: Boolean): JsonObject = buildJsonObject {
        put("askedNs", nanos)
        put("way", if (vendor) "vendor" else "android")
        try {
            onBench(lens) { camera, session, tap ->
                val base = Bench(camera, session, tap).converge()
                val result = if (vendor) {
                    vendorExposure(camera, session, tap, nanos)
                } else {
                    val lowest = camera.info.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.lower ?: 100
                    ManualShots(camera, session, tap, base).step(nanos, lowest)
                }
                result.forEach { (name, value) -> put(name, value) }
            }
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            currentCoroutineContext().ensureActive()
            put("honoured", false)
            put("crash", ProbeRunner.describe(failure))
            put("recoveryMs", lab.awaitRecovery(lens.id))
        }
    }

    private suspend fun vendorExposure(camera: LabCamera, session: LabSession, tap: FrameTap<Look>, nanos: Long): JsonObject {
        val tags = VendorTags(camera.info)
        val request = camera.request(listOf(tap.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
            tags.trySet(this, "control.usecase", 1.0)
            tags.trySet(this, "control.aeMode", SHUTTER_PRIORITY)
            tags.trySet(this, "control.exposureTimeLimit", nanos.toDouble())
            tags.trySet(this, "sensor.exposureTimeHint", nanos.toDouble())
        }
        // Si la pose est tenue, chaque image du viseur la dure aussi : ses résultats suffisent. Sinon le viseur reste rapide
        // et une photo tranche.
        val waitMs = nanos / NANOS_PER_MILLI * LONG_FRAMES + LONG_MS
        val seen = session.repeat(request).take(LONG_FRAMES, waitMs).results
        val inViewfinder = seen.mapNotNull { it.get(CaptureResult.SENSOR_EXPOSURE_TIME) }.maxOrNull()
        val gap = seen.mapNotNull { it.timestamp }.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0L
        if (inViewfinder != null && isClose(inViewfinder.toDouble(), nanos.toDouble())) {
            return buildJsonObject {
                put("gotNs", inViewfinder)
                put("frameGapNs", gap)
                put("honoured", gap >= nanos * WALL_SHARE)
            }
        }
        val start = SystemClock.elapsedRealtime()
        val shot = session.capture(request, timeoutMs = nanos / NANOS_PER_MILLI + LabSession.SHOT_MS)
        val wall = SystemClock.elapsedRealtime() - start
        val got = shot.result?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        return buildJsonObject {
            put("viewfinderNs", inViewfinder)
            put("gotNs", got)
            put("wallMs", wall)
            put("honoured", got != null && isClose(got.toDouble(), nanos.toDouble()) && wall >= nanos / NANOS_PER_MILLI * WALL_SHARE)
            put("error", shot.failure)
        }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val FRAME_NS = 33_333_333L

        /** Au-delà, la réponse est connue et l'attente ne servirait à rien. */
        const val LONGEST_NS = 30_000_000_000L
        const val WALL_SHARE = 0.9
        const val IMAGE_MS = 1_500L
        const val LUMA_MARGIN = 10.0
        const val CM_PER_METRE = 100.0
        const val FOCUS_SETTLE = 18
        const val FOCUS_MS = 4_000L
        const val SHUTTER_PRIORITY = 9.0
        const val LONG_FRAMES = 4
        const val LONG_MS = 4_000L
        const val TOLERANCE = 0.1

        fun isClose(got: Double, asked: Double) = abs(got - asked) <= asked * TOLERANCE

        val FOCUS_ENDED = setOf(
            CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
            CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
        )

        fun perSecond(value: Int) = 1_000_000_000L / value

        val LADDER_NS = listOf(perSecond(8000), perSecond(1000), perSecond(100), perSecond(10), perSecond(4), perSecond(2), perSecond(1), 4_000_000_000L)
        val BEYOND_NS = listOf(4_000_000_000L, 15_000_000_000L)
    }
}

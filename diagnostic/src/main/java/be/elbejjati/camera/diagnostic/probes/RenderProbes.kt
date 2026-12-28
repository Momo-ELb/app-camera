package be.elbejjati.camera.diagnostic.probes

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.Trial
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/** Réglages que le téléphone gère seul par défaut : bruit, netteté, courbe, couleur, exposition semi-automatique. */
class RenderProbes(private val lab: CameraLab) {

    /** Ce qui reste fixe pendant les essais. */
    private enum class Hold { NOTHING, LOCKED, NOISY }

    /** Bruit et netteté se jugent en pleine résolution ; la caméra garde sinon une version réduite, déjà lissée. */
    private suspend fun <T> onBench(
        lens: Lens,
        width: Int,
        hold: Hold,
        ratio: Double = PHOTO_RATIO,
        block: suspend (LabCamera, Bench) -> T,
    ): T =
        lab.withCamera(lens.id) { camera ->
            val tap = camera.previewTap(Bench.previewSize(camera.info, width, ratio))
            val session = camera.session(listOf(tap.surface))
            val scene = Bench(camera, session, tap).converge()
            val bench = when (hold) {
                Hold.NOTHING -> Bench(camera, session, tap)
                Hold.LOCKED -> Bench(camera, session, tap) { lock(scene) }
                Hold.NOISY -> Bench(camera, session, tap) { noisy(camera.info, scene) }
            }
            bench.converge()
            block(camera, bench)
        }

    /** Exposition, couleur et focus figés : sinon la caméra compenserait le réglage qu'on essaie, ou l'image deviendrait floue. */
    private fun CaptureRequest.Builder.lock(scene: CaptureResult) {
        set(CaptureRequest.CONTROL_AE_LOCK, true)
        set(CaptureRequest.CONTROL_AWB_LOCK, true)
        scene.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { distance ->
            set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            set(CaptureRequest.LENS_FOCUS_DISTANCE, distance)
        }
    }

    /** Même luminosité, mais à l'ISO le plus haut : sans bruit dans l'image, on ne verrait pas ce que fait la noise reduction. */
    private fun CaptureRequest.Builder.noisy(info: CameraCharacteristics, scene: CaptureResult) {
        lock(scene)
        val iso = info.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.upper ?: return
        val times = info.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: return
        val light = (scene.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return).toDouble() * (scene.get(CaptureResult.SENSOR_SENSITIVITY) ?: return)
        set(CaptureRequest.CONTROL_AE_LOCK, false)
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_SENSITIVITY, iso)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, times.clamp((light / iso).toLong()))
    }

    suspend fun render(lens: Lens, progress: ProbeProgress): JsonObject {
        val info = lab.characteristics(lens.id)
        return buildJsonObject {
            onBench(lens, FULL_WIDTH, Hold.NOISY) { camera, bench ->
                noiseAndEdge(camera, bench)
                progress.step(1, STAGES)
                put("others", others(info, bench))
            }
            progress.step(2, STAGES)
            tonemap(lens, info)
            progress.step(3, STAGES)
            put("whiteBalance", whiteBalance(lens, info))
            progress.step(4, STAGES)
            onBench(lens, PREVIEW_WIDTH, Hold.NOTHING) { _, bench ->
                put("antiFlicker", antiFlicker(info, bench))
                put("priority", priority(info, bench))
            }
        }
    }

    /**
     * Essai d'un réglage que le téléphone garde quand on cesse de le demander. C'est le cas de la tone curve et de la white
     * balance sur le Xperia 1 VIII : revenir à la normale dans la même session est impossible. Chaque essai a donc la
     * sienne, et n'est comparé qu'à ce qui le précède.
     */
    private suspend fun isolated(
        lens: Lens,
        label: String,
        honoured: (TotalCaptureResult) -> Boolean,
        configure: CaptureRequest.Builder.() -> Unit,
    ): Trial = Trial.confirmed(label) { onBench(lens, PREVIEW_WIDTH, Hold.LOCKED) { _, bench -> bench.oneWay(honoured, configure) } }

    private suspend fun JsonObjectBuilder.noiseAndEdge(camera: LabCamera, bench: Bench) {
        val noise = Outputs.modes(camera.info, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            .map { bench.mode("$it", CaptureRequest.NOISE_REDUCTION_MODE, CaptureResult.NOISE_REDUCTION_MODE, it) }
        put("noiseReduction", noise.any { it.honoured && ("noise" in it.effect || "sharpness" in it.effect) })
        put("noiseReductionModes", noise.toJson())
        val edge = Outputs.modes(camera.info, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
            .map { bench.mode("$it", CaptureRequest.EDGE_MODE, CaptureResult.EDGE_MODE, it) }
        put("edge", edge.any { it.honoured && "sharpness" in it.effect })
        put("edgeModes", edge.toJson())
    }

    private suspend fun JsonObjectBuilder.tonemap(lens: Lens, info: CameraCharacteristics) {
        val modes = Outputs.modes(info, CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
        val trials = ArrayList<Trial>()
        if (CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE in modes) {
            trials += isolated(lens, "courbe", tonemapIs(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)) {
                set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
                set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(LINEAR, LINEAR, LINEAR))
            }
        }
        if (CameraMetadata.TONEMAP_MODE_GAMMA_VALUE in modes) {
            trials += isolated(lens, "gamma", tonemapIs(CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)) {
                set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)
                set(CaptureRequest.TONEMAP_GAMMA, 1f)
            }
        }
        put("tonemap", trials.any { it.honoured && ("luma" in it.effect || "contrast" in it.effect) })
        put("tonemapModes", Describe.value(modes))
        put("tonemapPoints", info.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS))
        put("tonemapTrials", trials.toJson())
    }

    private fun tonemapIs(mode: Int): (CaptureResult) -> Boolean = { it.get(CaptureResult.TONEMAP_MODE) == mode }

    private suspend fun whiteBalance(lens: Lens, info: CameraCharacteristics): JsonObject {
        val range = info.get(CameraCharacteristics.COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE)
        val modes = Outputs.modes(info, CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES)
        val gains = listOf(RggbChannelVector(3f, 1f, 1f, 1.2f), RggbChannelVector(1.2f, 1f, 1f, 3f)).map { value ->
            isolated(lens, "$value", { isClose(it.get(CaptureResult.COLOR_CORRECTION_GAINS), value) }) {
                manualColor(CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, IDENTITY)
                set(CaptureRequest.COLOR_CORRECTION_GAINS, value)
            }
        }
        val kelvin = if (range != null && CameraMetadata.COLOR_CORRECTION_MODE_CCT in modes) {
            listOf(range.clamp(WARM_K), range.clamp(COLD_K)).map { value ->
                isolated(lens, "$value K", { it.get(CaptureResult.COLOR_CORRECTION_COLOR_TEMPERATURE) == value }) {
                    manualColor(CameraMetadata.COLOR_CORRECTION_MODE_CCT)
                    set(CaptureRequest.COLOR_CORRECTION_COLOR_TEMPERATURE, value)
                    set(CaptureRequest.COLOR_CORRECTION_COLOR_TINT, 0)
                }
            }
        } else {
            emptyList()
        }
        return buildJsonObject {
            put("kelvin", kelvin.isNotEmpty() && kelvin.all { it.honoured } && kelvin.any { it.changesColor() })
            put("minKelvin", range?.lower)
            put("maxKelvin", range?.upper)
            put("gains", gains.any { it.changesColor() })
            put("kelvinTrials", kelvin.toJson())
            put("gainTrials", gains.toJson())
        }
    }

    private fun CaptureRequest.Builder.manualColor(mode: Int) {
        set(CaptureRequest.CONTROL_AWB_LOCK, false)
        set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
        set(CaptureRequest.COLOR_CORRECTION_MODE, mode)
    }

    private fun Trial.changesColor() = "blue" in effect || "red" in effect

    private fun isClose(got: RggbChannelVector?, asked: RggbChannelVector) =
        got != null && abs(got.red - asked.red) < GAIN_MARGIN && abs(got.blue - asked.blue) < GAIN_MARGIN

    /** Corrections moins visibles : on note seulement ce que le téléphone dit en faire. */
    private suspend fun others(info: CameraCharacteristics, bench: Bench): JsonArray {
        val shading = Outputs.modes(info, CameraCharacteristics.SHADING_AVAILABLE_MODES)
            .map { bench.mode("shading $it", CaptureRequest.SHADING_MODE, CaptureResult.SHADING_MODE, it) }
        val hotPixels = Outputs.modes(info, CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES)
            .map { bench.mode("hotPixel $it", CaptureRequest.HOT_PIXEL_MODE, CaptureResult.HOT_PIXEL_MODE, it) }
        return (shading + hotPixels).toJson()
    }

    private suspend fun antiFlicker(info: CameraCharacteristics, bench: Bench): JsonObject {
        val modes = Outputs.modes(info, CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
        suspend fun works(mode: Int) = mode in modes &&
            bench.mode("$mode", CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureResult.CONTROL_AE_ANTIBANDING_MODE, mode).honoured

        val hz50 = works(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ)
        val hz60 = works(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ)
        return buildJsonObject {
            put("modes", Describe.value(modes))
            put("hz50", hz50)
            put("hz60", hz60)
            put("sceneFlicker", bench.last?.get(CaptureResult.STATISTICS_SCENE_FLICKER))
        }
    }

    /** Exposition semi-automatique d'Android 16 : on fixe l'ISO ou la vitesse, la caméra règle le reste. */
    private suspend fun priority(info: CameraCharacteristics, bench: Bench): JsonObject {
        val modes = Outputs.modes(info, CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES)
        val trials = ArrayList<Trial>()
        val iso = info.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.clamp(PRIORITY_ISO)
        if (iso != null && CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_SENSITIVITY_PRIORITY in modes) {
            trials += bench.trial("iso", Bench.SETTLE_EXPOSURE, { isClose(it.get(CaptureResult.SENSOR_SENSITIVITY), iso) }) {
                set(CaptureRequest.CONTROL_AE_PRIORITY_MODE, CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_SENSITIVITY_PRIORITY)
                set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            }
        }
        if (CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY in modes) {
            trials += bench.trial("shutter", Bench.SETTLE_EXPOSURE, { isClose(it.get(CaptureResult.SENSOR_EXPOSURE_TIME), PRIORITY_NS) }) {
                set(CaptureRequest.CONTROL_AE_PRIORITY_MODE, CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, PRIORITY_NS)
            }
        }
        return buildJsonObject {
            put("modes", Describe.value(modes))
            put("iso", trials.any { it.label == "iso" && it.honoured })
            put("shutter", trials.any { it.label == "shutter" && it.honoured })
            put("trials", trials.toJson())
        }
    }

    private fun isClose(got: Number?, asked: Number) =
        got != null && abs(got.toDouble() - asked.toDouble()) <= asked.toDouble() * PRIORITY_TOLERANCE

    suspend fun lensCorrection(lens: Lens): JsonObject = onBench(lens, PREVIEW_WIDTH, Hold.LOCKED) { camera, bench ->
        val modes = Outputs.modes(camera.info, CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)
        val trials = modes.map {
            bench.mode("$it", CaptureRequest.DISTORTION_CORRECTION_MODE, CaptureResult.DISTORTION_CORRECTION_MODE, it)
        }
        buildJsonObject {
            put("model", Describe.value(camera.info.get(CameraCharacteristics.LENS_DISTORTION)))
            put("modes", trials.toJson())
        }
    }

    suspend fun stabilization(lens: Lens): JsonObject = onBench(lens, VIDEO_WIDTH, Hold.LOCKED, ratio = VIDEO_RATIO) { camera, bench ->
        val modes = Outputs.modes(camera.info, CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        val trials = modes.filter { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF }.map {
            bench.mode("$it", CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE, it)
        }
        buildJsonObject {
            put("optical", Describe.value(camera.info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)))
            put("opticalData", Describe.value(camera.info.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES)))
            put("modes", trials.toJson())
        }
    }

    /** Puissance de la lampe : on compare la lumière reçue aux niveaux 1, moyen et maximal. */
    suspend fun torch(lens: Lens): JsonObject = onBench(lens, PREVIEW_WIDTH, Hold.LOCKED) { camera, bench ->
        val highest = camera.info.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL) ?: 0
        val levels = if (highest > 1) listOf(1, highest / 2, highest).distinct() else emptyList()
        val steps = levels.map { level ->
            val sample = bench.sample(settle = TORCH_SETTLE) {
                set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
                set(CaptureRequest.FLASH_STRENGTH_LEVEL, level)
            }
            buildJsonObject {
                put("level", level)
                put("applied", bench.last?.get(CaptureResult.FLASH_STRENGTH_LEVEL))
                put("luma", sample.stats.luma.rounded(1))
            }
        }
        val brightness = steps.mapNotNull { it.number("luma") }
        buildJsonObject {
            put("maxLevel", highest)
            put("maxFlashLevel", camera.info.get(CameraCharacteristics.FLASH_SINGLE_STRENGTH_MAX_LEVEL))
            put("dark", bench.reference().stats.luma.rounded(1))
            put("steps", JsonArray(steps))
            put("changes", brightness.size > 1 && brightness.last() > brightness.first() + TORCH_MARGIN)
        }
    }

    private suspend fun Bench.mode(label: String, key: CaptureRequest.Key<Int>, echo: CaptureResult.Key<Int>, value: Int) =
        trial(label, honoured = { it.get(echo) == value }) { set(key, value) }

    private fun List<Trial>.toJson() = JsonArray(map { it.toJson() })

    private companion object {
        const val FULL_WIDTH = 4000
        const val PREVIEW_WIDTH = 1440
        const val VIDEO_WIDTH = 1920
        const val PHOTO_RATIO = 4.0 / 3
        const val VIDEO_RATIO = 16.0 / 9
        const val STAGES = 4
        const val WARM_K = 2800
        const val COLD_K = 8000
        const val GAIN_MARGIN = 0.1f
        const val PRIORITY_ISO = 400
        const val PRIORITY_NS = 2_000_000L
        const val PRIORITY_TOLERANCE = 0.1
        const val TORCH_SETTLE = 12
        const val TORCH_MARGIN = 3.0

        /** Courbe droite : sans la courbe habituelle, l'image s'assombrit nettement. */
        val LINEAR = floatArrayOf(0f, 0f, 1f, 1f)
        val IDENTITY = ColorSpaceTransform(intArrayOf(1, 1, 0, 1, 0, 1, 0, 1, 1, 1, 0, 1, 0, 1, 0, 1, 1, 1))
    }
}

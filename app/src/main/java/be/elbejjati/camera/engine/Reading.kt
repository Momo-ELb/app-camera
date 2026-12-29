package be.elbejjati.camera.engine

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.TonemapCurve
import be.elbejjati.camera.model.Pose
import be.elbejjati.camera.model.ToneCurve
import kotlin.math.ln
import kotlin.math.roundToInt

/** Ce que la caméra dit d'une image du viseur. */
class Reading(val frame: Long, private val result: CaptureResult, private val focuses: Boolean) {
    private val focus: Int? = result[CaptureResult.CONTROL_AF_STATE]
    private val metering: Int? = result[CaptureResult.CONTROL_AE_STATE]

    val timestamp: Long? get() = result[CaptureResult.SENSOR_TIMESTAMP]
    val exposureNs: Long? get() = result[CaptureResult.SENSOR_EXPOSURE_TIME]
    val iso: Int? get() = result[CaptureResult.SENSOR_SENSITIVITY]
    val aperture: Float? get() = result[CaptureResult.LENS_APERTURE]
    val focalMm: Float? get() = result[CaptureResult.LENS_FOCAL_LENGTH]
    val lens: String? get() = result[CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID]
    val distance: Float? get() = result[CaptureResult.LENS_FOCUS_DISTANCE]
    val zoom: Float get() = result[CaptureResult.CONTROL_ZOOM_RATIO] ?: 1f

    val pose: Pose?
        get() {
            val nanos = exposureNs?.takeIf { it > 0 } ?: return null
            return Pose(nanos, iso?.takeIf { it > 0 } ?: return null)
        }

    /** Image prise pour une photo : elle ne montre pas ce que montre le viseur. */
    val apart: Boolean get() = result.request.tag != null

    /** La courbe de tons que le téléphone a donnée à cette image, ou null s'il n'en dit rien d'utilisable. */
    val tones: ToneCurve? by lazy {
        result[CaptureResult.TONEMAP_CURVE]?.let { curve -> ToneCurve.of(COLORED.map { color -> FloatArray(2 * curve.getPointCount(color)).also { curve.copyColorCurve(color, it, 0) } }) }
    }

    /** Pose courte, prise pour les hautes lumières. */
    val brief: Boolean get() = result.request.tag == Requests.BRIEF

    /** Photo au flash. */
    val lit: Boolean get() = result.request.tag == Requests.LIT

    /**
     * Couleurs de la scène selon le téléphone : trois gains, celui du vert valant 1, puis la matrice du capteur vers le sRGB, ligne
     * par ligne.
     */
    val colors: FloatArray?
        get() {
            val gains = result[CaptureResult.COLOR_CORRECTION_GAINS] ?: return null
            val matrix = result[CaptureResult.COLOR_CORRECTION_TRANSFORM] ?: return null
            val green = (gains.greenEven + gains.greenOdd) / 2
            if (green <= 0 || gains.red <= 0 || gains.blue <= 0) return null
            return FloatArray(COLORS) { index ->
                when (index) {
                    0 -> gains.red / green
                    1 -> 1f
                    2 -> gains.blue / green
                    else -> matrix.getElement((index - CHANNELS) % CHANNELS, (index - CHANNELS) / CHANNELS).toFloat()
                }
            }
        }

    val sharpness: Sharpness
        get() = when {
            !focuses -> Sharpness.FIXED
            focus == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED || focus == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED -> Sharpness.SHARP
            focus == CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED || focus == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ->
                Sharpness.BLURRED
            else -> Sharpness.SEARCHING
        }

    /** Le focus demandé au toucher a rendu sa réponse, bonne ou mauvaise. */
    val focusLocked: Boolean
        get() = focus == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED || focus == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED

    /** En flash automatique, le téléphone trouve la scène trop sombre. Null s'il n'en dit rien. */
    val needsFlash: Boolean? get() = metering?.let { it == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED }

    val measuringFlash: Boolean get() = metering == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE

    /** L'exposition ne bouge plus. Une caméra qui n'en dit rien est crue stable. */
    val exposed: Boolean
        get() = metering == null || metering == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
            metering == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED || metering == CameraMetadata.CONTROL_AE_STATE_LOCKED

    /** Lumière de la scène en EV à 100 ISO, au demi près : assez pour savoir s'il fait sombre. */
    val brightness: Float?
        get() {
            val seconds = (exposureNs ?: return null) / NANOS
            val sensitivity = iso ?: return null
            val stop = aperture ?: return null
            if (seconds <= 0 || sensitivity <= 0) return null
            return (log2(stop * stop / seconds * BASE_ISO / sensitivity) * HALVES).roundToInt() / HALVES.toFloat()
        }

    private fun log2(value: Double) = ln(value) / ln(2.0)

    private companion object {
        const val NANOS = 1e9
        const val BASE_ISO = 100.0
        const val HALVES = 2
        const val CHANNELS = 3
        const val COLORS = CHANNELS + CHANNELS * CHANNELS
        val COLORED = listOf(TonemapCurve.CHANNEL_RED, TonemapCurve.CHANNEL_GREEN, TonemapCurve.CHANNEL_BLUE)
    }
}

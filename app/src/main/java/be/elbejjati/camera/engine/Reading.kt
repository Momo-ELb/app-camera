package be.elbejjati.camera.engine

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureResult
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
    }
}

package be.elbejjati.camera.engine

import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.util.Size
import android.view.SurfaceHolder
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Focal
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.Pixels
import be.elbejjati.camera.model.Sizes

/** Ce qu'une caméra annonce, réduit à ce que l'app utilise. */
class CameraSpec(val id: String, private val info: CameraCharacteristics) {
    private val map = info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]

    val facing: Facing? = when (info[CameraCharacteristics.LENS_FACING]) {
        CameraMetadata.LENS_FACING_BACK -> Facing.BACK
        CameraMetadata.LENS_FACING_FRONT -> Facing.FRONT
        else -> null
    }
    val combined: Boolean = has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
    val parts: Set<String> get() = info.physicalCameraIds
    val zoom: ClosedFloatingPointRange<Float> = info[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.let { it.lower..it.upper } ?: 1f..1f
    val focal: Int
    val nearest: Float = info[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f
    val sensorOrientation: Int = info[CameraCharacteristics.SENSOR_ORIENTATION] ?: DEFAULT_ORIENTATION
    val hasFlash: Boolean = info[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true
    val array: Rect = info[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE] ?: Rect(0, 0, 1, 1)

    private val torchLevels: Int = info[CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL]?.takeIf { hasFlash } ?: 1
    private val focusModes = info[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.toSet().orEmpty()
    private val exposureModes = info[CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES]?.toSet().orEmpty()
    private val exposure = info[CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE] ?: Range(0, 0)

    val continuousFocus: Boolean = CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in focusModes
    val touchFocus: Boolean = CameraMetadata.CONTROL_AF_MODE_AUTO in focusModes
    val focusAreas: Boolean = (info[CameraCharacteristics.CONTROL_MAX_REGIONS_AF] ?: 0) > 0
    val exposureAreas: Boolean = (info[CameraCharacteristics.CONTROL_MAX_REGIONS_AE] ?: 0) > 0
    val exposureLock: Boolean = info[CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE] == true
    val autoFlash: Boolean = CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH in exposureModes
    val fullFlash: Boolean = CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH in exposureModes
    val steadyLens: Boolean = CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in
        info[CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION]?.toSet().orEmpty()
    val fineNoise: Boolean = CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY in
        info[CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES]?.toSet().orEmpty()
    val fineEdges: Boolean = CameraMetadata.EDGE_MODE_HIGH_QUALITY in
        info[CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES]?.toSet().orEmpty()
    private val sessionKeys: Set<CaptureRequest.Key<*>> = info.availableSessionKeys?.toSet().orEmpty()
    private val requestKeys: Set<CaptureRequest.Key<*>> = info.availableCaptureRequestKeys.toSet()

    /** La lampe a plusieurs puissances. */
    val torchStrength: Boolean = torchLevels > 1 && CaptureRequest.FLASH_STRENGTH_LEVEL in requestKeys

    /** Une image déjà en mémoire peut servir de photo : elle date de l'appui, pas d'après. */
    val instantPhoto: Boolean = CaptureRequest.CONTROL_ENABLE_ZSL in requestKeys

    /**
     * Cadence du viseur : 30 images par seconde, moins dans le noir pour y voir. Elle se donne à l'ouverture de la session et
     * n'en change plus : la changer en route fige le pilote du Xperia (docs/XPERIA-1-VIII.md).
     */
    val rate: Range<Int>? = info[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
        ?.filter { it.upper == PREVIEW_RATE }?.minByOrNull { if (it.lower < SLOWEST_RATE) PREVIEW_RATE else it.lower }
    val rateInSession: Boolean = CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE in sessionKeys

    init {
        val length = info[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: 0f
        val sensor = info[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]
        focal = Focal.equivalent(length, sensor?.width ?: 0f, sensor?.height ?: 0f).takeIf { it > 0 } ?: DEFAULT_FOCAL
    }

    private val photos = map?.getOutputSizes(ImageFormat.JPEG).pixels()
    private val frames = map?.getOutputSizes(ImageFormat.YUV_420_888).pixels()
    fun photoSize(format: Format): Size = photo(format).size()

    private fun photo(format: Format): Pixels = checkNotNull(Sizes.largest(photos, format) ?: photos.maxByOrNull { it.area })

    /** Taille des photos de rafale, ou null si la caméra ne rend pas d'images entières. */
    fun burstSize(format: Format): Size? = Sizes.largest(frames, format)?.size()

    val previewSize: Size = checkNotNull(Sizes.within(map?.getOutputSizes(SurfaceHolder::class.java).pixels(), PREVIEW_WIDTH)).size()
    val sightSize: Size? = Sizes.within(frames, SIGHT_WIDTH)?.size()

    fun has(capability: Int): Boolean = info[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]?.contains(capability) == true

    fun lens(role: LensRole) = Lens(id, role, focal, nearest, info[CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES]?.firstOrNull() ?: 0f)

    fun describe(facing: Facing, lenses: List<Lens>, single: Boolean = false) = CameraInfo(
        id = id,
        facing = facing,
        focal = focal,
        zoom = zoom,
        lenses = lenses,
        exposure = exposure.lower..exposure.upper,
        exposureStep = info[CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP]?.toFloat() ?: 0f,
        hasFlash = hasFlash,
        torchLevels = torchLevels,
        sensorOrientation = sensorOrientation,
        photos = Sizes.formats(photos).associateWith(::photo),
        preview = Pixels(previewSize.width, previewSize.height),
        single = single,
    )

    private fun Array<Size>?.pixels() = orEmpty().map { Pixels(it.width, it.height) }

    private fun Pixels.size() = Size(width, height)

    private companion object {
        const val DEFAULT_ORIENTATION = 90
        const val DEFAULT_FOCAL = 26
        const val PREVIEW_WIDTH = 1440
        const val PREVIEW_RATE = 30

        /** En dessous, le viseur traîne trop pour cadrer. */
        const val SLOWEST_RATE = 10

        /** Assez fin pour lire un QR code à bout de bras. */
        const val SIGHT_WIDTH = 960
    }
}

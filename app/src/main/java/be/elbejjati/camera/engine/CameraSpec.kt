package be.elbejjati.camera.engine

import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ColorSpaceTransform
import android.util.Range
import android.util.Size
import android.view.SurfaceHolder
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Focal
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.KnownLight
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.Matrix
import be.elbejjati.camera.model.Palette
import be.elbejjati.camera.model.Pixels
import be.elbejjati.camera.model.PoseLimits
import be.elbejjati.camera.model.RawSensor
import be.elbejjati.camera.model.Sizes
import be.elbejjati.camera.model.ViewCurve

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

    /** Le téléphone développe ses images avec la courbe que l'app lui donne : elle peut alors en retrouver la lumière. */
    private val takesCurve: Boolean = CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE in info[CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES]?.toSet().orEmpty() &&
        (info[CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS] ?: 0) >= ViewCurve.POINTS
    val noNoiseReduction: Boolean = CameraMetadata.NOISE_REDUCTION_MODE_OFF in
        info[CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES]?.toSet().orEmpty()
    val noEdges: Boolean = CameraMetadata.EDGE_MODE_OFF in info[CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES]?.toSet().orEmpty()
    private val sessionKeys: Set<CaptureRequest.Key<*>> = info.availableSessionKeys?.toSet().orEmpty()
    private val requestKeys: Set<CaptureRequest.Key<*>> = info.availableCaptureRequestKeys.toSet()

    /** La lampe a plusieurs puissances. */
    val torchStrength: Boolean = torchLevels > 1 && CaptureRequest.FLASH_STRENGTH_LEVEL in requestKeys

    /** On peut imposer la vitesse et laisser le téléphone régler l'ISO. */
    val shutterPriority: Boolean = CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY in
        info[CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES]?.toSet().orEmpty()

    val poses: PoseLimits = PoseLimits(
        nanos = info[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.let { it.lower..it.upper } ?: DEFAULT_NANOS,
        iso = info[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE]?.let { it.lower..it.upper } ?: DEFAULT_ISO,
    )

    /** Une image déjà en mémoire peut servir de photo : elle date de l'appui, pas d'après. */
    val instantPhoto: Boolean = CaptureRequest.CONTROL_ENABLE_ZSL in requestKeys

    /**
     * Cadence du viseur : 30 images par seconde, moins dans le noir pour y voir. Elle se donne à l'ouverture de la session et
     * n'en change plus : la changer en route fige le pilote du Xperia (docs/XPERIA-1-VIII.md).
     */
    val rate: Range<Int>? = info[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
        ?.filter { it.upper == PREVIEW_RATE }?.minByOrNull { if (it.lower < SLOWEST_RATE) PREVIEW_RATE else it.lower }
    val rateInSession: Boolean = CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE in sessionKeys
    val zoomInSession: Boolean = CaptureRequest.CONTROL_ZOOM_RATIO in sessionKeys

    /** Champ entier de l'objectif, en focale équivalente non arrondie : deux objectifs se comparent au pixel près. */
    val exactFocal: Float

    init {
        val length = info[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: 0f
        val sensor = info[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]
        focal = Focal.equivalent(length, sensor?.width ?: 0f, sensor?.height ?: 0f).takeIf { it > 0 } ?: DEFAULT_FOCAL
        exactFocal = Focal.exact(length, sensor?.width ?: 0f, sensor?.height ?: 0f).takeIf { it > 0 } ?: focal.toFloat()
    }

    /** Ce que montrent les images RAW, ou null si la caméra n'en donne pas que l'app sache lire. */
    val raw: RawSensor? = if (has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)) sensor() else null

    /**
     * Les images entières que le téléphone développe à notre façon, lues comme celles d'un capteur dont les couleurs sont déjà justes. Null si
     * leur lumière ne peut pas être retrouvée.
     */
    fun developed(format: Format): RawSensor? =
        burstSize(format)?.takeIf { takesCurve }?.let { RawSensor(Pixels(it.width, it.height), MOSAICS.values.first(), black = 0f, white = 1f) }

    private fun sensor(): RawSensor? {
        val size = map?.getOutputSizes(ImageFormat.RAW_SENSOR).pixels().maxByOrNull { it.area } ?: return null
        val mosaic = MOSAICS[info[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT]] ?: return null
        val white = info[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL] ?: return null
        val black = info[CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN]?.let { pattern -> (0 until 4).map { pattern.getOffsetForIndex(it % 2, it / 2) }.average() } ?: 0.0
        return RawSensor(size, mosaic, black.toFloat(), white.toFloat(), palette())
    }

    /** Les matrices que le téléphone donne pour deux lumières de référence : ce que tout logiciel de RAW utilise. */
    private fun palette(): Palette? {
        val first = known(
            info[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1], info[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1],
            info[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1], info[CameraCharacteristics.SENSOR_FORWARD_MATRIX1],
        )
        val second = known(
            info[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]?.toInt(), info[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2],
            info[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2], info[CameraCharacteristics.SENSOR_FORWARD_MATRIX2],
        )
        return if (first == null || second == null || first.kelvin == second.kelvin) null else Palette(first, second)
    }

    private fun known(light: Int?, sees: ColorSpaceTransform?, own: ColorSpaceTransform?, shows: ColorSpaceTransform?): KnownLight? {
        val kelvin = KELVINS[light] ?: return null
        val general = sees?.matrix() ?: return null
        return KnownLight(kelvin, own?.let { it.matrix() * general } ?: general, shows?.matrix() ?: return null)
    }

    private fun ColorSpaceTransform.matrix() = Matrix(FloatArray(CELLS) { getElement(it % SIDE, it / SIDE).toFloat() })

    private val photos = map?.getOutputSizes(ImageFormat.JPEG).pixels()
    private val frames = map?.getOutputSizes(ImageFormat.YUV_420_888).pixels()
    fun photoSize(format: Format): Size = photo(format).size()

    private fun photo(format: Format): Pixels = checkNotNull(Sizes.largest(photos, format) ?: photos.maxByOrNull { it.area })

    /** Taille des photos de rafale, ou null si la caméra ne rend pas d'images entières. */
    fun burstSize(format: Format): Size? = Sizes.largest(frames, format)?.size()

    val previewSize: Size = checkNotNull(Sizes.within(map?.getOutputSizes(SurfaceHolder::class.java).pixels(), PREVIEW_WIDTH)).size()
    val sightSize: Size? = Sizes.within(frames, SIGHT_WIDTH)?.size()

    fun has(capability: Int): Boolean = info[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]?.contains(capability) == true

    /** @param from zoom où la caméra combinée prend cet objectif, ou 0 s'il est seul. */
    fun lens(role: LensRole, from: Float = 0f) =
        Lens(id, role, focal, nearest, info[CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES]?.firstOrNull() ?: 0f, from)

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

        val DEFAULT_NANOS = 100_000L..100_000_000L
        val DEFAULT_ISO = 100..1600

        /** Rouge 0, vert 1, bleu 2. */
        const val SIDE = 3
        const val CELLS = 9

        /** Température des lumières de référence qu'un téléphone peut citer. */
        val KELVINS = mapOf(
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT to 5_500f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN to 2_850f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A to 2_856f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_B to 4_874f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_C to 6_774f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55 to 5_503f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65 to 6_504f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75 to 7_504f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 to 5_003f,
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN to 3_200f,
        )
        val MOSAICS = mapOf(
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB to listOf(0, 1, 1, 2),
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG to listOf(1, 0, 2, 1),
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG to listOf(1, 2, 0, 1),
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR to listOf(2, 1, 1, 0),
        )
    }
}

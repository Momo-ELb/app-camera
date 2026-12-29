package be.elbejjati.camera.engine

import android.graphics.Rect
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.TonemapCurve
import android.view.Surface
import be.elbejjati.camera.model.Pose
import be.elbejjati.camera.model.SensorBox
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.ViewCurve
import kotlin.math.roundToInt

/**
 * Transforme les choix de l'écran en demandes à la caméra, pour une session. Chaque réglage est redit à chaque demande : le Xperia
 * garde les anciens quand on cesse d'en parler.
 */
class Requests(private val spec: CameraSpec) {
    /** La vitesse a déjà été imposée dans cette session : il faut dire quand elle ne l'est plus. */
    private var imposed = false

    /**
     * Le téléphone développe les images entières avec la courbe de l'app, sans réduire leur bruit ni les rendre plus nettes : l'app s'en
     * charge. False pour qu'il les développe à sa façon, et null quand l'app n'a rien à en dire.
     */
    var plain: Boolean? = null

    /** Demande du viseur, répétée en boucle. */
    fun preview(device: CameraDevice, controls: Controls, spot: SensorPoint?, targets: List<Surface>, more: CaptureRequest.Builder.() -> Unit = {}) =
        device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            targets.forEach(::addTarget)
            common(controls, spot)
            more()
        }.build()

    fun photo(device: CameraDevice, controls: Controls, spot: SensorPoint?, targets: List<Surface>, more: CaptureRequest.Builder.() -> Unit) =
        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            targets.forEach(::addTarget)
            common(controls, spot)
            if (plain != true && spec.fineNoise) set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            if (plain != true && spec.fineEdges) set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            more()
        }.build()

    /**
     * Une pose courte, faite juste après l'appui. Elle part du modèle du viseur : celui des photos rend d'abord une image déjà en
     * mémoire, et toute la série est décalée d'un cran (docs/XPERIA-1-VIII.md).
     */
    fun brief(device: CameraDevice, controls: Controls, spot: SensorPoint?, pose: Pose, target: Surface) =
        device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(target)
            common(controls.copy(shutterNs = null, lockExposure = false), spot)
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            exposure(pose.nanos)
            set(CaptureRequest.SENSOR_SENSITIVITY, pose.iso)
            set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(pose.nanos, FRAME_NS))
            setTag(BRIEF)
        }.build()

    /** Réglages que la caméra veut connaître dès l'ouverture de la session. */
    fun session(device: CameraDevice, controls: Controls): CaptureRequest? {
        val rated = spec.rateInSession && spec.rate != null
        if (!rated && !spec.zoomInSession) return null
        return device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            if (rated) rate()
            if (spec.zoomInSession) zoom(controls)
        }.build()
    }

    private fun CaptureRequest.Builder.zoom(controls: Controls) {
        if (spec.zoom.endInclusive > spec.zoom.start) set(CaptureRequest.CONTROL_ZOOM_RATIO, controls.zoom.coerceIn(spec.zoom.start, spec.zoom.endInclusive))
    }

    private fun CaptureRequest.Builder.common(controls: Controls, spot: SensorPoint?) {
        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        zoom(controls)
        set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, controls.exposureSteps)
        set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
        set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        if (spec.exposureLock) set(CaptureRequest.CONTROL_AE_LOCK, controls.lockExposure)
        if (spec.steadyLens) set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
        rate()
        processing()
        light(controls)
        shutter(controls.shutterNs)
        focus(spot)
        areas(controls.subject, spot)
    }

    /** Le Xperia garde une courbe quand on cesse de la demander : le retour à la normale se dit aussi. */
    private fun CaptureRequest.Builder.processing() {
        val plain = plain ?: return
        if (spec.noNoiseReduction) {
            set(CaptureRequest.NOISE_REDUCTION_MODE, if (plain) CameraMetadata.NOISE_REDUCTION_MODE_OFF else CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        }
        if (spec.noEdges) set(CaptureRequest.EDGE_MODE, if (plain) CameraMetadata.EDGE_MODE_OFF else CameraMetadata.EDGE_MODE_FAST)
        set(CaptureRequest.TONEMAP_MODE, if (plain) CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE else CameraMetadata.TONEMAP_MODE_FAST)
        if (plain) set(CaptureRequest.TONEMAP_CURVE, CURVE)
    }

    private fun CaptureRequest.Builder.rate() {
        spec.rate?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
    }

    private fun CaptureRequest.Builder.light(controls: Controls) {
        val torch = controls.torch?.takeIf { spec.hasFlash }
        val mode = when {
            torch != null || !spec.hasFlash -> CameraMetadata.CONTROL_AE_MODE_ON
            controls.flash == FlashUse.AUTO && spec.autoFlash -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
            controls.flash == FlashUse.ON && spec.fullFlash -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            else -> CameraMetadata.CONTROL_AE_MODE_ON
        }
        set(CaptureRequest.CONTROL_AE_MODE, mode)
        set(CaptureRequest.FLASH_MODE, if (torch != null) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)
        if (torch != null && spec.torchStrength) set(CaptureRequest.FLASH_STRENGTH_LEVEL, torch)
    }

    /** La vitesse est imposée, et le téléphone règle l'ISO. Tant qu'elle ne l'a jamais été, la caméra n'en entend pas parler. */
    private fun CaptureRequest.Builder.shutter(nanos: Long?) {
        if (!spec.shutterPriority || nanos == null && !imposed) return
        imposed = true
        val mode = if (nanos == null) CameraMetadata.CONTROL_AE_PRIORITY_MODE_OFF else CameraMetadata.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY
        set(CaptureRequest.CONTROL_AE_PRIORITY_MODE, mode)
        nanos?.let { exposure(it) }
    }

    /** Jamais hors de la plage annoncée : une pose trop longue arrête le pilote du Xperia. */
    private fun CaptureRequest.Builder.exposure(nanos: Long) = set(CaptureRequest.SENSOR_EXPOSURE_TIME, nanos.coerceIn(spec.poses.nanos))

    private fun CaptureRequest.Builder.focus(spot: SensorPoint?) {
        val mode = when {
            spot != null && spec.touchFocus -> CameraMetadata.CONTROL_AF_MODE_AUTO
            spec.continuousFocus -> CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            spec.touchFocus -> CameraMetadata.CONTROL_AF_MODE_AUTO
            else -> CameraMetadata.CONTROL_AF_MODE_OFF
        }
        set(CaptureRequest.CONTROL_AF_MODE, mode)
    }

    /** Un point touché passe avant un visage. Sans l'un ni l'autre, la caméra juge l'image entière. */
    private fun CaptureRequest.Builder.areas(subject: Subject?, spot: SensorPoint?) {
        val focus = spot?.let { around(it, FOCUS_SIZE) } ?: subject?.eyes
        val exposure = spot?.let { around(it, EXPOSURE_SIZE) } ?: subject?.face
        if (spec.focusAreas) set(CaptureRequest.CONTROL_AF_REGIONS, areas(focus))
        if (spec.exposureAreas) set(CaptureRequest.CONTROL_AE_REGIONS, areas(exposure))
    }

    private fun areas(box: SensorBox?): Array<MeteringRectangle> =
        arrayOf(if (box == null) MeteringRectangle(spec.array.origin(), MeteringRectangle.METERING_WEIGHT_DONT_CARE) else area(box))

    /** La zone suit déjà le zoom : ses coordonnées sont celles de l'image affichée. */
    private fun area(box: SensorBox): MeteringRectangle {
        val array = spec.array.origin()
        val rect = Rect(
            (box.left.coerceIn(0f, 1f) * array.width()).roundToInt(),
            (box.top.coerceIn(0f, 1f) * array.height()).roundToInt(),
            (box.right.coerceIn(0f, 1f) * array.width()).roundToInt(),
            (box.bottom.coerceIn(0f, 1f) * array.height()).roundToInt(),
        )
        return MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    private fun Rect.origin() = Rect(0, 0, width(), height())

    private fun around(point: SensorPoint, size: Float): SensorBox {
        val x = point.x.coerceIn(size / 2, 1 - size / 2)
        val y = point.y.coerceIn(size / 2, 1 - size / 2)
        return SensorBox(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
    }

    companion object {
        /** Étiquettes des images prises à part du viseur, pour les reconnaître à l'arrivée : poses courtes et photos au flash. */
        const val BRIEF = "brief"
        const val LIT = "lit"

        /** Taille de la zone de focus autour du doigt, en part de l'image : celle du cadre affiché. */
        private const val FOCUS_SIZE = 0.14f
        private const val EXPOSURE_SIZE = 0.2f
        private const val FRAME_NS = 33_333_333L
        private val CURVE = TonemapCurve(ViewCurve.points, ViewCurve.points, ViewCurve.points)
    }
}

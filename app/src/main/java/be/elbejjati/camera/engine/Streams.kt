package be.elbejjati.camera.engine

import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.media.Image
import android.media.ImageReader
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.model.AutoPlan
import be.elbejjati.camera.model.Format
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ce que la session remplit en plus du viseur.
 *
 * @param burst images entières, développées par le téléphone. @param raw images du capteur, telles quelles.
 */
enum class Layout(val sight: Boolean, val photo: Boolean, val burst: Boolean, val raw: Boolean = false) {
    /**
     * Le mode Auto à partir du capteur : viseur, analyse et RAW, la seule combinaison de ces trois flux qu'Android garantit. Avec cinq, le
     * viseur du Xperia est resté vide (docs/XPERIA-1-VIII.md).
     */
    AUTO(sight = true, photo = false, burst = false, raw = true),

    /**
     * Le mode Auto de la caméra combinée. Avec du RAW, elle ne change plus d'objectif ; avec des images entières, si, et sans s'arrêter.
     * Le téléphone les développe avec une courbe connue et sans autre traitement. Elles servent aussi à la rafale.
     */
    FULL(sight = true, photo = false, burst = true),

    /** Sans RAW : le téléphone fait les photos, et la rafale part sans attendre. */
    READY(sight = true, photo = true, burst = true),
    PHOTO(sight = true, photo = true, burst = false),

    /** La rafale seule, quand la session du viseur ne la prépare pas. */
    BURST(sight = false, photo = false, burst = true);

    /** L'app fait elle-même ses photos, avec les dernières images gardées en mémoire. */
    val own: Boolean get() = this == AUTO || this == FULL

    /**
     * Ouverte à ×8,3 sur la caméra combinée du Xperia, une session qui donne aussi des images entières est restée vide. Ouverte à ×1, elle
     * zoome ensuite sans peine.
     */
    val startsWide: Boolean get() = sight && burst

    /** La caméra sait-elle seulement donner ces images ? */
    fun fits(spec: CameraSpec, format: Format) =
        (!raw || spec.raw != null) && (!burst || spec.burstSize(format) != null) && (this != FULL || spec.developed(format) != null)

    /** Son nom dans le journal et dans les essais. Le format n'y change rien quand elle n'a pas de photos entières. */
    fun title(camera: String, format: Format) = "session $name, caméra $camera" + if (photo || burst) ", $format" else ""
}

/**
 * Les flux d'une session. Les fermer trop tôt peut faire tomber le pilote, ou perdre les photos d'une rafale : ils se ferment
 * quand le dernier qui s'en sert a fini.
 */
class Streams(val layout: Layout, val preview: Surface, spec: CameraSpec, val format: Format) : AutoCloseable {
    val sight: ImageReader? = spec.sightSize?.takeIf { layout.sight }?.let { reader(it, ImageFormat.YUV_420_888, SIGHT_IMAGES) }
    val photo: ImageReader? = if (layout.photo) reader(spec.photoSize(format), ImageFormat.JPEG, PHOTO_IMAGES) else null
    val burst: ImageReader? = spec.burstSize(format)?.takeIf { layout.burst }?.let { reader(it, ImageFormat.YUV_420_888, BURST_IMAGES) }
    val raw: ImageReader? = spec.raw?.takeIf { layout.raw }?.let { reader(Size(it.size.width, it.size.height), ImageFormat.RAW_SENSOR, RAW_IMAGES) }

    /** Le flux dont l'app tire ses photos. */
    val source: ImageReader? get() = (raw ?: burst).takeIf { layout.own }

    /** Ses dernières images, prêtes pour l'appui. */
    val ring: Ring<Image>? = source?.let { Ring(RING, it.maxImages, Image::getTimestamp, Image::close) }

    fun outputs(): List<OutputConfiguration> =
        listOfNotNull(preview, sight?.surface, photo?.surface, burst?.surface, raw?.surface).map(::OutputConfiguration)

    private val users = AtomicInteger(1)

    fun retain() = apply { users.incrementAndGet() }

    /** La même chose depuis un autre fil que celui de la caméra. @return null si les flux sont déjà fermés. */
    fun hold(): Streams? = takeIf { users.getAndUpdate { if (it > 0) it + 1 else 0 } > 0 }

    override fun close() {
        if (users.decrementAndGet() > 0) return
        ring?.close()
        listOfNotNull(sight, photo, burst, raw).forEach { it.close() }
    }

    private fun reader(size: Size, format: Int, images: Int) = ImageReader.newInstance(size.width, size.height, format, images)

    companion object {
        private const val SIGHT_IMAGES = 3
        private const val PHOTO_IMAGES = 4

        /** Images de rafale en attente de compression : une demi-seconde d'avance à 30 par seconde. */
        const val BURST_WAITING = 14
        private const val BURST_IMAGES = BURST_WAITING + 2

        /** Une image de 12 MP pèse 18 ou 24 Mo : on ne garde que ce qu'une photo peut utiliser. */
        private const val RING = AutoPlan.MANY

        /** Les images d'une photo en cours, ses poses courtes, et quelques-unes pour que le viseur continue. */
        private const val RAW_IMAGES = RING + 6
    }
}

/** La caméra sait-elle remplir ces flux ensemble ? Sans réponse, on suppose que non. */
fun CameraDevice.accepts(streams: Streams, executor: Executor, parameters: CaptureRequest?): Boolean = try {
    isSessionConfigurationSupported(configuration(streams.outputs(), executor, parameters, Ignored))
} catch (_: UnsupportedOperationException) {
    false
} catch (_: IllegalArgumentException) {
    false
} catch (_: CameraAccessException) {
    false
}

private object Ignored : CameraCaptureSession.StateCallback() {
    override fun onConfigured(session: CameraCaptureSession) = Unit
    override fun onConfigureFailed(session: CameraCaptureSession) = Unit
}

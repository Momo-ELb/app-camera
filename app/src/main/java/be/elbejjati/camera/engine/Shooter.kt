package be.elbejjati.camera.engine

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.location.Location
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.view.Surface
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.SensorPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/**
 * Une session ouverte : le viseur tourne, et l'app règle, photographie ou part en rafale. Tout se passe sur le fil de la
 * caméra, sauf la copie des images.
 */
class Shooter(
    private val device: CameraDevice,
    private val session: CameraCaptureSession,
    private val streams: Streams,
    private val spec: CameraSpec,
    private val executor: Executor,
    private val frames: Handler,
    private val onReading: (Reading) -> Unit,
) {
    private val requests = Requests(spec)
    private val focuses = spec.continuousFocus || spec.touchFocus
    private val readings = MutableSharedFlow<Reading>(replay = 1, extraBufferCapacity = WAITING_READINGS, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Les derniers résultats, pour retrouver l'exposition de chaque photo de rafale. */
    private val recent = object : LinkedHashMap<Long, Reading>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Reading>) = size > WAITING_READINGS
    }
    private val waiting = ArrayDeque<CompletableDeferred<ByteArray>>()

    /** Photos demandées et pas encore reçues, y compris celles qui attendent le focus ou le flash. */
    private val asked = MutableStateFlow(0)
    private val room = Semaphore(PHOTOS_AT_ONCE)
    private var controls = Controls()
    private var spot: SensorPoint? = null

    @Volatile
    private var onBurst: ((Image) -> Unit)? = null

    val layout: Layout get() = streams.layout

    init {
        streams.photo?.setOnImageAvailableListener({ reader -> reader.bytes()?.let(::deliver) }, frames)
        streams.burst?.setOnImageAvailableListener({ reader -> reader.next()?.let { image -> onBurst?.invoke(image) ?: image.close() } }, frames)
    }

    /** Les photos arrivent dans l'ordre où elles ont été demandées. */
    private fun deliver(jpeg: ByteArray) = executor.execute { waiting.removeFirstOrNull()?.complete(jpeg) }

    fun control(wanted: Controls) {
        controls = wanted
        refresh()
    }

    private fun refresh() {
        // Pendant une rafale, l'app ne cherche rien dans l'image : le téléphone garde ses forces pour les photos.
        val more = if (onBurst != null) streams.burst else streams.sight
        val targets = listOfNotNull(streams.preview, more?.surface)
        ask("viseur") { session.setSingleRepeatingRequest(requests.preview(device, controls, spot, targets), executor, Watcher()) }
    }

    /** @return false si le sujet reste flou. */
    suspend fun focus(at: SensorPoint): Boolean {
        spot = at
        refresh()
        val asked = trigger { if (spec.touchFocus) set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START) }
        val answer = if (spec.touchFocus) withTimeoutOrNull(FOCUS_MS) { readings.first { it.frame >= asked && it.focusLocked } } else null
        // La lumière se règle en même temps : la verrouiller trop tôt garderait une exposition de passage.
        withTimeoutOrNull(EXPOSURE_MS) { readings.first { it.frame > asked && it.exposed } }
        return !spec.touchFocus || answer?.sharpness == Sharpness.SHARP
    }

    suspend fun unfocus() {
        if (spot == null) return
        spot = null
        if (spec.touchFocus) trigger { set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL) }
        refresh()
    }

    suspend fun photo(request: PhotoRequest, onShutter: () -> Unit): ByteArray {
        asked.update { it + 1 }
        try {
            return room.withPermit { take(request, onShutter) }
        } finally {
            asked.update { it - 1 }
        }
    }

    private suspend fun take(request: PhotoRequest, onShutter: () -> Unit): ByteArray {
        awaitSharp()
        val flash = controls.torch == null && controls.flash != FlashUse.OFF && spec.hasFlash
        if (flash) measureFlash()
        val instant = spec.instantPhoto && !flash && !request.fresh
        val jpeg = CompletableDeferred<ByteArray>()
        val target = checkNotNull(streams.photo).surface
        // Une image déjà en mémoire ne peut pas aussi servir au viseur.
        val targets = if (instant) listOf(target) else listOf(target, streams.preview)
        val capture = requests.photo(device, controls, spot, targets) {
            set(CaptureRequest.JPEG_ORIENTATION, request.rotation)
            set(CaptureRequest.JPEG_QUALITY, QUALITY)
            request.place?.let { set(CaptureRequest.JPEG_GPS_LOCATION, it.location()) }
            if (spec.instantPhoto) set(CaptureRequest.CONTROL_ENABLE_ZSL, instant)
        }
        waiting += jpeg
        try {
            ask("photo") { session.captureSingleRequest(capture, executor, Shot(onShutter, jpeg)) }
            return withTimeoutOrNull(PHOTO_MS) { jpeg.await() } ?: throw CameraFailure(Trouble.FAILED, "photo : pas de réponse en $PHOTO_MS ms")
        } finally {
            waiting -= jpeg
        }
    }

    /** L'image passe à [onImage], qui doit la fermer. */
    fun startBurst(onImage: (Image) -> Unit) {
        onBurst = onImage
        refresh()
    }

    fun stopBurst() {
        onBurst = null
        refresh()
    }

    fun reading(timestamp: Long): Reading? = recent[timestamp]

    /** Garde les flux ouverts tant que l'appelant lit leurs images, même si la session se ferme. */
    fun hold(): AutoCloseable = streams.retain()

    /** Attend les photos en cours : quitter l'app juste après l'appui ne doit pas en perdre une. */
    suspend fun finish() {
        withTimeoutOrNull(PHOTO_MS) { asked.first { it == 0 } }
        try {
            session.stopRepeating()
        } catch (_: CameraAccessException) {
            // La caméra est déjà partie : il n'y a plus rien à arrêter.
        } catch (_: IllegalStateException) {
            // La session est déjà fermée.
        }
    }

    /** Le focus automatique est peut-être en route : une demi-seconde d'attente vaut mieux qu'une photo floue. */
    private suspend fun awaitSharp() {
        withTimeoutOrNull(SHARP_MS) { readings.first { it.sharpness != Sharpness.SEARCHING } }
    }

    /** Le téléphone lance un éclair d'essai pour doser le flash. */
    private suspend fun measureFlash() {
        val asked = trigger { set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START) }
        withTimeoutOrNull(FLASH_START_MS) { readings.first { it.frame >= asked && it.measuringFlash } }
        withTimeoutOrNull(FLASH_MS) { readings.first { it.frame > asked && !it.measuringFlash && it.exposed } }
    }

    /** Envoie une seule demande avec un déclencheur. @return le numéro de son image. */
    private suspend fun trigger(configure: CaptureRequest.Builder.() -> Unit): Long {
        val started = CompletableDeferred<Long>()
        val watcher = object : Watcher() {
            override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                started.complete(frameNumber)
            }
        }
        ask("déclencheur") { session.captureSingleRequest(requests.preview(device, controls, spot, listOf(streams.preview), configure), executor, watcher) }
        return withTimeoutOrNull(TRIGGER_MS) { started.await() } ?: 0
    }

    private open inner class Watcher : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val reading = Reading(result.frameNumber, result, focuses)
            reading.timestamp?.let { recent[it] = reading }
            readings.tryEmit(reading)
            onReading(reading)
        }
    }

    private inner class Shot(private val onShutter: () -> Unit, private val jpeg: CompletableDeferred<ByteArray>) : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) = onShutter()

        override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
            if (!failure.wasImageCaptured()) lose("raison ${failure.reason}")
        }

        override fun onCaptureBufferLost(session: CameraCaptureSession, request: CaptureRequest, target: Surface, frameNumber: Long) {
            if (target == streams.photo?.surface) lose("image perdue")
        }

        private fun lose(why: String) {
            waiting -= jpeg
            jpeg.completeExceptionally(CameraFailure(Trouble.FAILED, "photo : $why"))
        }
    }

    private fun ImageReader.next(): Image? = try {
        acquireNextImage()
    } catch (_: IllegalStateException) {
        // Le lecteur vient d'être fermé, ou toutes ses images sont prises.
        null
    }

    private fun ImageReader.bytes(): ByteArray? = next()?.use { image -> image.planes[0].buffer.let { ByteArray(it.remaining()).also(it::get) } }

    private fun GeoPoint.location() = Location("app").also {
        it.latitude = latitude
        it.longitude = longitude
        it.time = millis
        altitude?.let(it::setAltitude)
    }

    private companion object {
        const val WAITING_READINGS = 32
        const val PHOTOS_AT_ONCE = 3
        const val QUALITY: Byte = 97
        const val FOCUS_MS = 2_500L
        const val EXPOSURE_MS = 800L
        const val SHARP_MS = 500L
        const val FLASH_START_MS = 400L
        const val FLASH_MS = 2_000L
        const val TRIGGER_MS = 1_000L
        const val PHOTO_MS = 6_000L
    }
}

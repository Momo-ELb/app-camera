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
import android.os.SystemClock
import android.view.Surface
import be.elbejjati.camera.model.AutoPlan
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.Pose
import be.elbejjati.camera.model.SensorPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Une session ouverte : le viseur tourne, et l'app règle, photographie ou part en rafale. Tout se passe sur le fil de la
 * caméra, sauf la copie des images.
 */
class Shooter(
    private val session: CameraCaptureSession,
    private val streams: Streams,
    private val spec: CameraSpec,
    private val lensSpec: (String) -> CameraSpec,
    private val executor: Executor,
    private val frames: Handler,
    private val trials: Trials,
    private val onReading: (Reading) -> Unit,
) {
    private val device: CameraDevice = session.device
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

    /** Première image dont l'exposition ne bougeait plus. Avant elle, la caméra cherchait encore sa lumière. */
    private var steady: Long? = null

    @Volatile
    private var onBurst: ((Image) -> Unit)? = null

    val camera: String get() = spec.id
    val layout: Layout get() = streams.layout
    val pulse = Pulse(streams.source?.let { if (layout.raw) "RAW" else "entière" })

    /** Le téléphone développe lui-même les images de la photo, avec la courbe de l'app. */
    private val developed = layout == Layout.FULL

    /** Pendant une rafale, première image que le téléphone développe à sa façon : celles d'avant ont encore la courbe de l'app. */
    @Volatile
    private var usualFrom = Long.MIN_VALUE

    // Les demandes que cette caméra n'a peut-être encore jamais reçues.
    private val quick = "$QUICK, caméra ${spec.id}"
    private val short = "$SHORT, caméra ${spec.id}"
    private val flash = "$FLASH, caméra ${spec.id}"
    private var quickened = false

    init {
        streams.photo?.setOnImageAvailableListener({ reader -> reader.bytes()?.let(::deliver) }, frames)
        streams.burst?.setOnImageAvailableListener({ reader -> bursting(reader) }, frames)
        streams.ring?.let { ring -> streams.source?.setOnImageAvailableListener({ reader -> if (onBurst == null) keep(reader, ring) else bursting(reader) }, frames) }
        if (developed) requests.plain = true
    }

    private fun keep(reader: ImageReader, ring: Ring<Image>) {
        pulse.keep()
        val room = ring.makeRoom()
        reader.next()?.let { image -> if (room) ring.add(image) else image.close() }
    }

    private fun bursting(reader: ImageReader) {
        reader.next()?.let { image -> onBurst?.takeIf { image.timestamp >= usualFrom }?.invoke(image) ?: image.close() }
    }

    /** Les photos arrivent dans l'ordre où elles ont été demandées. */
    private fun deliver(jpeg: ByteArray) = executor.execute { waiting.removeFirstOrNull()?.complete(jpeg) }

    fun control(wanted: Controls) {
        // Des images gardées avant une pause montreraient une scène passée.
        if (controls.ready && !wanted.ready) streams.ring?.clear()
        controls = if (trials.avoids(quick, QUICK)) wanted.copy(shutterNs = null) else wanted
        if (controls.shutterNs != null) trials.begin(quick) else trials.end(quick)
        refresh()
    }

    private fun refresh() {
        // Pendant une rafale, l'app ne cherche rien dans l'image : le téléphone garde ses forces pour les photos.
        val more = if (onBurst != null) listOf(streams.burst) else listOf(streams.sight, streams.source.takeIf { controls.ready })
        val targets = listOf(streams.preview) + more.mapNotNull { it?.surface }
        pulse.expectKept(onBurst == null && streams.source != null && controls.ready)
        val watcher = if (requests.plain == false) Awaiting() else Watcher()
        ask("viseur") { session.setSingleRepeatingRequest(requests.preview(device, controls, spot, targets), executor, watcher) }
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
        if (flashes) measureFlash()
        val instant = spec.instantPhoto && !flashes && !request.fresh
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

    /**
     * Prend de quoi faire une photo du mode Auto. Le viseur continue.
     *
     * @param watchman dit la clarté de l'image de l'éclair. @param onShutter appelé dès que l'image est choisie.
     * @return null si la caméra n'a pas de quoi le faire maintenant.
     */
    suspend fun auto(request: PhotoRequest, contrast: Boolean, watchman: Watchman, onShutter: () -> Unit): RawBurst? {
        val ring = streams.ring ?: return null
        asked.update { it + 1 }
        try {
            return if (flashes) watchman.flashing().use { lit(ring, watchman, onShutter) } else still(ring, request, contrast, onShutter)
        } finally {
            asked.update { it - 1 }
        }
    }

    /** Les images déjà en mémoire, puis des poses courtes si la scène est contrastée : la photo date de l'appui. */
    private suspend fun still(ring: Ring<Image>, request: PhotoRequest, contrast: Boolean, onShutter: () -> Unit): RawBurst? {
        val pressed = SystemClock.elapsedRealtime()
        val known = moment(ring, request.fresh)
        val newest = known.lastOrNull() ?: return null
        val sensor = sensor(newest) ?: return null
        val plan = AutoPlan.of(newest.pose ?: return null, contrast, part(newest).poses, request.most)
        val before = ring.borrow(known.takeLast(plan.frames))
        var burst: RawBurst? = null
        try {
            if (before.isEmpty()) return null
            onShutter()
            val after = briefs(ring, plan.briefs)
            burst = RawBurst(before + after, sensor, aim(newest), SystemClock.elapsedRealtime() - pressed, developed, streams.retain())
        } finally {
            // Interrompue avant la fin, la photo rend ses images.
            if (burst == null) before.forEach { it.image.release() }
        }
        return burst
    }

    /** Une seule image, prise pendant l'éclair. */
    private suspend fun lit(ring: Ring<Image>, watchman: Watchman, onShutter: () -> Unit): RawBurst? {
        if (trials.avoids(flash, FLASH)) return null
        val pressed = SystemClock.elapsedRealtime()
        awaitSharp()
        measureFlash()
        val taken = CompletableDeferred<Long?>()
        val watcher = object : Watcher() {
            override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                onShutter()
                taken.complete(timestamp)
            }

            override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                super.onCaptureFailed(session, request, failure)
                taken.complete(null)
            }
        }
        val targets = listOfNotNull(streams.source?.surface, streams.preview, streams.sight?.surface)
        val capture = requests.photo(device, controls, spot, targets) {
            // Une image déjà en mémoire n'aurait pas l'éclair.
            if (spec.instantPhoto) set(CaptureRequest.CONTROL_ENABLE_ZSL, false)
            setTag(Requests.LIT)
        }
        trials.begin(flash, once = true)
        ask("photo au flash") { session.captureSingleRequest(capture, executor, watcher) }
        val frame = withTimeoutOrNull(LIT_MS) { taken.await()?.let { received(ring, it) } } ?: return null
        trials.works(flash)
        trials.end(flash)
        var burst: RawBurst? = null
        try {
            val sensor = sensor(frame.reading) ?: return null
            val seen = watchman.middleAt(frame.image.value.timestamp)
            burst = RawBurst(listOf(frame), sensor, aim(frame.reading), SystemClock.elapsedRealtime() - pressed, developed, streams.retain(), seen)
        } finally {
            if (burst == null) frame.image.release()
        }
        return burst
    }

    /** L'image de cet instant, dès qu'elle et sa description sont arrivées. */
    private suspend fun received(ring: Ring<Image>, time: Long): RawFrame? {
        while (time !in ring.times() || time !in recent) delay(POLL_MS)
        val pose = recent[time]?.pose ?: return null
        return ring.take(listOf(time)).firstOrNull()?.let { RawFrame(it, recent.getValue(time), pose.amount.toFloat()) }
    }

    /** L'objectif qui a pris cette image : sur la caméra combinée, il change avec le zoom. */
    private fun part(reading: Reading): CameraSpec = reading.lens?.let(lensSpec) ?: spec

    private fun sensor(reading: Reading) = if (developed) spec.developed(streams.format) else part(reading).raw

    private fun aim(reading: Reading) = part(reading).let { LensAim(it.id, reading.zoom * spec.exactFocal / it.exactFocal) }

    /** Ce que vise le viseur en ce moment, quand la mémoire d'images RAW est en service. */
    val aimed: LensAim? get() = streams.ring?.takeIf { layout.raw && controls.ready }?.times()?.lastOrNull()?.let(recent::get)?.let(::aim)

    /** L'image RAW prise à cet instant, si elle est encore en mémoire. */
    fun frameAt(time: Long): Sighted? {
        val reading = recent[time]?.takeIf { !it.apart } ?: return null
        val sensor = part(reading).raw ?: return null
        val aim = aim(reading)
        return streams.ring?.take(listOf(time))?.firstOrNull()?.let { Sighted(it, sensor, aim.lens, aim.zoom) }
    }

    /** Le flash demande sa propre photo. En automatique, le téléphone dit s'il en faut un : au soleil, la photo Auto suffit. */
    private val flashes: Boolean
        get() = controls.torch == null && spec.hasFlash && when (controls.flash) {
            FlashUse.OFF -> false
            FlashUse.ON -> true
            FlashUse.AUTO -> readings.replayCache.lastOrNull()?.needsFlash != false
        }

    /** Les images qui montrent la scène à l'instant de l'appui, de la plus ancienne à la plus récente. */
    private suspend fun moment(ring: Ring<Image>, fresh: Boolean): List<Reading> {
        val moment = Moment(ring) {
            val known = ring.times().mapNotNull { time -> recent[time]?.takeIf { !it.apart && it.pose != null && (!developed || it.undoable) }?.let { time to it } }
            val newest = known.lastOrNull()?.second
            known.filter { (_, reading) -> alike(reading, newest) }.map { (time, reading) ->
                Candidate(time, focused = reading.sharpness != Sharpness.SEARCHING, steady = steady?.let { time >= it } == true)
            }
        }
        return moment.choose(fresh).mapNotNull(recent::get)
    }

    /**
     * Une photo ne mêle que des images du même objectif. Le zoom ne change pas une image RAW, qui montre toujours tout le champ ; une image
     * développée, si.
     */
    private fun alike(reading: Reading, newest: Reading?) =
        newest != null && reading.lens == newest.lens && (!developed || abs(reading.zoom / newest.zoom - 1) < SAME_ZOOM)

    private fun Ring<Image>.borrow(readings: List<Reading>): List<RawFrame> {
        val same = readings.filter { alike(it, readings.last()) }.associateBy { it.timestamp }
        return take(same.keys.filterNotNull()).map { image ->
            val reading = same.getValue(image.value.timestamp)
            RawFrame(image, reading, reading.pose!!.amount.toFloat())
        }
    }

    /** Sans réponse, la photo se fait avec les images de l'appui : elle existe déjà. */
    private suspend fun briefs(ring: Ring<Image>, poses: List<Pose>): List<RawFrame> {
        if (poses.isEmpty() || trials.avoids(short, SHORT)) return emptyList()
        val target = checkNotNull(streams.source).surface
        val started = MutableStateFlow(emptyList<Long>())
        val lost = MutableStateFlow(0)
        val watcher = object : Watcher() {
            override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) = started.update { it + timestamp }
            override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                super.onCaptureFailed(session, request, failure)
                lost.update { it + 1 }
            }
        }
        val series = poses.map { requests.brief(device, controls, spot, it, target) }
        trials.begin(short, once = true)
        ask("poses courtes") { session.captureBurstRequests(series, executor, watcher) }
        withTimeoutOrNull(BRIEF_MS) {
            combine(started, lost) { times, gone -> times.size + gone >= poses.size }.first { it }
            ring.await { started.value.all { it in ring.times() && it in recent } }
        }
        val frames = ring.take(started.value).mapNotNull { image ->
            val reading = recent[image.value.timestamp]
            val pose = reading?.pose
            if (pose == null) null.also { image.release() } else RawFrame(image, reading, pose.amount.toFloat())
        }
        // Une réponse incomplète laisse l'essai en cours : si la caméra tombe maintenant, on saura pourquoi.
        if (frames.size == poses.size) {
            trials.works(short)
            trials.end(short)
        }
        return frames.sortedByDescending { it.amount }
    }

    /** Attend que l'exposition se pose. */
    suspend fun settle() = await(EXPOSURE_MS) { it.exposed }

    /** Attend une image comme celle-là, mais pas plus longtemps que [limitMs]. */
    suspend fun await(limitMs: Long, wanted: (Reading) -> Boolean) {
        withTimeoutOrNull(limitMs) { readings.first(wanted) }
    }

    /** L'image passe à [onImage], qui doit la fermer. */
    fun startBurst(onImage: (Image) -> Unit) {
        // Les photos d'une rafale gardent le rendu du téléphone : l'app n'a pas le temps de les développer.
        if (developed) {
            requests.plain = false
            usualFrom = Long.MAX_VALUE
        }
        onBurst = onImage
        streams.ring?.clear()
        refresh()
    }

    fun stopBurst() {
        onBurst = null
        if (developed) requests.plain = true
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
        override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) = pulse.miss()

        override fun onCaptureBufferLost(session: CameraCaptureSession, request: CaptureRequest, target: Surface, frameNumber: Long) = pulse.miss()

        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            pulse.beat()
            val reading = Reading(result.frameNumber, result, focuses)
            if (!quickened) controls.shutterNs?.let { quickened = quickened(reading, it) }
            reading.timestamp?.let { recent[it] = reading }
            if (steady == null && reading.exposed && !reading.apart) steady = reading.timestamp
            readings.tryEmit(reading)
            onReading(reading)
        }
    }

    /** Au début d'une rafale, guette la première image que le téléphone développe à sa façon. */
    private inner class Awaiting : Watcher() {
        override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
            usualFrom = minOf(usualFrom, timestamp)
        }
    }

    /** La vitesse imposée se lit dans l'image. L'obturateur l'arrondit à sa propre marche : à un dixième près, c'est la bonne. */
    private fun quickened(reading: Reading, wanted: Long): Boolean =
        (abs((reading.exposureNs ?: 0) - wanted) < wanted / CLOSE).also { if (it) trials.works(quick) }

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
        const val QUICK = "vitesse imposée"
        const val SHORT = "poses courtes"
        const val FLASH = "flash en RAW"
        const val WAITING_READINGS = 32
        const val SAME_ZOOM = 0.002f
        const val PHOTOS_AT_ONCE = 3
        const val QUALITY: Byte = 97
        const val FOCUS_MS = 2_500L
        const val EXPOSURE_MS = 800L
        const val SHARP_MS = 500L
        const val BRIEF_MS = 700L
        const val LIT_MS = 3_000L
        const val CLOSE = 10
        const val POLL_MS = 10L
        const val FLASH_START_MS = 400L
        const val FLASH_MS = 2_000L
        const val TRIGGER_MS = 1_000L
        const val PHOTO_MS = 6_000L
    }
}

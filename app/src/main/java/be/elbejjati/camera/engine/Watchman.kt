package be.elbejjati.camera.engine

import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.ContrastWatch
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Glance
import be.elbejjati.camera.model.MotionMeter
import be.elbejjati.camera.model.ShutterRule
import be.elbejjati.camera.model.YuvPlanes
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ce que la caméra mesure et montre, pour savoir quelle vitesse la scène demande et permet.
 *
 * @param brightness en EV à 100 ISO. @param lowestIso sensibilité la plus basse de l'objectif.
 */
data class Metering(val brightness: Float? = null, val aperture: Float = 0f, val lowestIso: Int = 0, val zoom: Float = 1f)

/** Regarde les images du viseur sur son propre fil, à un rythme qui ménage la batterie, et dit ce qu'il y voit. */
class Watchman(private val faces: FaceFinder, private val codes: CodeFinder) {
    private val handler = Handler(HandlerThread("sight", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    private val _sight = MutableStateFlow(Sight())
    val sight: StateFlow<Sight> = _sight

    @Volatile
    var lookout = Lookout()

    @Volatile
    var metering = Metering()

    private val _middle = MutableStateFlow<Float?>(null)

    /** Clarté du milieu de l'image dans le viseur, de 0 à 1 : la photo Auto la reprend. */
    val middle: Float? get() = _middle.value

    /** Photos au flash en cours, et la clarté de chaque image pendant ce temps-là. */
    private val flashing = AtomicInteger()
    private val middles = MutableSharedFlow<Pair<Long, Float>>(replay = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Garder aussi une image plus fine, pour la comparer à une image RAW. */
    @Volatile
    var viewing = false

    @Volatile
    var view: Glance? = null
        private set
    private var nextFaces = 0L
    private var nextCodes = 0L
    private var nextScene = 0L
    private var seenFace = 0L
    private var seenCode = 0L
    private val glances = ArrayDeque<Glance>()
    private var zoom = 1f
    private var zoomedAt = 0L
    private var contrast = ContrastWatch()
    private var shutter = ShutterRule()

    /**
     * Regarde le flux d'analyse, tant que la session le garde ouvert.
     *
     * @param onImage appelé à chaque image reçue.
     */
    fun watch(streams: Streams, onImage: () -> Unit) {
        // Fermer le lecteur pendant qu'on lit son image libérerait la mémoire sous nos pieds : on retient les flux le temps de la lire.
        streams.sight?.setOnImageAvailableListener({ reader ->
            onImage()
            streams.hold()?.use { look(reader) }
        }, handler)
    }

    /**
     * Le temps d'une photo au flash, lit la clarté de toutes les images, sans en sauter une, et ne cherche rien d'autre. Le téléphone
     * développe lui-même l'image de l'éclair : la photo n'a pas d'autre repère.
     *
     * @return à fermer quand la photo est prise.
     */
    fun flashing(): AutoCloseable {
        flashing.incrementAndGet()
        return AutoCloseable { flashing.decrementAndGet() }
    }

    /** Clarté du milieu de l'image prise à cet instant, ou null si elle n'est pas venue. */
    suspend fun middleAt(time: Long): Float? =
        withTimeoutOrNull(MIDDLE_MS) { middles.first { it.first >= time } }?.takeIf { it.first == time }?.second

    /** La même, en laissant à une caméra qui vient de s'ouvrir le temps de la montrer. */
    suspend fun middleSoon(): Float? = middle ?: withTimeoutOrNull(MIDDLE_MS) { _middle.first { it != null } }

    fun forget() = handler.post {
        glances.clear()
        view = null
        _middle.value = null
        contrast = ContrastWatch()
        shutter = ShutterRule()
        _sight.value = Sight()
    }

    private fun look(reader: ImageReader) {
        val image = try {
            if (flashing.get() == 0) reader.acquireLatestImage() else reader.acquireNextImage()
        } catch (_: IllegalStateException) {
            // Le lecteur vient d'être fermé.
            null
        } ?: return
        image.use(::read)
    }

    private fun read(image: Image) {
        if (flashing.get() > 0) {
            middles.tryEmit(image.timestamp to image.yuv().glance(image.timestamp).middle())
            return
        }
        val now = SystemClock.elapsedRealtime()
        val wanted = lookout
        val before = _sight.value
        val wantFaces = wanted.faces && now >= nextFaces
        val wantCodes = wanted.codes && now >= nextCodes
        val wantScene = wanted.scene && now >= nextScene
        val planes = if (wantFaces || wantCodes || wantScene) image.yuv() else null
        val found = if (planes != null && wantFaces) faces(faces.find(planes, wanted.rotation), before.faces, now) else before.faces
        val code = if (planes != null && wantCodes) code(codes.find(planes), before.code, now) else before.code
        val scene = if (planes != null && wantScene) scene(planes, image.timestamp, now) else before.scene
        _sight.value = Sight(
            faces = found.takeIf { wanted.faces }.orEmpty(),
            code = code.takeIf { wanted.codes },
            scene = scene.takeIf { wanted.scene } ?: Scene(),
        )
    }

    /** Un visage qui cligne ou se tourne disparaît un instant : on garde sa place un court moment. */
    private fun faces(found: List<Face>, before: List<Face>, now: Long): List<Face> {
        if (found.isNotEmpty()) seenFace = now
        nextFaces = now + if (now - seenFace < ATTENTIVE_MS) FACES_MS else IDLE_FACES_MS
        return found.ifEmpty { if (now - seenFace < KEEP_FACE_MS) before else emptyList() }
    }

    private fun code(found: CodeHit?, before: CodeHit?, now: Long): CodeHit? {
        if (found != null) seenCode = now
        nextCodes = now + CODES_MS
        return found ?: before.takeIf { now - seenCode < KEEP_CODE_MS }
    }

    /** Un mouvement se mesure entre deux images séparées d'un dixième de seconde : plus proches, il serait trop petit. */
    private fun scene(planes: YuvPlanes, time: Long, now: Long): Scene {
        nextScene = now + SCENE_MS
        view = if (viewing) planes.glance(time, FINE) else null
        val glance = planes.glance(time)
        while (glances.size > 1 && time - glances[1].timeNs >= APART_NS) glances.removeFirst()
        val old = glances.firstOrNull()?.takeIf { time - it.timeNs in APART_NS..TOO_OLD_NS }
        glances += glance
        _middle.value = glance.middle()
        val light = metering
        if (light.zoom != zoom) {
            zoom = light.zoom
            zoomedAt = now
        }
        // Zoomer agrandit tout : ce n'est pas un sujet qui bouge.
        val subject = old?.takeIf { now - zoomedAt > ZOOMING_MS }?.let { MotionMeter.between(it, glance) }?.subject ?: 0f
        return Scene(contrast.next(glance), shutter.next(subject, light.brightness, light.aperture, light.lowestIso))
    }

    private companion object {
        const val FACES_MS = 80L
        const val IDLE_FACES_MS = 250L
        const val ATTENTIVE_MS = 2_000L
        const val KEEP_FACE_MS = 350L
        const val CODES_MS = 160L
        const val SCENE_MS = 90L
        const val MIDDLE_MS = 300L
        const val FINE = 320
        const val APART_NS = 90_000_000L
        const val TOO_OLD_NS = 400_000_000L

        /** Les deux images comparées doivent dater d'après le zoom. */
        const val ZOOMING_MS = 450L

        /** Un essai sur deux est en négatif : il faut patienter plus qu'un tour avant de dire que le code est parti. */
        const val KEEP_CODE_MS = 900L
    }
}

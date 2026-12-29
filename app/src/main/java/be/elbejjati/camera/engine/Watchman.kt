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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lumière que la caméra mesure, pour savoir quelle vitesse la scène permet.
 *
 * @param brightness en EV à 100 ISO. @param lowestIso sensibilité la plus basse de l'objectif.
 */
data class Metering(val brightness: Float? = null, val aperture: Float = 0f, val lowestIso: Int = 0)

/** Regarde les images du viseur sur son propre fil, à un rythme qui ménage la batterie, et dit ce qu'il y voit. */
class Watchman(private val faces: FaceFinder, private val codes: CodeFinder) {
    private val handler = Handler(HandlerThread("sight", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    private val _sight = MutableStateFlow(Sight())
    val sight: StateFlow<Sight> = _sight

    @Volatile
    var lookout = Lookout()

    @Volatile
    var metering = Metering()

    /** Clarté du milieu de l'image dans le viseur, de 0 à 1 : la photo Auto la reprend. */
    @Volatile
    var middle: Float? = null
        private set

    /** Une image à ne pas manquer, et sa clarté dès qu'elle est lue. */
    private class Awaited(val time: Long) {
        val middle = CompletableDeferred<Float?>()
    }

    @Volatile
    private var awaited: Awaited? = null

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
     * La clarté du milieu de l'image prise à cet instant, qui n'est pas encore arrivée. Le téléphone la développe lui-même : une photo
     * au flash n'a pas d'autre repère.
     *
     * @return null si l'image n'est pas venue.
     */
    fun glimpse(time: Long): Deferred<Float?> = Awaited(time).also { awaited = it }.middle

    fun forget() = handler.post {
        glances.clear()
        view = null
        middle = null
        contrast = ContrastWatch()
        shutter = ShutterRule()
        _sight.value = Sight()
    }

    private fun look(reader: ImageReader) {
        val image = try {
            // D'habitude, seule la dernière compte. Celle qu'on attend ne doit pas être sautée.
            if (awaited == null) reader.acquireLatestImage() else reader.acquireNextImage()
        } catch (_: IllegalStateException) {
            // Le lecteur vient d'être fermé.
            null
        } ?: return
        image.use(::read)
    }

    private fun read(image: Image) {
        awaited?.takeIf { image.timestamp >= it.time }?.let {
            it.middle.complete(if (image.timestamp == it.time) image.yuv().glance(image.timestamp).middle() else null)
            awaited = null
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
        middle = glance.middle()
        val light = metering
        val subject = old?.let { MotionMeter.between(it, glance) }?.subject ?: 0f
        return Scene(contrast.next(glance), shutter.next(subject, light.brightness, light.aperture, light.lowestIso))
    }

    private companion object {
        const val FACES_MS = 80L
        const val IDLE_FACES_MS = 250L
        const val ATTENTIVE_MS = 2_000L
        const val KEEP_FACE_MS = 350L
        const val CODES_MS = 160L
        const val SCENE_MS = 90L
        const val FINE = 320
        const val APART_NS = 90_000_000L
        const val TOO_OLD_NS = 400_000_000L

        /** Un essai sur deux est en négatif : il faut patienter plus qu'un tour avant de dire que le code est parti. */
        const val KEEP_CODE_MS = 900L
    }
}

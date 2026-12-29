package be.elbejjati.camera.engine

import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Regarde les images du viseur sur son propre fil, à un rythme qui ménage la batterie, et dit ce qu'il y voit. */
class Watchman(private val faces: FaceFinder, private val codes: CodeFinder) {
    private val handler = Handler(HandlerThread("sight", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    private val _sight = MutableStateFlow(Sight())
    val sight: StateFlow<Sight> = _sight

    @Volatile
    var lookout = Lookout()
    private var nextFaces = 0L
    private var nextCodes = 0L
    private var seenFace = 0L
    private var seenCode = 0L

    /** Regarde le flux d'analyse, tant que la session le garde ouvert. */
    fun watch(streams: Streams) {
        // Fermer le lecteur pendant qu'on lit son image libérerait la mémoire sous nos pieds : on retient les flux le temps de la lire.
        streams.sight?.setOnImageAvailableListener({ reader -> streams.hold()?.use { look(reader) } }, handler)
    }

    fun forget() = handler.post { _sight.value = Sight() }

    private fun look(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: IllegalStateException) {
            // Le lecteur vient d'être fermé.
            null
        } ?: return
        image.use(::read)
    }

    private fun read(image: Image) {
        val now = SystemClock.elapsedRealtime()
        val wanted = lookout
        val before = _sight.value
        val wantFaces = wanted.faces && now >= nextFaces
        val wantCodes = wanted.codes && now >= nextCodes
        if (!wantFaces && !wantCodes) {
            _sight.value = Sight(before.faces.takeIf { wanted.faces }.orEmpty(), before.code.takeIf { wanted.codes })
            return
        }
        val planes = image.yuv()
        val found = if (wantFaces) faces(faces.find(planes, wanted.rotation), before.faces, now) else before.faces
        val code = if (wantCodes) code(codes.find(planes), before.code, now) else before.code
        _sight.value = Sight(found.takeIf { wanted.faces }.orEmpty(), code.takeIf { wanted.codes })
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

    private companion object {
        const val FACES_MS = 80L
        const val IDLE_FACES_MS = 250L
        const val ATTENTIVE_MS = 2_000L
        const val KEEP_FACE_MS = 350L
        const val CODES_MS = 160L

        /** Un essai sur deux est en négatif : il faut patienter plus qu'un tour avant de dire que le code est parti. */
        const val KEEP_CODE_MS = 900L
    }
}

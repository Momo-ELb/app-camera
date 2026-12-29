package be.elbejjati.camera.diagnostic.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/** Réponse à une prise de vue : le résultat, ou la raison de l'échec. */
class Shot(val result: TotalCaptureResult?, val failure: String?)

/** Une demande répétée. @param ended elle a été remplacée, et toutes ses réponses sont arrivées. */
class Loop(val shots: ReceiveChannel<Shot>, val ended: Deferred<Unit>)

/** Une session ouverte. Chaque envoi a son propre canal de résultats : ils ne se mélangent jamais. */
class LabSession(val session: CameraCaptureSession, private val executor: Executor) {

    /** Envoie la requête en boucle. */
    fun repeat(request: CaptureRequest): ReceiveChannel<Shot> = collector().also {
        session.setSingleRepeatingRequest(request, executor, it)
    }.shots

    /** La même chose, quand il faut savoir si quelque chose est encore en route. @param seen reçoit aussi chaque réponse. */
    fun loop(request: CaptureRequest, seen: MutableCollection<Shot>): Loop = object : Collector() {
        override fun keep(shot: Shot) {
            seen += shot
            super.keep(shot)
        }
    }.let {
        session.setSingleRepeatingRequest(request, executor, it)
        Loop(it.shots, it.ended)
    }

    fun repeatAll(requests: List<CaptureRequest>): ReceiveChannel<Shot> = collector().also {
        session.setRepeatingBurstRequests(requests, executor, it)
    }.shots

    /** Session à haute vitesse : Android découpe lui-même la requête en rafale. */
    fun repeatHighSpeed(request: CaptureRequest): ReceiveChannel<Shot> {
        val fast = session as CameraConstrainedHighSpeedCaptureSession
        return repeatAll(fast.createHighSpeedRequestList(request))
    }

    suspend fun capture(request: CaptureRequest, timeoutMs: Long = SHOT_MS): Shot =
        burst(listOf(request), timeoutMs).firstOrNull() ?: Shot(null, "pas de réponse en $timeoutMs ms")

    /** Envoie une rafale et attend toutes ses réponses, dans l'ordre d'arrivée. */
    suspend fun burst(requests: List<CaptureRequest>, timeoutMs: Long = SHOT_MS): List<Shot> {
        val collector = collector()
        session.captureBurstRequests(requests, executor, collector)
        return collector.shots.take(requests.size, timeoutMs)
    }

    private fun collector() = object : Collector() {}

    private abstract class Collector : CameraCaptureSession.CaptureCallback() {
        val shots = Channel<Shot>(Channel.UNLIMITED)
        val ended = CompletableDeferred<Unit>()

        open fun keep(shot: Shot) {
            shots.trySend(shot)
        }

        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) = keep(Shot(result, null))

        override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) =
            keep(Shot(null, if (failure.reason == CaptureFailure.REASON_FLUSHED) "annulée" else "erreur du pilote"))

        override fun onCaptureSequenceCompleted(session: CameraCaptureSession, sequenceId: Int, frameNumber: Long) {
            ended.complete(Unit)
        }

        override fun onCaptureSequenceAborted(session: CameraCaptureSession, sequenceId: Int) {
            ended.complete(Unit)
        }
    }

    companion object {
        const val SHOT_MS = 6_000L
    }
}

/** Session d'un traitement du fabricant : le téléphone enchaîne lui-même les poses et rend une seule photo. */
class ExtensionSession(private val session: CameraExtensionSession, private val executor: Executor) {
    private val silent = object : CameraExtensionSession.ExtensionCaptureCallback() {}

    fun repeat(request: CaptureRequest) {
        session.setRepeatingRequest(request, executor, silent)
    }

    fun capture(request: CaptureRequest) {
        session.capture(request, executor, silent)
    }

    fun stop() {
        session.stopRepeating()
        session.close()
    }
}

/** Prend jusqu'à [count] éléments, sans attendre plus que [timeoutMs] en tout. */
suspend fun <T> ReceiveChannel<T>.take(count: Int, timeoutMs: Long): List<T> {
    val taken = ArrayList<T>(count)
    withTimeoutOrNull(timeoutMs) {
        while (taken.size < count) taken += receive()
    }
    return taken
}

val List<Shot>.results: List<TotalCaptureResult> get() = mapNotNull { it.result }

val TotalCaptureResult.timestamp: Long? get() = get(CaptureResult.SENSOR_TIMESTAMP)

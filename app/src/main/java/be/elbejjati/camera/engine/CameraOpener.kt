package be.elbejjati.camera.engine

import android.annotation.SuppressLint
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Ouvre une caméra, surveille ses pannes et attend qu'elle soit vraiment fermée. */
class CameraOpener(private val manager: CameraManager, private val executor: Executor) {
    private class Opened(val device: CameraDevice, val failure: CompletableDeferred<CameraFailure>, val closed: CompletableDeferred<Unit>)

    /** Une panne pendant [block] l'arrête aussitôt, au lieu de le laisser attendre des images qui ne viendront plus. */
    suspend fun <T> use(id: String, block: suspend (CameraDevice) -> T): T {
        val opened = open(id)
        try {
            return coroutineScope {
                val guard = launch { throw opened.failure.await() }
                block(opened.device).also { guard.cancel() }
            }
        } finally {
            withContext(NonCancellable) {
                opened.device.close()
                // Rouvrir avant la vraie fermeture échouerait.
                withTimeoutOrNull(CLOSE_MS) { opened.closed.await() }
            }
        }
    }

    /** Émet chaque fois que cette caméra se libère, et tout de suite si elle est libre. */
    fun freed(id: String): Flow<Unit> = callbackFlow {
        val callback = object : CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(cameraId: String) {
                if (cameraId == id) trySend(Unit)
            }
        }
        manager.registerAvailabilityCallback(executor, callback)
        awaitClose { manager.unregisterAvailabilityCallback(callback) }
    }

    private suspend fun open(id: String): Opened {
        val opening = Opening()
        connect(id, opening)
        var kept = false
        try {
            val device = withTimeoutOrNull(OPEN_MS) { opening.device.await() }
                ?: throw CameraFailure(Trouble.FAILED, "caméra $id : pas de réponse en $OPEN_MS ms")
            kept = true
            return Opened(device, opening.failure, opening.closed)
        } finally {
            if (!kept) withContext(NonCancellable) { withTimeoutOrNull(CLOSE_MS) { opening.abandon() } }
        }
    }

    // L'écran ouvre la caméra seulement quand l'autorisation est donnée. Si elle est retirée entre-temps, l'erreur est dite.
    @SuppressLint("MissingPermission")
    private fun connect(id: String, opening: Opening) = try {
        manager.openCamera(id, executor, opening)
    } catch (refused: CameraAccessException) {
        throw CameraFailure(trouble(refused), "caméra $id : ouverture refusée", refused)
    } catch (refused: SecurityException) {
        throw CameraFailure(Trouble.DISABLED, "caméra $id : autorisation absente", refused)
    } catch (unknown: IllegalArgumentException) {
        // Pendant que le service caméra redémarre, le téléphone ne connaît plus aucune caméra.
        throw CameraFailure(Trouble.FAILED, "caméra $id : inconnue", unknown)
    }

    private fun trouble(refused: CameraAccessException) = when (refused.reason) {
        CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> Trouble.IN_USE
        CameraAccessException.CAMERA_DISABLED -> Trouble.DISABLED
        else -> Trouble.FAILED
    }

    /** Suit une caméra de son ouverture à sa fermeture, toujours sur le fil de la caméra. */
    private class Opening : CameraDevice.StateCallback() {
        val device = CompletableDeferred<CameraDevice>()
        val failure = CompletableDeferred<CameraFailure>()
        val closed = CompletableDeferred<Unit>()
        private var abandoned = false

        /** Plus personne n'attend cette caméra : elle se ferme, même si elle s'ouvre seulement maintenant. */
        suspend fun abandon() {
            abandoned = true
            if (device.isCompleted && !device.isCancelled) device.await().close()
            closed.await()
        }

        override fun onOpened(camera: CameraDevice) {
            if (abandoned) camera.close() else device.complete(camera)
        }

        override fun onDisconnected(camera: CameraDevice) = fail(camera, CameraFailure(Trouble.IN_USE, "caméra ${camera.id} : prise par une autre app"))

        override fun onError(camera: CameraDevice, error: Int) {
            val trouble = when (error) {
                ERROR_CAMERA_IN_USE, ERROR_MAX_CAMERAS_IN_USE -> Trouble.IN_USE
                ERROR_CAMERA_DISABLED -> Trouble.DISABLED
                else -> Trouble.FAILED
            }
            fail(camera, CameraFailure(trouble, "caméra ${camera.id} : erreur $error"))
        }

        override fun onClosed(camera: CameraDevice) {
            closed.complete(Unit)
        }

        private fun fail(camera: CameraDevice, cause: CameraFailure) {
            if (!device.completeExceptionally(cause)) failure.complete(cause)
            camera.close()
        }
    }

    private companion object {
        const val OPEN_MS = 8_000L
        const val CLOSE_MS = 2_000L
    }
}

/** Adresse une demande à la caméra. Si elle est partie entre-temps, la même erreur le dit partout. */
inline fun <T> ask(what: String, block: () -> T): T = try {
    block()
} catch (gone: CameraAccessException) {
    throw CameraFailure(Trouble.FAILED, what, gone)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (gone: IllegalStateException) {
    throw CameraFailure(Trouble.FAILED, what, gone)
}

/** Ouvre une session sur ces flux. */
suspend fun CameraDevice.session(outputs: List<OutputConfiguration>, executor: Executor, parameters: CaptureRequest?): CameraCaptureSession =
    withTimeoutOrNull(SESSION_MS) {
        suspendCancellableCoroutine { waiting ->
            ask("session refusée") { createCaptureSession(configuration(outputs, executor, parameters, Configuring(waiting))) }
        }
    } ?: throw CameraFailure(Trouble.FAILED, "session : pas de réponse en $SESSION_MS ms")

fun configuration(
    outputs: List<OutputConfiguration>,
    executor: Executor,
    parameters: CaptureRequest?,
    callback: CameraCaptureSession.StateCallback,
) = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback).apply {
    parameters?.let { sessionParameters = it }
}

private class Configuring(private val waiting: CancellableContinuation<CameraCaptureSession>) : CameraCaptureSession.StateCallback() {
    override fun onConfigured(session: CameraCaptureSession) {
        if (waiting.isActive) waiting.resume(session) else session.close()
    }

    override fun onConfigureFailed(session: CameraCaptureSession) {
        if (waiting.isActive) waiting.resumeWithException(SessionRefused())
    }
}

/** La caméra ne sait pas remplir tous ces flux à la fois. */
class SessionRefused : Exception("combinaison de flux refusée")

private const val SESSION_MS = 5_000L

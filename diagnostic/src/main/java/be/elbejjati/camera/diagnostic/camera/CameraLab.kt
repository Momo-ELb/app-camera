package be.elbejjati.camera.diagnostic.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.engine.CameraBlocked
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Erreur signalée par la caméra, avec l'étape où elle est arrivée. */
class CameraFailure(stage: String, detail: String, cause: Throwable? = null) : Exception("$stage : $detail", cause)

/**
 * Ouvre et ferme les caméras pour les tests. Une erreur du téléphone pendant un test l'arrête aussitôt, au lieu de le
 * laisser attendre des images qui ne viendront plus.
 */
@Singleton
class CameraLab @Inject constructor(@ApplicationContext context: Context) {
    val manager: CameraManager = checkNotNull(context.getSystemService(CameraManager::class.java))

    private val cameraHandler = handler("camera")
    private val executor = Executor { cameraHandler.post(it) }

    /** Les images arrivent sur un autre fil que les résultats : les mesurer ne retarde pas la caméra. */
    private val frameHandler = handler("frames")

    private fun handler(name: String) = Handler(HandlerThread(name).apply { start() }.looper)

    fun characteristics(id: String): CameraCharacteristics = manager.getCameraCharacteristics(id)

    /** @param tries nombre d'essais si la caméra est encore prise. */
    suspend fun <T> withCamera(id: String, tries: Int = OPEN_TRIES, block: suspend (LabCamera) -> T): T {
        val camera = openPatiently(id, tries)
        try {
            return coroutineScope {
                val guard = launch { throw camera.failure.await() }
                block(camera).also { guard.cancel() }
            }
        } finally {
            withContext(NonCancellable) { camera.shutdown() }
        }
    }

    /** La caméra précédente met parfois un instant à se libérer : on insiste un peu avant de la dire bloquée. */
    private suspend fun openPatiently(id: String, tries: Int): LabCamera {
        repeat(tries - 1) {
            try {
                return open(id)
            } catch (_: CameraBlocked) {
                delay(OPEN_AGAIN_MS)
            }
        }
        return open(id)
    }

    /** Après un plantage du service caméra, attend qu'il accepte de nouveau d'ouvrir. Rend le délai, ou null. */
    suspend fun awaitRecovery(id: String): Long? {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < RECOVERY_MS) {
            try {
                open(id).shutdown()
                return SystemClock.elapsedRealtime() - start
            } catch (_: CameraFailure) {
                delay(RETRY_MS)
            } catch (_: CameraBlocked) {
                delay(RETRY_MS)
            } catch (_: CameraAccessException) {
                delay(RETRY_MS)
            } catch (_: IllegalArgumentException) {
                // Pendant son redémarrage, le service caméra ne connaît plus aucune caméra.
                delay(RETRY_MS)
            }
        }
        return null
    }

    /** Un pilote planté peut ne jamais répondre : passé ce délai, la caméra est dite bloquée. */
    private suspend fun open(id: String): LabCamera {
        val failure = CompletableDeferred<CameraFailure>()
        val closed = CompletableDeferred<Unit>()
        val device = withTimeoutOrNull(OPEN_MS) {
            suspendCancellableCoroutine<CameraDevice> { waiting -> connect(id, Opening(id, waiting, failure, closed)) }
        } ?: throw CameraBlocked("caméra $id : pas de réponse en $OPEN_MS ms")
        return LabCamera(device, characteristics(id), executor, frameHandler, failure, closed)
    }

    // L'autorisation est demandée par l'écran avant de lancer le moindre test.
    @SuppressLint("MissingPermission")
    private fun connect(id: String, opening: Opening) = try {
        manager.openCamera(id, executor, opening)
    } catch (refused: CameraAccessException) {
        throw if (refused.reason in REFUSED) CameraBlocked(ProbeRunner.describe(refused)) else refused
    }

    /** Suit une caméra de son ouverture à sa fermeture. */
    private class Opening(
        private val id: String,
        private val waiting: CancellableContinuation<CameraDevice>,
        private val failure: CompletableDeferred<CameraFailure>,
        private val closed: CompletableDeferred<Unit>,
    ) : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (waiting.isActive) waiting.resume(camera) else camera.close()
        }

        override fun onDisconnected(camera: CameraDevice) = fail(camera, CameraFailure("caméra $id", "déconnectée"))

        override fun onError(camera: CameraDevice, error: Int) {
            if (error in TAKEN && waiting.isActive) waiting.resumeWithException(CameraBlocked("caméra $id : ${errorName(error)}"))
            fail(camera, CameraFailure("caméra $id", errorName(error)))
        }

        override fun onClosed(camera: CameraDevice) {
            closed.complete(Unit)
        }

        private fun fail(camera: CameraDevice, cause: CameraFailure) {
            if (waiting.isActive) waiting.resumeWithException(cause) else failure.complete(cause)
            camera.close()
        }
    }

    companion object {
        private const val RECOVERY_MS = 20_000L
        private const val RETRY_MS = 400L
        private const val OPEN_MS = 8_000L
        private const val OPEN_TRIES = 4
        private const val OPEN_AGAIN_MS = 800L

        /** Une autre session, ou un test précédent, tient encore la caméra. */
        private val TAKEN = setOf(
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE,
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE,
        )
        private val REFUSED = setOf(CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE)

        fun errorName(error: Int) = when (error) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "déjà utilisée"
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "trop de caméras ouvertes"
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "désactivée"
            CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "erreur du pilote (ERROR_CAMERA_DEVICE)"
            CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "service caméra tombé (ERROR_CAMERA_SERVICE)"
            else -> "erreur $error"
        }
    }
}

/** Une caméra ouverte, avec tout ce qu'elle alimente. */
class LabCamera(
    val device: CameraDevice,
    val info: CameraCharacteristics,
    private val executor: Executor,
    val frameHandler: Handler,
    val failure: CompletableDeferred<CameraFailure>,
    private val closed: CompletableDeferred<Unit>,
) {
    private val owned = ArrayList<AutoCloseable>()

    /**
     * Confie une ressource à la caméra, qui la fermera après elle-même. Fermer un flux que la caméra remplit encore peut
     * faire tomber le pilote.
     */
    fun <T : AutoCloseable> own(resource: T): T = resource.also(owned::add)

    fun <T> tap(format: Int, size: Size, maxImages: Int = FrameTap.DEFAULT_IMAGES, hold: Int = 0, measure: (Image) -> T): FrameTap<T> =
        own(FrameTap(format, size, frameHandler, maxImages, hold, measure = measure))

    /** Viseur de test, mesuré à chaque image. */
    fun previewTap(size: Size = Bench.previewSize(info)): FrameTap<Look> = tap(ImageFormat.YUV_420_888, size, measure = ImageMath::look)

    suspend fun session(surfaces: List<Surface>): LabSession = session(surfaces.map(::OutputConfiguration), parameters = null)

    suspend fun session(
        outputs: List<OutputConfiguration>,
        parameters: CaptureRequest?,
        type: Int = SessionConfiguration.SESSION_REGULAR,
    ): LabSession {
        val session = withTimeoutOrNull(SESSION_MS) {
            suspendCancellableCoroutine<CameraCaptureSession> { waiting ->
                val callback = object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (waiting.isActive) waiting.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (waiting.isActive) waiting.resumeWithException(CameraFailure("session", "combinaison de flux refusée"))
                    }
                }
                val configuration = SessionConfiguration(type, outputs, executor, callback)
                parameters?.let { configuration.sessionParameters = it }
                device.createCaptureSession(configuration)
            }
        } ?: throw CameraFailure("session", "pas de réponse en $SESSION_MS ms")
        return LabSession(session, executor)
    }

    /** Session d'un traitement du fabricant qu'Android ouvre à toutes les apps, comme le mode nuit. */
    suspend fun extension(type: Int, outputs: List<OutputConfiguration>): ExtensionSession {
        val session = withTimeoutOrNull(SESSION_MS) {
            suspendCancellableCoroutine<CameraExtensionSession> { waiting ->
                val callback = object : CameraExtensionSession.StateCallback() {
                    override fun onConfigured(session: CameraExtensionSession) {
                        if (waiting.isActive) waiting.resume(session) else session.close()
                    }

                    override fun onConfigureFailed(session: CameraExtensionSession) {
                        if (waiting.isActive) waiting.resumeWithException(CameraFailure("extension", "refusée"))
                    }
                }
                device.createExtensionSession(ExtensionSessionConfiguration(type, outputs, executor, callback))
            }
        } ?: throw CameraFailure("extension", "pas de réponse en $SESSION_MS ms")
        return ExtensionSession(session, executor)
    }

    fun request(
        targets: List<Surface>,
        template: Int = CameraDevice.TEMPLATE_PREVIEW,
        configure: CaptureRequest.Builder.() -> Unit = {},
    ): CaptureRequest = device.createCaptureRequest(template).apply {
        targets.forEach(::addTarget)
        configure()
    }.build()

    /** Attend la vraie fermeture : ouvrir la caméra suivante trop tôt échouerait. */
    suspend fun shutdown() {
        device.close()
        withTimeoutOrNull(CLOSE_MS) { closed.await() }
        owned.asReversed().forEach { it.close() }
        owned.clear()
    }

    private companion object {
        const val CLOSE_MS = 2_000L
        const val SESSION_MS = 8_000L
    }
}

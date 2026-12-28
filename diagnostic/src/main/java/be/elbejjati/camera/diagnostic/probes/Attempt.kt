package be.elbejjati.camera.diagnostic.probes

import be.elbejjati.camera.diagnostic.engine.CameraBlocked
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Une partie de fiche qui échoue est notée comme telle, sans perdre le reste de la fiche. */
internal inline fun attempt(read: () -> JsonElement): JsonElement = try {
    read()
} catch (stop: CancellationException) {
    throw stop
} catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
    buildJsonObject { put("error", ProbeRunner.describe(failure)) }
}

/**
 * Un essai de caméra parmi d'autres : s'il échoue, [onFailure] dit quoi noter et les suivants ont lieu. Une caméra bloquée,
 * elle, remonte : l'essai n'a pas eu lieu, le noter comme refusé serait faux.
 */
internal suspend fun <T> tryOut(onFailure: suspend (Exception) -> T, essay: suspend () -> T): T = try {
    essay()
} catch (stop: CancellationException) {
    throw stop
} catch (blocked: CameraBlocked) {
    throw blocked
} catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
    currentCoroutineContext().ensureActive()
    onFailure(failure)
}

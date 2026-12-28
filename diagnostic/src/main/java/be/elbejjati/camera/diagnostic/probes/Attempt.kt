package be.elbejjati.camera.diagnostic.probes

import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import kotlinx.coroutines.CancellationException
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

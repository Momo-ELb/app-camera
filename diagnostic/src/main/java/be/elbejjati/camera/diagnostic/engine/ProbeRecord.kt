package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.obj
import be.elbejjati.camera.diagnostic.model.text
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Comment un test s'est terminé. CRASHED : l'app ou le téléphone est tombé pendant le test. */
enum class Outcome { DONE, FAILED, TIMEOUT, CRASHED }

data class ProbeRecord(
    val id: String,
    val outcome: Outcome,
    val durationMs: Long,
    val data: JsonObject = JsonObject(emptyMap()),
    val error: String? = null,
    val revision: Int = 1,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("outcome", outcome.name)
        put("durationMs", durationMs)
        if (revision > 1) put("revision", revision)
        error?.let { put("error", it) }
        put("data", data)
    }

    companion object {
        fun fromJson(json: JsonObject): ProbeRecord? {
            val id = json.text("id") ?: return null
            val outcome = Outcome.entries.firstOrNull { it.name == json.text("outcome") } ?: return null
            return ProbeRecord(
                id = id,
                outcome = outcome,
                durationMs = json.number("durationMs")?.toLong() ?: 0,
                data = json.obj("data") ?: JsonObject(emptyMap()),
                error = json.text("error"),
                revision = json.number("revision")?.toInt() ?: 1,
            )
        }
    }
}

package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.obj
import be.elbejjati.camera.diagnostic.model.text
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream

/**
 * Carnet du diagnostic, écrit sur le disque avant et après chaque test. Si un test fait tomber l'app, le service caméra ou
 * le téléphone entier, les réponses déjà obtenues sont intactes et on sait lequel est en cause.
 *
 * Une ligne de JSON par événement : « begin », « start », « stop » (interrompu par l'utilisateur) ou « end ».
 */
class Journal(private val file: File) {

    /** État relu sur le disque. [crashed] : test commencé, jamais fini ni interrompu. */
    data class State(val stamp: String, val records: Map<String, ProbeRecord>, val crashed: String?)

    /** Commence un nouveau diagnostic. [stamp] identifie la version de l'app et du système. */
    @Synchronized
    fun begin(stamp: String) {
        file.parentFile?.mkdirs()
        file.delete()
        append(event("begin") { put("stamp", stamp) })
    }

    fun started(id: String) = append(event("start") { put("id", id) })

    fun stopped(id: String) = append(event("stop") { put("id", id) })

    fun finished(record: ProbeRecord) = append(event("end") { put("record", record.toJson()) })

    /** null s'il n'y a aucun diagnostic en cours. */
    @Synchronized
    fun read(): State? {
        if (!file.exists()) return null
        var stamp: String? = null
        var open: String? = null
        val records = LinkedHashMap<String, ProbeRecord>()
        file.forEachLine { line ->
            val event = parse(line) ?: return@forEachLine
            when (event.text("event")) {
                "begin" -> stamp = event.text("stamp")
                "start" -> open = event.text("id")
                "stop" -> open = null
                "end" -> {
                    open = null
                    event.obj("record")?.let(ProbeRecord::fromJson)?.let { records[it.id] = it }
                }
            }
        }
        return stamp?.let { State(it, records, open) }
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    @Synchronized
    private fun append(event: JsonObject) {
        FileOutputStream(file, true).use { out ->
            out.write((event.toString() + "\n").toByteArray())
            // Sans cela, un redémarrage brutal du téléphone perdrait les dernières lignes.
            out.fd.sync()
        }
    }

    private fun event(name: String, fill: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("event", name)
        fill()
    }

    /** Une ligne coupée par un plantage est ignorée. */
    private fun parse(line: String): JsonObject? = try {
        Json.parseToJsonElement(line) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
}

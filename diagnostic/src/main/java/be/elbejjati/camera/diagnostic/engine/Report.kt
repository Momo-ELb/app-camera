package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.Answer
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.Lens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Le rapport à partager : un ZIP avec les mesures, un résumé lisible et, au choix, les petites photos du test. */
class Report(
    private val phone: String,
    private val stamp: String,
    private val lenses: List<Lens>,
    private val records: List<ProbeRecord>,
    private val findings: List<Finding>,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("phone", phone)
        put("stamp", stamp)
        putJsonArray("lenses") {
            lenses.forEach { lens ->
                addJsonObject {
                    put("id", lens.id)
                    put("role", lens.role.name)
                    lens.focal35?.let { put("focal35", it) }
                }
            }
        }
        putJsonArray("findings") {
            findings.forEach { finding ->
                addJsonObject {
                    put("question", finding.question.name)
                    put("status", finding.status.name)
                    put("answer", plain(finding.answer))
                }
            }
        }
        putJsonArray("records") { records.forEach { add(it.toJson()) } }
    }

    /** Résumé court, à coller dans une conversation si le fichier ne passe pas. */
    fun summary(): String = buildString {
        appendLine("Diagnostic caméra $FORMAT")
        appendLine(phone)
        appendLine(stamp)
        findings.forEach { appendLine("${it.question.name} = ${it.status.name}, ${plain(it.answer)}") }
        records.filter { it.outcome != Outcome.DONE }.forEach { appendLine("! ${it.id} ${it.outcome.name} ${it.error.orEmpty()}") }
    }.trim()

    /** @param files images et extraits RAW à joindre ; leur nom devient celui de l'entrée du ZIP. */
    fun writeTo(out: OutputStream, files: List<File>) {
        ZipOutputStream(out).use { zip ->
            zip.entry("rapport.json") { it.write(PRETTY.encodeToString(JsonObject.serializer(), toJson()).toByteArray()) }
            zip.entry("resume.txt") { it.write(summary().toByteArray()) }
            files.sortedBy { it.name }.forEach { file ->
                zip.entry("mesures/${file.name}") { entry -> file.inputStream().use { it.copyTo(entry) } }
            }
        }
    }

    private inline fun ZipOutputStream.entry(name: String, write: (OutputStream) -> Unit) {
        putNextEntry(ZipEntry(name))
        write(this)
        closeEntry()
    }

    companion object {
        const val FORMAT = 1
        private val PRETTY = Json { prettyPrint = true }

        fun plain(answer: Answer): String = when (answer) {
            is Answer.Measure -> answer.text
            is Answer.Ratio -> "${answer.count}/${answer.total}"
            is Answer.Levels -> "${answer.count}"
            is Answer.Plain -> answer.word.name
        }
    }
}

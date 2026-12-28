package be.elbejjati.camera.diagnostic.support

import android.net.Uri
import be.elbejjati.camera.diagnostic.engine.Probe
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.engine.Report
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.phone.AccessoryScan
import be.elbejjati.camera.diagnostic.phone.LaunchWatch
import be.elbejjati.camera.diagnostic.phone.PhoneIdentity
import be.elbejjati.camera.diagnostic.phone.ReportExporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException

fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

val TEST_PHONE = PhoneIdentity(name = "Sony XQ-GE74 · Android 16", stamp = "Diagnostic test · build 1")

/** Un téléphone imaginaire : trois objectifs, des réponses connues d'avance. */
class FakePlan(
    private val withFront: Boolean = true,
    private val rawRevision: Int = 1,
    private val hold: (suspend (String) -> Unit)? = null,
) : ProbePlan {
    /** Vrai tant que la caméra s'ouvre encore après un test raté. */
    var answers = true

    override suspend fun cameraAnswers() = answers

    /** Tests réellement lancés, dans l'ordre. */
    val launched = mutableListOf<String>()

    override fun lenses() = listOfNotNull(
        Lens("1", LensRole.FRONT, 24.0).takeIf { withFront },
        Lens("2", LensRole.MAIN, 24.0),
        Lens("3", LensRole.TELE, 70.0),
    )

    override fun automatic(lenses: List<Lens>) = listOf(
        probe("device", ProbeTitle.PHONE, """{"shutterSoundForced":false,"googleLens":true,"endurance":{"found":true,"open":false}}"""),
        probe("open.2", ProbeTitle.OPENING, """{"opened":true}""", lens = "2"),
        probe("open.3", ProbeTitle.OPENING, """{"opened":true}""", lens = "3"),
        probe("raw.2", ProbeTitle.RAW_STREAM, """{"fps":30.0,"frames":75,"lost":0,"ring":{"held":10,"fps":30}}""", lens = "2", revision = rawRevision),
        Probe("torch.2", ProbeTitle.TORCH, "2", expectedSeconds = 30) { progress: ProbeProgress ->
            launched += "torch.2"
            progress.step(1, 2)
            hold?.invoke("torch.2")
            throw IOException("lampe indisponible")
        },
    )

    override fun face(lenses: List<Lens>) =
        if (withFront) probe("hand.face", ProbeTitle.FACE, """{"face":true,"eyes":false}""", lens = "1") else null

    private fun probe(id: String, title: ProbeTitle, answer: String, lens: String? = null, revision: Int = 1) =
        Probe(id, title, lens, expectedSeconds = 30, revision = revision) {
            launched += id
            hold?.invoke(id)
            json(answer)
        }
}

class FakeLaunchWatch : LaunchWatch {
    override val launched = MutableStateFlow<String?>(null)
    var offered = false

    override fun offer(available: Boolean) {
        offered = available
    }

    override fun record(action: String) {
        launched.value = action
    }
}

class FakeAccessories(var answer: String = """{"devices":0}""") : AccessoryScan {
    override fun scan() = json(answer)
}

class FakeExporter : ReportExporter {
    var report: Report? = null
    var files: List<File> = emptyList()
    var broken = false

    override fun export(report: Report, files: List<File>, name: String): Uri {
        if (broken) throw IOException("plein")
        this.report = report
        this.files = files
        return Uri.parse("content://test/$name")
    }
}

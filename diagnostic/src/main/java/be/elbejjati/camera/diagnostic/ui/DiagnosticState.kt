package be.elbejjati.camera.diagnostic.ui

import android.net.Uri
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.ShutterKey
import be.elbejjati.camera.diagnostic.model.Status

/** Étapes que seul l'utilisateur peut faire. */
enum class HandStep(val record: String) {
    SHUTTER_KEY("hand.shutterKey"),
    KEY_LAUNCH("hand.keyLaunch"),
    FACE("hand.face"),
    ACCESSORIES("hand.accessories"),
}

/** Moment du diagnostic. L'écran reste le même, seul le bloc sous la grille change. */
sealed interface Stage {
    data object Loading : Stage

    /** @param minutes durée des tests restants. */
    data class Ready(val resumable: Boolean, val minutes: Int, val cameraDenied: Boolean = false) : Stage

    data class Running(
        val title: ProbeTitle,
        val lens: LensRole?,
        val done: Int,
        val count: Int,
        val progress: Float,
        val secondsLeft: Int,
        val questions: Set<Question>,
    ) : Stage

    data class Hand(
        val step: HandStep,
        val key: ShutterKey = ShutterKey(half = false, full = false, halfToFullMs = null),
        val busy: Boolean = false,
        val nothingFound: Boolean = false,
    ) : Stage {
        val number: Int get() = step.ordinal + 1
    }

    data object Finished : Stage
}

data class DiagnosticState(
    val phone: String,
    val stage: Stage = Stage.Loading,
    val findings: List<Finding> = Question.entries.map { Finding.unknown(it) },
    val withPhotos: Boolean = true,
    val exporting: Boolean = false,
    val exportFailed: Boolean = false,
) {
    val answered: Int get() = findings.count { it.status != Status.UNKNOWN }
}

/** Demande faite une seule fois à l'écran. */
sealed interface DiagnosticEvent {
    data class Share(val report: Uri) : DiagnosticEvent

    data class Copy(val summary: String) : DiagnosticEvent
}

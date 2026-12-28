package be.elbejjati.camera.diagnostic.ui

import android.net.Uri
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.ShutterKey
import be.elbejjati.camera.diagnostic.model.Status

/**
 * Étapes que seul l'utilisateur peut faire. Elles passent en premier : il a encore le téléphone en main, et peut ensuite le
 * poser jusqu'à la fin.
 *
 * @property revision à augmenter quand la consigne change : la réponse à l'ancienne est alors redemandée.
 */
enum class HandStep(val record: String, val revision: Int = 1) {
    SHUTTER_KEY("hand.shutterKey", revision = 2),
    KEY_LAUNCH("hand.keyLaunch", revision = 2),
    FACE("hand.face"),
    ACCESSORIES("hand.accessories"),
}

/** Moment du diagnostic. L'écran reste le même, seul le bloc sous la grille change. */
sealed interface Stage {
    data object Loading : Stage

    /**
     * @param resumable un diagnostic est déjà commencé.
     * @param minutes durée des tests restants.
     * @param missing questions sans réponse, si l'app a été mise à jour depuis un premier diagnostic ; sinon null.
     */
    data class Ready(val resumable: Boolean, val minutes: Int, val missing: Int? = null, val cameraDenied: Boolean = false) : Stage

    /** Les gestes sont faits : il ne reste qu'à poser le téléphone. */
    data class Stand(val minutes: Int) : Stage

    data class Running(
        val title: ProbeTitle,
        val lens: LensRole?,
        val done: Int,
        val count: Int,
        val progress: Float,
        val secondsLeft: Int,
        val questions: Set<Question>,
    ) : Stage

    /** @param number rang de l'étape parmi les [total] à faire cette fois-ci. */
    data class Hand(
        val step: HandStep,
        val number: Int = 1,
        val total: Int = 1,
        val key: ShutterKey = ShutterKey(half = false, full = false, halfToFullMs = null),
        val busy: Boolean = false,
        val nothingFound: Boolean = false,
    ) : Stage

    /** Un test a rendu la caméra inutilisable : seul un redémarrage du téléphone la libère. */
    data object Blocked : Stage

    /** @param blocked le dernier test a bloqué la caméra : les réponses sont là, mais il faut redémarrer. */
    data class Finished(val blocked: Boolean = false) : Stage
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

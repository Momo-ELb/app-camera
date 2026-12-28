package be.elbejjati.camera.diagnostic.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** Où en est le diagnostic. [record] est rempli quand un test vient de finir, [blocked] s'il a rendu la caméra inutilisable. */
data class RunStep(
    val probe: Probe,
    val index: Int,
    val total: Int,
    val secondsLeft: Int,
    val done: Int = 0,
    val count: Int = 0,
    val record: ProbeRecord? = null,
    val blocked: Boolean = false,
)

/**
 * Lance les tests l'un après l'autre. Un test qui échoue, dépasse son temps ou plante ne gêne jamais les suivants.
 * Relancé après une interruption, il reprend au premier test sans réponse.
 *
 * Seule exception : si la caméra ne s'ouvre plus, il s'arrête. Continuer donnerait une série de fausses réponses.
 */
class ProbeRunner(private val journal: Journal, private val now: () -> Long) {

    /** @param cameraAnswers demandé après un test raté ou risqué. */
    fun run(probes: List<Probe>, cameraAnswers: suspend () -> Boolean = { true }): Flow<RunStep> = channelFlow {
        recordCrash()
        val answered = journal.read()?.records?.keys.orEmpty()
        probes.forEachIndexed { index, probe ->
            if (probe.id in answered) return@forEachIndexed
            val later = probes.drop(index + 1).filter { it.id !in answered }.sumOf { it.expectedSeconds }
            val step = RunStep(probe, index, probes.size, secondsLeft = later + probe.expectedSeconds)
            send(step)
            val record = execute(probe) { done, total ->
                val share = if (total > 0) done.toDouble() / total else 0.0
                val left = later + (probe.expectedSeconds * (1 - share)).roundToInt()
                trySend(step.copy(done = done, count = total, secondsLeft = left))
            }
            val blocked = (probe.risky || record.outcome != Outcome.DONE) && !cameraAnswers()
            send(step.copy(secondsLeft = later, record = record, blocked = blocked))
            if (blocked) return@channelFlow
        }
    }

    private fun recordCrash() {
        val crashed = journal.read()?.crashed ?: return
        journal.finished(ProbeRecord(crashed, Outcome.CRASHED, durationMs = 0, error = "Le test a fait tomber l'app ou le téléphone."))
    }

    private suspend fun execute(probe: Probe, onStep: (Int, Int) -> Unit): ProbeRecord {
        journal.started(probe.id)
        val start = now()
        val kept = ConcurrentHashMap<String, JsonElement>()
        val progress = object : ProbeProgress {
            override fun step(done: Int, total: Int) = onStep(done, total)

            override fun keep(name: String, value: JsonElement) {
                kept[name] = value
            }
        }
        fun record(outcome: Outcome, data: JsonObject = JsonObject(kept.toMap()), error: String? = null) =
            ProbeRecord(probe.id, outcome, now() - start, data, error, probe.revision)

        val result = try {
            record(Outcome.DONE, withTimeout(probe.timeoutMs) { probe.measure(progress) })
        } catch (_: TimeoutCancellationException) {
            // Un arrêt demandé par l'utilisateur pendant le délai doit rester un arrêt, pas une réponse.
            stopIfCancelled(probe)
            record(Outcome.TIMEOUT, error = "Pas de réponse en ${probe.timeoutMs / MILLIS} s")
        } catch (stop: CancellationException) {
            journal.stopped(probe.id)
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            // Les pilotes de caméra lèvent des exceptions de toute sorte : aucune ne doit arrêter le diagnostic.
            stopIfCancelled(probe)
            record(Outcome.FAILED, error = describe(failure))
        }
        journal.finished(result)
        return result
    }

    private suspend fun stopIfCancelled(probe: Probe) {
        try {
            currentCoroutineContext().ensureActive()
        } catch (stop: CancellationException) {
            journal.stopped(probe.id)
            throw stop
        }
    }

    companion object {
        private const val MILLIS = 1_000L
        private const val DEEPEST_CAUSE = 8

        fun describe(failure: Throwable): String {
            // Les coroutines recopient parfois l'exception dans sa propre cause : on cherche la première qui apprend quelque chose.
            val cause = generateSequence(failure.cause) { it.cause }
                .take(DEEPEST_CAUSE)
                .firstOrNull { it.javaClass != failure.javaClass || it.message != failure.message }
            return if (cause == null) name(failure) else "${name(failure)} (${name(cause)})"
        }

        /** Beaucoup d'erreurs du téléphone arrivent sans message : il reste alors le nom de leur classe. */
        private fun name(failure: Throwable) =
            listOfNotNull(failure.javaClass.simpleName, failure.message?.takeIf(String::isNotBlank)).joinToString(" : ")
    }
}

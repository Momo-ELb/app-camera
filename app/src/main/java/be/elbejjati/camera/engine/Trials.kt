package be.elbejjati.camera.engine

import android.os.SystemClock
import be.elbejjati.camera.model.Journal

/** Ce qu'un essai a donné, et @param told comment le journal le dit. */
enum class Outcome(val told: String) {
    /** La caméra est tombée pendant l'essai. Peut-être à cause de lui. */
    DOUBTFUL("premier essai"),

    /** Elle est tombée aussi sans lui, ou il avait marché avant : il aura une autre chance quand le téléphone aura redémarré. */
    EXCUSED("à réessayer quand le téléphone aura redémarré"),
    WORKS("marche"),
    FAILS("n'est plus essayé"),
}

/**
 * @param boot numéro du démarrage du téléphone où on l'a su.
 * @param falls nombre de fois où, depuis ce démarrage, la caméra est tombée sans autre raison alors qu'il avait déjà marché.
 */
data class Verdict(val outcome: Outcome, val boot: Int, val falls: Int = 0)

/**
 * Ce que l'app a déjà essayé avec la caméra de ce téléphone. Il peut accepter une demande, puis ne plus jamais répondre : seul l'essai
 * le dit. Une demande qui fait tomber une caméra en bonne santé n'est plus faite, jusqu'à la prochaine mise à jour, la sienne ou celle
 * du téléphone. Si rien d'autre ne marche non plus, ou si elle avait déjà marché, elle a une seconde chance après un redémarrage.
 *
 * @param boot numéro du démarrage en cours.
 * @param clock temps écoulé, en millisecondes.
 */
class Trials(
    private val pages: Pages,
    private val boot: Int,
    private val journal: Journal = Journal { },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** Où ces souvenirs sont écrits, et aussitôt : l'app peut être arrêtée pendant un essai. */
    interface Pages {
        fun load(): Map<String, Verdict>
        fun save(all: Map<String, Verdict>)
    }

    private val known: MutableMap<String, Verdict> by lazy { HashMap(pages.load()) }

    /**
     * @param before ce qu'on en savait avant. @param until instant après lequel une panne ne vient plus de lui, ou null s'il dure.
     * @param noted il est déjà écrit.
     */
    private class Attempt(val before: Verdict?, val until: Long?, val noted: Boolean)

    private val running = HashMap<String, Attempt>()

    /** Ce qui a échoué depuis l'ouverture de l'app. Même ce qui a déjà marché attend la prochaine pour être repris. */
    private val resting = HashSet<String>()

    /** @param alike début du nom de la même demande faite à une autre caméra : si l'une ne l'a pas supportée, inutile de figer l'autre. */
    fun avoids(what: String, alike: String? = null): Boolean = when {
        what in resting -> true
        what in running -> false
        else -> known[what]?.run { outcome == Outcome.FAILS || outcome != Outcome.WORKS && boot == this@Trials.boot }
            ?: known.any { (other, verdict) -> alike != null && other.startsWith(alike) && verdict.outcome == Outcome.FAILS }
    }

    /**
     * Noté comme raté avant de commencer : si le téléphone se bloque, il en reste une trace.
     *
     * @param once une seule demande, et non un réglage qui dure : une panne bien plus tard ne vient plus d'elle.
     * @param trace false pour un essai dont la réponse peut se faire attendre longtemps : il n'est écrit que si la caméra tombe. Une app fermée
     * de force entre-temps ne le croit pas raté.
     */
    fun begin(what: String, once: Boolean = false, trace: Boolean = true) {
        val already = running[what]
        val before = if (already != null) already.before else known[what]
        running[what] = Attempt(before, if (once) clock() + SUSPECT_MS else null, noted = trace)
        if (already != null) return
        if (trace) announce(what, before) else if (before == null) tell(what, Outcome.DOUBTFUL)
    }

    private fun announce(what: String, before: Verdict?) {
        when (before?.outcome) {
            Outcome.WORKS, Outcome.FAILS -> Unit
            null -> note(what, Outcome.DOUBTFUL)
            // La seconde chance.
            Outcome.DOUBTFUL, Outcome.EXCUSED -> note(what, Outcome.FAILS)
        }
    }

    /** L'essai a donné ce qu'on attendait. Il reste en cours : une session peut encore tomber plus tard. */
    fun works(what: String) {
        if (known[what]?.outcome != Outcome.WORKS) note(what, Outcome.WORKS)
        // La caméra va bien : ce qui l'a fait tomber était donc en cause.
        known.filter { (other, verdict) -> other !in running && verdict.outcome == Outcome.DOUBTFUL && verdict.boot == boot }.keys.forEach { note(it, Outcome.FAILS) }
    }

    /** Fin normale. Sans réponse, on n'en sait pas plus qu'avant. */
    fun end(what: String) {
        val before = (running.remove(what) ?: return).before
        if (known[what]?.outcome == Outcome.WORKS) return
        if (before == null) known -= what else known[what] = before
        pages.save(known)
    }

    fun endAll() = running.keys.toList().forEach(::end)

    /**
     * La caméra est tombée pendant les essais en cours. Une session qui marchait ne tombe pas toute seule : ce qu'elle essayait de nouveau est
     * suspect avant elle.
     *
     * @param anyway elle tombe aussi avec la demande la plus simple, ou ne s'ouvre même pas.
     */
    fun fail(anyway: Boolean) {
        running.filterValues { it.until != null && it.until < clock() }.keys.forEach(::end)
        running.filterValues { !it.noted }.forEach { (what, attempt) -> announce(what, attempt.before) }
        val (proven, unproven) = running.keys.partition { known[it]?.outcome == Outcome.WORKS }
        running.clear()
        resting += unproven.ifEmpty { proven }
        if (unproven.isEmpty()) proven.forEach(::fell)
        if (anyway) known.filterValues { it.outcome == Outcome.DOUBTFUL && it.boot == boot }.keys.forEach { note(it, Outcome.EXCUSED) }
    }

    /** Une fois peut être un hasard. Deux fois, l'app s'en passe pour un temps : figer l'image à chaque ouverture serait pire. */
    private fun fell(what: String) {
        val before = known.getValue(what)
        val falls = if (before.boot == boot) before.falls + 1 else 1
        note(what, if (falls < MOST_FALLS) Outcome.WORKS else Outcome.EXCUSED, falls)
    }

    /** L'app s'ouvre à nouveau : ce qui a déjà marché peut être repris. */
    fun reopen() = resting.clear()

    private fun note(what: String, outcome: Outcome, falls: Int = 0) {
        val told = outcome == Outcome.DOUBTFUL && running[what]?.noted == false
        if (outcome != known[what]?.outcome && !told) tell(what, outcome)
        known[what] = Verdict(outcome, boot, falls)
        pages.save(known)
    }

    private fun tell(what: String, outcome: Outcome) = journal.note("Essai : $what, ${outcome.told}")

    private companion object {
        const val MOST_FALLS = 2

        /** Une caméra qui se tait le montre en quelques secondes. */
        const val SUSPECT_MS = 10_000L
    }
}

package be.elbejjati.camera.engine

/** Ce qu'un essai a donné. */
enum class Outcome {
    /** La caméra est tombée pendant l'essai. Peut-être à cause de lui. */
    DOUBTFUL,

    /** Elle est tombée aussi sans lui : elle était sans doute déjà bloquée. */
    EXCUSED,
    WORKS,
    FAILS,
}

/** @param boot numéro du démarrage du téléphone où on l'a su. */
data class Verdict(val outcome: Outcome, val boot: Int)

/**
 * Ce que l'app a déjà essayé avec la caméra de ce téléphone. Il peut accepter une demande, puis ne plus jamais répondre : seul l'essai
 * le dit. Une demande qui fait tomber une caméra en bonne santé n'est plus faite, jusqu'à la prochaine mise à jour, la sienne ou celle
 * du téléphone. Si rien d'autre ne marche non plus, elle a une seconde chance après un redémarrage.
 *
 * @param boot numéro du démarrage en cours.
 */
class Trials(private val pages: Pages, private val boot: Int) {
    /** Où ces souvenirs sont écrits, et aussitôt : l'app peut être arrêtée pendant un essai. */
    interface Pages {
        fun load(): Map<String, Verdict>
        fun save(all: Map<String, Verdict>)
    }

    private val known: MutableMap<String, Verdict> by lazy { HashMap(pages.load()) }

    /** Les essais en cours, avec ce qu'on en savait avant. */
    private val running = HashMap<String, Verdict?>()

    /** Ce qui a échoué depuis l'ouverture de l'app. Même ce qui a déjà marché attend la prochaine pour être repris. */
    private val resting = HashSet<String>()

    fun avoids(what: String): Boolean = when {
        what in resting -> true
        what in running -> false
        else -> known[what]?.run { outcome == Outcome.FAILS || outcome != Outcome.WORKS && boot == this@Trials.boot } == true
    }

    /** Noté comme raté avant de commencer : si le téléphone se bloque, il en reste une trace. */
    fun begin(what: String) {
        if (what in running) return
        val before = known[what]
        running[what] = before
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
        known.filter { (other, verdict) -> other !in running && verdict == Verdict(Outcome.DOUBTFUL, boot) }.keys.forEach { note(it, Outcome.FAILS) }
    }

    /** Fin normale. Sans réponse, on n'en sait pas plus qu'avant. */
    fun end(what: String) {
        if (what !in running) return
        val before = running.remove(what)
        if (known[what]?.outcome == Outcome.WORKS) return
        if (before == null) known -= what else known[what] = before
        pages.save(known)
    }

    fun endAll() = running.keys.toList().forEach(::end)

    /**
     * La caméra est tombée pendant les essais en cours.
     *
     * @param anyway elle tombe aussi avec la demande la plus simple, ou ne s'ouvre même pas.
     */
    fun fail(anyway: Boolean) {
        resting += running.keys
        running.clear()
        if (anyway) known.filterValues { it == Verdict(Outcome.DOUBTFUL, boot) }.keys.forEach { note(it, Outcome.EXCUSED) }
    }

    /** L'app s'ouvre à nouveau : ce qui a déjà marché peut être repris. */
    fun reopen() = resting.clear()

    private fun note(what: String, outcome: Outcome) {
        known[what] = Verdict(outcome, boot)
        pages.save(known)
    }
}

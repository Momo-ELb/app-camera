package be.elbejjati.camera.engine

/** Ce qu'un essai a donné. */
enum class Outcome { RUNNING, WORKS, FAILS }

/**
 * Ce que l'app a déjà essayé avec la caméra de ce téléphone. Il peut accepter une demande, puis ne plus jamais répondre : seul l'essai
 * le dit. Chaque essai est donc noté avant de commencer. S'il échoue, ou si l'app est fermée avant la fin, elle s'en passe jusqu'à la
 * prochaine mise à jour, la sienne ou celle du téléphone.
 */
class Trials(private val pages: Pages) {
    /** Où ces souvenirs sont écrits, et aussitôt : l'app peut être arrêtée pendant un essai. */
    interface Pages {
        fun load(): Map<String, Outcome>
        fun save(all: Map<String, Outcome>)
    }

    /** Un essai resté en cours a bloqué la caméra au point que l'app a été fermée. */
    private val known: MutableMap<String, Outcome> by lazy {
        pages.load().mapValuesTo(HashMap()) { (_, outcome) -> if (outcome == Outcome.RUNNING) Outcome.FAILS else outcome }
    }
    private val running = HashSet<String>()

    /** Ce qui a échoué depuis l'ouverture de l'app. Même ce qui a déjà marché attend la prochaine pour être repris. */
    private val resting = HashSet<String>()

    fun avoids(what: String): Boolean = what in resting || known[what] == Outcome.FAILS

    fun begin(what: String) {
        running += what
        if (what !in known) note(what, Outcome.RUNNING)
    }

    /** L'essai a donné ce qu'on attendait. Il reste en cours : une session peut encore tomber plus tard. */
    fun works(what: String) {
        if (known[what] != Outcome.WORKS) note(what, Outcome.WORKS)
    }

    /** Fin normale. Sans réponse, on n'en sait pas plus qu'avant. */
    fun end(what: String) {
        running -= what
        if (known[what] == Outcome.RUNNING) note(what, null)
    }

    fun endAll() = running.toList().forEach(::end)

    /** La caméra est tombée : ce qui était en cours en est peut-être la cause. */
    fun fail() {
        running.forEach { if (known[it] != Outcome.WORKS) note(it, Outcome.FAILS) }
        resting += running
        running.clear()
    }

    /** L'app s'ouvre à nouveau : ce qui a déjà marché peut être repris. */
    fun reopen() = resting.clear()

    private fun note(what: String, outcome: Outcome?) {
        if (outcome == null) known -= what else known[what] = outcome
        pages.save(known)
    }
}

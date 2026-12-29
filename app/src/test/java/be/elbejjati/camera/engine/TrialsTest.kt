package be.elbejjati.camera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que l'app retient des demandes que la caméra n'a pas supportées. */
class TrialsTest {
    private class Notebook : Trials.Pages {
        var written = emptyMap<String, Verdict>()

        override fun load() = written
        override fun save(all: Map<String, Verdict>) {
            written = all.toMap()
        }
    }

    private val notebook = Notebook()
    private var boot = 1
    private var now = 0L
    private var trials = Trials(notebook, boot, clock = ::now)

    /** L'app est fermée, puis relancée. */
    private fun relaunch() {
        trials = Trials(notebook, boot, clock = ::now)
    }

    private fun restartPhone() {
        boot++
        relaunch()
    }

    private fun works(what: String) {
        trials.begin(what)
        trials.works(what)
    }

    private fun falls(what: String, anyway: Boolean = false) {
        trials.begin(what)
        trials.fail(anyway)
    }

    @Test
    fun `étant donné un essai, quand il commence, alors il est déjà noté, sans être écarté`() {
        trials.begin(RAW)
        assertEquals(mapOf(RAW to Verdict(Outcome.DOUBTFUL, 1)), notebook.written)
        assertFalse(trials.avoids(RAW))
    }

    @Test
    fun `étant donné une session qui reste muette, quand une autre marche ensuite, alors elle n'est plus jamais essayée`() {
        falls(RAW)
        assertTrue("pas une deuxième fois de suite", trials.avoids(RAW))
        works(SIMPLE)
        trials.reopen()
        assertTrue("même à la prochaine ouverture", trials.avoids(RAW))
        relaunch()
        assertTrue(trials.avoids(RAW))
        restartPhone()
        assertTrue("même après un redémarrage", trials.avoids(RAW))
    }

    @Test
    fun `étant donné une caméra déjà bloquée, quand rien ne marche, alors le redémarrage redonne sa chance à chaque session`() {
        falls(RAW)
        falls(FULL)
        falls(SIMPLE, anyway = true)
        relaunch()
        assertTrue("avant le redémarrage, l'app va au plus simple", trials.avoids(RAW) && trials.avoids(FULL))
        works(SIMPLE)
        assertEquals("la plus simple était tombée aussi : les autres n'y sont pour rien", Outcome.EXCUSED, notebook.written.getValue(RAW).outcome)
        restartPhone()
        assertFalse(trials.avoids(RAW))
        works(RAW)
        restartPhone()
        assertFalse(trials.avoids(RAW))
    }

    @Test
    fun `étant donné une session qui bloque le téléphone, quand elle recommence après un redémarrage, alors c'était la dernière fois`() {
        falls(RAW)
        falls(SIMPLE, anyway = true)
        restartPhone()
        trials.begin(RAW)
        // Bloquée à nouveau, l'app est fermée de force.
        restartPhone()
        assertTrue(trials.avoids(RAW))
    }

    @Test
    fun `étant donné une app fermée de force pendant l'essai, quand elle revient, alors elle montre d'abord une image`() {
        trials.begin(RAW)
        relaunch()
        assertTrue(trials.avoids(RAW))
        works(FULL)
        restartPhone()
        assertTrue("l'autre a marché : celle-ci était en cause", trials.avoids(RAW))
    }

    @Test
    fun `étant donné une demande dont la réponse peut attendre longtemps, quand l'app est fermée de force, alors rien n'est retenu contre elle`() {
        trials.begin(FULL, trace = false)
        assertTrue("${notebook.written}", notebook.written.isEmpty())
        relaunch()
        assertFalse(trials.avoids(FULL))
        trials.begin(FULL, trace = false)
        trials.fail(anyway = false)
        assertTrue("si la caméra tombe, en revanche, elle est suspecte", trials.avoids(FULL))
        works(SIMPLE)
        restartPhone()
        assertTrue("et si une autre marche ensuite, elle n'est plus essayée", trials.avoids(FULL))
    }

    @Test
    fun `étant donné une session qui a déjà marché, quand elle tombe, alors elle se repose jusqu'à la prochaine ouverture`() {
        works(RAW)
        trials.fail(anyway = false)
        assertTrue(trials.avoids(RAW))
        works(SIMPLE)
        trials.reopen()
        assertFalse(trials.avoids(RAW))
        relaunch()
        assertFalse(trials.avoids(RAW))
    }

    @Test
    fun `étant donné une app quittée avant la réponse, quand on revient, alors rien n'est retenu contre la session`() {
        trials.begin(RAW)
        trials.endAll()
        assertEquals(emptyMap<String, Verdict>(), notebook.written)
        trials.fail(anyway = false)
        assertFalse("elle n'était plus en cours", trials.avoids(RAW))
        falls(FULL, anyway = true)
        restartPhone()
        trials.begin(FULL)
        trials.end(FULL)
        assertFalse("la seconde chance n'est pas perdue", trials.avoids(FULL))
    }

    @Test
    fun `étant donné une panne pendant des poses courtes, quand la session marchait avant, alors seules les poses sont écartées`() {
        works(RAW)
        trials.begin(SHORT)
        trials.fail(anyway = false)
        assertFalse("la session reprend tout de suite, sans elles", trials.avoids(RAW))
        assertTrue(trials.avoids(SHORT))
        works(RAW)
        assertEquals("elle marche sans elles : elles étaient en cause", Outcome.FAILS, notebook.written.getValue(SHORT).outcome)
        relaunch()
        assertTrue(trials.avoids(SHORT))
        assertFalse(trials.avoids(RAW))
    }

    @Test
    fun `étant donné une session qui marche puis se fige, quand cela recommence, alors l'app s'en passe jusqu'au redémarrage`() {
        works(RAW)
        trials.fail(anyway = false)
        relaunch()
        assertFalse("une fois peut être un hasard", trials.avoids(RAW))
        trials.begin(RAW)
        trials.fail(anyway = false)
        relaunch()
        assertTrue(trials.avoids(RAW))
        restartPhone()
        assertFalse(trials.avoids(RAW))
        works(RAW)
        trials.fail(anyway = false)
        restartPhone()
        trials.begin(RAW)
        trials.fail(anyway = false)
        relaunch()
        assertFalse("deux hasards éloignés ne comptent pas ensemble", trials.avoids(RAW))
    }

    @Test
    fun `étant donné une demande qui fige un objectif, alors elle n'est pas essayée sur les autres, sauf là où elle marche déjà`() {
        works("$SHORT, caméra 4")
        assertFalse("jamais essayée ici", trials.avoids("$SHORT, caméra 2", SHORT))
        falls("$SHORT, caméra 2")
        works(RAW)
        assertTrue(trials.avoids("$SHORT, caméra 3", SHORT))
        assertFalse(trials.avoids("$SHORT, caméra 4", SHORT))
        assertFalse("une session n'accuse pas celle d'un autre objectif", trials.avoids("$RAW, caméra 3"))
    }

    @Test
    fun `le journal raconte chaque essai une seule fois`() {
        val lines = mutableListOf<String>()
        trials = Trials(notebook, boot, lines::add, ::now)
        works(RAW)
        works(RAW)
        falls(SHORT)
        works(FULL)
        assertEquals(
            listOf("$RAW, premier essai", "$RAW, marche", "$SHORT, premier essai", "$FULL, premier essai", "$FULL, marche", "$SHORT, n'est plus essayé").map { "Essai : $it" },
            lines,
        )
    }

    @Test
    fun `un essai réussi puis fini n'est pas mêlé à la panne suivante`() {
        works(SHORT)
        trials.end(SHORT)
        trials.fail(anyway = false)
        assertFalse(trials.avoids(SHORT))
    }

    @Test
    fun `étant donné une demande restée sans réponse, quand la caméra tombe longtemps après, alors elle n'y est pour rien`() {
        works(SIMPLE)
        trials.begin(SHORT, once = true)
        now += 20_000
        trials.fail(anyway = false)
        assertFalse("jamais jugée", trials.avoids(SHORT))
        assertFalse("on n'en sait pas plus qu'avant", SHORT in notebook.written)
        assertTrue("ce qui dure reste suspect", trials.avoids(SIMPLE))
    }

    @Test
    fun `étant donné une demande qui se répète, quand la caméra tombe juste après la dernière, alors elle est suspecte`() {
        works(SIMPLE)
        trials.begin(SHORT, once = true)
        now += 20_000
        trials.begin(SHORT, once = true)
        now += 3_000
        trials.fail(anyway = false)
        assertTrue(trials.avoids(SHORT))
        assertFalse(trials.avoids(SIMPLE))
    }

    private companion object {
        const val RAW = "session RAW"
        const val FULL = "session complète"
        const val SIMPLE = "session simple"
        const val SHORT = "poses courtes"
    }
}

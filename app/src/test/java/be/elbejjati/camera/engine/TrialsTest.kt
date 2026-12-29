package be.elbejjati.camera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que l'app retient des demandes que la caméra n'a pas supportées. */
class TrialsTest {
    private class Notebook : Trials.Pages {
        var written = emptyMap<String, Outcome>()

        override fun load() = written
        override fun save(all: Map<String, Outcome>) {
            written = all.toMap()
        }
    }

    private val notebook = Notebook()
    private val trials = Trials(notebook)

    /** L'app est fermée, puis relancée. */
    private fun relaunched() = Trials(notebook)

    @Test
    fun `étant donné une session qui n'a jamais rien donné, quand elle échoue, alors elle n'est plus essayée`() {
        trials.begin("cinq flux")
        assertEquals("notée avant de commencer", mapOf("cinq flux" to Outcome.RUNNING), notebook.written)
        assertFalse("en cours, elle n'est pas condamnée", trials.avoids("cinq flux"))
        trials.fail()
        assertTrue(trials.avoids("cinq flux"))
        trials.reopen()
        assertTrue("même à la prochaine ouverture", trials.avoids("cinq flux"))
        assertTrue("même après un redémarrage", relaunched().avoids("cinq flux"))
    }

    @Test
    fun `étant donné une session qui bloque l'app, quand on la ferme de force, alors elle n'est plus essayée`() {
        trials.begin("cinq flux")
        assertTrue(relaunched().avoids("cinq flux"))
    }

    @Test
    fun `étant donné une session qui a déjà marché, quand elle tombe, alors elle se repose jusqu'à la prochaine ouverture`() {
        trials.begin("trois flux")
        trials.works("trois flux")
        trials.fail()
        assertTrue(trials.avoids("trois flux"))
        trials.reopen()
        assertFalse(trials.avoids("trois flux"))
        assertFalse(relaunched().avoids("trois flux"))
    }

    @Test
    fun `étant donné une app quittée avant la réponse, quand on revient, alors rien n'est retenu contre la session`() {
        trials.begin("trois flux")
        trials.endAll()
        assertEquals(emptyMap<String, Outcome>(), notebook.written)
        trials.fail()
        assertFalse("elle n'était plus en cours", trials.avoids("trois flux"))
    }

    @Test
    fun `étant donné une panne pendant des poses courtes, quand la session marchait avant, alors seules les poses sont écartées`() {
        trials.begin("trois flux")
        trials.works("trois flux")
        trials.begin("poses courtes")
        trials.fail()
        assertTrue(relaunched().avoids("poses courtes"))
        assertFalse(relaunched().avoids("trois flux"))
    }

    @Test
    fun `un essai réussi puis fini n'est pas mêlé à la panne suivante`() {
        trials.begin("poses courtes")
        trials.works("poses courtes")
        trials.end("poses courtes")
        trials.fail()
        assertFalse(trials.avoids("poses courtes"))
    }
}

package be.elbejjati.camera.diagnostic.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Un test qui échoue ne gêne pas les autres, et rien de mesuré n'est perdu. */
class ProbeRunnerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var file: File
    private lateinit var journal: Journal

    @Before
    fun openJournal() {
        file = File(folder.root, "run/journal.jsonl")
        journal = Journal(file).also { it.begin("test") }
    }

    @Test
    fun `les tests s'enchaînent et leurs mesures sont gardées`() = runBlocking {
        val steps = runner().run(listOf(probe("a"), probe("b"))).toList()
        assertEquals(listOf("a", "b"), steps.mapNotNull { it.record }.map { it.id })
        assertEquals(setOf("a", "b"), journal.read()?.records?.keys)
        assertEquals(listOf(10, 5, 5, 0), steps.map { it.secondsLeft })
    }

    @Test
    fun `une exception devient une réponse et le diagnostic continue`() = runBlocking {
        val broken = probe("a") { throw IllegalStateException("refusé", RuntimeException("pilote")) }
        val records = runner().run(listOf(broken, probe("b"))).toList().mapNotNull { it.record }
        assertEquals(listOf(Outcome.FAILED, Outcome.DONE), records.map { it.outcome })
        assertEquals("IllegalStateException : refusé (RuntimeException : pilote)", records.first().error)
    }

    @Test
    fun `un test muet est abandonné`() = runBlocking {
        val mute = Probe("a", ProbeTitle.PHONE, expectedSeconds = 1, timeoutMs = 30) { awaitCancellation() }
        val records = runner().run(listOf(mute, probe("b"))).toList().mapNotNull { it.record }
        assertEquals(listOf(Outcome.TIMEOUT, Outcome.DONE), records.map { it.outcome })
    }

    @Test
    fun `ce qu'un test a déjà mesuré reste dans le rapport même s'il échoue ensuite`() = runBlocking {
        val half = probe("a") { progress ->
            progress.keep("first", JsonPrimitive(1))
            throw IllegalStateException("panne")
        }
        val record = runner().run(listOf(half)).toList().firstNotNullOf { it.record }
        assertEquals(Outcome.FAILED, record.outcome)
        assertEquals("""{"first":1}""", record.data.toString())
    }

    @Test
    fun `une caméra bloquée arrête le diagnostic au lieu de donner de fausses réponses`() = runBlocking {
        val broken = probe("a") { throw IllegalStateException("figée") }
        val steps = runner().run(listOf(broken, probe("b"))) { false }.toList()
        assertTrue(steps.last().blocked)
        assertEquals(setOf("a"), journal.read()?.records?.keys)
    }

    @Test
    fun `après un test risqué, on vérifie la caméra même s'il a réussi`() = runBlocking {
        var asked = 0
        val risky = Probe("a", ProbeTitle.HIGH_SPEED, expectedSeconds = 5, risky = true) { empty() }
        val steps = runner().run(listOf(probe("z"), risky, probe("b"))) { asked++; true }.toList()
        assertEquals(1, asked)
        assertEquals(listOf("z", "a", "b"), steps.mapNotNull { it.record }.map { it.id })
    }

    @Test
    fun `un nouveau carnet peut reprendre les réponses encore valables de l'ancien`() {
        journal.begin("nouvelle version", kept = listOf(ProbeRecord("a", Outcome.DONE, 3, revision = 2)))
        val state = journal.read()
        assertEquals("nouvelle version", state?.stamp)
        assertEquals(2, state?.records?.get("a")?.revision)
    }

    @Test
    fun `un test qui a fait tomber l'app est noté, puis sauté`() = runBlocking {
        journal.finished(ProbeRecord("a", Outcome.DONE, 1))
        journal.started("b")
        var again = 0
        val records = runner().run(listOf(probe("a") { again++; empty() }, probe("b") { again++; empty() }, probe("c"))).toList().mapNotNull { it.record }
        assertEquals(listOf("c"), records.map { it.id })
        assertEquals(0, again)
        assertEquals(Outcome.CRASHED, journal.read()?.records?.get("b")?.outcome)
    }

    @Test
    fun `un geste noté après un plantage ne le fait pas oublier`() {
        journal.started("b")
        journal.finished(ProbeRecord("hand.shutterKey", Outcome.DONE, 0))
        assertEquals("b", journal.read()?.crashed)
    }

    @Test
    fun `un arrêt demandé n'est pas un plantage et le test sera refait`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = launch {
            runner().run(listOf(probe("a") { started.complete(Unit); awaitCancellation() })).toList()
        }
        started.await()
        job.cancel(CancellationException("arrêt"))
        job.join()
        assertNull(journal.read()?.crashed)
        assertEquals(emptySet<String>(), journal.read()?.records?.keys)
    }

    @Test
    fun `l'avancement d'un long test fait baisser le temps restant`() = runBlocking {
        val long = Probe("a", ProbeTitle.BURST, expectedSeconds = 20) { progress -> progress.step(5, 10); empty() }
        val steps = runner().run(listOf(long)).toList()
        assertTrue(steps.any { it.done == 5 && it.count == 10 && it.secondsLeft == 10 })
    }

    @Test
    fun `une ligne coupée par un plantage n'empêche pas de relire le reste`() {
        journal.finished(ProbeRecord("a", Outcome.DONE, 12, buildJsonObject { put("fps", 30) }))
        file.appendText("""{"event":"end","record":{"id":"b","outc""")
        val state = journal.read()
        assertEquals(setOf("a"), state?.records?.keys)
        assertEquals(12L, state?.records?.get("a")?.durationMs)
    }

    @Test
    fun `sans carnet, il n'y a rien à reprendre`() {
        journal.clear()
        assertNull(journal.read())
    }

    private fun runner() = ProbeRunner(journal) { 0L }

    private fun empty() = JsonObject(emptyMap())

    private fun probe(id: String, measure: suspend (ProbeProgress) -> JsonObject = { buildJsonObject { put("ok", true) } }) =
        Probe(id, ProbeTitle.PHONE, expectedSeconds = 5, measure = measure)
}

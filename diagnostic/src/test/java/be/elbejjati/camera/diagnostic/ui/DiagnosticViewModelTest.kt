package be.elbejjati.camera.diagnostic.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.diagnostic.engine.Journal
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.Outcome
import be.elbejjati.camera.diagnostic.engine.ProbeRecord
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Answer
import be.elbejjati.camera.diagnostic.model.KeyPress
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.support.FakeAccessories
import be.elbejjati.camera.diagnostic.support.FakeExporter
import be.elbejjati.camera.diagnostic.support.FakeLaunchWatch
import be.elbejjati.camera.diagnostic.support.FakePlan
import be.elbejjati.camera.diagnostic.support.TEST_PHONE
import be.elbejjati.camera.diagnostic.support.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Le déroulement du diagnostic, du lancement au partage, sur un téléphone imaginaire. */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val watch = FakeLaunchWatch()
    private val accessories = FakeAccessories()
    private val exporter = FakeExporter()
    private lateinit var journal: Journal
    private lateinit var files: MeasureFiles

    @Before
    fun prepare() {
        Dispatchers.setMain(dispatcher)
        journal = Journal(File(folder.root, "journal.jsonl"))
        files = MeasureFiles(File(folder.root, "mesures"))
    }

    @After
    fun release() = Dispatchers.resetMain()

    @Test
    fun `au premier lancement, rien n'est à reprendre`() = scope.runTest {
        val model = model()
        assertEquals(Stage.Ready(resumable = false, minutes = 3), model.stage)
        assertEquals(0, model.state.value.answered)
        assertEquals("Sony XQ-GE74 · Android 16", model.state.value.phone)
    }

    @Test
    fun `les gestes d'abord, puis le téléphone posé répond au reste`() = scope.runTest {
        val plan = FakePlan()
        val model = model(plan)
        model.start()
        advanceUntilIdle()
        assertEquals(HandStep.SHUTTER_KEY, model.hand?.step)
        assertEquals(1 to 4, model.hand?.let { it.number to it.total })
        assertEquals(emptyList<String>(), plan.launched)
        skipHands(model)
        assertEquals(Stage.Stand(minutes = 3), model.stage)
        model.launchTests()
        advanceUntilIdle()
        assertEquals(listOf("device", "open.2", "open.3", "raw.2", "torch.2"), plan.launched)
        assertEquals(Stage.Finished(), model.stage)
        assertEquals(Status.OPEN, model.finding(Question.ZERO_LAG).status)
        assertEquals(Answer.Plain(Word.FAILED), model.finding(Question.TORCH).answer)
    }

    @Test
    fun `une réponse n'apparaît que quand tous ses tests sont finis`() = scope.runTest {
        val gate = CompletableDeferred<Unit>()
        val model = standing(FakePlan(hold = { if (it == "open.3") gate.await() }))
        model.launchTests()
        runCurrent()
        val running = model.stage as Stage.Running
        assertEquals(setOf(Question.CAMERAS, Question.LENS_CHOICE), running.questions)
        assertEquals(Status.UNKNOWN, model.finding(Question.CAMERAS).status)
        assertEquals(Status.OPEN, model.finding(Question.SHUTTER_SOUND).status)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(Answer.Ratio(2, 3), model.finding(Question.CAMERAS).answer)
    }

    @Test
    fun `une pause garde les réponses et la reprise ne refait pas les tests finis`() = scope.runTest {
        val gate = CompletableDeferred<Unit>()
        val plan = FakePlan(hold = { if (it == "raw.2") gate.await() })
        val model = standing(plan)
        model.launchTests()
        runCurrent()
        model.pause()
        advanceUntilIdle()
        assertEquals(Stage.Ready(resumable = true, minutes = 1), model.stage)
        gate.complete(Unit)
        model.start()
        advanceUntilIdle()
        assertEquals("Les gestes déjà faits ne sont pas redemandés", Stage.Stand(minutes = 1), model.stage)
        model.launchTests()
        advanceUntilIdle()
        assertEquals(listOf("device", "open.2", "open.3", "raw.2", "raw.2", "torch.2"), plan.launched)
        assertEquals(Stage.Finished(), model.stage)
    }

    @Test
    fun `une caméra bloquée arrête tout, et on peut réessayer`() = scope.runTest {
        val plan = FakePlan(hold = { if (it == "open.3") throw IOException("figée") }).apply { answers = false }
        val model = standing(plan)
        model.launchTests()
        advanceUntilIdle()
        assertEquals(Stage.Blocked, model.stage)
        assertEquals(listOf("device", "open.2", "open.3"), plan.launched)
        plan.answers = true
        model.launchTests()
        advanceUntilIdle()
        assertEquals(Stage.Finished(), model.stage)
        assertEquals(listOf("device", "open.2", "open.3", "raw.2", "torch.2"), plan.launched)
    }

    @Test
    fun `si le tout dernier test bloque la caméra, les réponses sont là et l'écran le dit`() = scope.runTest {
        val plan = FakePlan(hold = { if (it == "torch.2") throw IOException("figée") }).apply { answers = false }
        val model = standing(plan)
        model.launchTests()
        advanceUntilIdle()
        assertEquals(Stage.Finished(blocked = true), model.stage)
    }

    @Test
    fun `après un plantage de l'app, le test en cause est noté et le diagnostic continue`() = scope.runTest {
        journal.begin(TEST_PHONE.stamp)
        journal.started("device")
        val plan = FakePlan()
        val model = model(plan)
        assertTrue((model.stage as Stage.Ready).resumable)
        model.start()
        advanceUntilIdle()
        skipHands(model)
        model.launchTests()
        advanceUntilIdle()
        assertFalse("device" in plan.launched)
        assertEquals(Outcome.CRASHED, journal.read()?.records?.get("device")?.outcome)
        assertEquals(Answer.Plain(Word.FAILED), model.finding(Question.GOOGLE_LENS).answer)
    }

    @Test
    fun `après une mise à jour du téléphone, tout est redemandé`() = scope.runTest {
        journal.begin("Diagnostic test · build 0")
        journal.finished(ProbeRecord("device", Outcome.DONE, 1, json("""{"googleLens":true}""")))
        assertEquals(Stage.Ready(resumable = false, minutes = 3), model().stage)
    }

    @Test
    fun `après une mise à jour de l'app, seules les réponses manquantes ou mesurées autrement sont redemandées`() = scope.runTest {
        journal.begin("Diagnostic 0.1.0 · build 1")
        journal.finished(ProbeRecord("device", Outcome.DONE, 1, json("""{"googleLens":true}""")))
        journal.finished(ProbeRecord("open.2", Outcome.DONE, 1, json("""{"opened":true}""")))
        journal.finished(ProbeRecord("open.3", Outcome.FAILED, 1, error = "caméra bloquée"))
        journal.finished(ProbeRecord("raw.2", Outcome.DONE, 1, json("""{"fps":12.0}""")))
        journal.finished(ProbeRecord("disparu.2", Outcome.DONE, 1, json("""{"a":1}""")))
        journal.finished(ProbeRecord("hand.shutterKey", Outcome.DONE, 0, json("""{"half":true,"full":false}""")))
        journal.finished(ProbeRecord("hand.accessories", Outcome.DONE, 0, json("""{"none":true}""")))
        val plan = FakePlan(rawRevision = 2)
        val model = model(plan)
        // Caméras, objectifs, RAW, zero shutter lag, lampe, touche photo, lancement et visage.
        assertEquals(Stage.Ready(resumable = true, minutes = 2, missing = 8), model.stage)
        assertEquals(Status.OPEN, model.finding(Question.GOOGLE_LENS).status)
        model.start()
        advanceUntilIdle()
        assertEquals(1 to 3, model.hand?.let { it.number to it.total })
        skipHands(model)
        model.launchTests()
        advanceUntilIdle()
        assertEquals(listOf("open.3", "raw.2", "torch.2"), plan.launched)
        assertEquals(setOf("device", "open.2", "open.3", "raw.2", "torch.2"), journal.read()?.records?.keys?.filterNot { it.startsWith("hand.") }?.toSet())
        assertEquals(Answer.Measure("30 fps"), model.finding(Question.RAW_STREAM).answer)
    }

    @Test
    fun `recommencer efface les réponses`() = scope.runTest {
        val model = finishedRun()
        model.restart()
        advanceUntilIdle()
        assertEquals(Stage.Ready(resumable = false, minutes = 3), model.stage)
        assertEquals(null, journal.read())
    }

    @Test
    fun `sans autorisation, l'écran le dit, puis se débloque`() = scope.runTest {
        val model = model()
        model.cameraDenied()
        assertTrue((model.stage as Stage.Ready).cameraDenied)
        model.cameraAllowed()
        assertFalse((model.stage as Stage.Ready).cameraDenied)
    }

    @Test
    fun `les deux crans de la touche photo valident l'étape`() = scope.runTest {
        val model = started()
        assertTrue(model.onKey(press(80, down = true), external = false))
        assertTrue(model.hand?.key?.half == true)
        assertFalse(model.onKey(press(24, down = true), external = false))
        model.onKey(press(27, down = true), external = false)
        model.onKey(press(27, down = false), external = false)
        advanceUntilIdle()
        assertEquals(Answer.Levels(2), model.finding(Question.SHUTTER_KEY).answer)
        assertEquals(HandStep.KEY_LAUNCH, model.hand?.step)
        assertTrue(watch.offered)
    }

    @Test
    fun `un seul cran reçu peut être gardé tel quel`() = scope.runTest {
        val model = started()
        model.onKey(press(27, down = true), external = false)
        model.keepShutterKey()
        advanceUntilIdle()
        assertEquals(Status.PARTIAL, model.finding(Question.SHUTTER_KEY).status)
    }

    @Test
    fun `l'app ouverte par la touche photo répond toute seule`() = scope.runTest {
        val model = started()
        model.skip()
        advanceUntilIdle()
        watch.record("android.media.action.STILL_IMAGE_CAMERA_SECURE")
        advanceUntilIdle()
        assertEquals(Status.OPEN, model.finding(Question.KEY_LAUNCH).status)
        assertEquals(HandStep.FACE, model.hand?.step)
        assertTrue("Retirée trop tôt, l'entrée fermerait son propre message", watch.offered)
        model.onVisible(true)
        assertFalse(watch.offered)
    }

    @Test
    fun `chaque étape à la main donne sa réponse`() = scope.runTest {
        val model = started()
        model.skip()
        advanceUntilIdle()
        model.answerLaunch(Word.USUAL_APP)
        advanceUntilIdle()
        model.startFace()
        advanceUntilIdle()
        model.checkAccessories()
        assertTrue(model.hand?.nothingFound == true)
        accessories.answer = """{"devices":1}"""
        assertTrue(model.onKey(press(96, down = true), external = true))
        advanceUntilIdle()
        assertEquals(Stage.Stand(minutes = 3), model.stage)
        assertEquals(Answer.Plain(Word.NOT_TESTED), model.finding(Question.SHUTTER_KEY).answer)
        assertEquals(Answer.Plain(Word.USUAL_APP), model.finding(Question.KEY_LAUNCH).answer)
        assertEquals(Answer.Plain(Word.FACE_ONLY), model.finding(Question.FACE_AND_EYE).answer)
        assertEquals(Answer.Measure("1"), model.finding(Question.ACCESSORIES).answer)
    }

    @Test
    fun `sans caméra frontale, l'étape du visage est sautée`() = scope.runTest {
        val model = started(FakePlan(withFront = false))
        assertEquals(3, model.hand?.total)
        model.skip()
        advanceUntilIdle()
        model.answerLaunch(Word.NOTHING)
        advanceUntilIdle()
        assertEquals(HandStep.ACCESSORIES, model.hand?.step)
        model.noAccessories()
        advanceUntilIdle()
        assertEquals(Answer.Plain(Word.NONE), model.finding(Question.ACCESSORIES).answer)
    }

    @Test
    fun `fermer l'app puis la rouvrir retrouve les réponses et l'étape en cours`() = scope.runTest {
        val first = started()
        first.skip()
        advanceUntilIdle()
        val second = model()
        assertTrue((second.stage as Stage.Ready).resumable)
        second.start()
        advanceUntilIdle()
        assertEquals(HandStep.KEY_LAUNCH, second.hand?.step)
    }

    @Test
    fun `rouvrir l'app après la fin montre le résultat`() = scope.runTest {
        val first = finishedRun()
        val second = model()
        assertEquals(Stage.Finished(), second.stage)
        assertEquals(first.state.value.answered, second.state.value.answered)
    }

    @Test
    fun `le partage laisse les photos de côté si on le demande`() = scope.runTest {
        val model = finishedRun()
        files.save("photo-2.jpg", byteArrayOf(1))
        files.save("raw-2.raw16", byteArrayOf(2))
        model.includePhotos(false)
        model.share()
        val event = model.events.first()
        advanceUntilIdle()
        assertTrue(event is DiagnosticEvent.Share)
        assertEquals(listOf("raw-2.raw16"), exporter.files.map { it.name })
        assertFalse(model.state.value.exporting)
    }

    @Test
    fun `un stockage plein est signalé sans fermer l'app`() = scope.runTest {
        val model = finishedRun()
        exporter.broken = true
        model.share()
        advanceUntilIdle()
        assertTrue(model.state.value.exportFailed)
        assertFalse(model.state.value.exporting)
    }

    @Test
    fun `le résumé copié contient les réponses`() = scope.runTest {
        val model = finishedRun()
        model.copySummary()
        val event = model.events.first() as DiagnosticEvent.Copy
        assertTrue("RAW_STREAM = PARTIAL, 30 fps" in event.summary)
        assertTrue("! torch.2 FAILED IOException : lampe indisponible" in event.summary)
    }

    private fun TestScope.model(plan: FakePlan = FakePlan()): DiagnosticViewModel {
        val runner = ProbeRunner(journal) { 0L }
        val model = DiagnosticViewModel(plan, journal, runner, files, TEST_PHONE, watch, accessories, exporter, dispatcher)
        runCurrent()
        return model
    }

    private fun TestScope.started(plan: FakePlan = FakePlan()) = model(plan).also {
        it.start()
        advanceUntilIdle()
    }

    /** Les gestes sont passés, le téléphone est posé. */
    private fun TestScope.standing(plan: FakePlan = FakePlan()) = started(plan).also(::skipHands)

    private fun TestScope.finishedRun(plan: FakePlan = FakePlan()) = standing(plan).also {
        it.launchTests()
        advanceUntilIdle()
    }

    private fun skipHands(model: DiagnosticViewModel) {
        while (model.hand != null) {
            model.skip()
            dispatcher.scheduler.advanceUntilIdle()
        }
    }

    private val DiagnosticViewModel.stage get() = state.value.stage
    private val DiagnosticViewModel.hand get() = state.value.stage as? Stage.Hand

    private fun DiagnosticViewModel.finding(question: Question) = state.value.findings.first { it.question == question }

    private fun press(code: Int, down: Boolean) = KeyPress(code, code, down, repeat = 0, timeMs = 0)
}

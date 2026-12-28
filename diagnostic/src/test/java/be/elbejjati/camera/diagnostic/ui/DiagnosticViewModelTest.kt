package be.elbejjati.camera.diagnostic.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.diagnostic.engine.Journal
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.Outcome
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
    fun `un diagnostic complet répond aux questions puis passe aux étapes à la main`() = scope.runTest {
        val plan = FakePlan()
        val model = model(plan)
        model.start()
        advanceUntilIdle()
        assertEquals(listOf("device", "open.2", "open.3", "raw.2", "torch.2"), plan.launched)
        assertEquals(HandStep.SHUTTER_KEY, model.hand?.step)
        assertEquals(Status.OPEN, model.finding(Question.ZERO_LAG).status)
        assertEquals(Answer.Plain(Word.FAILED), model.finding(Question.TORCH).answer)
    }

    @Test
    fun `une réponse n'apparaît que quand tous ses tests sont finis`() = scope.runTest {
        val gate = CompletableDeferred<Unit>()
        val model = model(FakePlan(hold = { if (it == "open.3") gate.await() }))
        model.start()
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
        val model = model(plan)
        model.start()
        runCurrent()
        model.pause()
        advanceUntilIdle()
        assertEquals(Stage.Ready(resumable = true, minutes = 1), model.stage)
        gate.complete(Unit)
        model.start()
        advanceUntilIdle()
        assertEquals(listOf("device", "open.2", "open.3", "raw.2", "raw.2", "torch.2"), plan.launched)
        assertEquals(HandStep.SHUTTER_KEY, model.hand?.step)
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
        assertFalse("device" in plan.launched)
        assertEquals(Outcome.CRASHED, journal.read()?.records?.get("device")?.outcome)
        assertEquals(Answer.Plain(Word.FAILED), model.finding(Question.GOOGLE_LENS).answer)
    }

    @Test
    fun `un carnet d'une autre version repart de zéro`() = scope.runTest {
        journal.begin("ancienne version")
        assertEquals(false, (model().stage as Stage.Ready).resumable)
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
        val model = finishedRun()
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
        val model = finishedRun()
        model.onKey(press(27, down = true), external = false)
        model.keepShutterKey()
        advanceUntilIdle()
        assertEquals(Status.PARTIAL, model.finding(Question.SHUTTER_KEY).status)
    }

    @Test
    fun `l'app ouverte par la touche photo répond toute seule`() = scope.runTest {
        val model = finishedRun()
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
    fun `toutes les étapes à la main mènent au résultat`() = scope.runTest {
        val model = finishedRun()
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
        assertEquals(Stage.Finished, model.stage)
        assertEquals(Answer.Plain(Word.NOT_TESTED), model.finding(Question.SHUTTER_KEY).answer)
        assertEquals(Answer.Plain(Word.USUAL_APP), model.finding(Question.KEY_LAUNCH).answer)
        assertEquals(Answer.Plain(Word.FACE_ONLY), model.finding(Question.FACE_AND_EYE).answer)
        assertEquals(Answer.Measure("1"), model.finding(Question.ACCESSORIES).answer)
    }

    @Test
    fun `sans caméra frontale, l'étape du visage est sautée`() = scope.runTest {
        val model = finishedRun(FakePlan(withFront = false))
        model.skip()
        advanceUntilIdle()
        model.answerLaunch(Word.NOTHING)
        advanceUntilIdle()
        assertEquals(HandStep.ACCESSORIES, model.hand?.step)
        model.noAccessories()
        advanceUntilIdle()
        assertEquals(Stage.Finished, model.stage)
        assertEquals(Answer.Plain(Word.NONE), model.finding(Question.ACCESSORIES).answer)
    }

    @Test
    fun `fermer l'app à la fin puis la rouvrir retrouve les réponses`() = scope.runTest {
        val first = finishedRun(FakePlan(withFront = false))
        first.skip()
        advanceUntilIdle()
        val second = model(FakePlan(withFront = false))
        assertEquals(HandStep.KEY_LAUNCH, second.hand?.step)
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

    private fun TestScope.finishedRun(plan: FakePlan = FakePlan()) = model(plan).also {
        it.start()
        advanceUntilIdle()
    }

    private val DiagnosticViewModel.stage get() = state.value.stage
    private val DiagnosticViewModel.hand get() = state.value.stage as? Stage.Hand

    private fun DiagnosticViewModel.finding(question: Question) = state.value.findings.first { it.question == question }

    private fun press(code: Int, down: Boolean) = KeyPress(code, code, down, repeat = 0, timeMs = 0)
}

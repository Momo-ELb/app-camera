package be.elbejjati.camera.diagnostic.ui

import android.Manifest
import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.diagnostic.MainActivity
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.di.Background
import be.elbejjati.camera.diagnostic.di.PhoneModule
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.phone.AccessoryScan
import be.elbejjati.camera.diagnostic.phone.LaunchWatch
import be.elbejjati.camera.diagnostic.phone.PhoneIdentity
import be.elbejjati.camera.diagnostic.phone.ReportExporter
import be.elbejjati.camera.diagnostic.support.FakeAccessories
import be.elbejjati.camera.diagnostic.support.FakeExporter
import be.elbejjati.camera.diagnostic.support.FakeLaunchWatch
import be.elbejjati.camera.diagnostic.support.FakePlan
import be.elbejjati.camera.diagnostic.support.TEST_PHONE
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.util.concurrent.TimeUnit

/** La vraie app, du premier écran au partage, avec un téléphone imaginaire à la place des caméras. */
@HiltAndroidTest
@UninstallModules(PhoneModule::class)
@RunWith(AndroidJUnit4::class)
class DiagnosticAppTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val gate = CompletableDeferred<Unit>()
    private val fakeAccessories = FakeAccessories()
    private val fakeExporter = FakeExporter()

    private val fakePlan = FakePlan(hold = { if (it == "torch.2") gate.await() })

    @BindValue
    val plan: ProbePlan = fakePlan

    @BindValue
    val phone: PhoneIdentity = TEST_PHONE

    @BindValue
    val watch: LaunchWatch = FakeLaunchWatch()

    @BindValue
    val accessories: AccessoryScan = fakeAccessories

    @BindValue
    val exporter: ReportExporter = fakeExporter

    @BindValue
    @field:Background
    val background: CoroutineDispatcher = Dispatchers.Main

    @Before
    fun allowCamera() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    }

    @Test
    fun `le premier écran annonce 32 questions et la durée`() {
        compose.onNodeWithText(text(R.string.ready_title, 32)).assertIsDisplayed()
        compose.onNodeWithText(TEST_PHONE.name).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.grid_progress, 0, 32)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ready_offline)).assertIsDisplayed()
    }

    @Test
    fun `pendant le test, l'écran reste allumé et montre les réponses déjà obtenues`() {
        launchTests()
        compose.onNodeWithText(text(R.string.question_torch)).assertIsDisplayed()
        compose.onNodeWithText("${text(R.string.lens_main)}, ${text(R.string.answer_ratio, 1, 2)}").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.running_last_minute)).assertIsDisplayed()
        assertTrue(compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
    }

    @Test
    fun `quitter l'app met en pause, et on peut reprendre ou recommencer`() {
        launchTests()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText(text(R.string.paused_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ready_resume)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ready_restart)).performClick()
        compose.onNodeWithText(text(R.string.ready_start)).assertIsDisplayed()
    }

    @Test
    fun `le bouton arrêter met aussi en pause`() {
        launchTests()
        compose.onNodeWithTag(TestTags.STOP).performClick()
        compose.onNodeWithText(text(R.string.paused_title)).assertIsDisplayed()
    }

    @Test
    fun `la touche photo est transmise à l'étape qui l'attend`() {
        start()
        compose.onNodeWithText(text(R.string.hand_step, 1, 4)).assertIsDisplayed()
        key(KeyEvent.KEYCODE_FOCUS, KeyEvent.ACTION_DOWN)
        compose.onAllNodesWithText(text(R.string.shutter_key_received)).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onNodeWithText(text(R.string.shutter_key_harder)).assertExists()
        key(KeyEvent.KEYCODE_CAMERA, KeyEvent.ACTION_DOWN)
        key(KeyEvent.KEYCODE_CAMERA, KeyEvent.ACTION_UP)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        compose.onNodeWithText(text(R.string.launch_step_home)).assertIsDisplayed()
    }

    @Test
    fun `du lancement au partage, sans rien sauter d'important`() {
        gate.complete(Unit)
        start()
        compose.onNodeWithTag(TestTags.SKIP).performClick()
        compose.onNodeWithText(text(R.string.launch_answer_usual)).performClick()
        compose.onNodeWithText(text(R.string.face_start)).performClick()
        compose.onNodeWithText(text(R.string.accessories_done)).performClick()
        compose.onNodeWithText(text(R.string.accessories_not_found)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.accessories_none)).performClick()
        compose.onNodeWithText(text(R.string.stand_title)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.LAUNCH).performClick()

        compose.onNodeWithText(text(R.string.finished_title)).assertIsDisplayed()
        Question.entries.forEach { question ->
            compose.onNodeWithContentDescription("${text(question.label)}, ", substring = true).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag(TestTags.PHOTOS).performClick().assertIsOff()
        compose.onNodeWithTag(TestTags.SHARE).performClick()
        compose.waitForIdle()

        val chooser = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val sent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertEquals("application/zip", sent?.type)
        assertNotNull(fakeExporter.report)

        compose.onNodeWithTag(TestTags.COPY).performClick()
        compose.waitForIdle()
        val clip = compose.activity.getSystemService(ClipboardManager::class.java).primaryClip
        assertTrue("CAMERAS = PARTIAL, 2/3" in clip?.getItemAt(0)?.text.toString())
    }

    @Test
    fun `un partage impossible est expliqué`() {
        gate.complete(Unit)
        launchTests()
        fakeExporter.broken = true
        compose.onNodeWithTag(TestTags.SHARE).performClick()
        compose.onNodeWithText(text(R.string.share_failed)).assertIsDisplayed()
    }

    @Test
    fun `une caméra bloquée est expliquée, et le rapport reste partageable`() {
        fakePlan.answers = false
        gate.completeExceptionally(IOException("figée"))
        launchTests()
        compose.onNodeWithText(text(R.string.finished_blocked)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SHARE).assertIsDisplayed()
    }

    private fun start() {
        compose.onNodeWithTag(TestTags.START).performClick()
        compose.waitForIdle()
    }

    /** Passe les gestes, pose le téléphone et lance les tests automatiques. */
    private fun launchTests() {
        start()
        repeat(3) { compose.onNodeWithTag(TestTags.SKIP).performClick() }
        compose.onNodeWithText(text(R.string.accessories_none)).performClick()
        compose.onNodeWithTag(TestTags.LAUNCH).performClick()
        compose.waitForIdle()
    }

    private fun key(code: Int, action: Int) {
        compose.runOnUiThread { compose.activity.dispatchKeyEvent(KeyEvent(action, code)) }
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int, vararg values: Any) = compose.activity.getString(id, *values)
}

package be.elbejjati.camera.diagnostic

import android.Manifest
import android.app.Instrumentation
import android.content.Intent
import android.provider.MediaStore
import android.util.JsonReader
import android.view.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import be.elbejjati.camera.diagnostic.engine.Journal
import be.elbejjati.camera.diagnostic.engine.Outcome
import be.elbejjati.camera.diagnostic.engine.ProbeRecord
import be.elbejjati.camera.diagnostic.model.flag
import be.elbejjati.camera.diagnostic.model.objects
import be.elbejjati.camera.diagnostic.model.text
import be.elbejjati.camera.diagnostic.ui.TestTags
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/**
 * Le vrai diagnostic, du début à la fin, sur les caméras de l'émulateur : aucun test ne doit faire tomber l'app ni rester
 * bloqué, et le rapport doit être complet. Les mesures elles-mêmes n'ont de sens que sur un vrai téléphone.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FullDiagnosticTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext

    @Test
    fun leDiagnosticVaJusquAuPartageDuRapport() {
        compose.waitUntilAtLeastOneExists(hasTestTag(TestTags.START), SHORT_MS)
        compose.onNodeWithTag(TestTags.START).performClick()
        handSteps()
        compose.waitUntilAtLeastOneExists(hasTestTag(TestTags.LAUNCH), SHORT_MS)
        compose.onNodeWithTag(TestTags.LAUNCH).performClick()
        compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.finished_title)), AUTOMATIC_MS)

        val records = journal()
        AUTOMATIC.forEach { test -> assertTrue("Test absent : $test", records.any { it.id.startsWith(test) }) }
        assertEquals("Tests plantés", emptyList<String>(), records.filter { it.outcome == Outcome.CRASHED }.map { it.id })
        val opened = records.filter { it.id.startsWith("open.") }
        assertTrue("Aucune caméra ouverte : $opened", opened.any { it.data.flag("opened") == true })

        compose.waitUntilAtLeastOneExists(hasTestTag(TestTags.SHARE), SHORT_MS)
        compose.onNodeWithTag(TestTags.SHARE).performClick()
        checkReport(waitForReport())
        // La fenêtre de partage du système est ouverte : on la referme pour laisser l'émulateur propre.
        UiDevice.getInstance(instrumentation).pressBack()
    }

    private fun handSteps() {
        compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.shutter_key_body)), SHORT_MS)
        pressShutterKey()
        compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.launch_step_home)), SHORT_MS)
        openAsCameraApp()
        compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.face_start)), SHORT_MS)
        compose.onNodeWithText(app.getString(R.string.face_start)).performClick()
        compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.accessories_none)), FACE_MS)
        compose.onNodeWithText(app.getString(R.string.accessories_none)).performClick()
    }

    private fun pressShutterKey() {
        listOf(KeyEvent.KEYCODE_FOCUS, KeyEvent.KEYCODE_CAMERA).forEach { instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, it)) }
        listOf(KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_FOCUS).forEach { instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, it)) }
    }

    /** Joue le rôle du système quand la touche photo est maintenue. */
    private fun openAsCameraApp() {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
        val device = UiDevice.getInstance(instrumentation)
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun journal(): List<ProbeRecord> =
        Journal(File(app.filesDir, "diagnostic/journal.jsonl")).read()?.records?.values.orEmpty().toList()

    private fun waitForReport(): File {
        fun ready() = File(app.cacheDir, "reports").listFiles().orEmpty().filter { it.extension == "zip" }
        compose.waitUntil(SHORT_MS) { ready().isNotEmpty() }
        return ready().single()
    }

    private fun checkReport(file: File) = ZipFile(file).use { zip ->
        assertNotNull(zip.getEntry("resume.txt"))
        val text = zip.getInputStream(zip.getEntry("rapport.json")).reader().readText()
        // Ce lecteur est strict : il refuse ce que d'autres outils ne sauraient pas relire.
        JsonReader(text.reader()).use { it.skipValue() }
        val report = Json.parseToJsonElement(text) as JsonObject
        assertEquals(32, report.objects("findings").size)
        assertEquals("OPEN", report.objects("findings").first { it.text("question") == "SHUTTER_KEY" }.text("status"))
        assertEquals("OPEN", report.objects("findings").first { it.text("question") == "KEY_LAUNCH" }.text("status"))
    }

    private companion object {
        const val SHORT_MS = 20_000L
        const val FACE_MS = 60_000L
        const val AUTOMATIC_MS = 25 * 60_000L
        val AUTOMATIC = listOf(
            "device", "cameras", "open.", "raw.", "manual.", "burst.", "render.", "video4k30.", "vendor.", "night.", "microphones",
            "zoomcameras", "zoomalone.", "fullres.", "beyond.", "highspeed.",
        )
    }
}

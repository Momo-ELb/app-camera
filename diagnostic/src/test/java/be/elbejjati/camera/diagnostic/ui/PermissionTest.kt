package be.elbejjati.camera.diagnostic.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.app.Application
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.ui.theme.DiagnosticTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** États de l'écran difficiles à atteindre dans l'app complète. */
@RunWith(AndroidJUnit4::class)
class PermissionTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val calls = mutableListOf<String>()

    @Test
    fun `sans caméra, un seul bouton mène aux réglages`() {
        show(Stage.Ready(resumable = false, minutes = 5, cameraDenied = true))
        compose.onNodeWithText(app.getString(R.string.permission_title)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.permission_button)).performClick()
        assertEquals(listOf("openSettings"), calls)
    }

    @Test
    fun `pendant le test du visage, on ne peut ni recommencer ni passer`() {
        show(Stage.Hand(HandStep.FACE, busy = true))
        compose.onNodeWithText(app.getString(R.string.face_running)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.hand_skip)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.face_start)).performClick()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `après une mise à jour, l'écran dit combien de questions restent`() {
        show(Stage.Ready(resumable = true, minutes = 7, missing = 12))
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.missing_title, 12, 12)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.missing_body)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.ready_start)).performClick()
        assertEquals(listOf("start"), calls)
    }

    @Test
    fun `caméra bloquée, l'écran dit de redémarrer et laisse partager`() {
        show(Stage.Blocked)
        compose.onNodeWithText(app.getString(R.string.blocked_body)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.blocked_retry)).performClick()
        compose.onNodeWithText(app.getString(R.string.share_report)).performClick()
        assertEquals(listOf("launchTests", "share"), calls)
    }

    @Test
    fun `le chargement n'affiche ni titre ni bouton`() {
        show(Stage.Loading)
        compose.onNodeWithText(app.getString(R.string.ready_start)).assertDoesNotExist()
    }

    private fun show(stage: Stage) {
        val actions = object : DiagnosticActions {
            override fun start() = note("start")
            override fun launchTests() = note("launchTests")
            override fun stop() = note("stop")
            override fun restart() = note("restart")
            override fun openSettings() = note("openSettings")
            override fun skip() = note("skip")
            override fun keepShutterKey() = note("keepShutterKey")
            override fun answerLaunch(opened: Word) = note("answerLaunch")
            override fun startFace() = note("startFace")
            override fun checkAccessories() = note("checkAccessories")
            override fun noAccessories() = note("noAccessories")
            override fun includePhotos(include: Boolean) = note("includePhotos")
            override fun share() = note("share")
            override fun copySummary() = note("copySummary")

            private fun note(name: String) {
                calls += name
            }
        }
        compose.setContent { DiagnosticTheme { DiagnosticScreen(DiagnosticState("Téléphone", stage), actions) } }
    }
}

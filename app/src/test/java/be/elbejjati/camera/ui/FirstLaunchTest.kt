package be.elbejjati.camera.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings as AndroidSettings
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.MainActivity
import be.elbejjati.camera.R
import be.elbejjati.camera.data.Backstage
import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.CrashReports
import be.elbejjati.camera.data.Feedback
import be.elbejjati.camera.data.JournalStore
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.data.PhoneWatch
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.PlaceSource
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.data.SettingsFiles
import be.elbejjati.camera.data.SettingsStore
import be.elbejjati.camera.di.CameraModule
import be.elbejjati.camera.di.Lasting
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.support.FakeBackstage
import be.elbejjati.camera.support.FakeClock
import be.elbejjati.camera.support.FakeCrashReports
import be.elbejjati.camera.support.FakeEngine
import be.elbejjati.camera.support.FakeFeedback
import be.elbejjati.camera.support.FakeFiles
import be.elbejjati.camera.support.FakeJournal
import be.elbejjati.camera.support.FakeMotion
import be.elbejjati.camera.support.FakePhoneWatch
import be.elbejjati.camera.support.FakePhotoStore
import be.elbejjati.camera.support.FakePlaces
import be.elbejjati.camera.support.FakeReprinter
import be.elbejjati.camera.support.FakeRollStore
import be.elbejjati.camera.support.FakeSettingsStore
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Le tout premier lancement, avec les vraies demandes d'autorisation d'Android. */
@HiltAndroidTest
@UninstallModules(CameraModule::class)
@RunWith(AndroidJUnit4::class)
class FirstLaunchTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val fakeEngine = FakeEngine()
    private val fakeSettings = FakeSettingsStore()
    private val fakeCrashReports = FakeCrashReports()

    @BindValue
    val engine: CameraEngine = fakeEngine

    @BindValue
    val settings: SettingsStore = fakeSettings

    @BindValue
    val photos: PhotoStore = FakePhotoStore()

    @BindValue
    val rolls: RollStore = FakeRollStore()

    @BindValue
    val reprinter: Reprinter = FakeReprinter()

    @BindValue
    val backstage: Backstage = FakeBackstage()

    @BindValue
    val phone: PhoneWatch = FakePhoneWatch()

    @BindValue
    val motion: MotionSource = FakeMotion()

    @BindValue
    val places: PlaceSource = FakePlaces(allowed = true)

    @BindValue
    val files: SettingsFiles = FakeFiles()

    @BindValue
    val crashReports: CrashReports = fakeCrashReports

    @BindValue
    val journal: JournalStore = FakeJournal()

    @BindValue
    val feedback: Feedback = FakeFeedback()

    @BindValue
    val clock: Clock = FakeClock()

    @BindValue
    @field:Lasting
    val lasting: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun text(@StringRes id: Int) = compose.activity.getString(id)

    private fun answer(granted: Boolean) {
        val asked = shadowOf(compose.activity).lastRequestedPermission
        val result = IntArray(asked.requestedPermissions.size) { if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED }
        if (granted) shadowOf(compose.activity.application).grantPermissions(*asked.requestedPermissions)
        compose.runOnUiThread { compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, result) }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @Test
    fun `deux écrans suffisent avant la première photo`() {
        compose.onNodeWithText(text(R.string.welcome_title)).assertIsDisplayed()
        assertFalse("rien ne s'ouvre avant l'accord", fakeEngine.opened)
        compose.onNodeWithText(text(R.string.welcome_crashes)).performScrollTo().performClick().assertIsOn()
        assertEquals(true, fakeCrashReports.allowed)
        compose.onNodeWithTag(TestTags.ALLOW).performClick()
        assertEquals(listOf(Manifest.permission.CAMERA), shadowOf(compose.activity).lastRequestedPermission.requestedPermissions.toList())
        answer(granted = true)
        assertTrue(fakeEngine.opened)
        compose.onNodeWithText(text(R.string.tip_focus)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.TIPS_READ).performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(TestTags.TIPS_READ).fetchSemanticsNodes().isEmpty())
        assertTrue(fakeSettings.settings.value.memory.welcomed)
    }

    @Test
    fun `la position se demande en même temps que la caméra, une seule fois`() {
        compose.onNodeWithText(text(R.string.position)).performScrollTo().performClick().assertIsOn()
        compose.onNodeWithTag(TestTags.ALLOW).performClick()
        val asked = shadowOf(compose.activity).lastRequestedPermission.requestedPermissions.toSet()
        assertEquals(setOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), asked)
        answer(granted = true)
        assertTrue(fakeSettings.settings.value.position)
    }

    @Test
    fun `un refus s'explique et mène aux réglages d'Android`() {
        compose.onNodeWithTag(TestTags.ALLOW).performClick()
        answer(granted = false)
        compose.onNodeWithText(text(R.string.welcome_refused)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ALLOW).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.CAMERA)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithTag(TestTags.TIPS_READ).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+fr-w891dp-h411dp-land")
    fun `couché aussi, l'accueil et les aides se lisent en entier`() {
        compose.onNodeWithText("Avant ta première photo").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ALLOW).assertIsDisplayed().performClick()
        answer(granted = true)
        compose.onNodeWithText("Touche le sujet : le focus et la lumière se règlent dessus.").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.TIPS_READ).performScrollTo().assertIsDisplayed()
    }
}

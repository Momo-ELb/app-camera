package be.elbejjati.camera.diagnostic.phone

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.diagnostic.CameraEntryActivity
import be.elbejjati.camera.diagnostic.R
import be.elbejjati.camera.diagnostic.engine.Report
import be.elbejjati.camera.diagnostic.model.number
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.util.ReflectionHelpers
import java.util.zip.ZipInputStream
import javax.inject.Inject

/** Ce que l'app demande à Android : identité, app photo provisoire, accessoires, rapport. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject
    lateinit var watch: LaunchWatch

    @Inject
    lateinit var accessories: AccessoryScan

    @Inject
    lateinit var exporter: ReportExporter

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun inject() = hilt.inject()

    @Test
    fun `l'identité donne le modèle et la version, jamais le nom choisi par l'utilisateur`() {
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "XQ-GE74")
        ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", "Sony")
        val identity = PhoneIdentity.current()
        assertTrue(identity.name.startsWith("Sony XQ-GE74 · Android"))
        assertTrue(identity.stamp.startsWith("Diagnostic 0."))
    }

    @Test
    fun `l'app ne se propose comme app photo que pendant l'étape prévue`() {
        val entry = ComponentName(app, CameraEntryActivity::class.java)
        watch.offer(true)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, app.packageManager.getComponentEnabledSetting(entry))
        assertNull(watch.launched.value)
        watch.offer(false)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, app.packageManager.getComponentEnabledSetting(entry))
    }

    @Test
    fun `ouverte à la place de l'app photo, elle note la demande et n'affiche qu'un message`() {
        watch.offer(true)
        val intent = Intent(app, CameraEntryActivity::class.java).setAction(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE)
        ActivityScenario.launch<CameraEntryActivity>(intent).use {
            compose.onNodeWithText(app.getString(R.string.entry_title)).assertIsDisplayed()
            assertEquals(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE, watch.launched.value)
        }
    }

    @Test
    fun `sans accessoire, le compte est nul`() {
        assertEquals(0.0, accessories.scan().number("devices"))
    }

    @Test
    fun `le rapport est lisible par l'app choisie et remplace le précédent`() {
        val report = Report("Sony", "test", emptyList(), emptyList(), emptyList())
        exporter.export(report, emptyList(), "ancien.zip")
        val uri = exporter.export(report, emptyList(), "nouveau.zip")
        assertEquals("content", uri.scheme)
        val names = app.contentResolver.openInputStream(uri).use { input ->
            ZipInputStream(input).use { zip -> generateSequence { zip.nextEntry?.name }.toList() }
        }
        assertEquals(listOf("rapport.json", "resume.txt"), names)
        assertFalse(java.io.File(app.cacheDir, "reports/ancien.zip").exists())
    }
}

package be.elbejjati.camera.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.support.FakeJournal
import be.elbejjati.camera.support.FakePhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Les autres apps et les réglages d'Android, tels que l'app les ouvre. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class OutsideTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val outside = Outside(activity)

    private fun started(): Intent? = shadowOf(activity).nextStartedActivity

    private fun code(text: String) = Effect.OpenCode(CodeContent.of(text))

    @Test
    fun `chaque code ouvre la bonne app`() {
        for ((text, action, data) in listOf(
            Triple("https://exemple.be/a", Intent.ACTION_VIEW, "https://exemple.be/a"),
            Triple("tel:+3225550100", Intent.ACTION_DIAL, "tel:%2B3225550100"),
            Triple("mailto:bonjour@exemple.be", Intent.ACTION_SENDTO, "mailto:bonjour@exemple.be"),
            Triple("geo:50.85,4.35", Intent.ACTION_VIEW, "geo:50.85,4.35"),
            Triple("MT:Y3.13OTB00KA0648G00", Intent.ACTION_VIEW, "MT:Y3.13OTB00KA0648G00"),
        )) {
            assertNull(outside.open(code(text)))
            val intent = started()!!
            assertEquals(action, intent.action)
            assertEquals(data, intent.dataString)
        }
    }

    @Test
    fun `un réseau Wi-Fi passe par la demande d'Android`() {
        for (type in listOf("T:WPA;P:motdepasse;", "T:SAE;P:motdepasse;", "")) {
            assertNull(outside.open(code("WIFI:S:Café;$type;")))
            val intent = started()!!
            assertEquals(Settings.ACTION_WIFI_ADD_NETWORKS, intent.action)
            val network = intent.getParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, WifiNetworkSuggestion::class.java)!!.single()
            assertEquals("Café", network.ssid)
        }
    }

    @Test
    fun `un texte ou un vieux mot de passe se copie`() {
        assertEquals(NoteKind.COPIED, outside.open(code("bonjour")))
        val clipboard = activity.getSystemService(ClipboardManager::class.java)
        assertEquals("bonjour", clipboard.primaryClip!!.getItemAt(0).text)
        assertEquals(NoteKind.COPIED, outside.open(code("WIFI:T:WEP;S:Vieux;P:12345;;")))
        assertEquals("12345", clipboard.primaryClip!!.getItemAt(0).text)
        assertTrue("un mot de passe ne s'affiche pas", clipboard.primaryClip!!.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun `la photo, la langue et les réglages s'ouvrent`() {
        assertNull(outside.open(Effect.ShowPhoto(FakePhotoStore.uri("a.jpg"))))
        assertEquals("content://photos/a.jpg", started()!!.dataString)
        assertNull(outside.open(Effect.ChooseLanguage))
        assertEquals(Settings.ACTION_APP_LOCALE_SETTINGS, started()!!.action)
        assertNull(outside.open(Effect.AppSettings))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started()!!.action)
        assertNull(outside.open(Effect.StorageSettings))
        assertEquals("android.os.storage.action.MANAGE_STORAGE", started()!!.action)
        assertNull("rien à ouvrir", outside.open(Effect.Close))
        assertNull(started())
    }

    /** Une autre app, dont ces écrans acceptent une image. */
    private fun receives(app: String, vararg screens: String) = screens.forEach { screen ->
        val packages = shadowOf(activity.packageManager)
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = app
                name = screen
                exported = true
                applicationInfo = ApplicationInfo().apply { packageName = app }
            },
        )
        val images = IntentFilter(Intent.ACTION_SEND, "image/*").apply { addCategory(Intent.CATEGORY_DEFAULT) }
        packages.addIntentFilterForActivity(ComponentName(app, screen), images)
    }

    @Test
    fun `Google Lens reçoit l'image, sur l'écran que le téléphone indique`() {
        val photo = FakePhotoStore.LENT
        receives(LENS, "$LENS.Partage")
        assertNull(outside.open(Effect.OpenLens(photo)))
        assertEquals("l'app Lens, faute de mieux", LENS, started()!!.component?.packageName)
        receives(GOOGLE, "$GOOGLE.Assistant", "$GOOGLE.LensPartage")
        assertNull(outside.open(Effect.OpenLens(photo)))
        val sent = started()!!
        assertEquals("$GOOGLE.LensPartage", sent.component?.className)
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertEquals("image/jpeg", sent.type)
        assertEquals(photo, sent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(photo, sent.clipData?.getItemAt(0)?.uri)
        assertTrue("Lens a le droit de lire cette image", sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `le journal part à l'app que l'utilisateur choisit`() {
        assertNull(outside.open(Effect.ShareJournal(FakeJournal.COPY)))
        val asked = started()!!
        assertEquals("Android demande à qui l'envoyer", Intent.ACTION_CHOOSER, asked.action)
        val sent = asked.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("text/plain", sent.type)
        assertEquals(FakeJournal.COPY, sent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue("elle a le droit de lire ce fichier", sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `sans écran nommé Lens, l'app Google choisit elle-même`() {
        receives(GOOGLE, "$GOOGLE.Recherche")
        assertNull(outside.open(Effect.OpenLens(FakePhotoStore.LENT)))
        val sent = started()!!
        assertEquals(GOOGLE, sent.`package`)
        assertNull(sent.component)
    }

    @Test
    fun `sans app pour répondre, l'utilisateur le sait`() {
        shadowOf(activity.application).checkActivities(true)
        assertEquals(NoteKind.NO_APP, outside.open(code("https://exemple.be")))
        assertEquals(NoteKind.NO_APP, outside.open(Effect.OpenLens(FakePhotoStore.LENT)))
    }

    @Test
    fun `téléphone verrouillé, il faut d'abord le déverrouiller`() {
        val keyguard = shadowOf(activity.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        assertNull(outside.open(code("https://exemple.be")))
        assertNull("rien ne s'ouvre par-dessus le verrou", started())
        keyguard.setKeyguardLocked(false)
        assertEquals("https://exemple.be", started()?.dataString)
    }

    @Test
    fun `la sauvegarde porte sa date`() = assertTrue(Regex("""[a-z-]+-\d{4}-\d\d-\d\d\.json""").matches(outside.backupName()))

    private companion object {
        const val GOOGLE = "com.google.android.googlequicksearchbox"
        const val LENS = "com.google.ar.lens"
    }
}

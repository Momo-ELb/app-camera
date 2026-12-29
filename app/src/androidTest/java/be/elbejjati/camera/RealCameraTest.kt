package be.elbejjati.camera

import android.Manifest
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.NoteKind
import be.elbejjati.camera.ui.Panel
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.Timer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * La vraie app sur les caméras de l'émulateur : de vraies photos, relues dans la galerie du téléphone. Les qualités d'image
 * et les vitesses n'ont de sens que sur le Xperia ; tout le reste se vérifie ici.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RealCameraTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext
    private val model by lazy { ViewModelProvider(compose.activity)[CameraViewModel::class.java] }
    private val state: ScreenState get() = model.state.value

    private class Shot(val uri: Uri, val name: String, val folder: String, val width: Int, val height: Int, val rotation: Int, val exif: Map<String, String?>) {
        /** Rapport du long côté au petit, quel que soit le sens. */
        val ratio: Float get() = maxOf(width, height).toFloat() / minOf(width, height)
        val upright: Boolean get() = if (rotation % 180 == 0) height > width else width > height
    }

    /** Passe l'accueil et les aides si c'est le premier lancement, puis attend l'image. */
    @Before
    fun reachViewfinder() {
        compose.waitUntil(START_MS) { exists(TestTags.ALLOW) || exists(TestTags.TIPS_READ) || exists(TestTags.SHUTTER) }
        if (exists(TestTags.ALLOW)) {
            picture("accueil")
            press(TestTags.ALLOW)
            compose.waitUntil(START_MS) { exists(TestTags.TIPS_READ) }
        }
        if (exists(TestTags.TIPS_READ)) {
            waitForLive()
            picture("aides")
            press(TestTags.TIPS_READ)
        }
        waitForLive()
    }

    private fun turn(orientation: Int) = compose.activityRule.scenario.onActivity { it.requestedOrientation = orientation }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun press(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), SHORT_MS)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun waitForLive() = compose.waitUntil("image de la caméra, état : ${state.note}", START_MS) { state.live && state.note == null }

    /** Une capture par écran, gardée avec les rapports de la CI. */
    private fun picture(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(SETTLE_MS)
        device.executeShellCommand("screencap -p /sdcard/Download/ecran-$name.png")
    }

    /** Photos de l'app, de la plus ancienne à la plus récente. */
    private fun shots(): List<Shot> {
        val all = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        val found = ArrayList<Triple<Uri, String, String>>()
        app.contentResolver.query(all, columns, null, null, MediaStore.MediaColumns._ID)?.use {
            while (it.moveToNext()) found += Triple(ContentUris.withAppendedId(all, it.getLong(0)), it.getString(1), it.getString(2))
        }
        return found.map { (uri, name, folder) -> read(uri, name, folder) }
    }

    private fun read(uri: Uri, name: String, folder: String): Shot {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, size) }
        val exif = app.contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
        val rotation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        val tags = listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME)
        return Shot(uri, name, folder, size.outWidth, size.outHeight, rotation, tags.associateWith(exif::getAttribute))
    }

    /** Fait [action], puis attend [count] nouvelles photos. */
    private fun photosAfter(count: Int, action: () -> Unit): List<Shot> {
        val before = shots().size
        action()
        compose.waitUntil("$count photo(s), état : ${state.note}", PHOTO_MS) { countShots() >= before + count }
        return shots().drop(before)
    }

    private fun countShots(): Int =
        app.contentResolver.query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count } ?: 0

    @Test
    fun unePhotoArriveDansLaGalerie() {
        picture("viseur")
        val shot = photosAfter(1) { press(TestTags.SHUTTER) }.single()
        assertTrue(shot.name, Regex("""\d{8}_\d{6}(_\d+)?\.jpg""").matches(shot.name))
        assertEquals("DCIM/Camera/", shot.folder)
        val wanted = state.camera!!.photos.getValue(Format.FOUR_THIRDS)
        assertEquals("la photo a tous les pixels du capteur", wanted.area, shot.width.toLong() * shot.height)
        assertTrue("tenue debout, elle s'affiche debout", shot.upright)
        assertNotNull(shot.exif[ExifInterface.TAG_DATETIME_ORIGINAL])
        compose.waitUntil(SHORT_MS) { state.last?.image != null }
        picture("apres-photo")
    }

    @Test
    fun leRetardateurPrendSaSerie() {
        press(TestTags.panel(Panel.TIMER))
        picture("retardateur")
        compose.runOnUiThread {
            model.closePanel()
            model.timer(Timer(seconds = 2, photos = 3))
        }
        val shots = photosAfter(3) {
            press(TestTags.SHUTTER)
            picture("compte-a-rebours")
        }
        assertEquals(3, shots.map { it.name }.toSet().size)
    }

    @Test
    fun uneRafaleDonneDesPhotosEntieres() {
        val before = shots().size
        compose.onNodeWithTag(TestTags.SHUTTER).performTouchInput {
            down(center)
            moveBy(Offset((-45).dp.toPx(), 0f))
        }
        compose.waitUntil("rafale, état : ${state.note}", PHOTO_MS) { (state.burst?.taken ?: 0) >= 5 }
        picture("rafale")
        compose.onNodeWithTag(TestTags.SHUTTER).performTouchInput { up() }
        compose.waitUntil(PHOTO_MS) { state.note != null }
        val shots = shots().drop(before)
        assertEquals("autant de photos que le compteur", state.note!!.count, shots.size)
        shots.forEach { shot ->
            assertTrue(shot.name, "_BURST" in shot.name)
            assertTrue("${shot.name} : ${shot.width} × ${shot.height}", abs(shot.ratio - 4f / 3) < 0.02f && shot.upright)
            assertNotNull("l'app écrit elle-même ces informations", shot.exif[ExifInterface.TAG_DATETIME_ORIGINAL])
            assertNotNull(shot.exif[ExifInterface.TAG_MODEL])
        }
        waitForLiveAgain()
    }

    private fun waitForLiveAgain() = compose.waitUntil(START_MS) { state.live && state.burst == null }

    @Test
    fun chaqueFormatEstRespecte() {
        for (format in state.camera!!.formats) {
            compose.runOnUiThread { model.format(format) }
            SystemClock.sleep(SETTLE_MS)
            waitForLive()
            val shot = photosAfter(1) { press(TestTags.SHUTTER) }.single()
            assertEquals("$format", format.ratio, shot.ratio, 0.02f)
        }
        press(TestTags.panel(Panel.FORMAT))
        picture("format")
        compose.runOnUiThread { model.format(Format.FOUR_THIRDS) }
    }

    @Test
    fun leSelfiePhotographieAussi() {
        if (!state.hasFront) return
        press(TestTags.FLIP)
        compose.waitUntil(SHORT_MS) { state.camera?.facing == Facing.FRONT }
        SystemClock.sleep(SETTLE_MS)
        waitForLive()
        picture("selfie")
        val shot = photosAfter(1) { press(TestTags.SHUTTER) }.single()
        assertTrue("${shot.width} × ${shot.height}, ${shot.rotation}°", shot.upright)
        press(TestTags.FLIP)
        compose.waitUntil(SHORT_MS) { state.camera?.facing == Facing.BACK }
        waitForLive()
    }

    @Test
    fun coucheLEcranTourneEtLaPhotoAussi() {
        // L'app suit le capteur, qui est droit ici : la rotation bloquée garde l'écran couché une fois qu'il l'est. L'essai de
        // l'APK livré, lui, penche vraiment le téléphone.
        compose.runOnUiThread { model.change { copy(rotationLocked = true) } }
        compose.waitUntil("écran couché", START_MS) {
            val wide = compose.activity.resources.configuration.run { screenWidthDp > screenHeightDp }
            if (!wide) turn(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            wide
        }
        waitForLive()
        SystemClock.sleep(SETTLE_MS)
        picture("paysage")
        press(TestTags.panel(Panel.FLASH))
        picture("paysage-flash")
        press(TestTags.SETTINGS)
        picture("paysage-reglages")
        press(TestTags.SHEET_CLOSE)
        val shot = photosAfter(1) { press(TestTags.SHUTTER) }.single()
        assertEquals("le sens de la photo suit le téléphone", state.photoRotation, shot.rotation)
        press(TestTags.GALLERY)
        compose.waitUntil("photo ouverte : ${state.review}", PHOTO_MS) { state.review?.loaded == true }
        picture("paysage-revue")
        press(TestTags.PHOTO)
        compose.runOnUiThread { model.change { copy(rotationLocked = false) } }
    }

    @Test
    fun leFocusLeZoomEtLesReglagesRepondent() {
        compose.onNodeWithTag(TestTags.VIEWFINDER).performTouchInput { click(Offset(width * 0.4f, height * 0.4f)) }
        compose.waitUntil(SHORT_MS) { state.mark?.settled == true }
        picture("focus")
        compose.runOnUiThread { model.focus.hold(state.mark!!.at) }
        compose.waitUntil(SHORT_MS) { state.mark?.locks != null && state.mark?.settled == true }
        picture("verrou")
        compose.runOnUiThread { model.focus.release() }
        compose.onNodeWithTag(TestTags.ZOOM).performTouchInput { click(Offset(width * 0.6f, height * 0.7f)) }
        compose.waitUntil(SHORT_MS) { state.zoom.mm > 30 }
        SystemClock.sleep(SETTLE_MS)
        picture("zoom")
        photosAfter(1) { press(TestTags.SHUTTER) }
        press(TestTags.panel(Panel.EXPOSURE))
        picture("exposition")
        press(TestTags.SETTINGS)
        picture("reglages")
        press(TestTags.SHEET_CLOSE)
        press(TestTags.MORE)
        picture("plus")
        press(TestTags.SHEET_CLOSE)
    }

    @Test
    fun laTouchePhotoEtLeVolumePhotographient() {
        photosAfter(1) {
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_FOCUS))
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA))
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA))
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_FOCUS))
        }
        photosAfter(1) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_VOLUME_DOWN) }
    }

    /** Android garde l'app au premier plan le temps qu'elle finisse ses photos. */
    private fun finishing() = "isForeground=true" in device.executeShellCommand("dumpsys activity services ${app.packageName}/.data.FinishingService")

    @Test
    fun quitterEtRevenirRouvreLaCamera() {
        // Les photos partent juste avant de quitter : aucune ne doit se perdre, et Android n'arrête pas l'app avant la fin.
        photosAfter(3) {
            compose.runOnUiThread { repeat(3) { model.shutter.press() } }
            device.pressHome()
            compose.waitUntil("l'app reste en vie, ${state.making.size} photo(s) à finir", SHORT_MS) { finishing() }
        }
        compose.waitUntil("plus rien à finir", SHORT_MS) { !finishing() }
        compose.waitUntil("la caméra est rendue aux autres apps", SHORT_MS) { !state.live }
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitForLive()
        photosAfter(1) { press(TestTags.SHUTTER) }
    }

    /** De la vignette à la photo refaite, effacée puis reprise, dans la vraie galerie d'Android. */
    @Test
    fun laPhotoSOuvreSeRefaitEtSEffaceSansQuitterLApp() {
        fun comment(uri: Uri) = app.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(ExifInterface.TAG_USER_COMMENT) }.orEmpty()
        repeat(2) { photosAfter(1) { press(TestTags.SHUTTER) } }
        val shot = shots().last()
        press(TestTags.GALLERY)
        compose.waitUntil("photo ouverte : ${state.review}", PHOTO_MS) { state.review?.run { loaded && uri != null && previous != null } == true }
        picture("revue")
        val uri = state.review!!.uri!!
        assertEquals(ContentUris.parseId(shot.uri), ContentUris.parseId(uri))
        assertTrue("l'app a gardé de quoi la refaire : ${comment(uri)}", state.review!!.recipe != null)
        compose.onNodeWithContentDescription(app.getString(R.string.say_rendering_contrasted)).performClick()
        compose.waitUntil("photo refaite : ${state.note}", PHOTO_MS) { "again" in comment(uri) }
        picture("revue-contraste")
        assertEquals("mêmes pixels, même sens, même date", listOf(shot.width, shot.height, shot.rotation, shot.exif), read(uri, "", "").run { listOf(width, height, rotation, exif) })
        press(TestTags.BEFORE)
        picture("revue-avant")
        press(TestTags.PREVIOUS)
        compose.waitUntil("photo d'avant", SHORT_MS) { state.review?.run { loaded && this.uri != uri } == true }
        compose.runOnUiThread { model.review.turn(older = false) }
        compose.waitUntil("retour à la dernière", SHORT_MS) { state.review?.run { loaded && this.uri == uri } == true }
        val count = countShots()
        press(TestTags.DELETE)
        compose.waitUntil("photo effacée : ${state.note}", SHORT_MS) { countShots() == count - 1 && state.note?.kind == NoteKind.DELETED }
        picture("revue-supprimee")
        press(TestTags.NOTE_ACTION)
        compose.waitUntil("photo reprise : ${state.note}", SHORT_MS) { countShots() == count && state.review?.uri?.let(ContentUris::parseId) == ContentUris.parseId(uri) }
        press(TestTags.BACK)
        waitForLive()
        photosAfter(1) { press(TestTags.SHUTTER) }
    }

    @Test
    fun ouverteParUneAutreAppElleEstPrete() {
        device.pressHome()
        app.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitForLive()
        photosAfter(1) { press(TestTags.SHUTTER) }
    }

    private companion object {
        const val START_MS = 30_000L
        const val SHORT_MS = 10_000L
        const val PHOTO_MS = 40_000L
        const val SETTLE_MS = 1_000L
    }
}

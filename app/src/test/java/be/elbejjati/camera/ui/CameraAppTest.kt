package be.elbejjati.camera.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.MainActivity
import be.elbejjati.camera.R
import be.elbejjati.camera.data.Backstage
import be.elbejjati.camera.data.CacheRollStore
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
import be.elbejjati.camera.engine.Scene
import be.elbejjati.camera.engine.Sharpness
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.LevelSignal
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.SensorBox
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.support.BACK_CAMERA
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
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** La vraie app, du doigt à la photo, avec une caméra imaginaire à la place de celle du téléphone. */
@HiltAndroidTest
@UninstallModules(CameraModule::class)
@RunWith(AndroidJUnit4::class)
class CameraAppTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val allowed: ExternalResource = object : ExternalResource() {
        override fun before() = shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val fakeEngine = FakeEngine()
    private val fakeSettings = FakeSettingsStore(WELCOMED)
    private val fakePhotos = FakePhotoStore()
    private val fakeRolls = FakeRollStore()
    private val fakeReprinter = FakeReprinter()
    private val fakeMotion = FakeMotion()
    private val fakePhone = FakePhoneWatch(PhoneState(battery = 82, phoneFree = 100_000_000_000, cardFree = 50_000_000_000))

    @BindValue
    val engine: CameraEngine = fakeEngine

    @BindValue
    val settings: SettingsStore = fakeSettings

    @BindValue
    val photos: PhotoStore = fakePhotos

    @BindValue
    val rolls: RollStore = fakeRolls

    @BindValue
    val reprinter: Reprinter = fakeReprinter

    @BindValue
    val backstage: Backstage = FakeBackstage()

    @BindValue
    val phone: PhoneWatch = fakePhone

    @BindValue
    val motion: MotionSource = fakeMotion

    @BindValue
    val places: PlaceSource = FakePlaces()

    @BindValue
    val files: SettingsFiles = FakeFiles()

    @BindValue
    val crashReports: CrashReports = FakeCrashReports()

    @BindValue
    val journal: JournalStore = FakeJournal()

    @BindValue
    val feedback: Feedback = FakeFeedback()

    @BindValue
    val clock: Clock = FakeClock { SystemClock.uptimeMillis() }

    @BindValue
    @field:Lasting
    val lasting: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun text(@StringRes id: Int, vararg values: Any) = compose.activity.getString(id, *values)

    private fun after(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun tag(tag: String) = compose.onNodeWithTag(tag)

    private fun press(tag: String) {
        tag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `le viseur s'ouvre, chaque bouton a un nom et une taille qui se touche`() {
        listOf(TestTags.VIEWFINDER, TestTags.ZOOM, TestTags.LENS, TestTags.SHUTTER, TestTags.GALLERY, TestTags.FLIP, TestTags.PHOTO, TestTags.MORE, TestTags.SETTINGS)
            .forEach { tag(it).assertIsDisplayed() }
        checkButtons()
        assertTrue("l'écran reste allumé", compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
        assertTrue(fakeEngine.lookout.faces && fakeEngine.lookout.codes)
    }

    /** Tout ce qui se touche se lit d'un trait et fait au moins 44 dp. */
    private fun checkButtons() {
        val density = compose.activity.resources.displayMetrics.density
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { node ->
            val words = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertTrue("Sans nom : ${node.config}", words.any { it.isNotBlank() })
            val size = node.size
            assertTrue("Trop petit : $words, $size", size.width >= 40 * density && size.height >= 43 * density)
        }
    }

    /** Une capture de l'écran, avec la caméra imaginaire. La CI la met dans son journal. */
    private fun picture(name: String) = compose.runOnUiThread {
        val screen = compose.activity.window.decorView
        val image = createBitmap(screen.width, screen.height)
        screen.draw(Canvas(image))
        File("build/pictures").apply { mkdirs() }.resolve("$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun says(@StringRes id: Int, vararg values: Any) = compose.onNodeWithContentDescription(text(id, *values))

    @Test
    fun `appuyer prend une photo, et la vignette l'ouvre à la place du viseur`() {
        press(TestTags.SHUTTER)
        after(1_000)
        assertEquals(1, fakePhotos.saved.size)
        press(TestTags.GALLERY)
        after(300)
        tag(TestTags.REVIEW).assertIsDisplayed()
        assertTrue("le viseur ne se lit plus dessous", compose.onAllNodesWithTag(TestTags.VIEWFINDER).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithContentDescription("24 mm, f/1.9, 1/120 s, ISO 100, 8 frames").assertIsDisplayed()
        says(R.string.say_hdr_auto).assertIsSelected()
        checkButtons()
        picture("revue")
        press(TestTags.GALLERY_APP)
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals("image/jpeg", opened.type)
        assertTrue(opened.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        press(TestTags.SHARE)
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(compose.activity).nextStartedActivity.action)
        press(TestTags.BACK)
        after(300)
        tag(TestTags.VIEWFINDER).assertIsDisplayed()
        tag(TestTags.ZOOM).assertIsDisplayed()
    }

    @Test
    fun `la caméra se prépare quand le doigt se pose sur le déclencheur, et la photo part quand il se lève`() {
        tag(TestTags.SHUTTER).performTouchInput { down(center) }
        after(200)
        assertTrue(fakeEngine.controls.near)
        assertEquals(0, fakePhotos.saved.size)
        tag(TestTags.SHUTTER).performTouchInput { up() }
        after(1_000)
        assertFalse(fakeEngine.controls.near)
        assertEquals(1, fakePhotos.saved.size)
    }

    @Test
    fun `le rendu d'une photo se change, se garde pour les suivantes, et l'avant se montre sous le doigt`() {
        press(TestTags.SHUTTER)
        after(1_000)
        press(TestTags.GALLERY)
        after(300)
        says(R.string.say_rendering_contrasted).performClick()
        after(50)
        compose.onNodeWithText(text(R.string.note_look_changed, text(R.string.say_rendering_contrasted))).assertIsDisplayed()
        checkButtons()
        picture("revue-rendu")
        press(TestTags.NOTE_ACTION)
        after(2_000)
        assertEquals(Rendering.CONTRASTED, fakeSettings.settings.value.rendering)
        assertEquals(listOf(Recipe(rendering = Rendering.CONTRASTED)), fakeReprinter.photos)
        assertEquals(1, fakePhotos.replaced.size)
        press(TestTags.BEFORE)
        compose.onNodeWithText(text(R.string.before_help)).assertIsDisplayed()
        press(TestTags.BEFORE)
        after(300)
        assertTrue(compose.onAllNodesWithText(text(R.string.before_help)).fetchSemanticsNodes().isEmpty())
        tag(TestTags.REVIEW).performTouchInput {
            down(center)
            advanceEventTime(400)
            move()
        }
        after(100)
        compose.onNodeWithText(text(R.string.before_help)).assertIsDisplayed()
        tag(TestTags.REVIEW).performTouchInput { up() }
        after(300)
        assertTrue(compose.onAllNodesWithText(text(R.string.before_help)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `la vignette compte les photos qui se font, et l'assemblage se suit`() {
        fakeEngine.developing = 8_000
        press(TestTags.SHUTTER)
        after(500)
        press(TestTags.SHUTTER)
        after(500)
        tag(TestTags.GALLERY).assert(hasStateDescription(plural(R.plurals.photos_making, 2)))
        picture("file")
        press(TestTags.GALLERY)
        after(2_000)
        compose.onNodeWithContentDescription(plural(R.plurals.merging, FakeEngine.IMAGES)).assertIsDisplayed()
        checkButtons()
        picture("revue-assemblage")
        after(10_000)
        tag(TestTags.DIAL).assertIsDisplayed()
        assertEquals(2, fakePhotos.saved.size)
        press(TestTags.PREVIOUS)
        after(300)
        press(TestTags.DELETE)
        after(300)
        compose.onNodeWithText(text(R.string.note_deleted)).assertIsDisplayed()
        press(TestTags.NOTE_ACTION)
        after(300)
        assertEquals(2, fakePhotos.gallery.size)
        fakeRolls.kept.clear()
        press(TestTags.BACK)
        after(300)
        press(TestTags.GALLERY)
        after(300)
        compose.onNodeWithText(text(R.string.look_settled, CacheRollStore.MOST)).assertIsDisplayed()
    }

    @Test
    fun `une scène contrastée l'annonce, et un toucher coupe le HDR`() {
        fakeEngine.sight.value = Sight(scene = Scene(contrast = true, shutterNs = 1_000_000))
        after(100)
        checkButtons()
        compose.onNodeWithContentDescription(text(R.string.say_help_motion) + ", 1/1000 s").assertIsDisplayed()
        picture("aides-auto")
        press(TestTags.help(Help.HDR))
        picture("aides-auto-refus")
        tag(TestTags.help(Help.HDR)).assert(hasStateDescription(text(R.string.say_help_refused)))
        press(TestTags.SHUTTER)
        after(1_000)
        assertEquals(HdrLevel.OFF, fakeEngine.requests.last().recipe?.hdr)
    }

    @Test
    fun `le flash se choisit sur la réglette, et la barre dit où on en est`() {
        press(TestTags.panel(Panel.FLASH))
        tag(TestTags.DIAL).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.say_flash_off)).assertIsSelected()
        checkButtons()
        compose.onNodeWithContentDescription(text(R.string.say_flash_auto)).performClick()
        after(50)
        assertEquals(Flash.AUTO, fakeSettings.settings.value.flash)
        compose.onNodeWithContentDescription(text(R.string.say_torch_medium)).performClick()
        after(50)
        assertEquals(2, fakeEngine.controls.torch)
        compose.onNodeWithContentDescription(text(R.string.back_to_zoom)).performClick()
        tag(TestTags.ZOOM).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(TestTags.DIAL).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `glisser depuis un réglage le change, et l'exposition suit le doigt`() {
        fun glide(panel: Panel, distance: Int, lift: Boolean = true) = tag(TestTags.panel(panel)).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset((distance / 5f).dp.toPx(), 0f)) }
            if (lift) up()
        }
        glide(Panel.FLASH, 44)
        after(50)
        assertEquals(Flash.AUTO, fakeSettings.settings.value.flash)
        tag(TestTags.ZOOM).assertIsDisplayed()
        glide(Panel.EXPOSURE, 80, lift = false)
        after(50)
        tag(TestTags.DIAL).assertIsDisplayed()
        assertEquals("trois tiers, avant même de lever le doigt", 12, fakeEngine.controls.exposureSteps)
        tag(TestTags.panel(Panel.EXPOSURE)).performTouchInput {
            moveBy(Offset((-134).dp.toPx(), 0f))
            up()
        }
        after(50)
        assertEquals(-8, fakeEngine.controls.exposureSteps)
        tag(TestTags.ZOOM).assertIsDisplayed()
        glide(Panel.FORMAT, 12)
        after(50)
        tag(TestTags.DIAL).assertIsDisplayed()
        assertEquals("trop court pour changer : la réglette reste ouverte", Format.FOUR_THIRDS, fakeEngine.aim?.format)
        tag(TestTags.panel(Panel.TIMER)).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(20.dp.toPx(), 0f)) }
            cancel()
        }
        after(50)
        press(TestTags.SHUTTER)
        after(1_000)
        assertEquals("geste repris par Android : aucun retardateur", 1, fakePhotos.saved.size)
    }

    @Test
    fun `un appui long remet un réglage à sa valeur habituelle`() {
        fakeSettings.settings.update { it.copy(flash = Flash.ON, format = Format.SQUARE) }
        after(50)
        for (panel in listOf(Panel.FLASH, Panel.FORMAT)) tag(TestTags.panel(panel)).performTouchInput { longClick(center, durationMillis = 700) }
        after(50)
        assertEquals(Flash.OFF to Format.FOUR_THIRDS, fakeSettings.settings.value.run { flash to format })
        tag(TestTags.ZOOM).assertIsDisplayed()
        press(TestTags.panel(Panel.EXPOSURE))
        tag(TestTags.DIAL).performTouchInput { click(Offset(width * 0.9f, height * 0.6f)) }
        after(50)
        tag(TestTags.panel(Panel.EXPOSURE)).performTouchInput { longClick(center, durationMillis = 700) }
        after(50)
        assertEquals(0, fakeEngine.controls.exposureSteps)
    }

    @Test
    fun `le retardateur s'affiche en grand et se règle avec la série`() {
        press(TestTags.panel(Panel.TIMER))
        compose.onNodeWithContentDescription(plural(R.plurals.say_seconds, 3)).performClick()
        compose.onNodeWithContentDescription(plural(R.plurals.say_series, 5)).performClick()
        compose.waitForIdle()
        checkButtons()
        press(TestTags.SHUTTER)
        tag(TestTags.COUNTDOWN).assertIsDisplayed()
        compose.onNodeWithText("3").assertExists()
        press(TestTags.SHUTTER)
        assertTrue(compose.onAllNodesWithTag(TestTags.COUNTDOWN).fetchSemanticsNodes().isEmpty())
        assertEquals(0, fakePhotos.saved.size)
    }

    private fun plural(id: Int, count: Int) = compose.activity.resources.getQuantityString(id, count, count)

    @Test
    fun `le format change le cadre et la photo`() {
        press(TestTags.panel(Panel.FORMAT))
        compose.onNodeWithContentDescription(text(R.string.say_format_1_1)).performClick()
        after(300)
        assertEquals(Format.SQUARE, fakeEngine.aim?.format)
    }

    @Test
    fun `l'exposition se règle au doigt ou par TalkBack`() {
        press(TestTags.panel(Panel.EXPOSURE))
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        after(50)
        assertEquals(4, fakeEngine.controls.exposureSteps)
        tag(TestTags.DIAL).performTouchInput { click(Offset(width * 0.9f, height * 0.6f)) }
        after(50)
        assertEquals(24, fakeEngine.controls.exposureSteps)
    }

    @Test
    fun `la réglette du zoom glisse, se touche et se lit`() {
        tag(TestTags.ZOOM).performTouchInput {
            down(Offset(width * 0.2f, height * 0.7f))
            repeat(10) { moveBy(Offset(width * 0.05f, 0f)) }
            up()
        }
        after(50)
        assertTrue("${fakeEngine.controls.zoom}", fakeEngine.controls.zoom > 3f)
        tag(TestTags.ZOOM).performTouchInput { click(Offset(width * 0.93f, height * 0.7f)) }
        after(1_500)
        assertEquals("le téléobjectif, au bout du zoom", BACK_CAMERA.zoom.endInclusive, fakeEngine.controls.zoom, 0.01f)
        assertEquals("3", fakeEngine.state.value.lens)
        tag(TestTags.ZOOM).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        after(400)
        assertEquals(BACK_CAMERA.zoomFor(300f), fakeEngine.controls.zoom, 0.01f)
    }

    @Test
    fun `toucher le nom de l'objectif l'impose`() {
        tag(TestTags.LENS).performClick()
        after(50)
        assertEquals("2", fakeEngine.aim?.camera?.id)
        compose.onNodeWithContentDescription(text(R.string.lens_forced, text(R.string.lens_main))).assertIsDisplayed()
    }

    @Test
    fun `toucher l'image fait le focus, un appui long le verrouille`() {
        tag(TestTags.VIEWFINDER).performTouchInput { click(Offset(width * 0.25f, height * 0.25f)) }
        after(300)
        tag(TestTags.MARK).assertExists()
        val touched = fakeEngine.focused.single()
        assertEquals("debout, le haut de l'image est la gauche du capteur", 0.25f, touched.x, 0.01f)
        assertEquals(0.75f, touched.y, 0.01f)
        after(400)
        tag(TestTags.VIEWFINDER).performTouchInput { longClick(center, durationMillis = 700) }
        after(300)
        tag(TestTags.LOCK_FOCUS).assertIsOn()
        checkButtons()
        press(TestTags.LOCK_FOCUS)
        press(TestTags.LOCK_EXPOSURE)
        assertTrue(compose.onAllNodesWithTag(TestTags.MARK).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `glisser après le focus change la lumière, deux doigts zooment ou rendent la main`() {
        tag(TestTags.VIEWFINDER).performTouchInput { click(center) }
        after(400)
        tag(TestTags.VIEWFINDER).performTouchInput {
            down(center)
            repeat(7) { moveBy(Offset(0f, (-10).dp.toPx())) }
            up()
        }
        after(50)
        assertEquals("un EV plus clair", 12, fakeEngine.controls.exposureSteps)
        tag(TestTags.VIEWFINDER).performTouchInput {
            down(0, center - Offset(100f, 0f))
            down(1, center + Offset(100f, 0f))
            up(0)
            up(1)
        }
        after(50)
        assertEquals("deux doigts posés rendent la main à l'automatique", 0, fakeEngine.controls.exposureSteps)
        tag(TestTags.VIEWFINDER).performTouchInput {
            down(0, center - Offset(100f, 0f))
            down(1, center + Offset(100f, 0f))
            repeat(5) {
                updatePointerBy(0, Offset(-20f, 0f))
                updatePointerBy(1, Offset(20f, 0f))
                move()
            }
            up(0)
            up(1)
        }
        after(50)
        assertEquals("écarter deux doigts double la focale", 2f, fakeEngine.controls.zoom, 0.25f)
    }

    @Test
    fun `un double toucher passe au selfie`() {
        tag(TestTags.VIEWFINDER).performTouchInput {
            click(center)
            advanceEventTime(80)
            click(center)
        }
        after(100)
        assertEquals("1", fakeEngine.aim?.camera?.id)
        press(TestTags.panel(Panel.FLASH))
        assertTrue("pas de lampe devant", compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(text(R.string.say_torch_low)))).fetchSemanticsNodes().isEmpty())
        press(TestTags.FLIP)
        after(50)
        assertEquals("0", fakeEngine.aim?.camera?.id)
    }

    @Test
    fun `glisser le déclencheur prend une rafale, et le message la montre`() {
        tag(TestTags.SHUTTER).performTouchInput {
            down(center)
            moveBy(Offset((-45).dp.toPx(), 0f))
        }
        after(1_000)
        tag(TestTags.BURST).assertIsDisplayed()
        tag(TestTags.SHUTTER).performTouchInput { up() }
        after(500)
        assertTrue("${fakePhotos.saved.size}", fakePhotos.saved.size in 15..25)
        compose.onNodeWithText(plural(R.plurals.note_burst_done, fakePhotos.saved.size)).assertIsDisplayed()
        checkButtons()
        press(TestTags.NOTE_ACTION)
        assertEquals("image/jpeg", shadowOf(compose.activity).nextStartedActivity.type)
        after(400)
        assertTrue(compose.onAllNodesWithTag(TestTags.NOTE).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `les réglages se changent sur place et se cherchent par un mot`() {
        press(TestTags.SETTINGS)
        tag(TestTags.SHEET).assertIsDisplayed()
        press(TestTags.option("grid", 1))
        assertEquals(Grid.THIRDS, fakeSettings.settings.value.grid)
        checkButtons()
        tag(TestTags.SEARCH).performTextInput("horizon")
        after(100)
        tag(TestTags.row("grid")).assertIsDisplayed()
        tag(TestTags.row("level")).assertIsDisplayed().performClick()
        assertTrue(compose.onAllNodesWithTag(TestTags.row("hand")).fetchSemanticsNodes().isEmpty())
        after(50)
        assertEquals(false, fakeSettings.settings.value.level)
        compose.onNodeWithContentDescription(text(R.string.search_leave)).performClick()
        after(50)
        tag(TestTags.SEARCH).performTextInput("zzz")
        after(50)
        compose.onNodeWithText(text(R.string.search_nothing, "zzz")).assertExists()
        press(TestTags.SHEET_CLOSE)
        after(300)
        assertTrue(compose.onAllNodesWithTag(TestTags.SHEET).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `chaque réglage se trouve et répond`() {
        press(TestTags.SETTINGS)
        val before = fakeSettings.settings.value
        fun find(word: String) {
            compose.onNodeWithContentDescription(text(R.string.search)).performTextInput(word)
            after(50)
        }
        fun leave() {
            compose.onNodeWithContentDescription(text(R.string.search_leave)).performClick()
            after(50)
        }
        for ((word, tag) in listOf(
            text(R.string.hdr) to TestTags.option("hdr", 2), text(R.string.rendering) to TestTags.option("rendering", 1),
            text(R.string.hand) to TestTags.option("hand", 1), text(R.string.tap) to TestTags.option("tap", 1), text(R.string.codes) to TestTags.row("codes"),
            text(R.string.auto_macro) to TestTags.row("macro"), text(R.string.faces) to TestTags.row("faces"), text(R.string.selfie_light) to TestTags.option("selfie", 2),
            text(R.string.volume_keys) to TestTags.option("volume", 1), text(R.string.zoom_speed) to TestTags.option("speed", 2), text(R.string.sounds) to TestTags.option("sounds", 2),
            text(R.string.vibrations) to TestTags.row("vibrations"), text(R.string.storage) to TestTags.option("storage", 1), text(R.string.naming) to TestTags.option("naming", 1),
            text(R.string.sleep) to TestTags.option("sleep", 3), text(R.string.crash_reports) to TestTags.row("crashes"), text(R.string.strip) to TestTags.option("strip", 2),
            text(R.string.level_signal) to TestTags.option("level-signal", 2),
        )) {
            find(word)
            tag(tag).performScrollTo().performClick()
            leave()
        }
        val after = fakeSettings.settings.value
        listOf(
            before.hdr to after.hdr, before.rendering to after.rendering,
            before.hand to after.hand, before.tap to after.tap, before.codes to after.codes, before.macro to after.macro, before.faces to after.faces,
            before.selfieLight to after.selfieLight, before.volumeKeys to after.volumeKeys, before.zoomSpeed to after.zoomSpeed, before.sounds to after.sounds,
            before.vibrations to after.vibrations, before.storage to after.storage, before.naming to after.naming, before.sleep to after.sleep,
            before.crashReports to after.crashReports, before.strip to after.strip, before.levelSignal to after.levelSignal,
        ).forEach { (old, new) -> assertTrue("$old n'a pas changé", old != new) }
        find(text(R.string.reset))
        press(TestTags.row("reset"))
        press(TestTags.option("reset", 0))
        after(50)
        assertEquals(before, fakeSettings.settings.value.copy(memory = before.memory))
    }

    @Test
    fun `Google Lens s'ouvre, et s'épingle à côté des modes`() {
        press(TestTags.MORE)
        checkButtons()
        press(TestTags.option("lens", 0))
        assertEquals(setOf(Extra.LENS), fakeSettings.settings.value.pinned)
        press(TestTags.SHEET_CLOSE)
        after(300)
        press(TestTags.extra(Extra.LENS))
        after(1_000)
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_SEND to "com.google.android.googlequicksearchbox", opened.action to opened.`package`)
        assertEquals("rien dans la galerie", 0, fakePhotos.saved.size)
    }

    @Test
    fun `le niveau se calibre dans les réglages, et la réponse s'y lit`() {
        fakeMotion.lean(2.0)
        press(TestTags.SETTINGS)
        after(300)
        tag(TestTags.row("level-zero")).performScrollTo().performClick()
        after(300)
        checkButtons()
        tag(TestTags.option("level-zero", 0)).assertIsDisplayed()
        press(TestTags.option("level-zero", 0))
        compose.onNodeWithText(text(R.string.note_level_wait)).assertIsDisplayed()
        after(2_000)
        compose.onNodeWithText(text(R.string.note_level_set)).assertIsDisplayed()
        assertEquals(-2f, fakeSettings.settings.value.memory.levelZero, 0.01f)
        compose.mainClock.advanceTimeBy(5_000)
        after(300)
        assertTrue("la réponse s'efface", compose.onAllNodesWithTag(TestTags.NOTE).fetchSemanticsNodes().isEmpty())
        press(TestTags.option("level-signal", 1))
        assertEquals(LevelSignal.VIBRATION, fakeSettings.settings.value.levelSignal)
        press(TestTags.row("level"))
        after(50)
        assertTrue("sans niveau, rien à régler", compose.onAllNodesWithTag(TestTags.row("level-zero")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `un code, un visage et la macro se montrent sur l'image`() {
        val hit = CodeHit(CodeContent.of("https://cafeduport.example/menu"), listOf(SensorPoint(0.2f, 0.2f), SensorPoint(0.4f, 0.2f), SensorPoint(0.4f, 0.4f), SensorPoint(0.2f, 0.4f)))
        fakeEngine.sight.value = Sight(listOf(Face(SensorBox(0.5f, 0.4f, 0.7f, 0.7f), emptyList(), 0.9f)), hit)
        after(50)
        compose.onNodeWithText(text(R.string.code_link, "cafeduport.example")).assertIsDisplayed()
        press(TestTags.NOTE_ACTION)
        assertEquals("https://cafeduport.example/menu", shadowOf(compose.activity).nextStartedActivity.dataString)
        fakeEngine.sight.value = Sight()
        fakeEngine.state.update { it.copy(distance = 10f, focus = Sharpness.SEARCHING) }
        after(600)
        fakeEngine.state.update { it.copy(distance = 9.9f) }
        after(300)
        checkButtons()
        press(TestTags.MACRO)
        assertTrue(compose.onAllNodesWithTag(TestTags.MACRO).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `la touche photo et la caméra perdue passent par l'activité`() {
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA))
        }
        after(1_000)
        assertEquals(1, fakePhotos.saved.size)
        fakeEngine.state.update { it.copy(live = false, trouble = Trouble.IN_USE) }
        after(300)
        compose.onNodeWithText(text(R.string.note_camera_busy)).assertIsDisplayed()
        press(TestTags.NOTE_ACTION)
        assertEquals(1, fakeEngine.retries)
    }

    @Test
    fun `les aides se revoient, à leur place sur l'écran`() {
        press(TestTags.SETTINGS)
        tag(TestTags.SEARCH).performTextInput(text(R.string.tips_again))
        after(50)
        press(TestTags.row("tips"))
        after(300)
        compose.onNodeWithText(text(R.string.tip_focus)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tip_zoom)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tip_burst_left)).assertIsDisplayed()
        press(TestTags.TIPS_READ)
        after(50)
        assertNull(compose.onAllNodesWithTag(TestTags.TIPS_READ).fetchSemanticsNodes().firstOrNull())
    }

    @Test
    fun `le bandeau dit ce qu'on a choisi`() {
        compose.onNodeWithContentDescription(text(R.string.battery_level, 82)).assertIsDisplayed()
        fakePhone.phone.value = PhoneState(battery = 40, charging = true)
        after(50)
        compose.onNodeWithContentDescription(text(R.string.battery_charging, 40)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+fr")
    fun `l'app parle français`() {
        compose.onNodeWithContentDescription("Réglages").assertIsDisplayed()
        press(TestTags.panel(Panel.FLASH))
        compose.onNodeWithContentDescription("Lampe douce").assertIsDisplayed()
        checkButtons()
    }

    @Test
    @Config(qualifiers = "+nl-w891dp-h411dp-land")
    fun `couché, tout tient dans l'écran et rien ne se chevauche`() {
        val boxes = listOf(TestTags.VIEWFINDER, TestTags.ZOOM, TestTags.SHUTTER, TestTags.GALLERY, TestTags.FLIP, TestTags.PHOTO, TestTags.MORE, TestTags.SETTINGS)
            .associateWith { tag(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        for ((a, first) in boxes) for ((b, second) in boxes) if (a < b) assertTrue("$a et $b", !first.deflate(1f).overlaps(second.deflate(1f)))
        assertTrue(boxes.getValue(TestTags.SHUTTER).left > boxes.getValue(TestTags.VIEWFINDER).right)
        checkButtons()
        press(TestTags.SHUTTER)
        after(1_000)
        press(TestTags.GALLERY)
        after(300)
        val review = listOf(TestTags.DIAL, TestTags.BEFORE, TestTags.SHARE, TestTags.DELETE, TestTags.GALLERY_APP, TestTags.BACK, TestTags.SHUTTER, TestTags.PHOTO)
            .associateWith { tag(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        for ((a, first) in review) for ((b, second) in review) if (a < b) assertTrue("$a et $b", !first.deflate(1f).overlaps(second.deflate(1f)))
        says(R.string.say_rendering_contrasted).assertIsDisplayed()
        checkButtons()
        picture("paysage-revue")
        press(TestTags.PHOTO)
        after(300)
        press(TestTags.panel(Panel.FLASH))
        compose.onNodeWithContentDescription(text(R.string.say_torch_high)).assertIsDisplayed()
        press(TestTags.SETTINGS)
        after(300)
        press(TestTags.SHEET_CLOSE)
        after(300)
        fakeSettings.settings.update { it.copy(hand = Hand.LEFT) }
        after(50)
        assertTrue(tag(TestTags.SHUTTER).fetchSemanticsNode().boundsInRoot.right < tag(TestTags.VIEWFINDER).fetchSemanticsNode().boundsInRoot.left)
        checkButtons()
    }
}

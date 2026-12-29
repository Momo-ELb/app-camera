package be.elbejjati.camera.ui

import android.Manifest
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.MainActivity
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
import be.elbejjati.camera.engine.FlashUse
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.Sounds
import be.elbejjati.camera.model.Storage
import be.elbejjati.camera.model.VolumeKeys
import be.elbejjati.camera.model.ZoomScale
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.TimeUnit

/** Les vingt tâches témoins, faites au doigt sur la vraie app avec ses réglages d'origine. Chaque geste est compté. */
@HiltAndroidTest
@UninstallModules(CameraModule::class)
@RunWith(AndroidJUnit4::class)
class WitnessTasksTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val allowed: ExternalResource = object : ExternalResource() {
        override fun before() = shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val camera = FakeEngine()
    private val chosen = FakeSettingsStore(WELCOMED)
    private val saved = FakePhotoStore()

    @BindValue
    val engine: CameraEngine = camera

    @BindValue
    val settings: SettingsStore = chosen

    @BindValue
    val photos: PhotoStore = saved

    @BindValue
    val rolls: RollStore = FakeRollStore()

    @BindValue
    val reprinter: Reprinter = FakeReprinter()

    @BindValue
    val backstage: Backstage = FakeBackstage()

    @BindValue
    val phone: PhoneWatch = FakePhoneWatch(PhoneState(battery = 82, phoneFree = 100_000_000_000, cardFree = 50_000_000_000))

    @BindValue
    val motion: MotionSource = FakeMotion()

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

    private fun after(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    /** Un doigt qui compte ses gestes, et ne touche que ce qui se voit. */
    private inner class Finger {
        var gestures = 0
            private set

        private fun on(tag: String, millis: Long = 400, act: TouchInjectionScope.() -> Unit) {
            gestures++
            compose.onNodeWithTag(tag).assertIsDisplayed().performTouchInput(act)
            after(millis)
        }

        fun tap(tag: String) = on(tag) { click(center) }

        fun tap(tag: String, across: Float, down: Float) = on(tag) { click(Offset(width * across, height * down)) }

        /** Touche une focale gravée sur la réglette du zoom. */
        fun focal(mm: Float) = on(TestTags.ZOOM) {
            val edge = RULER_EDGE.dp.toPx()
            val place = ZoomScale(BACK_CAMERA.focals, BACK_CAMERA.lenses).position(mm)
            click(Offset(edge + place * (width - 2 * edge), height * 0.7f))
        }

        /** Pose le doigt sur un réglage, le glisse de [distance] dp et le lève. */
        fun slide(panel: Panel, distance: Int) = on(TestTags.panel(panel)) {
            down(center)
            repeat(STEPS) { moveBy(Offset((distance.toFloat() / STEPS).dp.toPx(), 0f)) }
            up()
        }

        fun burst(millis: Long) {
            gestures++
            val shutter = compose.onNodeWithTag(TestTags.SHUTTER)
            shutter.performTouchInput {
                down(center)
                moveBy(Offset((-45).dp.toPx(), 0f))
            }
            after(millis)
            shutter.performTouchInput { up() }
            after(millis)
        }

        /** Un défilement compte pour un geste, quelle que soit sa longueur. Rien à compter si la ligne se voit déjà. */
        fun find(tag: String) {
            if (compose.onNodeWithTag(tag).isDisplayed()) return
            gestures++
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
            compose.waitForIdle()
        }

        fun setting(row: String, option: Int) {
            tap(TestTags.SETTINGS)
            find(TestTags.row(row))
            tap(TestTags.option(row, option))
            tap(TestTags.SHEET_CLOSE)
        }
    }

    private fun count(task: WitnessTask, act: Finger.() -> Unit) = assertEquals("${task.title} : gestes", task.here, Finger().apply(act).gestures)

    private fun task(task: WitnessTask, act: Finger.() -> Unit) {
        count(task, act)
        listOf(TestTags.DIAL, TestTags.SHEET).forEach { assertTrue("retour au viseur : $it", compose.onAllNodesWithTag(it).fetchSemanticsNodes().isEmpty()) }
    }

    /** La photo est prise, et la caméra avait bien ces réglages. */
    private fun photographed(check: FakeEngine.() -> Boolean = { true }) {
        after(1_000)
        assertEquals("photos enregistrées", 1, saved.saved.size)
        assertTrue("${camera.controls}, ${camera.aim}", camera.check())
    }

    @Test
    fun photo() {
        task(WitnessTask.PHOTO) { tap(TestTags.SHUTTER) }
        photographed()
    }

    @Test
    fun last() {
        Finger().tap(TestTags.SHUTTER)
        photographed()
        count(WitnessTask.LAST) { tap(TestTags.GALLERY) }
        compose.onNodeWithTag(TestTags.REVIEW).assertIsDisplayed()
    }

    @Test
    fun code() {
        val corners = listOf(SensorPoint(0.2f, 0.2f), SensorPoint(0.4f, 0.2f), SensorPoint(0.4f, 0.4f), SensorPoint(0.2f, 0.4f))
        camera.sight.value = Sight(code = CodeHit(CodeContent.of("https://cafeduport.example/menu"), corners))
        after(300)
        task(WitnessTask.CODE) { tap(TestTags.NOTE_ACTION) }
        assertEquals("https://cafeduport.example/menu", shadowOf(compose.activity).nextStartedActivity.dataString)
    }

    @Test
    fun macro() {
        camera.state.update { it.copy(distance = 10f) }
        after(600)
        camera.state.update { it.copy(distance = 9.9f) }
        after(300)
        task(WitnessTask.MACRO) { tap(TestTags.SHUTTER) }
        photographed { state.value.lens == "4" && controls.zoom in 0.96f..0.97f }
    }

    @Test
    fun burst() {
        task(WitnessTask.BURST) { burst(1_000) }
        assertTrue("${saved.saved.size} photos", saved.saved.size in 15..25)
    }

    @Test
    fun focus() {
        task(WitnessTask.FOCUS) {
            tap(TestTags.VIEWFINDER, across = 0.3f, down = 0.4f)
            tap(TestTags.SHUTTER)
        }
        photographed { focused.size == 1 }
    }

    @Test
    fun selfie() {
        task(WitnessTask.SELFIE) {
            tap(TestTags.FLIP)
            tap(TestTags.SHUTTER)
        }
        photographed { aim?.camera?.facing == Facing.FRONT }
    }

    @Test
    fun darkSelfie() {
        camera.state.update { it.copy(brightness = 2f) }
        after(100)
        task(WitnessTask.DARK_SELFIE) {
            tap(TestTags.FLIP)
            camera.state.update { it.copy(brightness = 2f) }
            tap(TestTags.SHUTTER)
        }
        photographed { requests.single().fresh }
    }

    @Test
    fun tele() {
        task(WitnessTask.TELE) {
            focal(70f)
            tap(TestTags.SHUTTER)
        }
        photographed { state.value.lens == "3" && controls.zoom == 3.0012f }
    }

    @Test
    fun fifty() {
        task(WitnessTask.FIFTY) {
            focal(50f)
            tap(TestTags.SHUTTER)
        }
        photographed { controls.zoom == BACK_CAMERA.zoomFor(50f) }
    }

    @Test
    fun flashAuto() {
        task(WitnessTask.FLASH_AUTO) {
            slide(Panel.FLASH, 44)
            tap(TestTags.SHUTTER)
        }
        photographed { controls.flash == FlashUse.AUTO }
    }

    @Test
    fun flashOn() {
        task(WitnessTask.FLASH_ON) {
            slide(Panel.FLASH, 88)
            tap(TestTags.SHUTTER)
        }
        photographed { controls.flash == FlashUse.ON }
    }

    @Test
    fun torch() {
        task(WitnessTask.TORCH) {
            slide(Panel.FLASH, 132)
            tap(TestTags.SHUTTER)
        }
        photographed { controls.torch == 1 }
    }

    @Test
    fun brighter() {
        task(WitnessTask.BRIGHTER) {
            slide(Panel.EXPOSURE, 80)
            tap(TestTags.SHUTTER)
        }
        photographed { controls.exposureSteps == 12 }
    }

    @Test
    fun timer() {
        task(WitnessTask.TIMER) {
            slide(Panel.TIMER, 84)
            tap(TestTags.SHUTTER)
        }
        assertEquals("il compte d'abord", 0, saved.saved.size)
        after(3_000)
        photographed()
    }

    @Test
    fun square() {
        task(WitnessTask.SQUARE) {
            slide(Panel.FORMAT, 132)
            tap(TestTags.SHUTTER)
        }
        photographed { aim?.format == Format.SQUARE }
    }

    @Test
    fun grid() {
        task(WitnessTask.GRID) { setting("grid", Grid.THIRDS.ordinal) }
        assertEquals(Grid.THIRDS, chosen.settings.value.grid)
    }

    @Test
    fun volume() {
        task(WitnessTask.VOLUME) { setting("volume", VolumeKeys.ZOOM.ordinal) }
        assertEquals(VolumeKeys.ZOOM, chosen.settings.value.volumeKeys)
    }

    @Test
    fun silence() {
        task(WitnessTask.SILENCE) { setting("sounds", Sounds.NONE.ordinal) }
        assertEquals(Sounds.NONE, chosen.settings.value.sounds)
    }

    @Test
    fun card() {
        task(WitnessTask.CARD) { setting("storage", Storage.CARD.ordinal) }
        assertEquals(Storage.CARD, chosen.settings.value.storage)
    }

    @Test
    fun `jamais plus de gestes que dans l'app d'origine, et moins au total`() {
        val tasks = WitnessTask.entries
        assertEquals(20, tasks.size)
        tasks.forEach { assertTrue(it.title, it.here <= it.there) }
        val (here, there) = tasks.sumOf { it.here } to tasks.sumOf { it.there }
        assertTrue("$here contre $there", here < there)
        val document = File("../docs/M1-GESTES.md").readText()
        tasks.forEach { assertTrue("le document dit autre chose : ${it.title}", "| ${it.title} | ${it.here} | ${it.there} |" in document) }
        assertTrue("total du document", "| **Total** | **$here** | **$there** |" in document)
    }

    private companion object {
        const val STEPS = 6

        /** Marge aux deux bouts de la réglette du zoom. */
        const val RULER_EDGE = 28
    }
}

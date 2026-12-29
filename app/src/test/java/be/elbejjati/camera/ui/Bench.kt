package be.elbejjati.camera.ui

import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.model.Memory
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.FRONT_CAMERA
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** L'écran sans téléphone : tout est faux sauf lui, et l'heure avance quand le test le dit. */
@OptIn(ExperimentalCoroutinesApi::class)
class Bench(private val test: TestScope, settings: Settings, cameras: Cameras?) {
    val clock = FakeClock { test.testScheduler.currentTime }
    val engine = FakeEngine(cameras) { FakeEngine.NOON + test.testScheduler.currentTime }
    val settings = FakeSettingsStore(settings)
    val photos = FakePhotoStore()
    val rolls = FakeRollStore()
    val reprinter = FakeReprinter()
    val backstage = FakeBackstage()
    val phone = FakePhoneWatch()
    val motion = FakeMotion()
    val places = FakePlaces()
    val files = FakeFiles()
    val crashReports = FakeCrashReports()
    val journal = FakeJournal()
    val feedback = FakeFeedback()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
    val effects = mutableListOf<Effect>()
    val model = CameraViewModel(engine, this.settings, photos, rolls, reprinter, backstage, phone, motion, places, files, crashReports, journal, feedback, clock, scope)
    val state: ScreenState get() = model.state.value

    init {
        scope.launch { model.effects.collect { effects += it } }
        settle()
    }

    fun settle() = test.runCurrent()

    fun elapse(millis: Long) {
        test.advanceTimeBy(millis)
        test.runCurrent()
    }

    /** Ouvre l'app, caméra autorisée. */
    fun open() = apply {
        model.started(allowed = true, locked = false)
        settle()
    }

    /** Regarde ce flux comme le ferait l'écran. */
    fun watch(flow: Flow<*>) {
        scope.launch { flow.collect { } }
        settle()
    }

    fun close() = scope.cancel()
}

val WELCOMED = Settings(memory = Memory(welcomed = true))

@OptIn(ExperimentalCoroutinesApi::class)
fun onBench(settings: Settings = WELCOMED, cameras: Cameras? = Cameras(BACK_CAMERA, FRONT_CAMERA), block: Bench.() -> Unit) = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    val bench = Bench(this, settings, cameras)
    try {
        bench.block()
    } finally {
        bench.close()
        bench.model.stopped()
        Dispatchers.resetMain()
    }
}

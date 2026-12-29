package be.elbejjati.camera.support

import android.net.Uri
import android.view.Surface
import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.CrashReports
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.Feedback
import be.elbejjati.camera.data.JournalStore
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.data.PhoneWatch
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.PlaceSource
import be.elbejjati.camera.data.Pose
import be.elbejjati.camera.data.Saved
import be.elbejjati.camera.data.SettingsFiles
import be.elbejjati.camera.data.SettingsStore
import be.elbejjati.camera.engine.Aim
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.Controls
import be.elbejjati.camera.engine.Lookout
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.Gravity
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.Sounds
import be.elbejjati.camera.model.Storage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import java.io.IOException
import kotlin.math.cos
import kotlin.math.sin

/** Une caméra imaginaire, qui répond comme celle du Xperia et note ce qu'on lui demande. */
class FakeEngine(found: Cameras? = Cameras(BACK_CAMERA, FRONT_CAMERA), private val now: () -> Long = { NOON }) : CameraEngine {
    override val cameras = MutableStateFlow(found)
    override val state = MutableStateFlow(CameraState())
    override val sight = MutableStateFlow(Sight())

    var opened = false
    var aim: Aim? = null

    /** Les caméras ouvertes l'une après l'autre. */
    val visited = mutableListOf<String>()
    var controls = Controls()
    var lookout = Lookout()
    var retries = 0
    var unfocused = 0
    val focused = mutableListOf<SensorPoint>()
    val requests = mutableListOf<PhotoRequest>()
    val bursts = mutableListOf<PhotoRequest>()

    /** Ce que donnera le prochain essai. */
    var sharp = true
    var failing = false

    /** La caméra s'ouvre, mais n'envoie aucune image. */
    var mute = false

    /** Elle n'a pas encore remarqué ce qu'on lui demande, et continue comme avant. */
    var late = false

    /** Temps que prend le développement, après la prise de vue. */
    var developing = 0L

    override fun alone(lens: Lens): CameraInfo? = LENSES[lens.id]

    override fun open() {
        opened = true
        start()
    }

    /** Comme la vraie : des images dès que l'app est ouverte et qu'une caméra est choisie. */
    fun start() {
        val camera = aim?.camera ?: return
        if (opened && !mute) state.update { it.copy(camera = camera.id, live = true, lens = camera.lenses.singleOrNull()?.id ?: "2", brightness = 10f) }
    }

    override fun close() {
        opened = false
        state.update { it.copy(live = false) }
    }

    override fun aim(aim: Aim) {
        val changed = aim.camera.id != this.aim?.camera?.id
        this.aim = aim
        if (!changed || late) return
        visited += aim.camera.id
        state.value = CameraState()
        start()
    }

    override fun show(surface: Surface?) = Unit

    override fun control(controls: Controls) {
        this.controls = controls
    }

    override fun look(lookout: Lookout) {
        this.lookout = lookout
    }

    override fun retry() {
        retries++
    }

    override suspend fun focus(at: SensorPoint): Boolean {
        focused += at
        delay(FOCUS_MS)
        if (failing) throw CameraFailure(Trouble.FAILED, "essai")
        return sharp
    }

    override fun unfocus() {
        unfocused++
    }

    override suspend fun photo(request: PhotoRequest, onShutter: () -> Unit): Taken {
        requests += request
        delay(PHOTO_MS)
        if (failing) throw CameraFailure(Trouble.FAILED, "essai")
        onShutter()
        delay(developing)
        return Taken(JPEG, now())
    }

    override fun burst(request: PhotoRequest, speed: StateFlow<BurstSpeed?>, onFrame: () -> Unit): Flow<Taken> = flow {
        bursts += request
        delay(FIRST_FRAME_MS)
        while (true) {
            val wanted = speed.value ?: break
            onFrame()
            emit(Taken(JPEG, now()))
            delay(1000L / wanted.perSecond)
        }
    }

    companion object {
        const val FOCUS_MS = 200L
        const val PHOTO_MS = 350L
        const val FIRST_FRAME_MS = 40L

        /** 28 décembre 2026, 20 h 04 min 12 s à Bruxelles. */
        const val NOON = 1_798_484_652_000L
        val JPEG = ByteArray(1_000)
    }
}

class FakeSettingsStore(first: Settings = Settings()) : SettingsStore {
    override val settings = MutableStateFlow(first)

    override suspend fun update(change: (Settings) -> Settings) = settings.update(change)
}

class FakePhotoStore : PhotoStore {
    class Entry(val name: String, val storage: Storage)

    val saved = mutableListOf<Entry>()
    var cardFull = false
    var full = false
    var before: LastPhoto? = null

    override suspend fun save(photo: Taken, name: String, storage: Storage): Saved {
        if (full) throw IOException("plein")
        val where = if (cardFull) Storage.PHONE else storage
        saved += Entry(name, where)
        return Saved(uri(name), where)
    }

    override suspend fun preview(saved: Saved, photo: Taken) = LastPhoto(saved.uri, null)

    override suspend fun last() = before

    override suspend fun lend(photo: Taken): Uri = if (full) throw IOException("plein") else LENT

    companion object {
        val LENT: Uri = uri("pretee.jpg")

        fun uri(name: String): Uri = Uri.parse("content://photos/$name")
    }
}

class FakePhoneWatch(first: PhoneState = PhoneState(battery = 82, phoneFree = 100_000_000_000)) : PhoneWatch {
    override val phone = MutableStateFlow(first)
    var refreshed = 0

    override fun refresh() {
        refreshed++
    }
}

class FakeMotion : MotionSource {
    override val gravity = MutableStateFlow(Gravity(0f, 9.81f, 0f))
    override val pose = MutableStateFlow(aimed(0.0))
    override val turn = MutableSharedFlow<Int>(replay = 1, extraBufferCapacity = 8)

    /** Penche le téléphone de [degrees] dans le sens des aiguilles d'une montre. */
    fun lean(degrees: Double) {
        gravity.value = Math.toRadians(degrees).let { Gravity(-9.81f * sin(it).toFloat(), 9.81f * cos(it).toFloat(), 0f) }
    }

    /** Tourne le téléphone de [degrees] vers la droite. */
    fun aim(degrees: Double) {
        pose.value = aimed(degrees)
    }

    private fun aimed(degrees: Double) = Math.toRadians(degrees / 2).let { Pose(0f, sin(it).toFloat(), 0f, cos(it).toFloat()) }
}

class FakePlaces(override var allowed: Boolean = false) : PlaceSource {
    override val place = MutableStateFlow(GeoPoint(50.85, 4.35, 20.0, FakeEngine.NOON))
}

class FakeFiles : SettingsFiles {
    var stored: Settings? = null
    var writable = true

    override suspend fun save(to: Uri, settings: Settings): Boolean {
        if (writable) stored = settings
        return writable
    }

    override suspend fun load(from: Uri): Settings? = stored
}

class FakeCrashReports(override val available: Boolean = true) : CrashReports {
    var allowed: Boolean? = null

    override fun allow(allowed: Boolean) {
        this.allowed = allowed
    }
}

class FakeJournal : JournalStore {
    val lines = mutableListOf<String>()
    var full = false

    override fun note(text: String) {
        lines += text
    }

    override suspend fun lend(): Uri = if (full) throw IOException("plein") else COPY

    companion object {
        val COPY: Uri = Uri.parse("content://journal/copie.txt")
    }
}

class FakeFeedback(override val shutterForced: Boolean = false) : Feedback {
    val cues = mutableListOf<Cue>()

    override fun play(cue: Cue, sounds: Sounds, vibrations: Boolean) {
        synchronized(cues) { cues += cue }
    }
}

class FakeClock(var time: () -> Long = { 0 }) : Clock {
    override val elapsed: Long get() = time()
    override val wall: Long get() = FakeEngine.NOON + time()
}

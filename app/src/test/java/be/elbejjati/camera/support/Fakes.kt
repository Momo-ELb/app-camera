package be.elbejjati.camera.support

import android.graphics.Bitmap
import android.net.Uri
import android.view.Surface
import be.elbejjati.camera.data.Backstage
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
import be.elbejjati.camera.data.RollHead
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.data.Saved
import be.elbejjati.camera.data.SettingsFiles
import be.elbejjati.camera.data.SettingsStore
import be.elbejjati.camera.data.Shown
import be.elbejjati.camera.engine.Aim
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.Controls
import be.elbejjati.camera.engine.Lookout
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Reprint
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.engine.Step
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.Gravity
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.PhotoFacts
import be.elbejjati.camera.model.Pixels
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Roll
import be.elbejjati.camera.model.RollSheet
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.ShotInfo
import be.elbejjati.camera.model.Sounds
import be.elbejjati.camera.model.Storage
import be.elbejjati.camera.model.ViewFrame
import be.elbejjati.camera.model.ViewPart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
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

    /** L'app n'arrive pas à finir ses photos : le téléphone les fait à sa place. */
    var rescuing = false

    override fun alone(lens: Lens): CameraInfo? = LENSES[lens.id]

    override fun open() {
        opened = true
        start()
    }

    /** Comme la vraie : des images dès que l'app est ouverte et qu'une caméra est choisie. */
    fun start() {
        val camera = aim?.camera ?: return
        if (opened && !mute) state.update { it.copy(camera = camera.id, live = true, own = true, lens = camera.lenses.singleOrNull()?.id ?: "2", brightness = 10f) }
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
        // La caméra combinée passe d'un objectif à l'autre sans s'arrêter.
        val taken = aim?.camera?.lenses?.filter { it.from in 0.01f..controls.zoom }?.maxByOrNull { it.from } ?: return
        if (state.value.live) state.update { it.copy(lens = taken.id) }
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

    override suspend fun photo(request: PhotoRequest, onStep: (Step) -> Unit): Taken {
        requests += request
        delay(PHOTO_MS)
        if (failing) throw CameraFailure(Trouble.FAILED, "essai")
        onStep(Step.Shot)
        val images = minOf(request.most, IMAGES)
        onStep(Step.Glimpse(picture(), images))
        // L'assemblage prend la moitié du temps, image par image, et le développement l'autre moitié.
        for (done in 1..images) {
            delay(developing / 2 / images)
            onStep(Step.Merged(done))
        }
        delay(developing / 2)
        if (rescuing) onStep(Step.Shot)
        val recipe = request.recipe.takeUnless { rescuing }
        return Taken(JPEG, now(), if (request.keep && recipe != null) roll(recipe) else null, rescuing)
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

        /** Images d'une photo du mode Auto. */
        const val IMAGES = 8
        private const val WIDE = 30
        private const val TALL = 40
        private const val SKY = 0xFF7FA6C9.toInt()
        private const val MEADOW = 0xFF5E7A4C.toInt()

        /** Un ciel et un pré. */
        fun picture(): Bitmap = Bitmap.createBitmap(IntArray(WIDE * TALL) { if (it / WIDE < TALL / 2) SKY else MEADOW }, WIDE, TALL, Bitmap.Config.ARGB_8888)

        fun roll(recipe: Recipe) = Roll(
            RollSheet(recipe, 0.5f, ViewFrame(), ViewPart(0.8f, 0.6f), Pixels(4000, 3000), ShotInfo(NOON, 90, 4000, 3000), List(12) { 1f }, IMAGES),
            before = ByteArrayOutputStream().also { picture().compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray(),
            negative = byteArrayOf(1, 2, 3),
        )
    }
}

/** Refait les photos sans rien calculer. */
class FakeReprinter : Reprinter {
    var opened = 0
    var closed = 0
    var broken = false

    /** Les rendus demandés : en aperçu, puis en entier. */
    val proofs = mutableListOf<Recipe>()
    val photos = mutableListOf<Recipe>()

    override suspend fun open(roll: Roll): Reprint {
        if (broken) throw CameraFailure(Trouble.FAILED, "essai")
        opened++
        return object : Reprint {
            override suspend fun proof(recipe: Recipe, side: Int): Bitmap {
                delay(PROOF_MS)
                proofs += recipe
                return FakeEngine.picture()
            }

            override suspend fun photo(recipe: Recipe): Taken {
                delay(PRINT_MS)
                photos += recipe
                return Taken(FakeEngine.JPEG, FakeEngine.NOON)
            }

            override fun close() {
                closed++
            }
        }
    }

    companion object {
        const val PROOF_MS = 120L
        const val PRINT_MS = 800L
    }
}

class FakeRollStore : RollStore {
    val kept = LinkedHashMap<Uri, Roll>()
    val marks = mutableListOf<Pair<Uri, Recipe>>()

    override suspend fun keep(photo: Uri, roll: Roll) {
        kept[photo] = roll
    }

    override suspend fun find(photo: Uri): RollHead? = kept[photo]?.let { RollHead(it.sheet, it.before) }

    override suspend fun load(photo: Uri): Roll? = kept[photo]

    override suspend fun mark(photo: Uri, recipe: Recipe) {
        marks += photo to recipe
        kept[photo]?.let { kept[photo] = Roll(it.sheet.copy(recipe = recipe), it.before, it.negative) }
    }
}

class FakeBackstage : Backstage {
    val told = mutableListOf<Int>()

    override fun finishing(left: Int) {
        told += left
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

    /** La galerie, de la plus ancienne à la plus récente, avec l'heure de chaque photo. */
    val gallery = LinkedHashMap<Uri, Long>()
    val trashed = LinkedHashMap<Uri, Long>()
    val replaced = mutableListOf<Uri>()
    var facts = PhotoFacts(focal = 24, aperture = 1.9f, exposureNs = 8_333_333, iso = 100, images = 8)

    override suspend fun save(photo: Taken, name: String, storage: Storage): Saved {
        if (full) throw IOException("plein")
        val where = if (cardFull) Storage.PHONE else storage
        saved += Entry(name, where)
        gallery[uri(name)] = photo.millis
        return Saved(uri(name), where)
    }

    override suspend fun preview(saved: Saved, photo: Taken) = LastPhoto(saved.uri, FakeEngine.picture())

    override suspend fun last(since: Long) = gallery.entries.lastOrNull { it.value >= since }?.let { small(it.key) } ?: before.takeIf { since == 0L }

    override suspend fun show(photo: Uri) = if (photo in gallery) Shown(FakeEngine.picture(), facts) else null

    override suspend fun small(photo: Uri) = LastPhoto(photo, FakeEngine.picture())

    override suspend fun beside(photo: Uri, older: Boolean, since: Long): Uri? {
        val seen = gallery.keys.filter { gallery.getValue(it) >= since }
        return seen.getOrNull(seen.indexOf(photo) + if (older) -1 else 1)
    }

    override suspend fun replace(photo: Uri, by: Taken) {
        if (full || photo !in gallery) throw IOException("plein")
        replaced += photo
    }

    override suspend fun trash(photo: Uri, trashed: Boolean): Boolean {
        val (from, to) = if (trashed) gallery to this.trashed else this.trashed to gallery
        to[photo] = from.remove(photo) ?: return false
        // Une photo reprise retrouve sa place : la galerie se range par date.
        val sorted = gallery.entries.sortedBy { it.value }.map { it.key to it.value }
        gallery.clear()
        gallery += sorted
        return true
    }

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

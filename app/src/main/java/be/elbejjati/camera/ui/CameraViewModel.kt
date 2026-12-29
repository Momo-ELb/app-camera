package be.elbejjati.camera.ui

import android.net.Uri
import android.util.Log
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.elbejjati.camera.data.Backstage
import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.CrashReports
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.Feedback
import be.elbejjati.camera.data.JournalStore
import be.elbejjati.camera.data.MotionSource
import be.elbejjati.camera.data.PhoneWatch
import be.elbejjati.camera.data.PhotoKeeper
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.PlaceSource
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.data.SettingsFiles
import be.elbejjati.camera.data.SettingsStore
import be.elbejjati.camera.di.Lasting
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.SensorView
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.StripItem
import be.elbejjati.camera.model.TapAction
import be.elbejjati.camera.model.VolumeKeys
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/**
 * L'écran de l'app. Il ne garde qu'un seul état ; la caméra, les sons et les messages en découlent. Chaque sujet a son
 * morceau : [focus], [zoom], [shutter], [review], [lens], [level] et [notes].
 */
@HiltViewModel
class CameraViewModel @Inject constructor(
    private val engine: CameraEngine,
    private val settings: SettingsStore,
    private val photos: PhotoStore,
    rolls: RollStore,
    reprinter: Reprinter,
    private val backstage: Backstage,
    private val phone: PhoneWatch,
    private val motion: MotionSource,
    private val places: PlaceSource,
    private val files: SettingsFiles,
    private val crashReports: CrashReports,
    private val journal: JournalStore,
    feedback: Feedback,
    private val clock: Clock,
    @Lasting private val keeping: CoroutineScope,
) : ViewModel() {
    private val screen = ScreenStore(feedback)
    val state: StateFlow<ScreenState> = screen.state

    val notes = Notes(screen, viewModelScope)
    val zoom = ZoomHandler(screen, engine, notes, clock, journal, viewModelScope)
    val focus = FocusHandler(screen, engine, motion, notes, viewModelScope) { zoom.tooClose(engine.state.value) }
    val review = ReviewHandler(screen, photos, rolls, reprinter, notes, viewModelScope, keeping, ::change, ::ask)
    val shutter = ShutterHandler(screen, engine, PhotoKeeper(photos, settings, phone), photos, rolls, review, notes, clock, viewModelScope, keeping)
    val level = LevelHandler(screen, motion, notes, viewModelScope, ::change)
    val lens = LensHandler(screen, engine, photos, notes, viewModelScope, ::ask)

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects: Flow<Effect> = _effects.receiveAsFlow()

    private var cameras: Cameras? = null

    /** Le téléphone a répondu, et il n'a aucune caméra à donner. */
    private val noCamera: Boolean get() = cameras?.run { back ?: front } == null && cameras != null
    private var allowed = false
    private var stoppedAt: Long? = null
    private var sleeping: Job? = null
    private var waiting: Job? = null
    private var turning: Job? = null
    private var finishing: Job? = null

    init {
        screen.edit { copy(crashReports = this@CameraViewModel.crashReports.available) }
        viewModelScope.launch { settings.settings.collect(::settingsChanged) }
        viewModelScope.launch { phone.phone.collect { screen.edit { copy(phone = it) } } }
        viewModelScope.launch { engine.cameras.filterNotNull().collect(::camerasFound) }
        viewModelScope.launch {
            // Ce que disait une caméra ne compte plus dès que l'app en vise une autre, et un geste peut lui donner un autre sens.
            val asked = state.map { listOf(it.aimed?.id, it.zoom.mm, it.mark == null, it.burst == null, it.settings.macro) }
            combine(engine.state, asked.distinctUntilChanged()) { said, _ -> said }.collectLatest {
                screen.edit { heard(it) }
                notes.trouble(it.trouble ?: Trouble.FAILED.takeIf { noCamera })
                while (zoom.follow(it)) delay(AGAIN_MS)
            }
        }
        viewModelScope.launch {
            engine.sight.collect { sight ->
                screen.edit { copy(face = Face.follow(sight.faces, face), code = sight.code, scene = sight.scene) }
                notes.code(sight.code)
            }
        }
        viewModelScope.launch {
            // Une aide se refuse pour une scène. Quand la scène ne la demande plus, le refus s'oublie.
            state.map { it.refused - it.helps.toSet() }.distinctUntilChanged().collectLatest { idle ->
                if (idle.isEmpty()) return@collectLatest
                delay(FORGIVEN_MS)
                screen.edit { copy(refused = refused - idle) }
            }
        }
        viewModelScope.launch { state.map { it.phone.hot }.distinctUntilChanged().collect { if (it) notes.advise(Note(NoteKind.HOT)) } }
        // La caméra découle de l'écran : aucun geste ne lui parle directement.
        viewModelScope.launch { state.map { it.aim() }.distinctUntilChanged().filterNotNull().collect(engine::aim) }
        viewModelScope.launch { state.map { it.controls(zoom.macroFocal) }.distinctUntilChanged().filterNotNull().collect(engine::control) }
        viewModelScope.launch { state.map { it.lookout() }.distinctUntilChanged().collect(engine::look) }
        viewModelScope.launch { state.map { it.aimed?.id to it.format }.distinctUntilChanged().collect { focus.release() } }
        viewModelScope.launch { state.map { it.batteryLow && it.settings.flash != Flash.OFF && !it.front && !it.flashAnyway }.distinctUntilChanged().collect(::batteryWarning) }
        viewModelScope.launch {
            state.map { it.settings.position && it.stage == Stage.CAMERA }.distinctUntilChanged().collectLatest { wanted ->
                shutter.place = null
                if (wanted && places.allowed) places.place.collect { shutter.place = it }
            }
        }
    }

    private fun settingsChanged(new: Settings) {
        val first = state.value.stage == Stage.LOADING
        screen.edit { copy(settings = new, stage = if (first) (if (new.memory.welcomed) Stage.CAMERA else Stage.WELCOME) else stage) }
        crashReports.allow(new.crashReports)
        if (first) openIfReady()
    }

    /** L'app découvre les caméras, puis parfois une autre façon de les ouvrir : le cadrage reste alors le même. */
    private fun camerasFound(found: Cameras) {
        cameras = found
        screen.edit { copy(hasFront = found.front != null && found.back != null) }
        val now = state.value
        val next = if (now.camera == null || now.camera.id == found.back?.id) found.back ?: found.front else now.camera
        if (next == null) notes.trouble(Trouble.FAILED) else if (next != now.camera) zoom.use(next, now.zoom.mm.takeIf { now.camera != null })
    }

    private fun batteryWarning(low: Boolean) {
        if (low) notes.show(Note(NoteKind.LOW_BATTERY, count = state.value.phone.battery))
    }

    // Ouverture et fermeture

    /** @param allowed la caméra est autorisée. */
    fun started(allowed: Boolean, locked: Boolean) {
        val back = allowed && state.value.cameraRefused
        this.allowed = allowed
        if (finishing?.isActive == true) backstage.finishing(0)
        finishing?.cancel()
        val away = stoppedAt?.let { clock.elapsed - it } ?: 0
        if (away > FORGET_MS) startFresh()
        stoppedAt = null
        // Téléphone verrouillé : qui le tient n'a pas à voir les photos d'avant.
        if (locked && !state.value.locked) {
            review.since = clock.wall
            review.close()
            screen.edit { copy(last = null) }
        }
        if (!locked) review.since = 0
        screen.edit { copy(locked = locked) }
        if (!locked && state.value.last == null) viewModelScope.launch { showLast() }
        phone.refresh()
        turning?.cancel()
        turning = viewModelScope.launch { motion.turn.collect { screen.edit { copy(turn = SensorView.roundToQuarter(it)) } } }
        when {
            back -> permission(granted = true)
            !allowed && state.value.stage == Stage.CAMERA -> notes.trouble(Trouble.DISABLED)
            else -> openIfReady()
        }
        touched()
    }

    private suspend fun showLast() {
        val found = photos.last() ?: return
        screen.edit { if (locked) this else copy(last = last ?: found) }
    }

    fun stopped() {
        stoppedAt = clock.elapsed
        turning?.cancel()
        sleeping?.cancel()
        waiting?.cancel()
        shutter.cancelTimer()
        shutter.arm(false)
        shutter.release()
        lens.cancel()
        screen.edit { copy(torch = null, zoom = zoom.copy(left = null)) }
        engine.close()
        finishing?.cancel()
        finishing = keeping.launch { state.map { it.making.size }.distinctUntilChanged().transformWhile { emit(it).run { it > 0 } }.collect(backstage::finishing) }
    }

    /** Après un long moment, l'app rouvre prête à photographier, sans les réglages d'une autre scène. */
    private fun startFresh() {
        notes.restart()
        review.close()
        screen.edit { copy(timer = Timer(), exposure = 0, mark = null, panel = null, sheet = null, flashAnyway = false) }
        cameras?.back?.takeIf { it != state.value.camera }?.let(zoom::use)
        zoom.restart()
    }

    private fun openIfReady() {
        if (!allowed || stoppedAt != null || state.value.stage !in SHOWING) return
        engine.open()
        waiting?.cancel()
        waiting = viewModelScope.launch {
            // Un viseur vide sans explication ferait croire que l'app est en panne.
            state.map { it.live }.distinctUntilChanged().collectLatest { live ->
                if (live) return@collectLatest
                delay(SLOW_MS)
                // Une image figée ferait croire que la caméra marche.
                screen.edit { copy(zoom = zoom.copy(left = null)) }
                if (state.value.note?.kind?.rank != NoteKind.CAMERA_SLOW.rank) notes.show(Note(NoteKind.CAMERA_SLOW))
            }
        }
    }

    fun permission(granted: Boolean) {
        allowed = granted
        screen.edit { copy(cameraRefused = !granted, stage = if (granted && stage == Stage.WELCOME) Stage.TIPS else stage) }
        if (!granted) {
            if (state.value.stage == Stage.CAMERA) notes.trouble(Trouble.DISABLED)
            return
        }
        notes.trouble(null)
        openIfReady()
        engine.retry()
    }

    fun tipsRead() {
        screen.edit { copy(stage = Stage.CAMERA) }
        change { copy(memory = memory.copy(welcomed = true)) }
        openIfReady()
    }

    fun showTips() = screen.edit { copy(stage = Stage.TIPS, sheet = null) }

    fun surface(surface: Surface?) = engine.show(surface)

    /** Chaque geste repousse la mise en veille. */
    fun touched() {
        sleeping?.cancel()
        val minutes = state.value.settings.sleep.minutes ?: return
        sleeping = viewModelScope.launch {
            delay(minutes * MINUTE_MS)
            if (!state.value.busy) _effects.send(Effect.Close)
        }
    }

    // Viseur

    fun tap(at: SensorPoint) {
        if (state.value.busy) return
        val shoot = state.value.settings.tap == TapAction.FOCUS_AND_SHOOT
        focus.tap(at) { if (shoot) shutter.press() }
    }

    /** Accepte ou refuse une aide du mode Auto pour la scène du moment. */
    fun toggle(help: Help) = screen.edit { copy(refused = if (help in refused) refused - help else refused + help) }

    /** Ferme ce qui couvre l'image de la caméra. */
    fun toViewfinder() {
        closeSheet()
        review.close()
    }

    fun flip() {
        val now = state.value
        if (now.busy) return
        val next: CameraInfo? = if (now.camera?.facing == Facing.FRONT) cameras?.back else cameras?.front
        next?.let(zoom::use)
        screen.edit { copy(panel = null, note = note?.takeIf { it.kind.lasts == null }) }
    }

    fun open(panel: Panel) = screen.edit { copy(panel = panel, mark = mark?.copy(shown = false)) }

    fun closePanel() = screen.edit { copy(panel = null) }

    fun toggle(panel: Panel) = if (state.value.panel == panel) closePanel() else open(panel)

    /** Remet un réglage de la barre à sa valeur habituelle, d'un appui long. */
    fun reset(panel: Panel) {
        when (panel) {
            Panel.FLASH -> flash(state.value.usualFlash)
            Panel.TIMER -> timer(Timer())
            Panel.FORMAT -> format(Format.FOUR_THIRDS)
            Panel.EXPOSURE -> exposure(0)
        }
        screen.cue(Cue.HOLD)
    }

    /** Un cran passe sous le doigt. */
    fun notch() = screen.cue(Cue.NOTCH)

    /** Ouvre un volet. La réponse à un geste d'avant n'y a pas sa place. */
    fun open(sheet: Sheet) = screen.edit { copy(sheet = sheet, panel = null, note = note?.takeUnless { it.kind.answers }) }

    fun closeSheet() = screen.edit { copy(sheet = null) }

    fun flash(flash: Flash) {
        screen.edit { copy(torch = flash.takeIf { it.isTorch }) }
        val front = state.value.front
        if (!flash.isTorch) change { if (front) copy(selfieFlash = flash) else copy(flash = flash) }
    }

    fun flashAnyway() = screen.edit { copy(flashAnyway = true, note = null) }

    fun timer(timer: Timer) = screen.edit { copy(timer = timer) }

    fun format(format: Format) = change { copy(format = format) }

    fun exposure(thirds: Int) {
        val most = state.value.aimed?.exposureThirds ?: 0
        screen.edit { copy(exposure = thirds.coerceIn(-most, most)) }
    }

    /** @return true si la touche a servi : Android ne change alors pas le volume. */
    fun volume(up: Boolean, pressed: Boolean, repeated: Boolean): Boolean {
        if (state.value.stage != Stage.CAMERA || state.value.sheet != null) return false
        // Devant une photo, seul le déclencheur a un sens : il ramène au viseur.
        if (state.value.review != null && state.value.settings.volumeKeys != VolumeKeys.PHOTO) return false
        when (state.value.settings.volumeKeys) {
            VolumeKeys.PHOTO -> {
                toViewfinder()
                if (!pressed) shutter.keyUp() else if (!repeated) shutter.keyDown()
            }
            VolumeKeys.ZOOM -> if (pressed && !repeated) zoom.step(up)
            VolumeKeys.EXPOSURE -> if (pressed && !repeated) exposure(state.value.exposure + if (up) 1 else -1)
            VolumeKeys.VOLUME -> return false
        }
        return true
    }

    // Réglages

    fun change(change: Settings.() -> Settings) {
        // L'écran répond tout de suite ; le fichier suit.
        screen.edit { copy(settings = settings.change()) }
        viewModelScope.launch { settings.update(change) }
    }

    fun position(wanted: Boolean) {
        if (wanted && !places.allowed) _effects.trySend(Effect.AskLocation) else change { copy(position = wanted) }
    }

    fun locationAnswered(granted: Boolean) {
        change { copy(position = granted) }
        if (!granted) notes.show(Note(NoteKind.LOCATION_REFUSED))
    }

    fun strip(item: StripItem) = change { copy(strip = if (item in strip) strip - item else strip + item) }

    fun pin(extra: Extra) = change { copy(pinned = if (extra in pinned) pinned - extra else pinned + extra) }

    fun resetSettings() = change { reset() }

    fun saveSettings(to: Uri) {
        viewModelScope.launch {
            notes.show(Note(if (files.save(to, state.value.settings)) NoteKind.SETTINGS_SAVED else NoteKind.SETTINGS_FAILED))
        }
    }

    fun loadSettings(from: Uri) {
        viewModelScope.launch {
            val loaded = files.load(from)
            // La position demande l'accord de ce téléphone-ci, et l'envoi des rapports celui de cette personne-ci.
            if (loaded != null) change { loaded.copy(memory = memory, position = loaded.position && places.allowed, crashReports = crashReports) }
            notes.show(Note(if (loaded != null) NoteKind.SETTINGS_LOADED else NoteKind.SETTINGS_UNREADABLE))
        }
    }

    fun shareJournal() {
        viewModelScope.launch {
            try {
                ask(Effect.ShareJournal(journal.lend()))
            } catch (full: IOException) {
                Log.w(TAG, "Journal pas prêté", full)
                notes.show(Note(NoteKind.FULL))
            }
        }
    }

    // Messages et actions vers Android

    fun ask(effect: Effect) {
        _effects.trySend(effect)
    }

    /** Le bouton du message affiché. */
    fun answer(note: Note) {
        notes.expire(note)
        when (note.kind) {
            NoteKind.CODE -> note.code?.let {
                notes.codeHandled(it)
                ask(Effect.OpenCode(it))
            }
            NoteKind.TELE_DARK, NoteKind.TELE_CLOSE -> note.lens?.let(zoom::force)
            NoteKind.TOO_CLOSE -> {
                focus.release()
                zoom.macroOn()
            }
            NoteKind.NOT_SHARP, NoteKind.STEP_BACK -> focus.release()
            NoteKind.LOW_BATTERY -> flashAnyway()
            NoteKind.BURST_DONE -> (note.uri ?: state.value.last?.uri)?.let { ask(Effect.ShowPhoto(it)) }
            NoteKind.CARD_FULL -> open(Sheet.SETTINGS)
            NoteKind.FULL -> ask(Effect.StorageSettings)
            NoteKind.CAMERA_BUSY, NoteKind.CAMERA_FAILED -> engine.retry()
            NoteKind.CAMERA_DISABLED -> ask(Effect.AskCamera)
            NoteKind.LOCATION_REFUSED -> ask(Effect.AppSettings)
            NoteKind.HDR_CHANGED, NoteKind.RENDERING_CHANGED -> note.recipe?.let(review::keepForNext)
            NoteKind.DELETED -> note.uri?.let(review::restore)
            else -> Unit
        }
    }

    override fun onCleared() = engine.close()

    private companion object {
        const val TAG = "Ecran"
        const val MINUTE_MS = 60_000L

        /** La caméra met d'habitude moins d'une seconde à montrer son image. */
        const val SLOW_MS = 3_000L
        const val AGAIN_MS = 150L
        const val FORGIVEN_MS = 3_000L

        /** Absence au bout de laquelle l'app repart de zéro. */
        const val FORGET_MS = 10 * MINUTE_MS
        val SHOWING = setOf(Stage.TIPS, Stage.CAMERA)
    }
}

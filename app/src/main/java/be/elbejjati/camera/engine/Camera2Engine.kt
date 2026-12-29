package be.elbejjati.camera.engine

import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Journal
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.RollSheet
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.ShotInfo
import be.elbejjati.camera.model.ViewFrame
import be.elbejjati.camera.model.ViewPart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/**
 * La caméra du téléphone. L'écran dit ce qu'il veut ; une seule boucle, sur un seul fil, ouvre, ferme et rouvre pour y
 * arriver. Deux demandes ne se croisent donc jamais.
 *
 * @param patience silence toléré d'une session, en millisecondes, avant d'en essayer une autre.
 */
class Camera2Engine(
    manager: CameraManager,
    private val watchman: Watchman,
    private val surveyor: Surveyor,
    private val darkroom: Darkroom,
    private val exif: ExifWriter,
    private val trials: Trials,
    private val journal: Journal,
    private val patience: (Layout) -> Long = { PATIENCE_MS },
) : CameraEngine {
    private val handler = handler("camera", Process.THREAD_PRIORITY_URGENT_DISPLAY)
    private val frames = handler("frames", Process.THREAD_PRIORITY_DISPLAY)
    private val executor = Executor { handler.post(it) }
    private val dispatcher = handler.asCoroutineDispatcher("camera")
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val catalog by lazy { CameraCatalog(manager) }
    private val opener = CameraOpener(manager, executor)

    private val active = MutableStateFlow(false)
    private val aim = MutableStateFlow<Aim?>(null)
    private val surface = MutableStateFlow<Surface?>(null)
    private val bursting = MutableStateFlow(false)

    /** Photos que le téléphone doit faire lui-même. */
    private val plain = MutableStateFlow(0)
    private val controls = MutableStateFlow(Controls())
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** La session ouverte, et la surface qu'elle remplit. */
    private val shooters = MutableStateFlow<Shooter?>(null)
    private val filled = MutableStateFlow<Surface?>(null)

    /** Flux en service. Ceux de la session précédente y restent jusqu'à ce que la suivante soit ouverte. */
    private val used = ArrayList<Streams>()

    /** Les sessions que la caméra a refusées, pour ne pas les lui redemander. */
    private val refused = HashSet<String>()

    /** Ce que la session doit savoir faire de plus que celle du viseur. */
    private enum class Need { VIEW, PLAIN, BURST }

    private data class Wanted(val surface: Surface, val format: Format, val need: Need)

    /** La dernière session demandée à la caméra ouverte. */
    private var trying: Layout? = null

    /** L'image n'est pas encore au zoom voulu : elle attend avant de se montrer. */
    private var approaching = false
    private var failures = 0

    private val _state = MutableStateFlow(CameraState())
    override val state: StateFlow<CameraState> = _state
    override val sight: StateFlow<Sight> = watchman.sight
    private val _cameras = MutableStateFlow<Cameras?>(null)
    override val cameras: StateFlow<Cameras?> = _cameras

    init {
        scope.launch {
            // Lire les caméras prend du temps : l'écran se dessine pendant ce temps-là.
            offer()
            combine(active, aim) { on, aim -> aim?.camera?.id?.takeIf { on } }.distinctUntilChanged().collectLatest { id ->
                if (id != null) keepOpen(id)
            }
        }
    }

    private fun handler(name: String, priority: Int) = Handler(HandlerThread(name, priority).apply { start() }.looper)

    override fun alone(lens: Lens): CameraInfo? = catalog.alone(lens)

    override fun open() {
        active.value = true
        scope.launch {
            trials.reopen()
            offer()
        }
    }

    /**
     * La caméra combinée passe d'un objectif à l'autre sans arrêter l'image, à condition de supporter les images entières. Sinon, l'app ouvre
     * elle-même l'objectif qu'il faut, avec son RAW.
     */
    private fun offer() {
        val back = catalog.back
        val offered = Cameras(catalog.apart?.takeIf { back != null && !smooth(back) } ?: back, catalog.front)
        if (offered == _cameras.value) return
        if (offered.back != back) journal.note("Caméra ${back?.id} : ses objectifs s'ouvrent un par un")
        _cameras.value = offered
    }

    private fun smooth(camera: CameraInfo): Boolean {
        val format = aim.value?.format ?: Format.FOUR_THIRDS
        val title = Layout.FULL.title(camera.id, format)
        return Layout.FULL.fits(catalog.spec(camera.id), format) && title !in refused && !trials.avoids(title) && !trials.avoids(Shooter.entire(camera.id))
    }

    override fun close() {
        active.value = false
    }

    override fun aim(aim: Aim) {
        this.aim.value = aim
    }

    override fun show(surface: Surface?) {
        val before = this.surface.value
        this.surface.value = surface
        // Android détruit la surface dès que cette fonction rend la main : la caméra doit l'avoir lâchée avant.
        if (surface == null && before != null) runBlocking { withTimeoutOrNull(RELEASE_MS) { filled.first { it !== before } } }
    }

    override fun control(controls: Controls) {
        this.controls.value = controls
    }

    override fun look(lookout: Lookout) {
        watchman.lookout = lookout
    }

    override fun retry() {
        retries.tryEmit(Unit)
    }

    override suspend fun focus(at: SensorPoint): Boolean = withContext(dispatcher) { shooter { true }.focus(at) }

    override fun unfocus() {
        scope.launch {
            // Pendant un changement d'objectif, celui qu'on quitte n'a plus rien à régler.
            val shooter = shooters.value?.takeIf { it.camera == aim.value?.camera?.id } ?: return@launch
            try {
                shooter.unfocus()
            } catch (gone: CameraFailure) {
                journal.note("Focus automatique : ${gone.told()}")
            }
        }
    }

    override suspend fun photo(request: PhotoRequest, onStep: (Step) -> Unit): Taken = withContext(dispatcher) {
        val shooter = shooter { it.photo || it.own }
        val recipe = request.recipe ?: return@withContext simple(request, onStep)
        try {
            auto(shooter, request, recipe, onStep) ?: simple(request, onStep)
        } catch (failed: ProcessingFailure) {
            journal.note("Photo Auto impossible : ${failed.told()}")
            simple(request, onStep, rescued = true)
        }
    }

    /**
     * La photo que le téléphone traite et compresse lui-même. La session du mode Auto n'a pas de flux pour elle : le viseur s'arrête un
     * instant, le temps de passer à une autre.
     *
     * @param rescued elle remplace une photo que l'app n'a pas pu finir.
     */
    private suspend fun simple(request: PhotoRequest, onStep: (Step) -> Unit, rescued: Boolean = false): Taken {
        plain.update { it + 1 }
        try {
            val before = shooters.value
            val shooter = shooter { it.photo }
            // Une session qui vient de s'ouvrir cherche encore sa lumière.
            if (shooter !== before) shooter.settle()
            var millis = System.currentTimeMillis()
            val jpeg = shooter.photo(request) {
                millis = System.currentTimeMillis()
                onStep(Step.Shot)
            }
            journal.note("Photo faite par le téléphone")
            return Taken(jpeg, millis, rescued = rescued)
        } finally {
            plain.update { it - 1 }
        }
    }

    /** @return null si l'app ne peut pas faire sa propre photo maintenant : celle du téléphone la remplace. */
    private suspend fun auto(shooter: Shooter, request: PhotoRequest, recipe: Recipe, onStep: (Step) -> Unit): Taken? {
        val aim = aim.value ?: return null
        val size = aim.camera.photos[aim.format] ?: return null
        val focal = focal()
        val seen = watchman.middle
        var millis = 0L
        val burst = shooter.auto(request, sight.value.scene.contrast, watchman) {
            millis = System.currentTimeMillis()
            onStep(Step.Shot)
        } ?: return null
        val shown = when {
            // L'éclair change tout : la photo suit la clarté que le téléphone donne à cette image-là. Presque noire, elle ne dit rien.
            burst.lit -> burst.seen?.takeIf { it > DARK }
            // Quand la lumière vient de changer pour cette photo, celle de l'appui ne compte plus. Une caméra qui s'ouvrait n'en avait pas encore.
            request.fresh || seen == null -> watchman.middleSoon()
            else -> seen
        }
        val sheet = RollSheet(
            // Au flash, remonter les ombres éclaircirait trop ce qui est tout près.
            recipe = if (burst.lit) recipe.copy(hdr = HdrLevel.OFF) else recipe,
            seen = shown,
            frame = if (burst.developed) ViewFrame() else surveyor.frame(burst.aim.lens, burst.aim.zoom),
            part = if (burst.developed) ViewPart.whole(burst.sensor.size) else ViewPart.of(aim.format),
            size = size,
            info = ShotInfo(millis, request.rotation, size.width, size.height, focal = focal, place = request.place),
        )
        return darkroom.photo(burst, sheet, request.keep, onStep)
    }

    override fun burst(request: PhotoRequest, speed: StateFlow<BurstSpeed?>, onFrame: () -> Unit): Flow<Taken> = channelFlow {
        bursting.value = true
        try {
            val shooter = withContext(dispatcher) { shooter { it.burst } }
            shooter.hold().use {
                BurstRun(shooter, request, focal(), exif, dispatcher).run(speed, onFrame, this)
            }
        } finally {
            bursting.value = false
        }
    }

    private fun focal(): Int = aim.value?.camera?.focalFor(controls.value.zoom)?.roundToInt() ?: 0

    /** La session de la caméra voulue. Pendant un changement d'objectif, c'est le suivant qui photographie. */
    private suspend fun shooter(fits: (Layout) -> Boolean): Shooter =
        withTimeoutOrNull(READY_MS) { shooters.filterNotNull().first { it.camera == aim.value?.camera?.id && fits(it.layout) } }
            ?: throw CameraFailure(Trouble.FAILED, "caméra pas prête")

    /** Garde la caméra ouverte, et la rouvre si le téléphone la ferme. */
    private suspend fun keepOpen(id: String) {
        failures = 0
        while (true) {
            _state.value = CameraState(trouble = _state.value.trouble)
            trying = null
            val asked = SystemClock.elapsedRealtime()
            var failure: CameraFailure? = null
            try {
                opener.use(id) { device ->
                    journal.note("Caméra $id : ouverte en ${SystemClock.elapsedRealtime() - asked} ms")
                    sessions(device, catalog.spec(id))
                }
            } catch (lost: CameraFailure) {
                failure = lost
            } finally {
                // La caméra n'a peut-être pas supporté ce qu'on lui demandait : on s'en passera la prochaine fois.
                if (failure?.trouble == Trouble.FAILED) trials.fail(anyway = trying == null || trying == Layout.PHOTO) else trials.endAll()
                closeUsed()
                watchman.forget()
                _state.update { it.copy(live = false) }
            }
            failure?.let {
                offer()
                recover(id, it)
            }
        }
    }

    /** Rend les flux qui ne servent plus. @param kept ceux de la session qui vient de s'ouvrir. */
    private fun closeUsed(kept: Streams? = null) {
        used.filter { it !== kept }.forEach { it.close() }
        used.retainAll { it === kept }
    }

    /** Une panne passe souvent toute seule : on réessaie avant d'en parler, puis on attend un geste ou que la caméra se libère. */
    private suspend fun recover(id: String, failure: CameraFailure) {
        journal.note("Caméra $id perdue : ${failure.told()}. Demandé : ${controls.value}")
        val trouble = failure.trouble
        if (trouble != Trouble.DISABLED && failures++ < QUIET_TRIES) {
            delay(AGAIN_MS)
            return
        }
        _state.value = CameraState(trouble = trouble)
        if (trouble == Trouble.IN_USE) merge(retries, opener.freed(id)).first() else retries.first()
    }

    private suspend fun sessions(device: CameraDevice, spec: CameraSpec) {
        combine(surface, aim, bursting, plain) { surface, aim, bursting, plain ->
            val format = aim?.takeIf { it.camera.id == spec.id }?.format
            if (surface == null || format == null) return@combine null
            val usual = whole(spec, format).first()
            val need = if (bursting && !usual.burst) Need.BURST else if (plain > 0 && !usual.photo) Need.PLAIN else Need.VIEW
            Wanted(surface, format, need)
        }.distinctUntilChanged().collectLatest { wanted -> wanted?.let { serve(device, spec, it) } }
    }

    private suspend fun serve(device: CameraDevice, spec: CameraSpec, wanted: Wanted) {
        val shooter = try {
            start(device, spec, wanted)
        } catch (gone: IllegalArgumentException) {
            // L'écran s'est fermé pendant l'ouverture : la prochaine surface relancera tout.
            journal.note("Surface disparue : ${gone.message}")
            return
        }
        val title = shooter.layout.title(spec.id, wanted.format)
        try {
            coroutineScope {
                launch {
                    approach(shooter, spec)
                    // Une photo demandée pendant l'ouverture attend d'avoir le bon cadrage.
                    shooters.value = shooter
                    // Un doigt sur la réglette change le zoom plus vite que la caméra ne rend ses images.
                    controls.filter { it.camera == null || it.camera == spec.id }.collect {
                        shooter.control(it)
                        delay(CONTROL_MS)
                    }
                }
                launch { surveyor.survey(shooter) }
                launch {
                    shooter.pulse.watch(patience(shooter.layout)) {
                        trials.works(title)
                        journal.note("$title : ${shooter.pulse.start}")
                    }
                }
                awaitCancellation()
            }
        } finally {
            shooters.value = null
            withContext(NonCancellable) { shooter.finish() }
            journal.note("$title : finie, ${shooter.pulse}")
            filled.value = null
        }
    }

    /** Les réglages voulus pour cette caméra. Ceux d'une autre ne la concernent pas. */
    private fun controls(spec: CameraSpec) = controls.value.takeIf { it.camera == null || it.camera == spec.id } ?: Controls(spec.id)

    /** Les réglages de sa première image. */
    private fun first(spec: CameraSpec, layout: Layout) = controls(spec).let { if (spec.combined && layout.startsWide) it.copy(zoom = 1f) else it }

    /** Partie de ×1, la session rejoint le zoom voulu dès sa première image. L'écran ne la montre qu'arrivée. */
    private suspend fun approach(shooter: Shooter, spec: CameraSpec) {
        val first = first(spec, shooter.layout)
        approaching = first.zoom != controls(spec).zoom
        if (!approaching) return
        shooter.control(first)
        shooter.await(PATIENCE_MS) { true }
        val asked = SystemClock.elapsedRealtime()
        shooter.control(controls(spec))
        shooter.await(ARRIVING_MS) { it.zoom != first.zoom || controls(spec).zoom == first.zoom }
        journal.note("Zoom ${controls(spec).zoom} rejoint en ${SystemClock.elapsedRealtime() - asked} ms")
        approaching = false
    }

    private suspend fun start(device: CameraDevice, spec: CameraSpec, wanted: Wanted): Shooter {
        // La session d'avant s'est terminée sans panne.
        trials.endAll()
        val parameters = ask("paramètres de session") { Requests(spec).session(device) }
        val layouts = when (wanted.need) {
            Need.VIEW -> whole(spec, wanted.format)
            Need.PLAIN -> listOf(Layout.PHOTO)
            Need.BURST -> listOf(Layout.BURST)
        }
        for (layout in layouts) {
            val title = layout.title(spec.id, wanted.format)
            val streams = Streams(layout, wanted.surface, spec, wanted.format)
            used += streams
            // Android ne garantit pas ces quatre flux ensemble : mieux vaut demander avant.
            if (layout == Layout.FULL && !device.accepts(streams, executor, parameters)) {
                refuse(title, streams)
                continue
            }
            trying = layout
            trials.begin(title)
            try {
                val session = device.session(streams.outputs(), executor, parameters)
                closeUsed(kept = streams)
                filled.value = wanted.surface
                val shooter = Shooter(session, streams, spec, catalog::spec, catalog.edges(spec), executor, frames, trials) { reading, own -> read(reading, own, spec) }
                watchman.watch(streams, shooter.pulse::look)
                return shooter
            } catch (_: SessionRefused) {
                refuse(title, streams)
            }
        }
        throw CameraFailure(Trouble.FAILED, "aucune session possible")
    }

    private fun refuse(title: String, streams: Streams) {
        journal.note("$title : refusée")
        refused += title
        trials.end(title)
        used -= streams
        streams.close()
        offer()
    }

    /**
     * Les sessions qui montrent le viseur, de la meilleure à la plus simple. Si la meilleure ne prépare pas la rafale, celle-ci a sa
     * propre session, et le viseur s'arrête un instant pour y passer.
     */
    private fun whole(spec: CameraSpec, format: Format): List<Layout> {
        // Avec du RAW, une caméra combinée ne change plus d'objectif : des images entières valent mieux.
        val best = if (spec.combined) listOf(Layout.FULL, Layout.AUTO) else listOf(Layout.AUTO, Layout.FULL)
        // Quand celle du mode Auto est restée muette, la suivante l'est aussi sur le Xperia : l'app va droit à la plus simple.
        val mute = best.firstOrNull { it.fits(spec, format) }?.let { trials.avoids(it.title(spec.id, format)) } == true
        return (best + (Layout.entries - best.toSet())).filter { layout ->
            val title = layout.title(spec.id, format)
            layout.sight && layout.fits(spec, format) && (layout == Layout.PHOTO || title !in refused && !mute && !trials.avoids(title))
        }
    }

    private fun Throwable.told() = listOfNotNull(message, cause?.toString()).joinToString(", ")

    /** @param own l'app peut faire ses photos avec ces images. */
    private fun read(reading: Reading, own: Boolean, spec: CameraSpec) {
        failures = 0
        // Une pose courte ou un éclair ne sont pas ce que montre le viseur.
        if (reading.apart) return
        if (reading.lens != null && reading.lens != _state.value.lens) {
            journal.note("Objectif ${reading.lens}, zoom ${reading.zoom}, ${reading.exposureNs?.div(NANOS_PER_MICRO)} µs, ISO ${reading.iso}")
        }
        val lens = reading.lens ?: spec.id
        watchman.metering = Metering(reading.brightness, reading.aperture ?: 0f, catalog.spec(lens).poses.iso.first, reading.zoom)
        _state.update {
            it.copy(
                camera = spec.id,
                live = it.live || !approaching,
                own = own,
                trouble = null,
                lens = lens,
                focus = reading.sharpness,
                distance = reading.distance?.let { distance -> (distance * TENTHS).roundToInt() / TENTHS },
                brightness = reading.brightness,
            )
        }
    }

    private companion object {
        const val RELEASE_MS = 700L
        const val READY_MS = 6_000L
        const val CONTROL_MS = 16L

        /** Le zoom demandé se voit environ 300 ms plus tard. */
        const val ARRIVING_MS = 900L
        const val AGAIN_MS = 400L
        const val QUIET_TRIES = 4

        /** La première image met une demi-seconde sur le Xperia : bien au-delà, elle ne viendra plus. */
        const val PATIENCE_MS = 2_500L
        const val DARK = 0.12f
        const val TENTHS = 10f
        const val NANOS_PER_MICRO = 1_000L
    }
}

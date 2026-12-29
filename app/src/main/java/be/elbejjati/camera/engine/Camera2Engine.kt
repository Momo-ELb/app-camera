package be.elbejjati.camera.engine

import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.ShotInfo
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
 */
class Camera2Engine(
    manager: CameraManager,
    private val watchman: Watchman,
    private val surveyor: Surveyor,
    private val darkroom: Darkroom,
    private val exif: ExifWriter,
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
    private val controls = MutableStateFlow(Controls())
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** La session ouverte, et la surface qu'elle remplit. */
    private val shooters = MutableStateFlow<Shooter?>(null)
    private val filled = MutableStateFlow<Surface?>(null)

    /** Flux en service. Ceux de la session précédente y restent jusqu'à ce que la suivante soit ouverte. */
    private val used = ArrayList<Streams>()

    /** Une session, pour une caméra et un format. */
    private data class Attempt(val id: String, val format: Format, val layout: Layout)

    /** Celles que la caméra a refusées, pour ne pas les lui redemander. */
    private val refused = HashSet<Attempt>()

    /** Celles pendant lesquelles elle est tombée : à éviter jusqu'à la prochaine ouverture de l'app. */
    private val suspects = HashSet<Attempt>()
    private var failures = 0

    private val _state = MutableStateFlow(CameraState())
    override val state: StateFlow<CameraState> = _state
    override val sight: StateFlow<Sight> = watchman.sight
    private val _cameras = MutableStateFlow<Cameras?>(null)
    override val cameras: StateFlow<Cameras?> = _cameras

    init {
        scope.launch {
            // Lire les caméras prend du temps : l'écran se dessine pendant ce temps-là.
            _cameras.value = Cameras(catalog.back, catalog.front)
            combine(active, aim) { on, aim -> aim?.camera?.id?.takeIf { on } }.distinctUntilChanged().collectLatest { id ->
                if (id != null) keepOpen(id)
            }
        }
    }

    private fun handler(name: String, priority: Int) = Handler(HandlerThread(name, priority).apply { start() }.looper)

    override fun alone(lens: Lens): CameraInfo? = catalog.alone(lens)

    override fun open() {
        active.value = true
        scope.launch { suspects.clear() }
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

    override suspend fun focus(at: SensorPoint): Boolean = withContext(dispatcher) { shooters.filterNotNull().first().focus(at) }

    override fun unfocus() {
        scope.launch {
            try {
                shooters.value?.unfocus()
            } catch (gone: CameraFailure) {
                Log.w(TAG, "Focus automatique", gone)
            }
        }
    }

    override suspend fun photo(request: PhotoRequest, onShutter: () -> Unit): Taken = withContext(dispatcher) {
        val shooter = shooter { it.photo }
        request.recipe?.let { auto(shooter, request, it, onShutter) } ?: simple(shooter, request, onShutter)
    }

    /** La photo que le téléphone traite et compresse lui-même. */
    private suspend fun simple(shooter: Shooter, request: PhotoRequest, onShutter: () -> Unit): Taken {
        var millis = System.currentTimeMillis()
        val jpeg = shooter.photo(request) {
            millis = System.currentTimeMillis()
            onShutter()
        }
        return Taken(jpeg, millis)
    }

    /** @return null si l'app ne peut pas faire sa propre photo maintenant : celle du téléphone la remplace. */
    private suspend fun auto(shooter: Shooter, request: PhotoRequest, recipe: Recipe, onShutter: () -> Unit): Taken? {
        val aim = aim.value ?: return null
        val size = aim.camera.photos[aim.format] ?: return null
        val focal = focal()
        val seen = watchman.middle
        var millis = 0L
        val burst = shooter.auto(request, sight.value.scene.contrast) {
            millis = System.currentTimeMillis()
            onShutter()
        } ?: return null
        // Quand la lumière vient de changer pour cette photo, celle de l'appui ne compte plus.
        val shown = if (request.fresh) watchman.middle else seen
        val frame = surveyor.frame(burst.aim.lens, burst.aim.zoom)
        val info = ShotInfo(millis, request.rotation, focal = focal, place = request.place)
        return try {
            Taken(darkroom.photo(burst, recipe, frame, ViewPart.of(aim.format), shown, size, info), millis)
        } catch (failed: CameraFailure) {
            Log.w(TAG, "Photo Auto impossible", failed)
            null
        }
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

    private suspend fun shooter(fits: (Layout) -> Boolean): Shooter =
        withTimeoutOrNull(READY_MS) { shooters.filterNotNull().first { fits(it.layout) } } ?: throw CameraFailure(Trouble.FAILED, "caméra pas prête")

    /** Garde la caméra ouverte, et la rouvre si le téléphone la ferme. */
    private suspend fun keepOpen(id: String) {
        failures = 0
        while (true) {
            _state.value = CameraState(trouble = _state.value.trouble)
            try {
                opener.use(id) { device -> sessions(device, catalog.spec(id)) }
            } catch (failure: CameraFailure) {
                Log.w(TAG, "Caméra $id perdue", failure)
                recover(id, failure.trouble)
            } finally {
                closeUsed()
                watchman.forget()
                _state.update { it.copy(live = false) }
            }
        }
    }

    private fun closeUsed() {
        used.forEach { it.close() }
        used.clear()
    }

    /** Une panne passe souvent toute seule : on réessaie avant d'en parler, puis on attend un geste ou que la caméra se libère. */
    private suspend fun recover(id: String, trouble: Trouble) {
        // Un pilote qui tombe a peut-être trop de flux à remplir : on lui en demandera moins la prochaine fois.
        if (trouble == Trouble.FAILED) used.lastOrNull()?.let { suspects += Attempt(id, it.format, it.layout) }
        if (trouble != Trouble.DISABLED && failures++ < QUIET_TRIES) {
            delay(AGAIN_MS)
            return
        }
        _state.value = CameraState(trouble = trouble)
        if (trouble == Trouble.IN_USE) merge(retries, opener.freed(id)).first() else retries.first()
    }

    private suspend fun sessions(device: CameraDevice, spec: CameraSpec) {
        combine(surface, aim, bursting) { surface, aim, bursting ->
            val format = aim?.takeIf { it.camera.id == spec.id }?.format
            if (surface == null || format == null) null else Triple(surface, format, bursting && !whole(spec, format).first().burst)
        }.distinctUntilChanged().collectLatest { wanted ->
            wanted?.let { (surface, format, burst) -> serve(device, spec, surface, format, burst) }
        }
    }

    private suspend fun serve(device: CameraDevice, spec: CameraSpec, surface: Surface, format: Format, burst: Boolean) {
        val shooter = try {
            start(device, spec, surface, format, burst)
        } catch (gone: IllegalArgumentException) {
            // L'écran s'est fermé pendant l'ouverture : la prochaine surface relancera tout.
            Log.w(TAG, "Surface disparue", gone)
            return
        }
        try {
            coroutineScope {
                launch {
                    // Un doigt sur la réglette change le zoom plus vite que la caméra ne rend ses images.
                    controls.collect {
                        shooter.control(it)
                        delay(CONTROL_MS)
                    }
                }
                launch { surveyor.survey(shooter) }
                shooters.value = shooter
                awaitCancellation()
            }
        } finally {
            shooters.value = null
            withContext(NonCancellable) { shooter.finish() }
            filled.value = null
        }
    }

    private suspend fun start(device: CameraDevice, spec: CameraSpec, surface: Surface, format: Format, burst: Boolean): Shooter {
        val parameters = ask("paramètres de session") { Requests(spec).session(device) }
        for (layout in if (burst) listOf(Layout.BURST) else whole(spec, format)) {
            val streams = Streams(layout, surface, spec, format)
            // Les plus simples marchent partout : inutile de poser la question.
            if (layout < Layout.PHOTO && !device.accepts(streams, executor, parameters)) {
                refused += Attempt(spec.id, format, layout)
                streams.close()
                continue
            }
            try {
                val session = device.session(streams.outputs(), executor, parameters)
                closeUsed()
                used += streams
                filled.value = surface
                watchman.watch(streams)
                return Shooter(device, session, streams, spec, catalog::spec, executor, frames, ::read)
            } catch (no: SessionRefused) {
                Log.w(TAG, "Session $layout refusée", no)
                refused += Attempt(spec.id, format, layout)
                streams.close()
            }
        }
        throw CameraFailure(Trouble.FAILED, "aucune session possible")
    }

    /**
     * Les sessions qui montrent le viseur et photographient, de la plus complète à la plus simple. Si la meilleure ne prépare pas la
     * rafale, celle-ci a sa propre session, et le viseur s'arrête un instant pour y passer.
     */
    private fun whole(spec: CameraSpec, format: Format): List<Layout> = Layout.entries.filter { layout ->
        val attempt = Attempt(spec.id, format, layout)
        layout.photo && layout.fits(spec, format) && (layout == Layout.PHOTO || attempt !in refused && attempt !in suspects)
    }

    private fun read(reading: Reading) {
        failures = 0
        // Une pose courte n'est pas ce que montre le viseur.
        if (reading.brief) return
        aim.value?.camera?.id?.let { watchman.metering = Metering(reading.brightness, reading.aperture ?: 0f, catalog.spec(reading.lens ?: it).poses.iso.first) }
        _state.update {
            it.copy(
                live = true,
                trouble = null,
                lens = reading.lens ?: aim.value?.camera?.lenses?.singleOrNull()?.id,
                focus = reading.sharpness,
                distance = reading.distance?.let { distance -> (distance * TENTHS).roundToInt() / TENTHS },
                brightness = reading.brightness,
            )
        }
    }

    private companion object {
        const val TAG = "Camera"
        const val RELEASE_MS = 700L
        const val READY_MS = 6_000L
        const val CONTROL_MS = 16L
        const val AGAIN_MS = 400L
        const val QUIET_TRIES = 4
        const val TENTHS = 10f
    }
}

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
import be.elbejjati.camera.model.SensorPoint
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
class Camera2Engine(manager: CameraManager, private val watchman: Watchman, private val exif: ExifWriter) : CameraEngine {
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

    /** Ce que chaque caméra a répondu, pour ne pas lui redemander si elle sait tout remplir à la fois. */
    private val complete = HashMap<Pair<String, Format>, Boolean>()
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
        var millis = System.currentTimeMillis()
        val jpeg = shooter { it.photo }.photo(request) {
            millis = System.currentTimeMillis()
            onShutter()
        }
        Taken(jpeg, millis)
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
        if (trouble == Trouble.FAILED) complete.keys.filter { it.first == id }.forEach { complete[it] = false }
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
            if (surface == null || format == null) null else Triple(surface, format, bursting && complete[spec.id to format] != true)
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
        for (layout in layouts(spec, format, burst)) {
            val streams = Streams(layout, surface, spec, format)
            if (layout == Layout.ALL && !device.accepts(streams, executor, parameters)) {
                complete[spec.id to format] = false
                streams.close()
                continue
            }
            try {
                val session = device.session(streams.outputs(), executor, parameters)
                if (layout == Layout.ALL) complete[spec.id to format] = true
                closeUsed()
                used += streams
                filled.value = surface
                streams.sight?.let(watchman::watch)
                return Shooter(device, session, streams, spec, executor, frames, ::read)
            } catch (refused: SessionRefused) {
                Log.w(TAG, "Session $layout refusée", refused)
                complete[spec.id to format] = false
                streams.close()
            }
        }
        throw CameraFailure(Trouble.FAILED, "aucune session possible")
    }

    /** Tout à la fois si la caméra le peut. Sinon, la rafale a sa propre session, et le viseur s'arrête un instant pour y passer. */
    private fun layouts(spec: CameraSpec, format: Format, burst: Boolean): List<Layout> = when {
        spec.burstSize(format) == null -> listOf(Layout.PHOTO)
        complete[spec.id to format] == false -> listOf(if (burst) Layout.BURST else Layout.PHOTO)
        else -> listOf(Layout.ALL, if (burst) Layout.BURST else Layout.PHOTO)
    }

    private fun read(reading: Reading) {
        failures = 0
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

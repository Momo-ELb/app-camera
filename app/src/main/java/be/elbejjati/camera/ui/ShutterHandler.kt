package be.elbejjati.camera.ui

import android.util.Log
import be.elbejjati.camera.data.Clock
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.data.PhotoKeeper
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Step
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.GeoPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Le déclencheur : une photo, une série, un retardateur ou une rafale.
 *
 * @param keeping travaux qui vont au bout même si l'écran se ferme : une photo prise n'est jamais perdue.
 */
class ShutterHandler(
    private val screen: ScreenStore,
    private val engine: CameraEngine,
    private val keeper: PhotoKeeper,
    private val photos: PhotoStore,
    private val rolls: RollStore,
    private val review: ReviewHandler,
    private val notes: Notes,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val keeping: CoroutineScope,
) {
    var place: GeoPoint? = null
    private val numbers = AtomicInteger()

    /** Numéro de la plus récente des photos enregistrées : deux qui finissent ensemble ne se doublent pas sur la vignette. */
    private val newest = AtomicInteger()
    private val speed = MutableStateFlow<BurstSpeed?>(null)
    private var counting: Job? = null
    private var holding: Job? = null

    /** Le doigt se pose sur le déclencheur ou s'en va, et la touche photo à mi-course fait de même : la caméra s'y prépare. */
    fun arm(on: Boolean) = screen.edit { copy(armed = on) }

    /** Appui simple. Pendant le compte à rebours, il l'annule. */
    fun press() {
        if (counting?.isActive == true) return cancelTimer()
        val now = screen.now
        if (now.burst != null || now.stage != Stage.CAMERA) return
        if (now.photosLeft <= 0) return notes.show(Note(NoteKind.FULL))
        val timer = now.timer
        screen.edit { copy(panel = null) }
        if (timer.seconds > 0) count(timer) else keeping.launch { series(timer.photos) }
    }

    private fun count(timer: Timer) {
        counting = scope.launch {
            for (left in timer.seconds downTo 1) {
                screen.edit { copy(countdown = left) }
                screen.cue(Cue.COUNTDOWN)
                delay(SECOND_MS)
            }
            screen.edit { copy(countdown = null) }
            keeping.launch { series(timer.photos) }
        }
    }

    fun cancelTimer() {
        counting?.cancel()
        screen.edit { copy(countdown = null) }
    }

    /** La touche photo ou volume est enfoncée : la photo part tout de suite, et la rafale suit si on ne relâche pas. */
    fun keyDown() {
        press()
        if (screen.now.timer != Timer()) return
        holding = scope.launch {
            delay(HOLD_MS)
            slide(BurstSpeed.SLOW)
        }
    }

    fun keyUp() {
        holding?.cancel()
        release()
    }

    private suspend fun series(count: Int) = coroutineScope {
        repeat(count) { index ->
            if (index > 0) delay(BETWEEN_MS)
            // L'écran s'est fermé pendant la série : la suite n'aurait pas de caméra.
            if (index == 0 || screen.now.pictured) {
                // La suivante part dès que celle-ci est prise : son développement n'a pas besoin de la caméra.
                val shot = CompletableDeferred<Unit>()
                launch { take { shot.complete(Unit) } }
                shot.await()
            }
        }
    }

    /** @param onShot appelé dès que la photo est prise, ou ratée : elle n'est pas encore développée. */
    private suspend fun take(onShot: () -> Unit = {}) {
        val now = screen.now
        val id = numbers.incrementAndGet()
        screen.edit { copy(making = making + Making(id)) }
        val lit = now.camera?.facing == Facing.FRONT && now.camera.hasFlash.not() && wantsLight(now)
        if (lit) {
            screen.edit { copy(light = settings.selfieLight) }
            // Le visage est maintenant éclairé : l'exposition doit le voir avant la photo.
            delay(LIGHT_MS)
        }
        try {
            val request = PhotoRequest(now.photoRotation, place, fresh = lit, recipe = now.recipe, keep = true, most = if (now.phone.hot) FEW_IMAGES else Int.MAX_VALUE)
            val taken = engine.photo(request) { step ->
                follow(id, step)
                if (step != Step.Shot) return@photo
                onShot()
                if (lit) keeping.launch {
                    // Le temps des poses courtes. Le développement, lui, n'a pas besoin de lumière.
                    delay(LIGHT_LEFT_MS)
                    screen.edit { copy(light = null) }
                }
            }
            keeping.launch { keep(id, taken) }
        } catch (failed: CameraFailure) {
            Log.w(TAG, "Photo ratée", failed)
            drop(id)
            if (lit) screen.edit { copy(light = null) }
            notes.show(Note(NoteKind.PHOTO_FAILED))
        } finally {
            onShot()
        }
    }

    /** La file avance. Une photo que le téléphone refait à la place de l'app ne se fait pas entendre deux fois. */
    private fun follow(id: Int, step: Step) {
        val before = screen.now.making.firstOrNull { it.id == id } ?: return
        val after = when (step) {
            Step.Shot -> before.copy(shot = true)
            is Step.Glimpse -> before.copy(glimpse = step.image, images = step.images)
            is Step.Merged -> before.copy(merged = step.done)
        }
        screen.edit { copy(making = making.map { if (it.id == id) after else it }) }
        if (step == Step.Shot && !before.shot) screen.shot()
        if (step is Step.Glimpse) review.advanced(after)
    }

    private fun drop(id: Int) {
        screen.edit { copy(making = making.filter { it.id != id }) }
        review.lost(id)
    }

    private fun wantsLight(now: ScreenState) = when (now.flash) {
        Flash.ON -> true
        Flash.AUTO -> (engine.state.value.brightness ?: BRIGHT) < DARK_EV
        else -> false
    }

    private suspend fun keep(id: Int, taken: Taken) {
        try {
            val kept = keeper.keep(taken)
            taken.roll?.let { rolls.keep(kept.saved.uri, it) }
            val photo = photos.preview(kept.saved, taken)
            val latest = newest.updateAndGet { maxOf(it, id) } == id
            screen.edit { copy(last = if (latest) photo else last, making = making.filter { it.id != id }) }
            review.saved(id, photo)
            if (kept.redirected) notes.show(Note(NoteKind.CARD_FULL)) else if (taken.rescued) notes.show(Note(NoteKind.RESCUED))
        } catch (full: IOException) {
            Log.w(TAG, "Photo pas enregistrée", full)
            drop(id)
            notes.show(Note(NoteKind.FULL))
        }
    }

    /** Déclencheur glissé : la rafale part, ou change de vitesse. */
    fun slide(wanted: BurstSpeed) {
        val now = screen.now
        if (now.stage != Stage.CAMERA || now.countdown != null) return
        when (speed.value) {
            wanted -> return
            null -> {
                if (now.photosLeft <= 0) return notes.show(Note(NoteKind.FULL))
                screen.edit { copy(burst = BurstState(wanted), panel = null, note = null) }
                screen.cue(Cue.HOLD)
                speed.value = wanted
                keeping.launch { burst(now, now.photosLeft) }
            }
            else -> {
                screen.edit { copy(burst = burst?.copy(speed = wanted)) }
                screen.cue(Cue.NOTCH)
                speed.value = wanted
            }
        }
    }

    /** Rafale d'une seconde, pour TalkBack et les commutateurs. */
    fun shortBurst() {
        slide(BurstSpeed.SLOW)
        scope.launch {
            delay(SECOND_MS)
            release()
        }
    }

    fun release() {
        if (speed.value == null) return
        speed.value = null
        screen.edit { copy(burst = null) }
    }

    private suspend fun burst(now: ScreenState, most: Int) {
        val taken = AtomicInteger()
        val kept = AtomicInteger()
        var redirected = false
        try {
            val burst = keeper.burst(clock.wall)
            engine.burst(PhotoRequest(now.photoRotation, place), speed) { counted(taken.incrementAndGet(), most) }.collect { photo ->
                val rank = kept.incrementAndGet()
                val result = burst.keep(photo, rank)
                redirected = redirected || result.redirected
                if (rank == 1 || rank == taken.get()) photos.preview(result.saved, photo).let { screen.edit { copy(last = it) } }
            }
        } catch (failed: CameraFailure) {
            Log.w(TAG, "Rafale interrompue", failed)
            notes.show(Note(NoteKind.PHOTO_FAILED))
        } catch (full: IOException) {
            Log.w(TAG, "Rafale pas enregistrée", full)
            notes.show(Note(NoteKind.FULL))
        } finally {
            release()
        }
        when {
            redirected -> notes.show(Note(NoteKind.CARD_FULL))
            taken.get() > 0 -> notes.show(Note(NoteKind.BURST_DONE, count = taken.get(), uri = screen.now.last?.uri))
            // Relâché avant la première image : c'était une photo, faite d'un geste vif.
            screen.now.note == null -> take()
        }
    }

    private fun counted(count: Int, most: Int) {
        screen.edit { copy(burst = burst?.copy(taken = count)) }
        if (count == 1) screen.cue(Cue.SHUTTER) else if (count % PULSE == 0) screen.cue(Cue.BURST)
        if (count >= most) release()
    }

    private companion object {
        const val TAG = "Declencheur"
        const val SECOND_MS = 1_000L
        const val BETWEEN_MS = 150L
        const val HOLD_MS = 500L
        const val LIGHT_MS = 700L
        const val LIGHT_LEFT_MS = 400L

        /** Vibration toutes les cinq photos : on sent la rafale sans la regarder. */
        const val PULSE = 5
        const val BRIGHT = 15f

        /** Images d'une photo quand le téléphone est chaud : deux fois moins de calcul, et un peu plus de bruit. */
        const val FEW_IMAGES = 4
        const val DARK_EV = 5f
    }
}

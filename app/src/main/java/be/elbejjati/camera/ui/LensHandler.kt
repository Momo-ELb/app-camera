package be.elbejjati.camera.ui

import android.util.Log
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.engine.CameraEngine
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Step
import be.elbejjati.camera.model.Recipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Google Lens. Google réserve son viseur aux apps photo des fabricants ; les autres lui envoient une image, comme le menu
 * « Partager ». L'app prend donc ce qu'on vise, et Lens s'ouvre sur le résultat. Rien ne va dans la galerie.
 */
class LensHandler(
    private val screen: ScreenStore,
    private val engine: CameraEngine,
    private val photos: PhotoStore,
    private val notes: Notes,
    private val scope: CoroutineScope,
    private val ask: (Effect) -> Unit,
) {
    private var taking: Job? = null

    fun open() {
        // Un second toucher pendant que l'image arrive n'en demande pas une autre.
        if (screen.now.busy || taking?.isActive == true) return
        taking = scope.launch {
            try {
                // Sans la position : elle ne regarde pas Google.
                val photo = engine.photo(PhotoRequest(screen.now.photoRotation, recipe = Recipe())) { if (it == Step.Shot) screen.shot() }
                ask(Effect.OpenLens(photos.lend(photo)))
            } catch (failed: CameraFailure) {
                Log.w(TAG, "Photo ratée", failed)
                notes.show(Note(NoteKind.PHOTO_FAILED))
            } catch (full: IOException) {
                Log.w(TAG, "Photo pas prêtée", full)
                notes.show(Note(NoteKind.FULL))
            }
        }
    }

    /** L'app se ferme : Lens ne doit pas s'ouvrir après coup. */
    fun cancel() {
        taking?.cancel()
    }

    private companion object {
        const val TAG = "Lens"
    }
}

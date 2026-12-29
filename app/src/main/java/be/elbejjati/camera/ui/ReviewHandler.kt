package be.elbejjati.camera.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.data.PhotoStore
import be.elbejjati.camera.data.RollStore
import be.elbejjati.camera.engine.CameraFailure
import be.elbejjati.camera.engine.Reprint
import be.elbejjati.camera.engine.Reprinter
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * La photo ouverte à la place du viseur : la regarder, changer son rendu, la partager ou l'effacer, sans quitter l'app.
 *
 * @param keeping travaux qui vont au bout même si l'écran se ferme : un rendu choisi est toujours enregistré.
 */
class ReviewHandler(
    private val screen: ScreenStore,
    private val photos: PhotoStore,
    private val rolls: RollStore,
    private val reprinter: Reprinter,
    private val notes: Notes,
    private val scope: CoroutineScope,
    private val keeping: CoroutineScope,
    private val change: (Settings.() -> Settings) -> Unit,
    private val ask: (Effect) -> Unit,
) {
    /** Une photo plus ancienne que cet instant n'est pas pour celui qui tient un téléphone verrouillé. */
    var since = 0L
    private var loading: Job? = null
    private var printing: Job? = null

    /** La rafale rouverte. Elle sert à tous les rendus qu'on essaie, l'un après l'autre. */
    private class Open(val uri: Uri, val reprint: Reprint)

    private var open: Open? = null
    private val pressing = Mutex()

    /** Ouvre la dernière photo, même si elle n'est pas finie. */
    fun open() {
        val now = screen.now
        if (now.busy || now.stage != Stage.CAMERA) return
        val making = now.making.lastOrNull()
        when {
            making != null -> show(Review(making = making.id, image = making.glimpse))
            now.last != null -> show(now.last)
        }
    }

    private fun show(review: Review) = screen.edit { copy(review = review, panel = null, mark = mark?.copy(shown = false), note = note?.takeUnless { it.kind.answers }) }

    private fun show(photo: LastPhoto) {
        show(Review(uri = photo.uri, image = photo.image))
        load(photo.uri)
    }

    private fun load(uri: Uri) {
        loading?.cancel()
        loading = scope.launch {
            val shown = photos.show(uri)
            if (shown == null) return@launch leave(uri)
            val head = rolls.find(uri)
            val before = head?.run { BitmapFactory.decodeByteArray(before, 0, before.size) }
            edit(uri) { copy(image = shown.image, facts = shown.facts, recipe = head?.sheet?.recipe, before = before, loaded = true) }
            val previous = photos.beside(uri, older = true, since)?.let { photos.small(it) }
            edit(uri) { copy(previous = previous) }
        }
    }

    /** Cette photo n'est plus dans la galerie : une autre app l'a effacée. */
    private suspend fun leave(uri: Uri) {
        screen.edit { if (review?.uri == uri) copy(review = null) else this }
        refreshLast()
    }

    /** Change la photo ouverte, si c'est toujours elle. */
    private fun edit(uri: Uri, change: Review.() -> Review) = screen.edit { if (review?.uri == uri) copy(review = review.change()) else this }

    /** Une photo de la file avance. @param glimpse sa première image vient d'arriver. */
    fun advanced(making: Making) = screen.edit { if (review?.making == making.id && review.image == null) copy(review = review.copy(image = making.glimpse)) else this }

    /** Une photo de la file est dans la galerie. */
    fun saved(id: Int, photo: LastPhoto) {
        if (screen.now.review?.making != id) return
        screen.edit { copy(review = review?.copy(uri = photo.uri, making = null)) }
        load(photo.uri)
    }

    /** Une photo de la file n'arrivera pas. */
    fun lost(id: Int) = screen.edit { if (review?.making == id) copy(review = null) else this }

    fun close() {
        if (screen.now.review == null) return
        loading?.cancel()
        screen.edit { copy(review = null, note = note?.takeUnless { it.kind.answers }) }
        letGo()
    }

    /** Rend la mémoire de la rafale, une fois le dernier rendu enregistré. */
    private fun letGo() = keeping.launch {
        pressing.withLock {
            if (screen.now.review?.uri == open?.uri) return@withLock
            open?.reprint?.close()
            open = null
        }
    }

    /** @param older la photo d'avant, ou celle d'après. Après la dernière, c'est le viseur. */
    fun turn(older: Boolean) {
        val uri = screen.now.review?.uri ?: return
        scope.launch {
            val next = photos.beside(uri, older, since)
            if (next != null) show(photos.small(next)) else if (!older) close()
            letGo()
        }
    }

    fun before(wanted: Boolean) = screen.edit {
        copy(review = review?.copy(shows = if (wanted && review.before != null) Review.Shows.BEFORE else Review.Shows.PHOTO))
    }

    fun hdr(level: HdrLevel) = print { copy(hdr = level) }

    fun rendering(rendering: Rendering) = print { copy(rendering = rendering) }

    private fun print(change: Recipe.() -> Recipe) {
        val review = screen.now.review ?: return
        val uri = review.uri ?: return
        val old = review.recipe ?: return
        val wanted = old.change()
        if (wanted == old) return before(false)
        edit(uri) { copy(recipe = wanted, shows = Review.Shows.PHOTO) }
        propose(old, wanted)
        printing?.cancel()
        printing = keeping.launch { pressing.withLock { print(uri, wanted) } }
    }

    private suspend fun print(uri: Uri, recipe: Recipe) {
        try {
            val reprint = reopened(uri)
            val proof = reprint.proof(recipe, PROOF)
            edit(uri) { copy(image = proof) }
            // Le doigt essaie peut-être déjà un autre cran.
            delay(SURE_MS)
            val photo = reprint.photo(recipe)
            // Coupée au milieu de l'écriture, la photo serait perdue.
            withContext(NonCancellable) {
                photos.replace(uri, photo)
                rolls.mark(uri, recipe)
                val small = photos.small(uri)
                screen.edit { if (last?.uri == uri) copy(last = small) else this }
            }
        } catch (failed: CameraFailure) {
            failed(uri, failed)
        } catch (failed: IOException) {
            failed(uri, failed)
        }
    }

    /** La photo de la galerie n'a pas changé : l'écran le montre. */
    private suspend fun failed(uri: Uri, why: Exception) {
        Log.w(TAG, "Rendu pas changé", why)
        val shown = photos.show(uri)
        val recipe = rolls.find(uri)?.sheet?.recipe
        edit(uri) { copy(image = shown?.image ?: image, recipe = recipe) }
        notes.show(Note(NoteKind.REPRINT_FAILED))
    }

    private suspend fun reopened(uri: Uri): Reprint {
        open?.takeIf { it.uri == uri }?.let { return it.reprint }
        open?.reprint?.close()
        open = null
        val roll = rolls.load(uri) ?: throw IOException("Plus de rafale pour $uri")
        return reprinter.open(roll).also { open = Open(uri, it) }
    }

    /** Un rendu qui plaît peut servir aux photos suivantes. */
    private fun propose(old: Recipe, wanted: Recipe) {
        val settings = screen.now.settings
        if (wanted == Recipe(settings.hdr, settings.rendering)) return notes.clear()
        notes.show(Note(if (wanted.hdr != old.hdr) NoteKind.HDR_CHANGED else NoteKind.RENDERING_CHANGED, recipe = wanted))
    }

    fun keepForNext(recipe: Recipe) = change { copy(hdr = recipe.hdr, rendering = recipe.rendering) }

    /** Envoie la photo telle qu'on la voit : un rendu à peine choisi finit d'abord de s'enregistrer. */
    fun share() = outside { Effect.SharePhoto(it) }

    fun gallery() = outside { Effect.ShowPhoto(it) }

    private fun outside(effect: (Uri) -> Effect) {
        val uri = screen.now.review?.uri ?: return
        scope.launch {
            printing?.join()
            ask(effect(uri))
        }
    }

    /** Vers la corbeille de la galerie : un regret suffit à la reprendre. */
    fun delete() {
        val uri = screen.now.review?.uri ?: return
        scope.launch {
            printing?.cancel()
            val next = photos.beside(uri, older = true, since) ?: photos.beside(uri, older = false, since)
            if (!photos.trash(uri, trashed = true)) return@launch notes.show(Note(NoteKind.DELETE_FAILED))
            if (next == null) close() else show(photos.small(next))
            refreshLast()
            notes.show(Note(NoteKind.DELETED, uri = uri))
        }
    }

    fun restore(uri: Uri) {
        scope.launch {
            if (!photos.trash(uri, trashed = false)) return@launch
            refreshLast()
            if (screen.now.stage == Stage.CAMERA) show(photos.small(uri))
        }
    }

    private suspend fun refreshLast() {
        val last = photos.last(since)
        screen.edit { copy(last = last) }
    }

    private companion object {
        const val TAG = "Revue"

        /** Largeur d'un aperçu : assez pour l'écran, quatre fois moins de travail que la photo. */
        const val PROOF = 1600
        const val SURE_MS = 600L
    }
}

package be.elbejjati.camera.ui

import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Un seul message à la fois. Le plus important reste ; un conseil n'est donné qu'une fois par ouverture de l'app. */
class Notes(private val screen: ScreenStore, private val scope: CoroutineScope) {
    private val given = HashSet<NoteKind>()
    private var leaving: Job? = null

    /** Dernier code dont l'utilisateur s'est occupé : le revoir ne rouvre pas le message. */
    private var handled: CodeContent? = null

    fun show(note: Note) = screen.edit { if ((this.note?.kind?.rank ?: 0) > note.kind.rank) this else copy(note = note) }

    /** Conseil donné une seule fois, pour ne pas gêner celui qui sait déjà. */
    fun advise(note: Note) {
        if (screen.now.note == null && !screen.now.busy && given.add(note.kind)) show(note)
    }

    /** Un nouveau départ : les conseils peuvent être redonnés. */
    fun restart() {
        given.clear()
        handled = null
        clear()
    }

    fun clear() = screen.edit { copy(note = null) }

    /** Le temps d'affichage est écoulé. Rien ne se passe si un autre message a pris la place. */
    fun expire(note: Note) = screen.edit { if (this.note == note) copy(note = null) else this }

    fun trouble(trouble: Trouble?) {
        val kind = when (trouble) {
            Trouble.IN_USE -> NoteKind.CAMERA_BUSY
            Trouble.DISABLED -> NoteKind.CAMERA_DISABLED
            Trouble.FAILED -> NoteKind.CAMERA_FAILED
            null -> null
        }
        if (kind != null) show(Note(kind)) else screen.edit { if (note?.kind in TROUBLES) copy(note = null) else this }
    }

    /** Le message d'un code reste un moment après que le code est sorti de l'image : le temps d'aller toucher le bouton. */
    fun code(hit: CodeHit?) {
        if (hit != null) {
            leaving?.cancel()
            leaving = null
            if (hit.content == handled) return
            handled = null
            val shown = screen.now.note
            if (shown?.code != hit.content) show(Note(NoteKind.CODE, code = hit.content))
        } else if (leaving == null && screen.now.note?.kind == NoteKind.CODE) {
            leaving = scope.launch {
                delay(CODE_LEAVES_MS)
                screen.edit { if (note?.kind == NoteKind.CODE) copy(note = null) else this }
            }
        }
    }

    fun codeHandled(content: CodeContent) {
        handled = content
        clear()
    }

    private companion object {
        const val CODE_LEAVES_MS = 4_000L
        val TROUBLES = setOf(NoteKind.CAMERA_SLOW, NoteKind.CAMERA_BUSY, NoteKind.CAMERA_DISABLED, NoteKind.CAMERA_FAILED)
    }
}

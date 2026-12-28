package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.support.FakePhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Google Lens reçoit l'image visée. */
@RunWith(AndroidJUnit4::class)
class LensHandlerTest {
    private val nothing = emptyList<Effect>()

    @Test
    fun `l'image visée part à Google Lens, sans passer par la galerie`() = onBench(WELCOMED.copy(position = true)) {
        places.allowed = true
        open()
        motion.turn.tryEmit(272)
        settle()
        model.lens.open()
        settle()
        model.lens.open()
        elapse(1_000)
        assertEquals(listOf<Effect>(Effect.OpenLens(FakePhotoStore.LENT)), effects)
        val asked = engine.requests.single()
        assertEquals("tournée comme le téléphone", 0, asked.rotation)
        assertNull("la position ne part pas chez Google", asked.place)
        assertEquals("la galerie n'en sait rien", 0, photos.saved.size)
        assertNull(state.last)
        assertEquals("l'écran cligne : l'image est prise", 1, state.shots)
        assertEquals(1, feedback.cues.count { it == Cue.SHUTTER })
    }

    @Test
    fun `une photo ratée se dit, et Lens ne s'ouvre pas`() = onBench {
        open()
        engine.failing = true
        model.lens.open()
        elapse(1_000)
        assertEquals(NoteKind.PHOTO_FAILED, state.note?.kind)
        engine.failing = false
        photos.full = true
        model.lens.open()
        elapse(1_000)
        assertEquals(NoteKind.FULL, state.note?.kind)
        assertEquals(nothing, effects)
    }

    @Test
    fun `pendant un retardateur ou en quittant l'app, Lens ne s'ouvre pas`() = onBench {
        open().model.timer(Timer(seconds = 3))
        model.shutter.press()
        settle()
        model.lens.open()
        elapse(1_000)
        model.shutter.press()
        model.lens.open()
        settle()
        model.stopped()
        elapse(1_000)
        assertEquals(nothing, effects)
    }
}

package be.elbejjati.camera.ui

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.support.FakeEngine
import be.elbejjati.camera.support.FakePhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** La photo ouverte à la place du viseur. */
@RunWith(AndroidJUnit4::class)
class ReviewTest {
    private val auto = Recipe()

    /** Prend des photos à une seconde d'intervalle, et ouvre la dernière. */
    private fun Bench.shootAndOpen(count: Int = 1) {
        if (!engine.opened) open()
        repeat(count) {
            model.shutter.press()
            elapse(1_000)
        }
        model.review.open()
        settle()
    }

    private val Bench.review: Review get() = checkNotNull(state.review)

    @Test
    fun `sans photo, la vignette n'ouvre rien`() = onBench {
        open().model.review.open()
        settle()
        assertNull(state.review)
        assertEquals(emptyList<Effect>(), effects)
    }

    @Test
    fun `la dernière photo prend la place du viseur, avec ce qu'on sait d'elle`() = onBench {
        shootAndOpen(count = 2)
        val (first, second) = photos.gallery.keys.toList()
        assertEquals(second, review.uri)
        assertNotNull(review.shown)
        assertEquals(8, review.facts.images)
        assertEquals("son rendu peut changer", auto, review.recipe)
        assertEquals(first, review.previous?.uri)
        assertFalse("la caméra se repose un peu", engine.controls.ready)
        assertTrue("sans se fermer : le viseur revient aussitôt", engine.opened)
        model.review.turn(older = true)
        settle()
        assertEquals(first, review.uri)
        assertNull(review.previous)
        repeat(2) { model.review.turn(older = false); settle() }
        assertNull("après la dernière, c'est le viseur", state.review)
        assertTrue(engine.controls.ready)
    }

    @Test
    fun `une photo s'ouvre avant d'être finie, et montre où elle en est`() = onBench {
        engine.developing = 1_600
        open().model.shutter.press()
        elapse(FakeEngine.PHOTO_MS + 350)
        model.review.open()
        settle()
        assertNull("elle n'est pas encore dans la galerie", review.uri)
        assertNotNull("mais elle se voit déjà", review.shown)
        val making = state.making.single()
        assertEquals(FakeEngine.IMAGES to 3, making.images to making.merged)
        assertTrue(making.part in 0.1f..0.5f)
        model.review.hdr(HdrLevel.STRONG)
        model.review.share()
        model.review.delete()
        settle()
        assertEquals("rien à faire d'elle en attendant", emptyList<Effect>(), effects)
        elapse(1_600)
        assertEquals(photos.gallery.keys.single(), review.uri)
        assertEquals(auto, review.recipe)
        assertEquals(emptyList<Making>(), state.making)
    }

    @Test
    fun `une photo qui rate referme ce qui l'attendait`() = onBench {
        photos.full = true
        engine.developing = 1_000
        open().model.shutter.press()
        elapse(FakeEngine.PHOTO_MS + 100)
        model.review.open()
        settle()
        elapse(1_000)
        assertNull(state.review)
        assertEquals(NoteKind.FULL, state.note?.kind)
        assertEquals(emptyList<Making>(), state.making)
    }

    @Test
    fun `changer le rendu refait la photo à sa place, et peut servir aux suivantes`() = onBench {
        shootAndOpen()
        val uri = review.uri!!
        model.review.rendering(Rendering.CONTRASTED)
        settle()
        val wanted = Recipe(HdrLevel.AUTO, Rendering.CONTRASTED)
        assertEquals("le repère bouge tout de suite", wanted, review.recipe)
        assertEquals(NoteKind.RENDERING_CHANGED, state.note?.kind)
        elapse(2_000)
        assertEquals(listOf(wanted), reprinter.proofs)
        assertEquals(listOf(uri), photos.replaced)
        assertEquals(listOf(uri to wanted), rolls.marks)
        assertEquals("les réglages n'ont pas changé d'eux-mêmes", Rendering.NATURAL, state.settings.rendering)
        model.answer(state.note!!)
        settle()
        assertEquals(Rendering.CONTRASTED, state.settings.rendering)
        assertNull(state.note)
        model.review.rendering(Rendering.CONTRASTED)
        settle()
        assertNull("rien n'a changé : rien à proposer", state.note)
    }

    @Test
    fun `essayer plusieurs crans n'enregistre que le dernier`() = onBench {
        shootAndOpen()
        model.review.hdr(HdrLevel.STRONG)
        elapse(300)
        model.review.hdr(HdrLevel.OFF)
        elapse(300)
        model.review.rendering(Rendering.CONTRASTED)
        elapse(3_000)
        val last = Recipe(HdrLevel.OFF, Rendering.CONTRASTED)
        assertEquals(listOf(last), reprinter.photos)
        assertEquals(last, review.recipe)
        assertEquals("la même rafale sert à tous", 1, reprinter.opened)
        assertEquals(1, photos.replaced.size)
    }

    @Test
    fun `un rendu choisi s'enregistre même si on quitte aussitôt, puis la mémoire se libère`() = onBench {
        shootAndOpen()
        model.review.hdr(HdrLevel.STRONG)
        settle()
        model.toViewfinder()
        model.stopped()
        elapse(3_000)
        assertEquals(1, photos.replaced.size)
        assertEquals(1, reprinter.opened)
        assertEquals(1, reprinter.closed)
    }

    @Test
    fun `un rendu impossible laisse la photo comme elle était`() = onBench {
        shootAndOpen()
        reprinter.broken = true
        model.review.hdr(HdrLevel.STRONG)
        elapse(2_000)
        assertEquals(NoteKind.REPRINT_FAILED, state.note?.kind)
        assertEquals(auto, review.recipe)
        assertEquals(0, photos.replaced.size)
        reprinter.broken = false
        photos.full = true
        model.review.hdr(HdrLevel.OFF)
        elapse(2_000)
        assertEquals("plus de place pour l'écrire", auto, review.recipe)
    }

    @Test
    fun `l'image d'avant se montre et se cache`() = onBench {
        shootAndOpen()
        model.review.before(true)
        assertEquals(Review.Shows.BEFORE, review.shows)
        assertEquals(review.before, review.shown)
        model.review.hdr(HdrLevel.STRONG)
        settle()
        assertEquals("un nouveau rendu se regarde", Review.Shows.PHOTO, review.shows)
    }

    @Test
    fun `une photo trop ancienne garde son rendu`() = onBench {
        shootAndOpen()
        model.toViewfinder()
        rolls.kept.clear()
        model.review.open()
        settle()
        assertTrue(review.loaded)
        assertNull(review.recipe)
        model.review.hdr(HdrLevel.STRONG)
        model.review.before(true)
        elapse(1_000)
        assertEquals(Review.Shows.PHOTO, review.shows)
        assertEquals(emptyList<Recipe>(), reprinter.proofs)
    }

    @Test
    fun `supprimer montre la précédente, et se regrette`() = onBench {
        shootAndOpen(count = 2)
        val (first, second) = photos.gallery.keys.toList()
        model.review.delete()
        settle()
        assertEquals(listOf(first), photos.gallery.keys.toList())
        assertEquals(first, review.uri)
        assertEquals("la vignette suit", first, state.last?.uri)
        assertEquals(NoteKind.DELETED, state.note?.kind)
        model.answer(state.note!!)
        settle()
        assertEquals(second, review.uri)
        assertEquals(second, state.last?.uri)
        model.review.delete()
        settle()
        model.review.delete()
        settle()
        assertNull("plus aucune photo : le viseur revient", state.review)
        assertNull(state.last)
    }

    @Test
    fun `partager envoie la photo telle qu'on la voit, la galerie aussi`() = onBench {
        shootAndOpen()
        val uri = review.uri!!
        model.review.hdr(HdrLevel.STRONG)
        model.review.share()
        elapse(200)
        assertEquals("le nouveau rendu n'est pas encore écrit", emptyList<Effect>(), effects)
        elapse(3_000)
        assertEquals(listOf<Effect>(Effect.SharePhoto(uri)), effects)
        model.review.gallery()
        settle()
        assertEquals(Effect.ShowPhoto(uri), effects.last())
    }

    @Test
    fun `une photo effacée ailleurs ne laisse pas un écran vide`() = onBench {
        shootAndOpen(count = 2)
        model.toViewfinder()
        photos.gallery -= state.last!!.uri
        model.review.open()
        settle()
        assertNull(state.review)
        assertEquals("la vignette montre celle qui reste", photos.gallery.keys.single(), state.last?.uri)
    }

    @Test
    fun `téléphone verrouillé, on ne remonte pas aux photos d'avant`() = onBench {
        shootAndOpen(count = 2)
        elapse(10_000)
        model.stopped()
        model.started(allowed = true, locked = true)
        settle()
        assertNull(state.review)
        assertNull(state.last)
        shootAndOpen()
        assertNull("la précédente date d'avant le verrouillage", review.previous)
        model.review.turn(older = true)
        settle()
        assertEquals(photos.gallery.keys.last(), review.uri)
        model.review.delete()
        settle()
        assertNull(state.review)
        assertNull("ni sur la vignette", state.last)
    }

    @Test
    fun `la touche photo ramène au viseur et photographie`() = onBench {
        shootAndOpen()
        val keys = PhotoKeys(model)
        keys.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA))
        assertNull(state.review)
        keys.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA))
        elapse(1_000)
        assertEquals(2, photos.saved.size)
    }

    @Test
    fun `la file compte les photos, et la vignette montre la plus récente`() = onBench {
        engine.developing = 4_000
        open()
        repeat(3) {
            model.shutter.press()
            elapse(500)
        }
        assertEquals(3, state.making.size)
        assertEquals("chacune son tour", listOf(1, 2, 3), state.making.map { it.id })
        assertEquals(3, state.shots)
        elapse(5_000)
        assertEquals(emptyList<Making>(), state.making)
        assertEquals(photos.gallery.keys.last(), state.last?.uri)
        assertEquals("de quoi changer le rendu de chacune", 3, rolls.kept.size)
    }

    @Test
    fun `une photo que le téléphone fait à la place de l'app se dit, et ne compte qu'une fois`() = onBench {
        engine.rescuing = true
        open().model.shutter.press()
        elapse(1_000)
        assertEquals(1, photos.saved.size)
        assertEquals("un seul déclic", 1, state.shots)
        assertEquals(NoteKind.RESCUED, state.note?.kind)
        assertEquals(0, rolls.kept.size)
    }

    @Test
    fun `la photo d'une session précédente s'ouvre aussi, si elle est toujours là`() = onBench {
        photos.before = LastPhoto(FakePhotoStore.uri("avant.jpg"), null)
        photos.gallery[FakePhotoStore.uri("avant.jpg")] = FakeEngine.NOON - 1_000
        open()
        settle()
        model.review.open()
        settle()
        assertEquals(FakePhotoStore.uri("avant.jpg"), review.uri)
        assertNull(review.recipe)
        assertTrue(review.loaded)
    }
}

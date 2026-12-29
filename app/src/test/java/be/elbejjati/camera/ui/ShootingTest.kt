package be.elbejjati.camera.ui

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Naming
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.SelfieLight
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.Storage
import be.elbejjati.camera.model.TapAction
import be.elbejjati.camera.support.FakeEngine
import be.elbejjati.camera.support.FakePhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Le déclencheur, de l'appui à la photo enregistrée. */
@RunWith(AndroidJUnit4::class)
class ShootingTest {
    @Test
    fun `un appui prend une photo et l'enregistre à sa date`() = onBench {
        open().model.shutter.press()
        elapse(FakeEngine.PHOTO_MS)
        val name = photos.saved.single().name
        assertTrue(name, Regex("""2026122\d_\d{6}\.jpg""").matches(name))
        assertEquals(1, state.shots)
        assertEquals(FakePhotoStore.uri(name), state.last?.uri)
        assertTrue(Cue.SHUTTER in feedback.cues)
        assertEquals("place libre recomptée", 2, phone.refreshed)
    }

    /** Sur la caméra arrière du Xperia, les images d'une photo ne se demandent qu'au dernier moment : autant le voir venir. */
    @Test
    fun `la caméra se prépare dès que le doigt touche le déclencheur, et pas avant`() = onBench {
        open()
        assertFalse(engine.controls.near)
        model.shutter.arm(true)
        settle()
        assertTrue(engine.controls.near)
        model.shutter.press()
        model.shutter.arm(false)
        settle()
        assertFalse(engine.controls.near)
        model.shutter.arm(true)
        model.stopped()
        settle()
        assertFalse("rien ne reste armé quand on quitte l'app", state.armed)
    }

    @Test
    fun `elle se prépare aussi à mi-course de la touche photo, et à la dernière seconde du retardateur`() = onBench {
        open()
        val keys = PhotoKeys(model)
        keys.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_FOCUS))
        settle()
        assertTrue(engine.controls.near)
        keys.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_FOCUS))
        settle()
        assertFalse(engine.controls.near)
        model.timer(Timer(seconds = 3))
        model.shutter.press()
        elapse(1_500)
        assertFalse("${state.countdown}", engine.controls.near)
        elapse(1_000)
        assertTrue("${state.countdown}", engine.controls.near)
        elapse(3_000)
        assertFalse(engine.controls.near)
    }

    @Test
    fun `la photo est tournée comme le téléphone, pas comme l'écran`() = onBench {
        open()
        motion.turn.tryEmit(272)
        settle()
        model.shutter.press()
        settle()
        assertEquals(0, engine.requests.single().rotation)
    }

    @Test
    fun `trois appuis rapides donnent trois photos aux noms différents`() = onBench {
        open()
        repeat(3) { model.shutter.press() }
        elapse(FakeEngine.PHOTO_MS)
        val names = photos.saved.map { it.name }
        assertEquals(3, names.toSet().size)
        assertTrue(names[2], names[2].endsWith("_2.jpg"))
    }

    @Test
    fun `la numérotation continue d'une photo à l'autre`() = onBench(WELCOMED.copy(naming = Naming.NUMBER, memory = WELCOMED.memory.copy(nextNumber = 9999))) {
        open().model.shutter.press()
        elapse(1_000)
        model.shutter.press()
        elapse(1_000)
        assertEquals(listOf("IMG_9999.jpg", "IMG_0001.jpg"), photos.saved.map { it.name })
        assertEquals(2, settings.settings.value.memory.nextNumber)
    }

    @Test
    fun `le retardateur compte à voix haute, puis prend la série`() = onBench {
        open().model.timer(Timer(seconds = 3, photos = 5))
        model.shutter.press()
        settle()
        assertEquals(3, state.countdown)
        elapse(1_000)
        assertEquals(2, state.countdown)
        elapse(2_000)
        assertNull(state.countdown)
        elapse(5_000)
        assertEquals(5, photos.saved.size)
        assertEquals(3, feedback.cues.count { it == Cue.COUNTDOWN })
    }

    @Test
    fun `un second appui annule le retardateur`() = onBench {
        open().model.timer(Timer(seconds = 5))
        model.shutter.press()
        elapse(2_000)
        model.shutter.press()
        elapse(10_000)
        assertNull(state.countdown)
        assertEquals(0, photos.saved.size)
    }

    @Test
    fun `glisser le déclencheur prend une rafale, à la vitesse choisie`() = onBench {
        open().model.shutter.slide(BurstSpeed.SLOW)
        elapse(1_000)
        val slow = state.burst!!.taken
        model.shutter.slide(BurstSpeed.FAST)
        elapse(1_000)
        val fast = state.burst!!.taken - slow
        model.shutter.release()
        assertNull("la rafale s'arrête avec le doigt", state.burst)
        elapse(500)
        assertTrue("$slow puis $fast", slow in 9..11 && fast in 28..33)
        assertEquals(slow + fast, photos.saved.size)
        assertTrue(photos.saved.all { "_BURST" in it.name })
        assertEquals("un seul nom pour toute la rafale", 1, photos.saved.map { it.name.substringBefore("_BURST") }.toSet().size)
        assertEquals(NoteKind.BURST_DONE, state.note?.kind)
        assertEquals(photos.saved.size, state.note?.count)
        assertTrue("on sent la rafale", feedback.cues.count { it == Cue.BURST } >= 5)
    }

    @Test
    fun `une rafale relâchée trop vite donne quand même une photo`() = onBench {
        open().model.shutter.slide(BurstSpeed.SLOW)
        model.shutter.release()
        elapse(1_000)
        assertEquals(1, photos.saved.size)
        assertFalse("_BURST" in photos.saved.single().name)
    }

    @Test
    fun `la touche photo prend une photo tout de suite, puis une rafale si on la garde`() = onBench {
        open().model.shutter.keyDown()
        settle()
        assertEquals(1, engine.requests.size)
        elapse(1_500)
        assertNotNull(state.burst)
        model.shutter.keyUp()
        elapse(500)
        assertNull(state.burst)
        assertTrue(photos.saved.size > 5)
    }

    @Test
    fun `une rafale courte existe pour qui ne peut pas glisser`() = onBench {
        open().model.shutter.shortBurst()
        elapse(2_000)
        assertTrue("${photos.saved.size}", photos.saved.size in 9..12)
    }

    @Test
    fun `quand la carte refuse, la photo va dans le téléphone et les suivantes aussi`() = onBench(WELCOMED.copy(storage = Storage.CARD)) {
        photos.cardFull = true
        open().model.shutter.press()
        elapse(1_000)
        assertEquals(Storage.PHONE, photos.saved.single().storage)
        assertEquals(NoteKind.CARD_FULL, state.note?.kind)
        assertEquals(Storage.PHONE, state.settings.storage)
        model.answer(state.note!!)
        assertEquals(Sheet.SETTINGS, state.sheet)
    }

    @Test
    fun `sans place, l'app le dit au lieu de faire semblant`() = onBench {
        phone.phone.value = PhoneState(phoneFree = 1_000)
        open().model.shutter.press()
        elapse(1_000)
        assertEquals(0, engine.requests.size)
        assertEquals(NoteKind.FULL, state.note?.kind)
        model.answer(state.note!!)
        settle()
        assertEquals(listOf<Effect>(Effect.StorageSettings), effects)
    }

    @Test
    fun `un disque plein pendant l'écriture se voit aussi`() = onBench {
        photos.full = true
        open().model.shutter.press()
        elapse(1_000)
        assertEquals(NoteKind.FULL, state.note?.kind)
        model.shutter.slide(BurstSpeed.MEDIUM)
        elapse(1_000)
        assertEquals(NoteKind.FULL, state.note?.kind)
        assertNull(state.burst)
    }

    @Test
    fun `une photo ratée est dite`() = onBench {
        engine.failing = true
        open().model.shutter.press()
        elapse(1_000)
        assertEquals(NoteKind.PHOTO_FAILED, state.note?.kind)
        assertEquals(0, state.shots)
    }

    @Test
    fun `en selfie, l'écran éclaire avant la photo et s'éteint après`() = onBench(WELCOMED.copy(selfieFlash = Flash.ON, selfieLight = SelfieLight.WARM)) {
        open().model.flip()
        settle()
        assertEquals(Facing.FRONT, state.camera?.facing)
        model.shutter.press()
        settle()
        assertEquals(SelfieLight.WARM, state.light)
        assertEquals("la caméra attend la lumière", 0, engine.requests.size)
        elapse(2_000)
        assertTrue(engine.requests.single().fresh)
        assertNull(state.light)
    }

    @Test
    fun `l'écran s'éteint dès que le selfie est pris, sans attendre son développement`() = onBench(WELCOMED.copy(selfieFlash = Flash.ON)) {
        open().model.flip()
        settle()
        engine.developing = 1_000
        model.shutter.press()
        elapse(1_600)
        assertEquals(1, state.shots)
        assertNull(state.light)
        assertEquals(0, photos.saved.size)
        model.shutter.press()
        settle()
        assertNotNull(state.light)
        // Le premier finit de se développer pendant que l'écran éclaire le suivant.
        elapse(500)
        assertNotNull(state.light)
        elapse(10_000)
        assertEquals(2, photos.saved.size)
        assertNull(state.light)
    }

    @Test
    fun `une série n'attend pas que ses photos soient développées`() = onBench {
        engine.developing = 5_000
        open().model.timer(Timer(photos = 5))
        model.shutter.press()
        elapse(3_000)
        assertEquals(5, state.shots)
        assertEquals(0, photos.saved.size)
        elapse(6_000)
        assertEquals("toutes finissent par arriver", 5, photos.saved.size)
    }

    @Test
    fun `sans rien régler, l'écran éclaire les selfies dans le noir et seulement là`() = onBench {
        open().model.flip()
        model.shutter.press()
        settle()
        assertNull(state.light)
        elapse(1_000)
        engine.state.value = engine.state.value.copy(brightness = 2f)
        model.shutter.press()
        settle()
        assertEquals(SelfieLight.NEUTRAL, state.light)
    }

    @Test
    fun `toucher peut faire le focus puis la photo`() = onBench(WELCOMED.copy(tap = TapAction.FOCUS_AND_SHOOT)) {
        open().model.tap(SensorPoint(0.3f, 0.4f))
        settle()
        assertEquals(0, engine.requests.size)
        elapse(FakeEngine.FOCUS_MS)
        assertEquals(1, engine.requests.size)
        assertFalse("le second toucher ne change pas de caméra", state.doubleTapFlips)
    }

    @Test
    fun `une panne de caméra arrête la série sans bloquer l'écran`() = onBench {
        open().model.timer(Timer(photos = 10))
        model.shutter.press()
        elapse(1_000)
        engine.state.value = engine.state.value.copy(live = false, trouble = Trouble.FAILED)
        elapse(20_000)
        assertTrue("${photos.saved.size}", photos.saved.size < 5)
        assertEquals(NoteKind.CAMERA_FAILED, state.note?.kind)
    }
}

package be.elbejjati.camera.ui

import android.net.Uri
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Extra
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Grid
import be.elbejjati.camera.model.Hand
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.SleepDelay
import be.elbejjati.camera.model.StripItem
import be.elbejjati.camera.model.VolumeKeys
import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.FakeJournal
import be.elbejjati.camera.support.FakePhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Premier lancement, autorisations, messages, touches, réglages et mise en veille. */
@RunWith(AndroidJUnit4::class)
class AppLifeTest {
    private val file: Uri = Uri.parse("content://fichiers/reglages.json")

    @Test
    fun `au premier lancement, la caméra attend l'autorisation, puis montre les gestes`() = onBench(Settings()) {
        model.started(allowed = false, locked = false)
        settle()
        assertEquals(Stage.WELCOME, state.stage)
        assertFalse(engine.opened)
        model.permission(granted = true)
        settle()
        assertEquals(Stage.TIPS, state.stage)
        assertTrue("l'image est déjà là, derrière les bulles", engine.opened)
        model.tipsRead()
        settle()
        assertEquals(Stage.CAMERA, state.stage)
        assertTrue(settings.settings.value.memory.welcomed)
    }

    @Test
    fun `un refus s'explique, et revenir des réglages d'Android suffit`() = onBench(Settings()) {
        model.started(allowed = false, locked = false)
        model.permission(granted = false)
        settle()
        assertTrue(state.cameraRefused)
        assertEquals(Stage.WELCOME, state.stage)
        model.stopped()
        model.started(allowed = true, locked = false)
        settle()
        assertEquals(Stage.TIPS, state.stage)
        assertTrue(engine.opened)
    }

    @Test
    fun `une autorisation retirée plus tard se redemande depuis le viseur`() = onBench {
        model.started(allowed = false, locked = false)
        settle()
        assertEquals(NoteKind.CAMERA_DISABLED, state.note?.kind)
        model.answer(state.note!!)
        settle()
        assertEquals(listOf<Effect>(Effect.AskCamera), effects)
        model.permission(granted = true)
        settle()
        assertNull(state.note)
        assertTrue(engine.opened)
    }

    @Test
    fun `quitter l'app libère la caméra, revenir la reprend`() = onBench {
        open()
        assertTrue(engine.opened)
        model.stopped()
        assertFalse(engine.opened)
        open()
        assertTrue(engine.opened)
    }

    @Test
    fun `une courte absence garde tout, une longue repart de zéro`() = onBench {
        open().model.timer(Timer(3, 3))
        model.exposure(2)
        model.zoom.touch(1f)
        elapse(700)
        model.stopped()
        elapse(60_000)
        open()
        assertEquals(Timer(3, 3), state.timer)
        assertTrue(state.zoom.mm > 400)
        model.stopped()
        elapse(11 * 60_000)
        open()
        assertEquals(Timer(), state.timer)
        assertEquals(0, state.exposure)
        assertEquals(24f, state.zoom.mm, 0f)
    }

    @Test
    fun `téléphone verrouillé, les photos d'avant ne se montrent pas`() = onBench {
        photos.before = LastPhoto(FakePhotoStore.uri("avant.jpg"), null)
        open()
        assertNotNull(state.last)
        model.stopped()
        model.started(allowed = true, locked = true)
        settle()
        assertNull(state.last)
        model.shutter.press()
        elapse(1_000)
        assertNotNull("celles prises maintenant, si", state.last)
        model.stopped()
        open()
        assertNotNull(state.last)
    }

    @Test
    fun `sans geste l'app se ferme, et chaque geste la garde ouverte`() = onBench {
        open()
        elapse(2 * 60_000)
        model.touched()
        elapse(2 * 60_000)
        assertEquals(emptyList<Effect>(), effects)
        elapse(61_000)
        assertEquals(listOf<Effect>(Effect.Close), effects)
    }

    @Test
    fun `la mise en veille se désactive`() = onBench(WELCOMED.copy(sleep = SleepDelay.NEVER)) {
        open()
        elapse(60 * 60_000)
        assertEquals(emptyList<Effect>(), effects)
    }

    @Test
    fun `une caméra prise ailleurs se reprend d'un toucher`() = onBench {
        open()
        engine.state.value = engine.state.value.copy(live = false, trouble = Trouble.IN_USE)
        settle()
        assertEquals(NoteKind.CAMERA_BUSY, state.note?.kind)
        val note = state.note!!
        model.answer(note)
        assertEquals(1, engine.retries)
        engine.state.value = engine.state.value.copy(live = true, trouble = null)
        settle()
        assertNull(state.note)
    }

    @Test
    fun `une caméra muette ne laisse pas l'écran vide sans un mot`() = onBench {
        engine.mute = true
        open()
        elapse(2_500)
        assertNull("une ouverture normale prend moins d'une seconde", state.note)
        elapse(1_000)
        assertEquals(NoteKind.CAMERA_SLOW, state.note?.kind)
        engine.state.value = engine.state.value.copy(trouble = Trouble.FAILED)
        settle()
        assertEquals("la panne est sûre : le message le dit", NoteKind.CAMERA_FAILED, state.note?.kind)
        elapse(10_000)
        assertEquals(NoteKind.CAMERA_FAILED, state.note?.kind)
        engine.mute = false
        engine.state.value = CameraState()
        engine.start()
        settle()
        assertTrue(state.live)
        assertNull("l'image est là", state.note)
    }

    @Test
    fun `quitter l'app pendant l'attente n'affiche rien au retour`() = onBench {
        engine.mute = true
        open()
        elapse(1_000)
        model.stopped()
        elapse(60_000)
        assertNull(state.note)
        engine.mute = false
        open()
        elapse(5_000)
        assertNull(state.note)
    }

    @Test
    fun `le journal de la caméra se partage, ou dit pourquoi il ne peut pas`() = onBench {
        open().model.shareJournal()
        settle()
        assertEquals(listOf<Effect>(Effect.ShareJournal(FakeJournal.COPY)), effects)
        journal.full = true
        model.shareJournal()
        settle()
        assertEquals(NoteKind.FULL, state.note?.kind)
    }

    @Test
    fun `un téléphone sans caméra le dit`() = onBench(cameras = Cameras(null, null)) {
        open()
        assertEquals(NoteKind.CAMERA_FAILED, state.note?.kind)
    }

    @Test
    fun `une seule caméra ne propose pas d'en changer`() = onBench(cameras = Cameras(BACK_CAMERA, null)) {
        open().model.flip()
        assertFalse(state.hasFront)
        assertEquals("0", state.camera?.id)
    }

    private fun wifi() = CodeHit(CodeContent.of("WIFI:S:Café du Port;T:WPA;P:secret;;"), emptyList())

    @Test
    fun `un QR code propose son action, le temps d'aller la toucher`() = onBench {
        open()
        engine.sight.value = Sight(code = wifi())
        settle()
        assertEquals(NoteKind.CODE, state.note?.kind)
        engine.sight.value = Sight()
        elapse(3_000)
        assertNotNull(state.note)
        elapse(1_500)
        assertNull(state.note)
    }

    @Test
    fun `un code déjà traité ne revient pas sans arrêt`() = onBench {
        open()
        engine.sight.value = Sight(code = wifi())
        settle()
        model.answer(state.note!!)
        settle()
        assertEquals(listOf<Effect>(Effect.OpenCode(wifi().content)), effects)
        engine.sight.value = Sight()
        settle()
        engine.sight.value = Sight(code = wifi())
        settle()
        assertNull(state.note)
    }

    @Test
    fun `batterie presque vide, le flash se coupe et l'utilisateur décide`() = onBench(WELCOMED.copy(flash = Flash.ON)) {
        open()
        phone.phone.value = PhoneState(battery = 5)
        settle()
        assertEquals(Flash.OFF, state.flash)
        assertEquals(NoteKind.LOW_BATTERY, state.note?.kind)
        assertEquals(5, state.note?.count)
        model.answer(state.note!!)
        assertEquals(Flash.ON, state.flash)
    }

    @Test
    fun `le flash du selfie et celui de l'arrière se règlent à part, et la batterie basse ne coupe pas l'écran`() = onBench {
        open().model.flash(Flash.ON)
        model.flip()
        settle()
        assertEquals(Flash.AUTO, state.flash)
        assertEquals(state.usualFlash, state.flash)
        phone.phone.value = PhoneState(battery = 5)
        settle()
        assertEquals("c'est l'écran qui éclaire", Flash.AUTO, state.flash)
        assertNull(state.note)
        model.flash(Flash.OFF)
        settle()
        assertEquals(Flash.OFF to Flash.ON, settings.settings.value.run { selfieFlash to flash })
        model.flip()
        settle()
        assertEquals("à l'arrière, c'est la LED : la batterie basse la coupe", NoteKind.LOW_BATTERY, state.note?.kind)
    }

    @Test
    fun `en charge, la batterie basse ne coupe rien`() = onBench(WELCOMED.copy(flash = Flash.ON)) {
        phone.phone.value = PhoneState(battery = 3, charging = true)
        open()
        assertEquals(Flash.ON, state.flash)
        assertNull(state.note)
    }

    @Test
    fun `les touches de volume font ce qu'on a choisi`() = onBench {
        open()
        fun press(up: Boolean = true) = model.volume(up, pressed = true, repeated = false).also { model.volume(up, pressed = false, repeated = false) }
        assertTrue(press())
        settle()
        assertEquals(1, engine.requests.size)
        model.change { copy(volumeKeys = VolumeKeys.ZOOM) }
        assertTrue(press())
        elapse(500)
        assertEquals(35f, state.zoom.mm, 0f)
        model.change { copy(volumeKeys = VolumeKeys.EXPOSURE) }
        press(up = false)
        assertEquals(-1, state.exposure)
        model.change { copy(volumeKeys = VolumeKeys.VOLUME) }
        assertFalse("Android règle le volume", press())
        model.change { copy(volumeKeys = VolumeKeys.PHOTO) }
        model.open(Sheet.SETTINGS)
        assertFalse("dans les réglages aussi", press())
    }

    @Test
    fun `la touche photo ramène au viseur et photographie`() = onBench {
        open().model.open(Sheet.SETTINGS)
        val keys = PhotoKeys(model)
        assertTrue(keys.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_FOCUS)))
        settle()
        assertNull(state.sheet)
        assertEquals(1, engine.focused.size)
        assertTrue(keys.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA)))
        assertTrue(keys.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA)))
        assertTrue(keys.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_FOCUS)))
        elapse(1_000)
        assertEquals(1, photos.saved.size)
        assertNull("le focus du premier cran s'en va avec lui", state.mark)
        assertFalse(keys.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
    }

    @Test
    fun `la position demande l'accord d'Android au moment où on l'active`() = onBench {
        open().model.position(true)
        settle()
        assertEquals(listOf<Effect>(Effect.AskLocation), effects)
        assertFalse(state.settings.position)
        model.locationAnswered(granted = false)
        assertEquals(NoteKind.LOCATION_REFUSED, state.note?.kind)
        places.allowed = true
        model.position(true)
        settle()
        assertTrue(state.settings.position)
        model.shutter.press()
        settle()
        assertEquals(50.85, engine.requests.single().place!!.latitude, 0.0)
        model.position(false)
        settle()
        model.shutter.press()
        settle()
        assertNull(engine.requests.last().place)
    }

    @Test
    fun `une sauvegarde revient sans toucher à ce qui est propre au téléphone`() = onBench(WELCOMED.copy(grid = Grid.GOLDEN, position = true)) {
        open().model.saveSettings(file)
        settle()
        assertEquals(NoteKind.SETTINGS_SAVED, state.note?.kind)
        model.resetSettings()
        settle()
        assertEquals(Grid.NONE, state.settings.grid)
        assertTrue("l'accueil ne revient pas", state.settings.memory.welcomed)
        model.loadSettings(file)
        settle()
        assertEquals(Grid.GOLDEN, state.settings.grid)
        assertFalse("la position redemande l'accord ici", state.settings.position)
        assertEquals(Grid.GOLDEN, settings.settings.value.grid)
    }

    @Test
    fun `un mauvais fichier ou un dossier interdit se dit clairement`() = onBench {
        open().model.loadSettings(file)
        settle()
        assertEquals(NoteKind.SETTINGS_UNREADABLE, state.note?.kind)
        files.writable = false
        model.notes.clear()
        model.saveSettings(file)
        settle()
        assertEquals(NoteKind.SETTINGS_FAILED, state.note?.kind)
    }

    @Test
    fun `les rapports de crash attendent l'accord`() = onBench {
        open()
        assertEquals(false, crashReports.allowed)
        model.change { copy(crashReports = true) }
        settle()
        assertEquals(true, crashReports.allowed)
    }

    @Test
    fun `le bandeau et les raccourcis se composent`() = onBench {
        open().model.strip(StripItem.BATTERY)
        model.strip(StripItem.POSITION)
        model.pin(Extra.LENS)
        settle()
        assertEquals(setOf(StripItem.PHOTOS, StripItem.POSITION), settings.settings.value.strip)
        assertEquals(setOf(Extra.LENS), settings.settings.value.pinned)
        model.pin(Extra.LENS)
        settle()
        assertEquals(emptySet<Extra>(), settings.settings.value.pinned)
    }

    @Test
    fun `un réglage ouvert se referme en y retouchant, ou par la croix`() = onBench {
        open().model.toggle(Panel.FLASH)
        assertEquals(Panel.FLASH, state.panel)
        model.toggle(Panel.TIMER)
        assertEquals(Panel.TIMER, state.panel)
        model.toggle(Panel.TIMER)
        assertNull(state.panel)
        model.open(Panel.FORMAT)
        model.closePanel()
        assertNull(state.panel)
        model.open(Sheet.MORE)
        model.closeSheet()
        model.showTips()
        assertEquals(Stage.TIPS, state.stage)
    }

    @Test
    fun `un conseil n'est donné qu'une fois, un message grave passe devant`() = onBench {
        open().model.notes.advise(Note(NoteKind.TOO_CLOSE))
        model.notes.expire(state.note!!)
        model.notes.advise(Note(NoteKind.TOO_CLOSE))
        assertNull(state.note)
        model.notes.show(Note(NoteKind.FULL))
        model.notes.show(Note(NoteKind.BURST_DONE))
        assertEquals(NoteKind.FULL, state.note?.kind)
        assertEquals(Hand.RIGHT, state.settings.hand)
    }

    @Test
    fun `un téléphone chaud assemble moins d'images, et le dit une fois`() = onBench {
        open()
        phone.phone.value = phone.phone.value.copy(hot = true)
        settle()
        assertEquals(NoteKind.HOT, state.note?.kind)
        model.shutter.press()
        elapse(1_000)
        assertEquals(4, engine.requests.last().most)
        model.notes.expire(state.note!!)
        phone.phone.value = phone.phone.value.copy(hot = false)
        settle()
        model.shutter.press()
        elapse(1_000)
        assertEquals("refroidi, il reprend comme avant", Int.MAX_VALUE, engine.requests.last().most)
        phone.phone.value = phone.phone.value.copy(hot = true)
        settle()
        assertNull(state.note)
    }

    @Test
    fun `quitter l'app pendant le traitement la garde en vie jusqu'à la dernière photo`() = onBench {
        engine.developing = 2_000
        open()
        repeat(2) {
            model.shutter.press()
            elapse(500)
        }
        model.stopped()
        settle()
        assertEquals(listOf(2), backstage.told)
        elapse(3_000)
        assertEquals("chacune de moins, puis plus rien à attendre", listOf(2, 1, 0), backstage.told)
        assertEquals(2, photos.saved.size)
    }
}

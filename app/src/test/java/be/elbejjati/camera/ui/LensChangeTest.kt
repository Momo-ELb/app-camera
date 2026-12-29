package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.Sharpness
import be.elbejjati.camera.engine.Trouble
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.ZoomScale
import be.elbejjati.camera.support.APART_CAMERA
import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.FRONT_CAMERA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Quand l'app ouvre elle-même l'objectif qu'il faut : le bon, une seule fois, et sans jamais montrer de trou. */
@RunWith(AndroidJUnit4::class)
class LensChangeTest {
    private val apart = Cameras(APART_CAMERA, FRONT_CAMERA)
    private val scale = ZoomScale(APART_CAMERA.focals, APART_CAMERA.lenses)

    private fun Bench.touch(mm: Float) = model.zoom.touch(scale.position(mm))

    private fun Bench.drag(vararg factors: Float) {
        model.zoom.dragStart()
        factors.forEach {
            model.zoom.pinch(it)
            elapse(16)
        }
    }

    private fun Bench.opened(id: String, zoom: Float) {
        assertEquals("${engine.visited}", id, engine.aim?.camera?.id)
        assertEquals("les réglages vont à la même caméra", id, engine.controls.camera)
        assertEquals(zoom, engine.controls.zoom, 0.001f)
    }

    @Test
    fun `à l'ouverture, l'app prend le principal`() = onBench(cameras = apart) {
        open()
        opened("2", zoom = 1f)
        assertEquals(LensRole.MAIN, state.zoom.lens?.role)
    }

    @Test
    fun `étant donné une focale touchée, quand un autre objectif la donne, alors il s'ouvre aussitôt et sans détour`() = onBench(cameras = apart) {
        open()
        touch(70f)
        settle()
        assertEquals("avant la fin du mouvement", "3", engine.aim?.camera?.id)
        elapse(700)
        opened("3", zoom = 1f)
        touch(16f)
        elapse(700)
        opened("4", zoom = 1f)
        assertEquals("jamais le principal au passage", listOf("2", "3", "4"), engine.visited)
    }

    @Test
    fun `le mouvement dure le temps qu'un autre objectif s'ouvre, et va plus vite quand il n'y a rien à ouvrir`() = onBench(cameras = apart) {
        open()
        touch(35f)
        elapse(200)
        assertEquals(35f, state.zoom.mm, 0f)
        touch(70f)
        elapse(400)
        assertTrue("${state.zoom.mm}", state.zoom.mm in 50f..69f)
        elapse(300)
        assertEquals(70f, state.zoom.mm, 0f)
    }

    @Test
    fun `étant donné un zoom qui suit le doigt, alors l'objectif en place recadre, et change quand le doigt s'arrête`() = onBench(cameras = apart) {
        open()
        drag(*FloatArray(20) { 1.08f })
        opened("2", zoom = state.zoom.mm / 24)
        assertTrue("${state.zoom.mm}", state.zoom.mm > 100f)
        elapse(200)
        assertEquals("il peut encore bouger", listOf("2"), engine.visited)
        elapse(200)
        opened("3", zoom = state.zoom.mm / 70)
    }

    @Test
    fun `étant donné un cadrage que l'objectif en place ne montre pas, alors le suivant s'ouvre sans attendre`() = onBench(cameras = apart) {
        open()
        drag(0.8f)
        opened("4", zoom = 19.2f / 16)
        elapse(500)
        drag(2f, 2f, 1.5f)
        assertEquals("115 mm : trop loin pour l'ultra grand-angle", "3", engine.aim?.camera?.id)
        assertEquals(listOf("2", "4", "3"), engine.visited)
    }

    @Test
    fun `étant donné une caméra qui s'ouvre, quand le doigt repart, alors elle finit de s'ouvrir`() = onBench(cameras = apart) {
        open()
        engine.mute = true
        drag(0.8f, 1.6f)
        assertEquals(listOf("2", "4"), engine.visited)
        elapse(500)
        assertEquals("le doigt s'est arrêté chez le principal", listOf("2", "4", "2"), engine.visited)
    }

    @Test
    fun `étant donné un doigt qui interrompt le mouvement, alors l'objectif suit la focale où il s'arrête`() = onBench(cameras = apart) {
        open()
        touch(70f)
        elapse(20)
        model.zoom.dragStart()
        assertTrue("${state.zoom.mm}", state.zoom.mm < 60f)
        elapse(500)
        opened("2", zoom = state.zoom.mm / 24)
    }

    @Test
    fun `étant donné un changement d'objectif, alors la dernière image reste jusqu'à celle du suivant`() = onBench(cameras = apart) {
        open()
        engine.mute = true
        touch(70f)
        elapse(500)
        assertFalse(state.live)
        assertTrue(state.pictured)
        assertEquals("ce que montre cette image", 24f, state.zoom.left)
        assertFalse("rien à garder en mémoire pour l'instant", engine.controls.ready)
        engine.state.value = CameraState(camera = "2", live = true, lens = "2")
        settle()
        assertFalse("une image en retard vient encore du précédent", state.live)
        touch(24f)
        elapse(500)
        touch(16f)
        elapse(500)
        assertEquals("c'est toujours la même image", 24f, state.zoom.left)
        engine.mute = false
        engine.start()
        settle()
        assertTrue(state.live && engine.controls.ready)
        assertNull(state.zoom.left)
        assertNull(state.note)
    }

    @Test
    fun `étant donné un aller-retour plus rapide que la caméra, alors elle n'a pas bougé et son image compte toujours`() = onBench(cameras = apart) {
        open()
        engine.late = true
        touch(70f)
        settle()
        assertFalse(state.live)
        touch(24f)
        settle()
        assertTrue(state.live)
        assertNull(state.zoom.left)
    }

    @Test
    fun `étant donné un objectif qui n'arrive pas, alors l'image figée s'efface et l'app le dit`() = onBench(cameras = apart) {
        open()
        engine.mute = true
        touch(70f)
        elapse(2_900)
        assertTrue(state.pictured)
        elapse(200)
        assertFalse("elle ferait croire que tout va bien", state.pictured)
        assertEquals(NoteKind.CAMERA_SLOW, state.note?.kind)
    }

    @Test
    fun `une panne ou une app quittée n'attendent pas pour effacer l'image`() = onBench(cameras = apart) {
        open()
        engine.mute = true
        touch(70f)
        elapse(500)
        engine.state.value = CameraState(trouble = Trouble.FAILED)
        settle()
        assertFalse(state.pictured)
        engine.mute = false
        engine.start()
        settle()
        engine.mute = true
        touch(24f)
        elapse(500)
        assertTrue(state.pictured)
        model.stopped()
        assertFalse(state.pictured)
    }

    @Test
    fun `une rafale garde son objectif jusqu'au bout`() = onBench(cameras = apart) {
        open()
        drag(4f)
        model.shutter.slide(BurstSpeed.SLOW)
        elapse(1_000)
        assertEquals(listOf("2"), engine.visited)
        model.shutter.release()
        settle()
        assertEquals(listOf("2", "3"), engine.visited)
    }

    @Test
    fun `une série de photos continue pendant qu'un objectif s'ouvre`() = onBench(cameras = apart) {
        open().model.timer(Timer(seconds = 2, photos = 3))
        model.shutter.press()
        elapse(2_100)
        engine.mute = true
        touch(70f)
        elapse(2_000)
        assertEquals(3, engine.requests.size)
    }

    @Test
    fun `la macro ouvre l'ultra grand-angle au même cadrage, attend qu'il soit au point, puis rend la main`() = onBench(cameras = apart) {
        fun says(state: CameraState) {
            engine.state.value = state
            elapse(600)
            engine.state.value = state.copy(brightness = 9f)
            settle()
        }
        open()
        says(CameraState("2", live = true, lens = "2", distance = 10f, focus = Sharpness.SEARCHING, brightness = 8f))
        assertTrue(state.zoom.macro)
        opened("4", zoom = 1.5f)
        assertEquals(24f, state.zoom.mm, 0f)
        says(CameraState("4", live = true, lens = "4", distance = 0f, focus = Sharpness.SEARCHING, brightness = 8f))
        assertTrue("il cherche encore : cette distance ne veut rien dire", state.zoom.macro)
        says(CameraState("4", live = true, lens = "4", distance = 2f, focus = Sharpness.SHARP, brightness = 8f))
        assertFalse(state.zoom.macro)
        opened("2", zoom = 1f)
    }

    @Test
    fun `imposer l'objectif déjà ouvert n'arrête pas l'image`() = onBench(cameras = apart) {
        open().model.zoom.toggleLens()
        settle()
        assertTrue(state.live)
        assertEquals(LensRole.MAIN, state.zoom.forced?.role)
        drag(4f)
        elapse(500)
        assertEquals("imposé, il recadre au lieu de céder la place", listOf("2"), engine.visited)
        model.zoom.toggleLens()
        settle()
        assertEquals(listOf("2", "3"), engine.visited)
    }

    @Test
    fun `changer d'objectif rend le focus à l'automatique`() = onBench(cameras = apart) {
        open().model.focus.hold(SensorPoint(0.3f, 0.6f))
        elapse(1_000)
        touch(70f)
        elapse(500)
        assertNull(state.mark)
        assertFalse(engine.controls.lockExposure)
    }

    @Test
    fun `revenir du selfie retrouve l'objectif et le cadrage`() = onBench(cameras = apart) {
        open()
        touch(140f)
        elapse(700)
        model.flip()
        settle()
        model.flip()
        settle()
        opened("3", zoom = 2f)
        assertEquals(listOf("2", "3", "1", "3"), engine.visited)
    }

    @Test
    fun `quand la caméra combinée ne suit pas, l'app ouvre ses objectifs un par un, sans perdre le cadrage`() = onBench {
        open()
        model.zoom.touch(ZoomScale(BACK_CAMERA.focals, BACK_CAMERA.lenses).position(140f))
        elapse(400)
        opened("0", zoom = 6.0024f)
        engine.cameras.value = apart
        settle()
        opened("3", zoom = 2f)
        assertEquals(140f, state.zoom.mm, 0f)
        assertTrue(state.live)
        engine.cameras.value = Cameras(BACK_CAMERA, FRONT_CAMERA)
        settle()
        opened("0", zoom = 6.0024f)
        assertNull("elle choisit elle-même", state.zoom.part)
    }

    @Test
    fun `en selfie, ce qui change pour l'arrière attend le retour`() = onBench {
        open().model.flip()
        settle()
        engine.cameras.value = apart
        settle()
        opened("1", zoom = 1f)
        model.flip()
        settle()
        opened("2", zoom = 1f)
        assertEquals(listOf("0", "1", "2"), engine.visited)
    }
}

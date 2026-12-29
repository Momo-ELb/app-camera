package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.engine.Scene
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.support.FakeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Le mode Auto vu de l'écran : ce que la scène demande arrive à la caméra, et rien ne travaille pour rien. */
@RunWith(AndroidJUnit4::class)
class AutoSceneTest {
    private val running = Sight(scene = Scene(shutterNs = 4_000_000))

    @Test
    fun `un sujet qui bouge raccourcit la pose, puis la rend au téléphone`() = onBench {
        open()
        assertNull(engine.controls.shutterNs)
        engine.sight.value = running
        settle()
        assertEquals(4_000_000L, engine.controls.shutterNs)
        engine.sight.value = Sight()
        settle()
        assertNull(engine.controls.shutterNs)
    }

    @Test
    fun `une exposition verrouillée ne bouge plus, même si le sujet s'agite`() = onBench {
        open().model.focus.hold(SensorPoint(0.5f, 0.5f))
        elapse(2_000)
        engine.sight.value = running
        settle()
        assertTrue(state.mark?.locks?.exposure == true)
        assertNull(engine.controls.shutterNs)
    }

    @Test
    fun `les images RAW ne sont gardées que quand on peut photographier`() = onBench {
        open()
        assertTrue("le viseur est prêt", engine.controls.ready)
        assertTrue("et l'app lit la scène", engine.lookout.scene)
        model.open(Sheet.SETTINGS)
        settle()
        assertFalse("les réglages cachent le viseur", engine.controls.ready)
        model.closeSheet()
        settle()
        assertTrue(engine.controls.ready)
        model.shutter.slide(BurstSpeed.SLOW)
        settle()
        assertFalse("la rafale a ses propres images", engine.controls.ready)
        assertFalse(engine.lookout.scene)
        model.shutter.release()
        elapse(1_000)
        assertTrue(engine.controls.ready)
    }

    @Test
    fun `la photo part en Auto, celle de Google Lens aussi - elles attendent déjà en mémoire`() = onBench {
        open().model.shutter.press()
        elapse(FakeEngine.PHOTO_MS)
        assertEquals(Recipe(HdrLevel.AUTO), engine.requests.single().recipe)
        model.lens.open()
        elapse(FakeEngine.PHOTO_MS)
        assertEquals(Recipe(), engine.requests.last().recipe)
    }
}

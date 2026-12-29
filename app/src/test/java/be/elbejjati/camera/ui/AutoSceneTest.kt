package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.engine.Scene
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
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

    @Test
    fun `une scène contrastée annonce le HDR, et un toucher le refuse pour elle seule`() = onBench {
        open()
        assertEquals(emptyList<Help>(), state.helps)
        engine.sight.value = Sight(scene = Scene(contrast = true))
        settle()
        assertEquals(listOf(Help.HDR), state.helps)
        model.toggle(Help.HDR)
        model.shutter.press()
        elapse(1_000)
        assertEquals(HdrLevel.OFF, engine.requests.last().recipe?.hdr)
        engine.sight.value = Sight()
        elapse(1_000)
        engine.sight.value = Sight(scene = Scene(contrast = true))
        settle()
        assertTrue("la même scène, un instant plus tard", Help.HDR in state.refused)
        engine.sight.value = Sight()
        elapse(3_100)
        assertEquals("une autre scène : le refus s'oublie", emptySet<Help>(), state.refused)
        assertEquals(HdrLevel.AUTO, state.recipe.hdr)
    }

    @Test
    fun `refuser le mouvement rend la pose au téléphone`() = onBench {
        open()
        engine.sight.value = running
        settle()
        assertEquals(listOf(Help.MOTION), state.helps)
        model.toggle(Help.MOTION)
        settle()
        assertNull(engine.controls.shutterNs)
        model.toggle(Help.MOTION)
        settle()
        assertEquals(4_000_000L, engine.controls.shutterNs)
    }

    @Test
    fun `sans images RAW ou HDR coupé dans les réglages, la pastille ne promet rien`() = onBench(WELCOMED.copy(hdr = HdrLevel.OFF)) {
        open()
        engine.sight.value = Sight(scene = Scene(contrast = true))
        settle()
        assertEquals("coupé dans les réglages", emptyList<Help>(), state.helps)
        model.change { copy(hdr = HdrLevel.STRONG, rendering = Rendering.CONTRASTED) }
        settle()
        assertEquals(listOf(Help.HDR), state.helps)
        assertEquals(Recipe(HdrLevel.STRONG, Rendering.CONTRASTED), state.recipe)
        engine.state.value = engine.state.value.copy(raw = false)
        settle()
        assertEquals("le téléphone fait alors les photos lui-même", emptyList<Help>(), state.helps)
    }
}

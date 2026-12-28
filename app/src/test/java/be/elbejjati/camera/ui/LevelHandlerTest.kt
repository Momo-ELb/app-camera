package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.LevelSignal
import be.elbejjati.camera.model.Tilt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Le niveau : ce qu'il montre, son signal et son calibrage. */
@RunWith(AndroidJUnit4::class)
class LevelHandlerTest {
    private fun Bench.lean(degrees: Double) {
        motion.lean(degrees)
        settle()
    }

    private fun Bench.horizon() = runBlocking { model.level.tilt(windowRotation = 0).first() as Tilt.Horizon }

    private fun Bench.signals(cue: Cue) = feedback.cues.count { it == cue }

    @Test
    fun `le niveau suit le téléphone`() = onBench {
        assertEquals(0f, horizon().degrees, 0.01f)
        lean(4.0)
        assertEquals(-4f, horizon().degrees, 0.01f)
    }

    @Test
    fun `le téléphone vibre en arrivant droit, une seule fois`() = onBench(WELCOMED.copy(levelSignal = LevelSignal.VIBRATION)) {
        lean(5.0)
        open().watch(model.level.tilt(windowRotation = 0))
        assertEquals("il penche encore", 0, signals(Cue.LEVEL_BUZZ))
        for (degrees in listOf(0.2, 0.9, 0.1)) lean(degrees)
        assertEquals(1, signals(Cue.LEVEL_BUZZ))
        lean(5.0)
        model.shutter.slide(BurstSpeed.SLOW)
        lean(0.0)
        assertEquals("pas pendant une rafale", 1, signals(Cue.LEVEL_BUZZ))
    }

    @Test
    fun `sans signal choisi, le niveau reste muet, et le choisir le fait entendre`() = onBench {
        lean(5.0)
        open().watch(model.level.tilt(windowRotation = 0))
        lean(0.0)
        assertEquals(0, signals(Cue.LEVEL_BUZZ) + signals(Cue.LEVEL_TONE))
        model.level.choose(LevelSignal.SOUND)
        settle()
        assertEquals("un exemple tout de suite", 1, signals(Cue.LEVEL_TONE))
        assertEquals(LevelSignal.SOUND, settings.settings.value.levelSignal)
        lean(5.0)
        lean(0.0)
        assertEquals(2, signals(Cue.LEVEL_TONE))
        model.level.choose(LevelSignal.NONE)
        assertEquals(2, signals(Cue.LEVEL_TONE))
    }

    @Test
    fun `posé sur un meuble, le téléphone se calibre, et l'origine se retrouve`() = onBench {
        lean(1.5)
        open().model.level.calibrate()
        settle()
        assertEquals("le doigt vient de partir", NoteKind.LEVEL_WAIT, state.note?.kind)
        elapse(2_000)
        assertEquals(NoteKind.LEVEL_SET, state.note?.kind)
        assertEquals(-1.5f, settings.settings.value.memory.levelZero, 0.01f)
        assertTrue(horizon().aligned)
        model.resetSettings()
        settle()
        assertTrue("une remise à zéro n'efface pas le calibrage", horizon().aligned)
        model.level.forget()
        settle()
        assertEquals(-1.5f, horizon().degrees, 0.01f)
    }

    @Test
    fun `trop penché, le calibrage est refusé et l'ancien reste`() = onBench(WELCOMED.copy(memory = WELCOMED.memory.copy(levelZero = 0.7f))) {
        lean(9.0)
        open().model.level.calibrate()
        elapse(2_000)
        assertEquals(NoteKind.LEVEL_FAILED, state.note?.kind)
        assertEquals(0.7f, settings.settings.value.memory.levelZero)
    }
}

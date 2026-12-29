package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsJsonTest {
    private val changed = Settings(
        grid = Grid.GOLDEN, level = false, levelSignal = LevelSignal.SOUND, hand = Hand.LEFT, rotationLocked = true, strip = setOf(StripItem.POSITION, StripItem.FORMAT),
        hdr = HdrLevel.STRONG, rendering = Rendering.CONTRASTED, tap = TapAction.FOCUS_AND_SHOOT, faces = false, macro = false, codes = false, selfieLight = SelfieLight.WARM,
        volumeKeys = VolumeKeys.EXPOSURE, zoomSpeed = ZoomSpeed.FAST, sounds = Sounds.ALL, vibrations = false, storage = Storage.CARD,
        naming = Naming.NUMBER, position = true, sleep = SleepDelay.NEVER, crashReports = true, format = Format.SQUARE,
        flash = Flash.ON, selfieFlash = Flash.OFF, pinned = setOf(Extra.LENS),
        memory = Memory(welcomed = true, nextNumber = 42, photoBytes = 3, levelZero = -1.25f),
    )

    @Test
    fun `tous les réglages survivent à l'aller-retour`() {
        assertEquals(changed, SettingsJson.read(SettingsJson.write(changed)))
        assertEquals(Settings(), SettingsJson.read(SettingsJson.write(Settings())))
    }

    @Test
    fun `une sauvegarde ne contient que les choix de l'utilisateur`() {
        val backup = SettingsJson.write(changed, withMemory = false)
        assertFalse("nextNumber" in backup)
        assertFalse("le zéro du niveau est propre à ce téléphone", "levelZero" in backup)
        assertEquals(changed.copy(memory = Memory()), SettingsJson.read(backup))
    }

    @Test
    fun `une valeur inconnue garde celle d'origine, les autres sont lues`() {
        val read = SettingsJson.read("""{"version":9,"grid":"HEXAGONS","level":"peut-être","hand":"LEFT","strip":["BATTERY","MOON"],"nextNumber":-4}""")
        assertEquals(Settings(hand = Hand.LEFT, strip = setOf(StripItem.BATTERY)), read)
    }

    @Test
    fun `la lampe ne se rallume pas toute seule`() {
        assertEquals(Flash.OFF, SettingsJson.read("""{"version":1,"flash":"TORCH_HIGH"}""")?.flash)
    }

    @Test
    fun `un autre fichier est refusé`() {
        assertNull(SettingsJson.read("bonjour"))
        assertNull(SettingsJson.read("""{"nom":"liste de courses"}"""))
        assertNull(SettingsJson.read("[1,2]"))
    }

    @Test
    fun `la remise à zéro garde ce que l'app a appris`() {
        assertEquals(Settings(memory = changed.memory), changed.reset())
    }
}

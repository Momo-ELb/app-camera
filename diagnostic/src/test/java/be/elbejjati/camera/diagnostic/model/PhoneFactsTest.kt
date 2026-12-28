package be.elbejjati.camera.diagnostic.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Objectifs, commandes privées et touche photo. */
class PhoneFactsTest {
    @Test
    fun `les objectifs du Xperia sont reconnus par leur focale`() {
        val lenses = Lenses.assign(
            listOf(
                camera("0", logical = true, focal = 6.0),
                camera("1", front = true, focal = 3.0),
                camera("2", focal = 5.7),
                camera("3", focal = 16.5),
                camera("4", focal = 3.7),
            ),
        ).associate { it.id to it.role }
        assertEquals(
            mapOf("0" to LensRole.LOGICAL, "1" to LensRole.FRONT, "2" to LensRole.MAIN, "3" to LensRole.TELE, "4" to LensRole.ULTRA_WIDE),
            lenses,
        )
    }

    @Test
    fun `sans caméra arrière séparée, la caméra logique devient l'objectif principal`() {
        val lenses = Lenses.assign(listOf(camera("0", logical = true, focal = 5.0), camera("1", front = true, focal = 3.0)))
        assertEquals(LensRole.MAIN, lenses.first().role)
    }

    @Test
    fun `un objectif qu'une app ne peut pas ouvrir n'est jamais l'objectif principal`() {
        val lenses = Lenses.assign(listOf(camera("0", logical = true, focal = 5.7), camera("2", focal = 5.7).copy(listed = false)))
        assertEquals(listOf(LensRole.MAIN, LensRole.OTHER), lenses.map { it.role })
        assertEquals(listOf(true, false), lenses.map { it.listed })
    }

    @Test
    fun `une focale inconnue ne fait pas échouer le classement`() {
        val lenses = Lenses.assign(listOf(camera("0", focal = 5.7), camera("9", focal = null)))
        assertEquals(LensRole.OTHER, lenses.last().role)
        assertNull(lenses.last().focal35)
    }

    @Test
    fun `seules les commandes privées sont essayées, celles du fabricant d'abord`() {
        val names = listOf("android.control.aeMode", "org.chip.sharpness", "com.maker.zoom", "com.maker.hdr", "com.maker.hdr")
        assertEquals(listOf("com.maker.hdr", "com.maker.zoom", "org.chip.sharpness"), VendorCommands.select(names, maker = "com.maker."))
    }

    @Test
    fun `les réglages d'usine ne sont jamais touchés`() {
        assertTrue(VendorCommands.isUntouched("com.maker.calibration.mode"))
        assertTrue(VendorCommands.isUntouched("org.chip.TuningMode"))
        assertFalse(VendorCommands.isUntouched("com.maker.hdr"))
    }

    @Test
    fun `une commande est essayée avec d'autres valeurs que l'actuelle`() {
        fun trials(type: VendorType, vararg usual: Double) = VendorCommands.trials(VendorCommand("x", type, usual.toList().ifEmpty { null }))
        assertEquals(listOf(listOf(1.0), listOf(2.0)), trials(VendorType.INT, 0.0))
        assertEquals(listOf(listOf(2.0), listOf(0.0)), trials(VendorType.INT, 1.0))
        assertEquals(listOf(listOf(1.0)), trials(VendorType.BYTE))
        assertEquals(listOf(listOf(1.0), listOf(0.5)), trials(VendorType.FLOAT, 2.0))
        assertEquals(2, trials(VendorType.LONG).size)
    }

    @Test
    fun `une liste garde sa longueur`() {
        val command = VendorCommand("x", VendorType.INT, usual = listOf(0.0, 5.0, 9.0))
        assertEquals(listOf(listOf(1.0, 5.0, 9.0)), VendorCommands.trials(command))
    }

    @Test
    fun `l'état d'une commande va du plus fermé au plus ouvert`() {
        fun state(tested: Boolean = true, accepted: Boolean = true, echoed: Boolean = false, changed: Boolean = false) =
            VendorCommands.stateOf(tested, accepted, echoed, changed)
        assertEquals(CommandState.LISTED, state(tested = false))
        assertEquals(CommandState.REFUSED, state(accepted = false))
        assertEquals(CommandState.IGNORED, state())
        assertEquals(CommandState.ECHOED, state(echoed = true))
        assertEquals(CommandState.EFFECTIVE, state(echoed = false, changed = true))
    }

    @Test
    fun `la touche photo donne ses deux crans et leur écart`() {
        val key = ShutterKey.of(listOf(press(80, 100), press(27, 420), press(27, 500, down = false)))
        assertTrue(key.complete)
        assertEquals(320L, key.halfToFullMs)
    }

    @Test
    fun `un appui direct ne compte pas pour deux crans`() {
        val key = ShutterKey.of(listOf(press(27, 100), press(24, 200)))
        assertFalse(key.half)
        assertTrue(key.full)
        assertNull(key.halfToFullMs)
        assertEquals(2, listOf(press(27, 100), press(24, 200)).toJson().objects("presses").size)
    }

    private fun press(code: Int, at: Long, down: Boolean = true) = KeyPress(code, scanCode = code + 500, down, repeat = 0, timeMs = at)

    private fun camera(id: String, focal: Double?, front: Boolean = false, logical: Boolean = false) =
        CameraFacts(id, front, logical, focal, sensorWidthMm = 8.2, sensorHeightMm = 6.1)
}

package be.elbejjati.camera.diagnostic.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
    fun `une focale inconnue ne fait pas échouer le classement`() {
        val lenses = Lenses.assign(listOf(camera("0", focal = 5.7), camera("9", focal = null)))
        assertEquals(LensRole.OTHER, lenses.last().role)
        assertNull(lenses.last().focal35)
    }

    @Test
    fun `la table contient les 98 commandes, sans doublon`() {
        val names = SonyCommands.all.map { it.name }
        assertEquals(98, names.size)
        assertEquals(98, names.toSet().size)
        assertTrue(names.none { it.startsWith(SonyCommands.PREFIX) })
    }

    @Test
    fun `chaque commande d'accompagnement existe dans la table`() {
        val names = SonyCommands.all.map { it.name }.toSet()
        val companions = SonyCommands.all.flatMap { it.companions.keys }
        assertTrue(companions.isNotEmpty())
        assertEquals(emptyList<String>(), companions.filterNot { it in names })
    }

    @Test
    fun `une ligne de la table est lue avec ses valeurs et ses accompagnements`() {
        val command = SonyCommands.parse("sensor.exposureTimeHint long 2000000|4000000 +control.aeMode=9")
        assertEquals(SonyType.LONG, command.type)
        assertEquals(listOf(2e6, 4e6), command.trials.map { (it as SonyValue.Numbers).values.single() })
        assertEquals(mapOf("control.aeMode" to SonyValue.Numbers(listOf(9.0))), command.companions)
    }

    @Test
    fun `les commandes de calibration et de profondeur ne sont jamais envoyées`() {
        val untouched = SonyCommands.all.filter { it.name.startsWith("calibration.") || it.name.startsWith("depth.") }
        assertEquals(8, untouched.size)
        assertTrue(untouched.all { it.trials.isEmpty() })
        assertThrows(IllegalArgumentException::class.java) { SonyCommands.parse("control.aeMode int") }
    }

    @Test
    fun `l'état d'une commande va du plus fermé au plus ouvert`() {
        fun state(declared: Boolean = true, tested: Boolean = true, accepted: Boolean = true, echoed: Boolean = false, changed: Boolean = false) =
            SonyCommands.stateOf(declared, tested, accepted, echoed, changed)
        assertEquals(CommandState.ABSENT, state(declared = false, tested = false))
        assertEquals(CommandState.LISTED, state(tested = false))
        assertEquals(CommandState.ABSENT, state(declared = false, accepted = false))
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

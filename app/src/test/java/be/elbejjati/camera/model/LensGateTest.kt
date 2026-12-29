package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce qui évite au Xperia de se figer : jamais d'image entière en route quand l'objectif change. */
class LensGateTest {
    private val gate = LensGate(listOf(1f, 3f))

    /** L'écran veut ce zoom, et la caméra le montre pendant [images] images. */
    private fun rest(zoom: Float, lens: String, images: Int = 10) {
        gate.ask(gate.toward(zoom))
        repeat(images) { gate.seen(gate.zoom, lens, gate.round) }
    }

    @Test
    fun `une image entière attend que le zoom soit posé`() {
        assertFalse("rien n'est encore arrivé", gate.open)
        rest(1f, "2")
        assertTrue(gate.open)
        gate.ask(gate.toward(1.2f))
        assertFalse(gate.open)
        repeat(20) { gate.seen(1f, "2", gate.round) }
        assertFalse("ces images montrent encore l'ancien zoom", gate.open)
        rest(1.2f, "2")
        assertTrue(gate.open)
        gate.seen(1.2f, "4", gate.round)
        assertFalse("la caméra a changé d'objectif d'elle-même", gate.open)
    }

    @Test
    fun `après un aller-retour, les images d'avant ne comptent pas, même au même zoom`() {
        rest(1f, "2")
        val before = gate.round
        gate.ask(3.5f)
        gate.ask(1f)
        repeat(20) { gate.seen(1f, "2", before) }
        assertFalse("l'autre objectif est encore à venir", gate.open)
        rest(1f, "2")
        assertTrue(gate.open)
    }

    @Test
    fun `étant donné une image entière en route, alors le zoom s'arrête au bord de l'objectif, puis passe`() {
        rest(1f, "2")
        gate.busy = true
        assertEquals("dans le même objectif, rien ne le retient", 2f, gate.toward(2f), 0f)
        gate.ask(gate.toward(5f))
        assertEquals(2.91f, gate.zoom, 0.001f)
        assertEquals(1f, gate.toward(0.7f), 0f)
        gate.busy = false
        assertEquals(5f, gate.toward(5f), 0f)
        rest(5f, "3")
        gate.busy = true
        assertEquals("et dans l'autre sens", 3f, gate.toward(2f), 0f)
    }

    @Test
    fun `un zoom déjà posé tout près du bord ne recule pas`() {
        rest(2.95f, "2")
        gate.busy = true
        assertEquals(2.95f, gate.toward(2.95f), 0f)
        assertEquals(2.95f, gate.toward(4f), 0f)
        rest(0.7f, "4")
        gate.busy = false
        rest(0.99f, "4")
        gate.busy = true
        assertEquals(0.99f, gate.toward(1f), 0f)
    }

    @Test
    fun `un objectif seul ne retient rien`() {
        val alone = LensGate(emptyList())
        assertTrue(alone.open)
        alone.busy = true
        assertEquals(6f, alone.toward(6f), 0f)
    }
}

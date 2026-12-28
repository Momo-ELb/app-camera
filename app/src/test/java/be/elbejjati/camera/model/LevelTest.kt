package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevelTest {
    private val g = 9.81f

    /** Gravité d'un téléphone tenu face à soi, tourné de [degrees] dans le sens des aiguilles d'une montre. */
    private fun gravity(degrees: Double): Gravity {
        val angle = Math.toRadians(degrees)
        return Gravity((-g * sin(angle)).toFloat(), (g * cos(angle)).toFloat(), 0.5f)
    }

    private fun turned(degrees: Double, window: Int, zero: Float = 0f): Tilt? = Tilt.of(gravity(degrees), window, zero)

    private fun flat(x: Float, y: Float, window: Int = 0) = Tilt.of(Gravity(x, y, g), window) as Tilt.Flat

    @Test
    fun `droit, l'horizon est droit dans les quatre sens`() {
        for ((phone, window) in listOf(0.0 to 0, -90.0 to 90, 180.0 to 180, 90.0 to 270)) {
            val tilt = turned(phone, window) as Tilt.Horizon
            assertEquals("fenêtre $window", 0f, tilt.degrees, 0.01f)
            assertTrue(tilt.aligned)
        }
    }

    @Test
    fun `quand le téléphone penche à droite, l'horizon penche à gauche`() {
        val tilt = turned(5.0, 0) as Tilt.Horizon
        assertEquals(-5f, tilt.degrees, 0.01f)
        assertFalse(tilt.aligned)
    }

    @Test
    fun `penché exprès, le niveau s'efface`() = assertNull(turned(40.0, 0))

    @Test
    fun `à plat, la bulle monte vers le côté le plus haut`() {
        assertTrue(flat(0.1f, 0.1f).aligned)
        val right = flat(1.2f, 0f)
        assertTrue(right.x > 0.3f)
        assertEquals(0f, right.y, 0.001f)
        val top = flat(0f, 1.2f)
        assertTrue(top.y < -0.3f)
        assertFalse(top.aligned)
    }

    @Test
    fun `à plat, la bulle suit le sens de l'écran`() {
        // Le côté droit du téléphone est le haut d'une fenêtre tournée de 90°.
        assertTrue(flat(1.2f, 0f, window = 90).y < -0.3f)
        assertTrue(flat(1.2f, 0f, window = 180).x < -0.3f)
        assertTrue(flat(1.2f, 0f, window = 270).y > 0.3f)
    }

    @Test
    fun `en chute libre, il n'y a rien à montrer`() = assertNull(Tilt.of(Gravity(0.1f, 0.2f, 0.1f), 0))

    @Test
    fun `le signal part une fois, malgré une main qui tremble`() {
        val straight = Straight()
        val signals = listOf(3.0, 0.5, 0.8, 0.3, 1.0, 0.4, 2.0, 0.2, 40.0, 0.1).map { straight.reached(turned(it, 0)) }
        assertEquals("en arrivant droit, après s'être penché, puis après avoir tourné exprès", listOf(1, 7, 9), signals.indices.filter { signals[it] })
    }

    @Test
    fun `à plat, le signal tient compte des deux axes`() {
        val straight = Straight()
        assertTrue(straight.reached(flat(0.05f, 0.05f)))
        assertFalse("la bulle tremble", straight.reached(flat(0.2f, 0.05f)))
        assertFalse(straight.reached(flat(0.05f, 1f)))
        assertTrue(straight.reached(flat(0f, 0f)))
    }

    @Test
    fun `posé sur n'importe quel côté, le téléphone donne le même zéro`() {
        for (side in listOf(0.0, 90.0, 180.0, -90.0)) {
            val zero = LevelZero.of(List(20) { gravity(side + 1.5 + 0.05 * (it % 3 - 1)) })
            assertNotNull("côté $side", zero)
            assertEquals("côté $side", -1.5f, zero!!, 0.05f)
        }
    }

    @Test
    fun `calibré, le niveau est droit là où le téléphone a été posé, dans tous les sens`() {
        for ((phone, window) in listOf(1.5 to 0, -88.5 to 90, 181.5 to 180, 91.5 to 270)) {
            assertEquals("fenêtre $window", 0f, (turned(phone, window, zero = -1.5f) as Tilt.Horizon).degrees, 0.01f)
        }
    }

    @Test
    fun `mal posé, le téléphone ne se calibre pas`() {
        assertNull("trop penché", LevelZero.of(listOf(gravity(8.0))))
        assertNull("il bouge", LevelZero.of(listOf(gravity(0.0), gravity(2.0))))
        assertNull("à plat", LevelZero.of(listOf(Gravity(0f, 0f, g))))
        assertNull("sans capteur", LevelZero.of(emptyList()))
    }
}

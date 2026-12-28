package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevelTest {
    private val g = 9.81f

    /** Gravité d'un téléphone tenu face à soi, tourné de [degrees] dans le sens des aiguilles d'une montre. */
    private fun turned(degrees: Double, window: Int): Tilt? {
        val angle = Math.toRadians(degrees)
        return Tilt.of((-g * sin(angle)).toFloat(), (g * cos(angle)).toFloat(), 0.5f, window)
    }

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
        val centered = Tilt.of(0.1f, 0.1f, g, 0) as Tilt.Flat
        assertTrue(centered.aligned)
        val right = Tilt.of(1.2f, 0f, g, 0) as Tilt.Flat
        assertTrue(right.x > 0.3f)
        assertEquals(0f, right.y, 0.001f)
        val top = Tilt.of(0f, 1.2f, g, 0) as Tilt.Flat
        assertTrue(top.y < -0.3f)
        assertFalse(top.aligned)
    }

    @Test
    fun `à plat, la bulle suit le sens de l'écran`() {
        // Le côté droit du téléphone est le haut d'une fenêtre tournée de 90°.
        assertTrue((Tilt.of(1.2f, 0f, g, 90) as Tilt.Flat).y < -0.3f)
        assertTrue((Tilt.of(1.2f, 0f, g, 180) as Tilt.Flat).x < -0.3f)
        assertTrue((Tilt.of(1.2f, 0f, g, 270) as Tilt.Flat).y > 0.3f)
    }

    @Test
    fun `en chute libre, il n'y a rien à montrer`() = assertNull(Tilt.of(0.1f, 0.2f, 0.1f, 0))
}

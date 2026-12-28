package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La place de chaque chose, sur le téléphone visé et sur d'autres. */
class ScreenPlanTest {
    private val upright = ScreenPlan.of(412f, 892f, Hand.RIGHT)

    private fun ScreenPlan.areas() = listOf(strip, viewfinder, scale, bar, shutter, modes)

    @Test
    fun `sur le Xperia, le viseur prend toute la largeur et garde son format`() {
        assertEquals(412f, upright.viewfinder.width, 0.1f)
        assertEquals(549.3f, upright.viewfinder.height, 0.1f)
        assertEquals(98f, upright.shutter.height, 0f)
    }

    @Test
    fun `rien ne se chevauche et rien ne sort de l'écran, debout ou couché, à droite ou à gauche`() {
        val screens = listOf(412f to 892f, 411f to 914f, 360f to 640f, 600f to 960f)
        for ((short, long) in screens) for (hand in Hand.entries) for (upright in listOf(true, false)) {
            val width = if (upright) short else long
            val height = if (upright) long else short
            val areas = ScreenPlan.of(width, height, hand).areas()
            val name = "$width × $height, $hand"
            areas.forEach { assertTrue(name, it.left >= 0f && it.top >= 0f && it.right <= width + 0.1f && it.bottom <= height + 0.1f) }
            for (a in areas) for (b in areas) if (a !== b) {
                val apart = a.right <= b.left + 0.01f || b.right <= a.left + 0.01f || a.bottom <= b.top + 0.01f || b.bottom <= a.top + 0.01f
                assertTrue("$name : $a $b", apart)
            }
        }
    }

    @Test
    fun `couché, les commandes sont du côté de la main`() {
        val right = ScreenPlan.of(892f, 412f, Hand.RIGHT)
        val left = ScreenPlan.of(892f, 412f, Hand.LEFT)
        assertTrue(right.shutter.left > right.viewfinder.right)
        assertTrue(left.shutter.right < left.viewfinder.left)
        assertEquals(4f / 3, right.viewfinder.width / right.viewfinder.height, 0.01f)
    }

    @Test
    fun `sur un écran court, le viseur rétrécit au lieu de cacher les commandes`() {
        val short = ScreenPlan.of(360f, 640f, Hand.RIGHT)
        assertTrue(short.viewfinder.width < 360f)
        assertEquals(3f / 4, short.viewfinder.width / short.viewfinder.height, 0.001f)
        assertEquals(98f, short.shutter.height, 0f)
    }
}

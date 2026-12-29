package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ViewCurveTest {
    /** Ce que fait le téléphone : il relie les points par des droites. */
    private fun level(light: Float): Float {
        val points = ViewCurve.points.toList().chunked(2)
        val (from, to) = points.zipWithNext().first { (_, next) -> light <= next[0] }
        return from[1] + (to[1] - from[1]) * (light - from[0]) / (to[0] - from[0])
    }

    @Test
    fun `la courbe va du noir au blanc, sans jamais redescendre`() {
        val points = ViewCurve.points.toList().chunked(2)
        assertEquals(ViewCurve.POINTS, points.size)
        assertEquals(listOf(0f, 0f), points.first())
        assertEquals(listOf(1f, 1f), points.last().map { (it * 1e6f).roundToInt() / 1e6f })
        assertTrue(points.zipWithNext().all { (a, b) -> a[0] < b[0] && a[1] < b[1] })
        assertEquals("le gris moyen est aussi clair que dans une photo", 0.53f, level(0.18f), 0.01f)
        assertEquals("l'ombre a du contraste", 0.155f, level(0.03f), 0.005f)
        assertTrue("la table du téléphone suit : elle a au moins 256 pas", points.zipWithNext().all { (a, b) -> b[0] - a[0] > 1f / 256 })
    }

    @Test
    fun `la lumière se retrouve à partir du niveau que le téléphone a écrit`() {
        for (step in 1..200) {
            val light = step / 200f * (step / 200f)
            val fine = (level(light) * 16 * 255).roundToInt()
            assertEquals(light, ViewCurve.undone[fine], light * 0.002f + 3e-5f)
        }
        assertEquals(0f, ViewCurve.undone.first(), 0f)
        assertEquals("au-delà du blanc, il n'y a que du blanc", 1f, ViewCurve.undone.last(), 1e-6f)
        assertEquals(256 * 16, ViewCurve.undone.size)
        assertTrue(ViewCurve.undone.toList().zipWithNext().all { (a, b) -> a <= b })
    }
}

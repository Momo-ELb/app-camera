package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.math.roundToInt

class ToneCurveTest {
    /** Une courbe comme en font les téléphones : trente-deux points, l'ombre creusée, le milieu éclairci. */
    private val points = FloatArray(64) { index ->
        val light = index / 2 / 31f
        if (index % 2 == 0) light else (light.pow(1.3f) * 1.3f / (light.pow(1.3f) + 0.3f)).pow(1 / 2.2f)
    }
    private val curve = ToneCurve.of(List(3) { points })!!

    /** Ce que fait le téléphone : il relie les points par des droites. */
    private fun level(light: Float): Float {
        val (from, to) = points.toList().chunked(2).zipWithNext().first { (_, next) -> light <= next[0] }
        return from[1] + (to[1] - from[1]) * (light - from[0]) / (to[0] - from[0])
    }

    @Test
    fun `la lumière se retrouve à partir du niveau que le téléphone a écrit`() {
        for (step in 1..200) {
            val light = step / 200f * (step / 200f)
            val fine = (level(light) * 16 * 255).roundToInt()
            assertEquals(light, curve.undone[fine], light * 0.003f + 5e-5f)
        }
        assertEquals(0f, curve.undone.first(), 0f)
        assertEquals("au-delà du blanc, il n'y a que du blanc", 1f, curve.undone.last(), 1e-6f)
        assertEquals(ToneCurve.LEVELS, curve.undone.size)
        assertTrue(curve.undone.toList().zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun `une courbe qui sature ou commence au-dessus du noir se défait aussi`() {
        val short = floatArrayOf(0f, 0.1f, 0.5f, 0.8f, 0.7f, 0.95f, 1f, 0.95f)
        val undone = ToneCurve.of(List(3) { short })!!.undone
        assertEquals("rien n'est plus sombre que le noir annoncé", 0f, undone[0], 0f)
        assertEquals(0.5f, undone[(0.8f * 16 * 255).roundToInt()], 0.001f)
        assertEquals("le premier qui donne ce niveau", 0.7f, undone[(0.95f * 16 * 255).roundToInt()], 0.001f)
        assertTrue(undone.all { it in 0f..1f })
    }

    @Test
    fun `une courbe absente, qui redescend ou change d'une couleur à l'autre ne se défait pas`() {
        assertNull(ToneCurve.of(emptyList()))
        assertNull(ToneCurve.of(List(3) { floatArrayOf(0f, 0f) }))
        assertNull(ToneCurve.of(List(3) { floatArrayOf(0f, 0f, 0.5f, 0.8f, 1f, 0.7f) }))
        assertNull("tout au même niveau", ToneCurve.of(List(3) { floatArrayOf(0f, 0.5f, 1f, 0.5f) }))
        val redder = floatArrayOf(0f, 0f, 0.5f, 0.8f, 1f, 1f)
        assertNull(ToneCurve.of(listOf(redder, floatArrayOf(0f, 0f, 0.5f, 0.7f, 1f, 1f), redder)))
        assertNotNull("deux points suffisent : une droite", ToneCurve.of(List(3) { floatArrayOf(0f, 0f, 1f, 1f) }))
    }
}

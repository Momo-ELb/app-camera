package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Ce que l'app lit dans une petite image du viseur : la lumière et le mouvement. */
class SceneTest {
    @Test
    fun `la clarté du viseur est celle du milieu de ses pixels`() {
        fun middle(vararg light: Int) = Glance(0, light.size, 1, ByteArray(light.size) { light[it].toByte() }).middle()
        assertEquals(51 / 255f, middle(0, 51, 255), 0.001f)
        assertEquals(1f, middle(255, 255, 255, 3), 0.001f)
        assertEquals(0f, middle(0, 0, 0, 255), 0.001f)
    }

    private val tenth = 100_000_000L

    private fun glance(time: Long = 0, light: (Int, Int) -> Int) = Glance(time, WIDTH, HEIGHT, ByteArray(WIDTH * HEIGHT) { light(it % WIDTH, it / WIDTH).coerceIn(0, 255).toByte() })

    /** Une matière sans répétition. */
    private fun fabric(x: Float, y: Float): Int =
        (128 + 45 * sin(x * 0.31f + 1.7f * sin(y * 0.13f)) + 40 * sin(y * 0.37f + 1.9f * sin(x * 0.11f))).roundToInt()

    @Test
    fun `une fenêtre au fond d'une pièce demande plusieurs poses`() {
        val watch = ContrastWatch()
        assertFalse("une scène ordinaire", watch.next(glance { x, y -> 60 + (x + y) / 2 }))
        assertTrue("une fenêtre toute blanche", watch.next(glance { x, y -> if (x in 60..90 && y in 30..60) 255 else 70 }))
        assertTrue("le ciel blanc se réduit, l'app ne change pas d'avis pour si peu", watch.next(glance { x, y -> if (x in 60..68 && y in 30..37) 255 else 70 }))
        assertFalse("plus rien de blanc", watch.next(glance { _, _ -> 70 }))
        assertTrue("clair et sombre à la fois, sans rien de blanc", watch.next(glance { x, _ -> if (x < 40) 235 else if (x < 100) 30 else 120 }))
    }

    @Test
    fun `la main qui tremble n'est pas un sujet qui bouge`() {
        val before = glance { x, y -> fabric(x.toFloat(), y.toFloat()) }
        val now = glance(tenth) { x, y -> fabric(x + 2.5f, y - 1f) }
        val seen = MotionMeter.between(before, now)!!
        assertEquals("deux pixels et demi en un dixième de seconde", 2.7f / WIDTH / 0.1f, seen.hand, 0.02f)
        assertEquals(0f, seen.subject)
    }

    @Test
    fun `un sujet qui traverse l'image se voit, main tremblante ou non`() {
        fun scene(time: Long, hand: Float, subject: Float) = glance(time) { x, y ->
            if (x - subject in 40f..95f && y in 40..95) 255 - fabric((x - subject) * 1.6f, y * 1.4f) else fabric(x + hand, y.toFloat())
        }
        for (hand in listOf(0f, 1.6f)) {
            val seen = MotionMeter.between(scene(0, 0f, 0f), scene(tenth, hand, 4f))!!
            assertEquals("main : $hand", (4f + hand) / WIDTH / 0.1f, seen.subject, 0.05f)
        }
    }

    @Test
    fun `sur un mur uni ou dans le noir, l'app ne voit pas de mouvement`() {
        assertNull(MotionMeter.between(glance { _, _ -> 90 }, glance(tenth) { _, _ -> 92 }))
        val noise = Random(4)
        val dark = MotionMeter.between(glance { _, _ -> 12 + noise.nextInt(-6, 7) }, glance(tenth) { _, _ -> 12 + noise.nextInt(-6, 7) })
        assertEquals("du bruit n'est pas un mouvement", 0f, dark?.subject ?: 0f)
    }

    @Test
    fun `deux images qui ne se comparent pas ne donnent rien`() {
        val now = glance(tenth) { x, y -> fabric(x.toFloat(), y.toFloat()) }
        assertNull("la même", MotionMeter.between(now, now))
        assertNull("une autre taille", MotionMeter.between(Glance(0, 80, 60, ByteArray(4800)), now))
        assertNotNull(MotionMeter.between(glance { x, y -> fabric(x.toFloat(), y.toFloat()) }, now))
    }

    private companion object {
        const val WIDTH = 160
        const val HEIGHT = 120
    }
}

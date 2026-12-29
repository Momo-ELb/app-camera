package be.elbejjati.camera.diagnostic.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTest {
    /** Un damier fin dans une seule partie de l'image, de cette clarté-là. */
    private fun spot(columns: IntRange, rows: IntRange, bright: Int, around: (Int) -> Int = { 120 }) = Detail.spot(WIDTH, HEIGHT, wide = 200, high = 150) { x, y ->
        if (x in columns && y in rows) (if ((x / 2 + y / 2) % 2 == 0) bright else bright - 20) else around(x)
    }

    @Test
    fun `l'extrait se prend là où il y a du détail`() {
        val spot = spot(600..999, 0..299, bright = 150)
        assertTrue("$spot", spot.x * WIDTH in 600f..800f && spot.y * HEIGHT in 0f..150f)
    }

    @Test
    fun `un coin brûlé ne compte pas, et un coin noir compte moins qu'un coin éclairé`() {
        val stripes = { x: Int -> if (x < 300 && x / 2 % 2 == 0) 130 else 120 }
        for (bright in listOf(250, 21)) {
            val spot = spot(600..999, 0..299, bright, stripes)
            assertTrue("$bright : $spot", spot.x * WIDTH < 200)
        }
    }

    @Test
    fun `dans le noir, le coin le plus clair vaut mieux que rien`() {
        val spot = spot(600..999, 0..299, bright = 40) { 8 }
        assertTrue("$spot", spot.x * WIDTH >= 600)
    }

    @Test
    fun `l'extrait tient toujours dans l'image`() {
        val spot = spot(900..999, 700..749, bright = 150)
        assertEquals(1f - 200f / WIDTH, spot.x, 0.001f)
        assertEquals(1f - 150f / HEIGHT, spot.y, 0.001f)
    }

    private companion object {
        const val WIDTH = 1000
        const val HEIGHT = 750
    }
}

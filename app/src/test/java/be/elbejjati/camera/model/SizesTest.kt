package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SizesTest {
    /** Tailles annoncées par le Xperia 1 VIII. */
    private val xperia = listOf(
        Pixels(4000, 3000), Pixels(4000, 2666), Pixels(4000, 2250), Pixels(3000, 3000), Pixels(1440, 1080), Pixels(1920, 1080), Pixels(960, 720), Pixels(640, 480),
    )

    @Test
    fun `le Xperia produit les quatre formats sans perdre de pixels`() {
        assertEquals(Format.entries, Sizes.formats(xperia))
        assertEquals(Pixels(4000, 2666), Sizes.largest(xperia, Format.THREE_HALVES))
        assertEquals(Pixels(3000, 3000), Sizes.largest(xperia, Format.SQUARE))
    }

    @Test
    fun `un format qui n'existe qu'en petit n'est pas proposé`() {
        val other = listOf(Pixels(4000, 3000), Pixels(1920, 1080), Pixels(1080, 1080), Pixels(640, 480))
        assertEquals(listOf(Format.FOUR_THIRDS), Sizes.formats(other))
        assertNull(Sizes.largest(other, Format.THREE_HALVES))
    }

    @Test
    fun `une caméra sans 4 tiers garde une app qui marche`() = assertEquals(listOf(Format.FOUR_THIRDS), Sizes.formats(emptyList()))

    @Test
    fun `le viseur prend la plus fine des images qui ne dépassent pas l'écran`() {
        assertEquals(Pixels(1440, 1080), Sizes.within(xperia, 1440))
        assertEquals(Pixels(960, 720), Sizes.within(xperia, 1000))
        assertEquals(Pixels(640, 480), Sizes.within(xperia, 100))
        assertEquals(Pixels(1280, 720), Sizes.within(listOf(Pixels(1280, 720)), 1440))
        assertNull(Sizes.within(emptyList(), 1440))
    }
}

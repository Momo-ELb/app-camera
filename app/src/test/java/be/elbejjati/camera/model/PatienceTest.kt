package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Une situation qui dure, malgré de courts démentis. */
class PatienceTest {
    private val patience = Patience(lasts = 400)

    @Test
    fun `il faut que la situation dure, et elle est à revoir en attendant`() {
        assertFalse(patience.passed(true, 1_000))
        assertTrue(patience.unsure)
        assertFalse(patience.passed(true, 1_300))
        assertTrue(patience.passed(true, 1_400))
        assertFalse("elle ne fait plus de doute", patience.unsure)
        assertTrue("elle dure encore", patience.passed(true, 9_000))
    }

    @Test
    fun `un court démenti fait reculer le compte sans l'effacer`() {
        patience.passed(true, 0)
        assertFalse(patience.passed(false, 300))
        assertFalse(patience.unsure)
        assertFalse("300 - 100 : il manque 200", patience.passed(true, 500))
        assertFalse(patience.passed(true, 699))
        assertTrue(patience.passed(true, 700))
    }

    @Test
    fun `une situation finie depuis longtemps repart de zéro`() {
        patience.passed(true, 0)
        assertTrue(patience.passed(true, 5_000))
        assertFalse(patience.passed(false, 5_010))
        assertFalse(patience.passed(true, 9_000))
        assertEquals(true, patience.unsure)
    }
}

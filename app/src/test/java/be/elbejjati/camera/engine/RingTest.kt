package be.elbejjati.camera.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les images gardées en mémoire : aucune ne se perd, aucune n'est rendue pendant qu'une photo s'en sert. */
class RingTest {
    private val back = ArrayList<Long>()
    private val ring = Ring<Long>(size = 4, most = 7, timeOf = { it }, giveBack = back::add)

    private fun receive(times: LongRange) = times.count { time -> ring.makeRoom().also { if (it) ring.add(time) } }

    @Test
    fun `la mémoire garde les dernières images et rend les autres`() {
        assertEquals(6, receive(1L..6L))
        assertEquals(listOf(3L, 4L, 5L, 6L), ring.times())
        assertEquals(listOf(1L, 2L), back)
    }

    @Test
    fun `une image empruntée ne retourne à la caméra que quand toutes les photos l'ont rendue`() {
        receive(1L..4L)
        val first = ring.take(listOf(3L, 4L))
        val second = ring.take(listOf(4L))
        receive(5L..6L)
        first.forEach { it.release() }
        ring.clear()
        assertFalse("la seconde photo s'en sert encore", 4L in back)
        second.single().release()
        assertEquals("chacune rendue une seule fois", listOf(1L, 2L, 3L, 4L, 5L, 6L), back.sorted())
    }

    @Test
    fun `il reste toujours une image libre, sans quoi la caméra s'arrêterait`() {
        receive(1L..4L)
        val held = ring.take(ring.times())
        assertEquals("deux de plus, puis plus de place : la photo occupe les autres", 2, receive(5L..6L))
        assertTrue("les suivantes prennent la place des plus anciennes", ring.makeRoom())
        receive(7L..9L)
        assertEquals(listOf(8L, 9L), ring.times())
        held.forEach { it.release() }
        receive(10L..12L)
        assertEquals("la photo finie, la mémoire se remplit à nouveau", 4, ring.times().size)
    }

    @Test
    fun `une photo peut attendre une image à venir`() = runTest {
        receive(1L..2L)
        val waiting = async { ring.await { 5L in ring.times() }; ring.take(listOf(5L)).single().value }
        yield()
        receive(3L..5L)
        assertEquals(5L, waiting.await())
    }

    @Test
    fun `une fois fermée, la mémoire ne garde plus rien`() {
        receive(1L..4L)
        val held = ring.take(listOf(4L)).single()
        ring.close()
        assertEquals(listOf(1L, 2L, 3L), back)
        assertFalse(ring.makeRoom())
        held.release()
        assertEquals(4, back.size)
    }
}

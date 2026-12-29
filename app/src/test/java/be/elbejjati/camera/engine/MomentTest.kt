package be.elbejjati.camera.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quelles images font la photo, et combien de temps elle les attend. */
@OptIn(ExperimentalCoroutinesApi::class)
class MomentTest {
    private val ring = Ring<Long>(size = 8, most = 14, timeOf = { it }, giveBack = { })
    private val seen = HashMap<Long, Candidate>()
    private val moment = Moment(ring) { ring.times().mapNotNull(seen::get) }

    private fun receive(time: Long, focused: Boolean = true, steady: Boolean = true) {
        seen[time] = Candidate(time, focused, steady)
        ring.makeRoom()
        ring.add(time)
    }

    /** Une image toutes les 33 ms à partir de maintenant, décrite par [look] selon son rang. */
    private fun TestScope.film(count: Int, look: (Int) -> Candidate) = launch {
        repeat(count) { rank ->
            delay(PACE)
            look(rank).let { receive(it.time, it.focused, it.steady) }
        }
    }

    private suspend fun TestScope.timed(fresh: Boolean = false): Pair<List<Long>, Long> {
        val start = testScheduler.currentTime
        return moment.choose(fresh) to testScheduler.currentTime - start
    }

    @Test
    fun `des images nettes en mémoire partent sans attendre`() = runTest {
        (1L..8L).forEach { receive(it) }
        assertEquals((1L..8L).toList() to 0L, timed())
    }

    @Test
    fun `quand le focus finit de chercher, la photo prend quelques images nettes et pas une seule`() = runTest {
        (1L..8L).forEach { receive(it, focused = false) }
        film(count = 20) { Candidate(10L + it, focused = it >= 5, steady = true) }
        val (times, waited) = timed()
        assertEquals("une image seule garde tout son bruit", listOf(15L, 16L, 17L, 18L), times)
        assertEquals(9 * PACE, waited)
    }

    @Test
    fun `une caméra qui ne garde rien en mémoire annonce la première image nette, puis prend les suivantes`() = runTest {
        film(count = 20) { Candidate(10L + it, focused = it >= 1, steady = true) }
        var shot: Long? = null
        val times = moment.choose(fresh = false, enough = 8) { shot = testScheduler.currentTime }
        assertEquals("la photo date de là", 2 * PACE, shot)
        assertEquals((11L..18L).toList(), times)
        assertEquals("les autres suivent sans attendre", 9 * PACE, testScheduler.currentTime)
    }

    @Test
    fun `un focus qui ne trouve jamais ne retient pas la photo`() = runTest {
        (1L..8L).forEach { receive(it, focused = false) }
        film(count = 40) { Candidate(10L + it, focused = false, steady = true) }
        val (times, waited) = timed()
        assertEquals(500L, waited)
        assertEquals("les plus récentes, floues ou non", 8, times.size)
    }

    @Test
    fun `une caméra qui vient de s'ouvrir règle d'abord sa lumière`() = runTest {
        film(count = 40) { Candidate(10L + it, focused = true, steady = it >= 6) }
        val (times, waited) = timed()
        assertEquals("aucune image trop sombre", listOf(16L, 17L, 18L, 19L), times)
        assertEquals(10 * PACE, waited)
    }

    @Test
    fun `quand la lumière vient de changer, seules les images d'après l'appui comptent`() = runTest {
        (1L..8L).forEach { receive(it) }
        film(count = 20) { Candidate(10L + it, focused = true, steady = true) }
        assertEquals(listOf(10L, 11L, 12L, 13L), timed(fresh = true).first)
    }

    @Test
    fun `sans image du tout, l'attente finit et le dit`() = runTest {
        val (times, waited) = timed()
        assertTrue(times.isEmpty())
        assertTrue("assez pour qu'un téléphone lent réponde : $waited ms", waited in 2_000..4_000)
    }

    private companion object {
        const val PACE = 33L
    }
}

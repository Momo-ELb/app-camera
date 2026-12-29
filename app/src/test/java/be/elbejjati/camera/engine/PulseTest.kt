package be.elbejjati.camera.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Une session muette se remarque : l'écran ne reste pas vide. */
@OptIn(ExperimentalCoroutinesApi::class)
class PulseTest {
    private var proven = 0

    /** @return la panne que la veille a signalée pendant [forMs] millisecondes, ou null. */
    private suspend fun TestScope.guarded(pulse: Pulse, forMs: Long, session: suspend () -> Unit): String? {
        val living = launch { session() }
        var failure: String? = null
        val watching = launch {
            try {
                pulse.watch(PATIENCE) { proven++ }
            } catch (silence: CameraFailure) {
                assertEquals(Trouble.FAILED, silence.trouble)
                failure = silence.message
            }
        }
        advanceTimeBy(forMs)
        watching.cancel()
        living.cancel()
        return failure
    }

    private fun TestScope.pulse(raws: Boolean, always: Boolean = true) = Pulse("RAW".takeIf { raws }, always) { testScheduler.currentTime }

    private suspend fun images(pulse: Pulse, raw: Boolean) {
        while (true) {
            pulse.beat()
            pulse.look()
            if (raw) pulse.keep()
            delay(33)
        }
    }

    @Test
    fun `étant donné une session qui n'envoie rien, quand la patience est passée, alors elle est dite en panne`() = runTest {
        val failure = guarded(pulse(raws = true), 5_000) { }
        assertTrue("$failure", failure.orEmpty().startsWith("aucune image du viseur"))
        assertEquals("elle n'a rien prouvé", 0, proven)
    }

    @Test
    fun `étant donné un viseur sans ses images RAW, quand elles sont demandées, alors la session est en panne`() = runTest {
        val pulse = pulse(raws = true)
        val failure = guarded(pulse, 6_000) {
            pulse.expectKept(true)
            images(pulse, raw = false)
        }
        assertTrue("$failure", failure.orEmpty().startsWith("aucune image RAW"))
        assertEquals(0, proven)
    }

    @Test
    fun `étant donné un volet ouvert, quand le viseur ne demande plus de RAW, alors leur absence est normale`() = runTest {
        val pulse = pulse(raws = true)
        assertNull(guarded(pulse, 20_000) { images(pulse, raw = false) })
        assertEquals("sans image RAW, on ne sait pas encore si elle marche", 0, proven)
    }

    @Test
    fun `étant donné des images qui ne viennent que le temps d'une photo, alors le viseur suffit à prouver la session, et leur silence se remarque`() = runTest {
        val pulse = pulse(raws = true, always = false)
        val failure = guarded(pulse, 9_000) {
            repeat(60) {
                pulse.beat()
                delay(33)
            }
            assertEquals("bonne sans attendre de photo", 1, proven)
            pulse.expectKept(true)
            images(pulse, raw = false)
        }
        assertTrue("$failure", failure.orEmpty().startsWith("aucune image RAW"))
    }

    @Test
    fun `étant donné une session saine, quand elle dure, alors elle est dite bonne une seule fois`() = runTest {
        val pulse = pulse(raws = true)
        assertNull(
            guarded(pulse, 30_000) {
                delay(500)
                pulse.expectKept(true)
                delay(100)
                images(pulse, raw = true)
            },
        )
        assertEquals(1, proven)
        assertEquals("première image en 600 ms, première RAW en 100 ms", pulse.start)
        assertTrue("$pulse", Regex("30 s, images : (\\d+), analyse : \\1, RAW : \\1, ratées : 0, plus long silence : 33 ms").matches(pulse.toString()))
    }

    @Test
    fun `étant donné une caméra qui se fige en route, quand le silence dure, alors la session est en panne`() = runTest {
        val pulse = pulse(raws = false)
        val failure = guarded(pulse, 4_200) {
            repeat(60) {
                pulse.beat()
                delay(33)
            }
            pulse.miss()
        }
        assertTrue("deux secondes suffisent, après deux secondes de marche : $failure", failure.orEmpty().startsWith("aucune image du viseur en 1500 ms"))
        assertTrue("les demandes ratées se lisent dans le journal : $failure", "ratées : 1" in failure.orEmpty())
        assertEquals(1, proven)
    }

    @Test
    fun `étant donné une caméra lente, quand elle marque une pause, alors l'app est plus patiente avec elle`() = runTest {
        val pulse = pulse(raws = false)
        assertNull(
            guarded(pulse, 9_000) {
                while (true) {
                    repeat(20) {
                        pulse.beat()
                        delay(80)
                    }
                    delay(2_500)
                }
            },
        )
        assertTrue("$pulse", "plus long silence : 2580 ms" in "$pulse")
    }

    @Test
    fun `étant donné des images RAW qui s'arrêtent seules, alors leur silence se remarque aussi vite`() = runTest {
        val pulse = pulse(raws = true)
        val failure = guarded(pulse, 5_000) {
            pulse.expectKept(true)
            repeat(60) {
                pulse.beat()
                pulse.keep()
                delay(33)
            }
            images(pulse, raw = false)
        }
        assertTrue("$failure", failure.orEmpty().startsWith("aucune image RAW en 1500 ms"))
    }

    @Test
    fun `étant donné des réponses en retard sur un fil occupé, quand elles arrivent enfin, alors la session continue`() = runTest {
        val pulse = pulse(raws = false)
        val failure = guarded(pulse, 9_000) {
            pulse.beat()
            // Juste au-delà de la patience : le premier doute, puis des réponses.
            delay(PATIENCE + 300)
            images(pulse, raw = false)
        }
        assertNull(failure)
        assertFalse(proven == 0)
    }

    private companion object {
        const val PATIENCE = 4_000L
    }
}

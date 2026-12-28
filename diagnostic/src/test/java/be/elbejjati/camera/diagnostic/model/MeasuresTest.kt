package be.elbejjati.camera.diagnostic.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Mesures de base : cadence, image, bruit, effet d'un réglage. */
class MeasuresTest {
    private val period = 33_333_333L

    @Test
    fun `une suite régulière donne sa cadence et aucune perte`() {
        val cadence = Cadence.of(List(90) { it * period })
        assertEquals(30.0, cadence.fps, 0.01)
        assertEquals(90, cadence.frames)
        assertEquals(0, cadence.lost)
    }

    @Test
    fun `une image manquante est comptée sans fausser la cadence`() {
        val cadence = Cadence.of(List(90) { it * period }.filterIndexed { index, _ -> index != 40 && index != 41 })
        assertEquals(30.0, cadence.fps, 0.01)
        assertEquals(2, cadence.lost)
        assertEquals(100.0, cadence.worstGapMs, 0.1)
    }

    @Test
    fun `l'ordre d'arrivée et les doublons ne comptent pas`() {
        val cadence = Cadence.of(listOf(3 * period, period, 2 * period, period))
        assertEquals(3, cadence.frames)
        assertEquals(0, cadence.lost)
    }

    @Test
    fun `une seule image ne donne pas de cadence`() {
        assertEquals(Cadence.NONE.copy(frames = 1), Cadence.of(listOf(12L)))
        assertEquals(Cadence.NONE, Cadence.of(emptyList()))
    }

    @Test
    fun `le bruit mesuré suit le bruit ajouté`() {
        val quiet = noiseOf(noisy(sigma = 2.0))
        val loud = noiseOf(noisy(sigma = 8.0))
        assertEquals(2.0, quiet, 0.4)
        assertEquals(8.0, loud, 0.8)
    }

    @Test
    fun `une image unie n'a ni bruit ni netteté`() {
        val flat = Plane(32, 32, ByteArray(1024) { 120 })
        assertEquals(0.0, noiseOf(flat), 0.0)
        assertEquals(0.0, sharpnessOf(flat), 0.0)
    }

    @Test
    fun `un damier est plus net qu'un dégradé`() {
        val board = Plane(32, 32, ByteArray(1024) { if ((it % 32 / 2 + it / 32 / 2) % 2 == 0) 200.toByte() else 40 })
        val ramp = Plane(32, 32, ByteArray(1024) { (it % 32 * 4).toByte() })
        assertTrue(sharpnessOf(board) > 50 * sharpnessOf(ramp).coerceAtLeast(1.0))
    }

    @Test
    fun `les octets au-dessus de 127 restent clairs`() {
        val stats = FrameStats.of(
            detail = Plane(4, 4, ByteArray(16) { 255.toByte() }),
            overview = ByteArray(16) { 255.toByte() },
            blue = byteArrayOf(128.toByte()),
            red = byteArrayOf(130.toByte()),
        )
        assertEquals(255.0, stats.luma, 0.0)
        assertEquals(1.0, stats.bright, 0.0)
        assertEquals(128.0, stats.blue, 0.0)
        assertEquals(130.0, stats.red, 0.0)
    }

    @Test
    fun `le RAW est mesuré par couleur, noir retiré`() {
        val samples = ShortArray(400) { shortArrayOf(164, 264, 264, 114)[it % 4] }
        val stats = RawStats.of(samples, black = intArrayOf(64, 64, 64, 64), white = 4095)
        assertEquals(listOf(100.0, 200.0, 200.0, 50.0), stats.levels)
        assertEquals(137.5, stats.mean, 0.0)
        assertEquals(0.0, stats.clipped, 0.0)
    }

    @Test
    fun `les pixels RAW saturés sont comptés, même au-delà de 32767`() {
        val samples = ShortArray(8) { if (it < 4) 65535.toShort() else 100 }
        assertEquals(0.5, RawStats.of(samples, IntArray(4), white = 65535).clipped, 0.0)
        assertEquals(0.0, RawStats.of(ShortArray(0), IntArray(4), white = 100).mean, 0.0)
    }

    @Test
    fun `le bruit RAW ignore une dérive de lumière entre les deux images`() {
        val random = Random(4)
        val first = ShortArray(20_000) { (1000 + gauss(random) * 10).toInt().toShort() }
        val second = ShortArray(20_000) { (1050 + gauss(random) * 10).toInt().toShort() }
        assertEquals(10.0, rawNoise(first, second), 0.4)
    }

    @Test
    fun `un effet doit se répéter dans le même sens`() {
        val brighter = listOf(Change("luma", up = true), Change("blue", up = false))
        assertEquals(listOf("luma", "blue"), Effect.confirmed(brighter, brighter))
        assertEquals(listOf("blue"), Effect.confirmed(brighter, listOf(Change("luma", up = false), Change("blue", up = false))))
        assertEquals(emptyList<String>(), Effect.confirmed(brighter, emptyList()))
    }

    @Test
    fun `le sens d'un effet est connu`() {
        val references = List(3) { sample(luma = 100.0) }
        assertEquals(listOf(Change("luma", up = true)), Effect.detect(references, sample(luma = 140.0)))
        assertEquals(listOf(Change("luma", up = false)), Effect.detect(references, sample(luma = 60.0)))
    }

    @Test
    fun `un effet n'est retenu que s'il dépasse les variations de la scène`() {
        val references = listOf(sample(luma = 100.0), sample(luma = 104.0))
        assertEquals(emptyList<String>(), changed(references, sample(luma = 112.0)))
        assertEquals(listOf("luma"), changed(references, sample(luma = 140.0)))
    }

    @Test
    fun `un changement de vitesse et d'ISO est vu, pas une petite variation`() {
        val references = listOf(sample(exposureNs = 10_000_000, iso = 100))
        assertEquals(listOf("exposure", "iso"), changed(references, sample(exposureNs = 2_000_000, iso = 500)))
        assertEquals(emptyList<String>(), changed(references, sample(exposureNs = 10_900_000, iso = 108)))
        assertEquals(emptyList<String>(), changed(emptyList(), sample()))
    }

    @Test
    fun `un recadrage est vu même si la luminosité moyenne ne bouge pas`() {
        val random = Random(3)
        fun view(shift: Int) = Sample(sample().stats, null, null, grid = FloatArray(400) { ((it + shift) % 20) * 10f + random.nextFloat() })
        val references = listOf(view(0), view(0), view(0))
        assertEquals(emptyList<String>(), changed(references, view(0)))
        assertEquals(listOf("image"), changed(references, view(4)))
        assertEquals(emptyList<String>(), changed(references.take(1), view(4)))
    }

    private fun changed(references: List<Sample>, trial: Sample) = Effect.detect(references, trial).map { it.name }

    private fun sample(luma: Double = 100.0, exposureNs: Long? = 10_000_000, iso: Int? = 100) =
        Sample(FrameStats(luma, 40.0, 300.0, 2.0, 128.0, 128.0, 0.0, 0.0), exposureNs, iso)

    private fun noisy(sigma: Double): Plane {
        val random = Random(7)
        return Plane(128, 128, ByteArray(128 * 128) { (120 + gauss(random) * sigma).toInt().coerceIn(0, 255).toByte() })
    }

    /** Somme de douze tirages uniformes : loi normale centrée, d'écart type 1. */
    private fun gauss(random: Random) = List(12) { random.nextDouble() }.sum() - 6
}

package be.elbejjati.camera.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les couleurs d'un capteur, avec des capteurs imaginaires dont on connaît la réponse. */
class PaletteTest {
    private val same = Matrix(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    private val vivid = Matrix(floatArrayOf(1.6f, -0.4f, -0.2f, -0.3f, 1.5f, -0.2f, 0f, -0.8f, 1.8f))

    /** Du XYZ de la scène au sRGB, sous la lumière du jour du sRGB. */
    private val sees = Matrix(floatArrayOf(3.2406f, -1.5372f, -0.4986f, -0.9689f, 1.8758f, 0.0415f, 0.0557f, -0.2040f, 1.0570f))
    private val day = floatArrayOf(0.9504f, 1f, 1.0888f)
    private val bulb = floatArrayOf(1.0985f, 1f, 0.3558f)

    /** Un capteur qui voit comme un écran : juste au soleil, il demande une correction sous une ampoule. */
    private val palette = Palette(KnownLight(6504f, sees, Palette.SRGB.inverse()), KnownLight(2856f, sees, Palette.SRGB.inverse() * vivid))

    private fun assertClose(expected: Matrix, actual: Matrix, within: Float) = assertArrayEquals(expected.toArray(), actual.toArray(), within)

    private fun assertClose(why: String, expected: Matrix, actual: Matrix) = assertArrayEquals(why, expected.toArray(), actual.toArray(), 0f)

    private fun gray(light: FloatArray) = (sees * light).let { seen -> FloatArray(3) { seen[it] / seen[1] } }

    @Test
    fun `au soleil, ce capteur n'a besoin d'aucune correction`() = assertClose(same, palette.matrix(gray(day)), 0.03f)

    @Test
    fun `sous une ampoule, il prend la matrice de l'ampoule`() = assertClose(vivid, palette.matrix(gray(bulb)), 0.03f)

    @Test
    fun `entre les deux, la correction est entre les deux`() {
        val evening = palette.matrix(gray(FloatArray(3) { (day[it] + bulb[it]) / 2 }))
        assertTrue("${evening[0, 0]}", evening[0, 0] in 1.1f..1.5f)
        for (row in 0..2) assertEquals("un gris reste gris", 1f, evening[row, 0] + evening[row, 1] + evening[row, 2], 0.001f)
    }

    @Test
    fun `l'ordre des deux lumières ne compte pas`() {
        val turned = Palette(KnownLight(2856f, sees, Palette.SRGB.inverse() * vivid), KnownLight(6504f, sees, Palette.SRGB.inverse()))
        assertClose(palette.matrix(gray(bulb)), turned.matrix(gray(bulb)), 0.001f)
    }

    @Test
    fun `la matrice du téléphone compte pour moitié, et les gains ne changent pas`() {
        val gains = gray(bulb).map { 1 / it }.toFloatArray()
        val better = palette.improve(gains + same.toArray())
        assertArrayEquals(gains, better.copyOf(3), 0f)
        assertClose(same.towards(vivid, 0.5f), Matrix(better.copyOfRange(3, 12)), 0.03f)
    }

    @Test
    fun `des matrices impossibles laissent les couleurs du téléphone`() {
        val flat = Matrix(FloatArray(9) { 1f })
        val broken = Palette(KnownLight(6504f, flat, flat), KnownLight(2856f, flat, Matrix(FloatArray(9))))
        val announced = floatArrayOf(2f, 1f, 1.6f) + vivid.toArray()
        assertArrayEquals(announced, broken.improve(announced), 0f)
    }

    @Test
    fun `une image que le téléphone a développée passe de ses couleurs aux plus justes`() {
        val gains = floatArrayOf(2f, 1f, 1.6f)
        val soft = same.towards(vivid, 0.4f)
        val change = Palette.instead(gains + soft.toArray(), gains + vivid.toArray())
        assertArrayEquals("les gains y sont déjà", floatArrayOf(1f, 1f, 1f), change.copyOf(3), 0f)
        assertClose(vivid, Matrix(change.copyOfRange(3, 12)) * soft, 0.0001f)
        assertClose(same, Matrix(Palette.instead(gains + soft.toArray(), gains + soft.toArray()).copyOfRange(3, 12)), 0.0001f)
        val flat = gains + FloatArray(9) { 1f }
        assertClose("impossible à défaire : rien ne change", same, Matrix(Palette.instead(flat, gains + vivid.toArray()).copyOfRange(3, 12)))
    }

    @Test
    fun `une matrice et son inverse s'annulent`() = assertClose(same, vivid * vivid.inverse(), 0.0001f)
}

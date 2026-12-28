package be.elbejjati.camera.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Les façons de ranger une image YUV que les caméras utilisent, et ce qu'en reçoit le compresseur JPEG. */
class YuvPlanesTest {
    private val width = 6
    private val height = 4
    private val light = ByteArray(width * height) { (it + 10).toByte() }

    /** Couleurs, une valeur pour quatre pixels. */
    private val blues = ByteArray(width / 2 * height / 2) { (100 + it).toByte() }
    private val reds = ByteArray(width / 2 * height / 2) { (200 + it).toByte() }

    /** Ce qu'attend le compresseur sans remplissage : la lumière, puis V et U mêlés. */
    private val expected = light + reds.zip(blues).flatMap { (v, u) -> listOf(v, u) }.toByteArray()

    private fun padded(stride: Int) = ByteArray(stride * (height - 1) + width).also { out ->
        for (y in 0 until height) light.copyInto(out, y * stride, y * width, (y + 1) * width)
    }

    /** Couleurs mêlées dans une seule zone : [first] vient en premier. Chaque plan est une vue décalée d'un octet. */
    private fun mixed(first: ByteArray, second: ByteArray, stride: Int): Pair<ByteBuffer, ByteBuffer> {
        val rows = height / 2
        val all = ByteArray(stride * (rows - 1) + width)
        for (i in first.indices) {
            val at = i / (width / 2) * stride + i % (width / 2) * 2
            all[at] = first[i]
            all[at + 1] = second[i]
        }
        val a = ByteBuffer.wrap(all, 0, all.size - 1).slice()
        val b = ByteBuffer.wrap(all, 1, all.size - 1).slice()
        return a to b
    }

    private fun unpad(bytes: ByteArray, stride: Int): ByteArray {
        val rows = height + height / 2
        return (0 until rows).flatMap { bytes.slice(it * stride until it * stride + width) }.toByteArray()
    }

    @Test
    fun `V avant U, avec remplissage`() {
        val (v, u) = mixed(reds, blues, stride = 8)
        val planes = YuvPlanes(width, height, ByteBuffer.wrap(padded(8)), 8, u, v, 8, 2)
        assertEquals(8, planes.nv21Stride)
        assertArrayEquals(expected, unpad(planes.nv21(ByteArray(planes.nv21Size)), 8))
    }

    @Test
    fun `U avant V, avec remplissage`() {
        val (u, v) = mixed(blues, reds, stride = 8)
        val planes = YuvPlanes(width, height, ByteBuffer.wrap(padded(8)), 8, u, v, 8, 2)
        assertArrayEquals(expected, unpad(planes.nv21(ByteArray(planes.nv21Size)), 8))
    }

    @Test
    fun `couleurs séparées, comme sur l'émulateur`() {
        val planes = YuvPlanes(width, height, ByteBuffer.wrap(padded(8)), 8, ByteBuffer.wrap(blues), ByteBuffer.wrap(reds), 3, 1)
        assertEquals(width, planes.nv21Stride)
        assertArrayEquals(expected, planes.nv21(ByteArray(planes.nv21Size)))
    }

    @Test
    fun `un gris reste gris, un rouge devient rouge`() {
        fun plain(y: Int, u: Int, v: Int) = FloatArray(3).also {
            val one = { value: Int -> ByteBuffer.wrap(byteArrayOf(value.toByte())) }
            YuvPlanes(1, 1, one(y), 1, one(u), one(v), 1, 1).sample(0, 0, it, 0)
        }
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), plain(128, 128, 128), 0.01f)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), plain(255, 128, 128), 0.001f)
        val red = plain(76, 85, 255)
        assertTrue(red[0] > 0.98f && red[1] < -0.98f && red[2] < -0.98f)
    }

    @Test
    fun `la lumière garde ses lignes complètes`() {
        val planes = YuvPlanes(width, height, ByteBuffer.wrap(padded(8)), 8, ByteBuffer.wrap(blues), ByteBuffer.wrap(reds), 3, 1)
        val copy = planes.light(ByteArray(planes.lightSize))
        assertEquals(light[width], copy[8])
    }
}

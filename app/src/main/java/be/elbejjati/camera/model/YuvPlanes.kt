package be.elbejjati.camera.model

import java.nio.ByteBuffer

/**
 * Une image telle que la caméra la range : la lumière d'un côté, les deux couleurs de l'autre, souvent mêlées, avec des octets
 * de remplissage au bout des lignes.
 *
 * @param chromaStep écart entre deux valeurs d'une même couleur : 2 quand les couleurs sont mêlées.
 */
class YuvPlanes(
    val width: Int,
    val height: Int,
    private val y: ByteBuffer,
    val stride: Int,
    private val u: ByteBuffer,
    private val v: ByteBuffer,
    private val chromaStride: Int,
    private val chromaStep: Int,
) {
    /** Lumière de toute l'image, lignes complètes, pour la lecture des QR codes. */
    fun light(into: ByteArray): ByteArray {
        y.duplicate().run { get(into, 0, minOf(remaining(), into.size)) }
        return into
    }

    val lightSize: Int get() = stride * height

    /** L'image en tout petit et en gris, chaque point étant la moyenne d'un carré. */
    fun glance(timeNs: Long, wide: Int = GLANCE): Glance {
        val step = (width / wide).coerceAtLeast(1)
        val columns = width / step
        val lines = height / step
        val sums = IntArray(columns)
        val row = ByteArray(columns * step)
        val source = y.duplicate()
        val small = ByteArray(columns * lines)
        for (line in 0 until lines) {
            sums.fill(0)
            for (inside in 0 until step) {
                source.position((line * step + inside) * stride)
                source.get(row)
                for (x in row.indices) sums[x / step] += row[x].unsigned()
            }
            for (x in sums.indices) small[line * columns + x] = (sums[x] / (step * step)).toByte()
        }
        return Glance(timeNs, columns, lines, small)
    }

    /** Couleur d'un pixel en rouge, vert, bleu, chacun de −1 à 1 : l'entrée du modèle de visages. */
    fun sample(x: Int, line: Int, into: FloatArray, at: Int) {
        val light = y.get(line * stride + x).unsigned()
        val chroma = line / 2 * chromaStride + x / 2 * chromaStep
        val blue = u.get(chroma).unsigned() - NEUTRAL
        val red = v.get(chroma).unsigned() - NEUTRAL
        into[at] = signed(light + RED_V * red)
        into[at + 1] = signed(light - GREEN_U * blue - GREEN_V * red)
        into[at + 2] = signed(light + BLUE_U * blue)
    }

    /** Taille du tableau que remplit [nv21]. */
    val nv21Size: Int get() = nv21Stride * height + nv21Stride * ((height + 1) / 2)

    /** Largeur des lignes dans le tableau : celle de la caméra quand les couleurs sont déjà mêlées comme il faut. */
    val nv21Stride: Int get() = if (chromaStep == MIXED && chromaStride == stride) stride else width

    /** Range l'image comme le compresseur JPEG l'attend : la lumière, puis les couleurs mêlées, V avant U. */
    fun nv21(into: ByteArray): ByteArray {
        val line = nv21Stride
        if (line == stride) y.duplicate().run { get(into, 0, minOf(remaining(), stride * height)) } else copyLines(into)
        val start = line * height
        // Quand V précède U d'un octet, le plan V contient déjà les deux, dans le bon ordre.
        if (line == stride && vFirst()) {
            v.duplicate().run { get(into, start, minOf(remaining(), into.size - start)) }
            into[start + (height / 2 - 1) * line + width - 1] = u.get(u.limit() - 1)
        } else {
            mix(into, start, line)
        }
        return into
    }

    private fun copyLines(into: ByteArray) {
        val source = y.duplicate()
        for (line in 0 until height) {
            source.position(line * stride)
            source.get(into, line * width, width)
        }
    }

    private fun mix(into: ByteArray, start: Int, line: Int) {
        for (row in 0 until height / 2) {
            var at = start + row * line
            var from = row * chromaStride
            repeat(width / 2) {
                into[at++] = v.get(from)
                into[at++] = u.get(from)
                from += chromaStep
            }
        }
    }

    /** Vérifié sur quelques valeurs : Android ne dit pas dans quel ordre les couleurs sont mêlées. */
    private fun vFirst(): Boolean {
        val last = minOf(v.limit() - 1, u.limit())
        return (0 until CHECKS).all { check ->
            val at = (last - 1).toLong() * check / CHECKS
            val even = (at / MIXED * MIXED).toInt()
            v.get(even + 1) == u.get(even)
        }
    }

    private fun Byte.unsigned() = toInt() and 0xFF

    private fun signed(value: Float) = value.coerceIn(0f, WHITE) / HALF - 1

    private companion object {
        const val GLANCE = 160
        const val MIXED = 2
        const val CHECKS = 64
        const val NEUTRAL = 128
        const val WHITE = 255f
        const val HALF = 127.5f

        // Conversion JFIF, celle des photos.
        const val RED_V = 1.402f
        const val GREEN_U = 0.344136f
        const val GREEN_V = 0.714136f
        const val BLUE_U = 1.772f
    }
}

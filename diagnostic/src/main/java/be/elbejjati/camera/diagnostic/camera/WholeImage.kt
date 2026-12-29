package be.elbejjati.camera.diagnostic.camera

import android.media.Image
import be.elbejjati.camera.diagnostic.model.Detail
import be.elbejjati.camera.diagnostic.model.Spot
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Ce qu'on garde d'une image entière pour en comparer deux façons de la prendre : sa clarté bloc par bloc, et un extrait tel quel. */
object WholeImage {
    const val WIDTH = 512
    const val HEIGHT = 384
    private const val COLUMNS = 32
    private const val ROWS = 24

    /** Points lus par bloc, dans chaque sens : assez pour que le bruit s'annule. */
    private const val POINTS = 12
    private const val PAIR = 2
    private const val MOSAIC = 4

    /**
     * @param blocks moyennes de 32 × 24 blocs : les Y, puis les U, puis les V ; en RAW, les quatre couleurs du filtre l'une après l'autre.
     * @param crop l'extrait, en NV12 ou en RAW 16 bits.
     */
    class Look(val blocks: FloatArray, val crop: ByteArray)

    /** L'endroit de cette image où un rendu se juge le mieux. */
    fun spot(image: Image): Spot {
        val row = image.planes[0].rowStride
        val luma = image.planes[0].buffer
        return Detail.spot(image.width, image.height, WIDTH, HEIGHT) { x, y -> luma.get(y * row + x).toInt() and BYTE }
    }

    /** Coin de l'extrait, aligné sur les paires de points : les couleurs vont par quatre. */
    private fun Spot.left(image: Image) = (x * image.width).roundToInt().coerceIn(0, image.width - WIDTH) / PAIR * PAIR

    private fun Spot.top(image: Image) = (y * image.height).roundToInt().coerceIn(0, image.height - HEIGHT) / PAIR * PAIR

    fun yuv(image: Image, spot: Spot): Look {
        val (luma, blue, red) = image.planes
        val blocks = listOf(luma to 1, blue to PAIR, red to PAIR).flatMap { (plane, shrink) ->
            val buffer = plane.buffer
            means(image.width / shrink, image.height / shrink) { x, y -> buffer.get(y * plane.rowStride + x * plane.pixelStride).toInt() and BYTE }
        }
        return Look(blocks.toFloatArray(), nv12(image, spot.left(image), spot.top(image)))
    }

    private fun nv12(image: Image, left: Int, top: Int): ByteArray {
        val (luma, blue, red) = image.planes
        val out = ByteArray(WIDTH * HEIGHT * 3 / PAIR)
        val rows = luma.buffer.duplicate()
        for (y in 0 until HEIGHT) {
            rows.position((top + y) * luma.rowStride + left)
            rows.get(out, y * WIDTH, WIDTH)
        }
        var next = WIDTH * HEIGHT
        for (y in 0 until HEIGHT / PAIR) for (x in 0 until WIDTH / PAIR) for (plane in listOf(blue, red)) {
            out[next++] = plane.buffer.get((top / PAIR + y) * plane.rowStride + (left / PAIR + x) * plane.pixelStride)
        }
        return out
    }

    fun raw(image: Image, spot: Spot): Look {
        val plane = image.planes[0]
        val values = plane.buffer.duplicate().order(ByteOrder.nativeOrder())
        fun at(x: Int, y: Int) = values.getShort(y * plane.rowStride + x * plane.pixelStride).toInt() and WORD
        val blocks = (0 until MOSAIC).flatMap { color -> means(image.width / PAIR, image.height / PAIR) { x, y -> at(PAIR * x + color % PAIR, PAIR * y + color / PAIR) } }
        val left = spot.left(image)
        val top = spot.top(image)
        val crop = ByteBuffer.allocate(WIDTH * HEIGHT * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) crop.putShort(at(left + x, top + y).toShort())
        return Look(blocks.toFloatArray(), crop.array())
    }

    private inline fun means(width: Int, height: Int, at: (Int, Int) -> Int): List<Float> = List(COLUMNS * ROWS) { block ->
        val left = block % COLUMNS * width / COLUMNS
        val top = block / COLUMNS * height / ROWS
        var sum = 0
        for (y in 0 until POINTS) for (x in 0 until POINTS) sum += at(left + x * (width / COLUMNS) / POINTS, top + y * (height / ROWS) / POINTS)
        sum.toFloat() / (POINTS * POINTS)
    }

    fun bytes(values: FloatArray): ByteArray = ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(values) }.array()

    private const val BYTE = 0xFF
    private const val WORD = 0xFFFF
}

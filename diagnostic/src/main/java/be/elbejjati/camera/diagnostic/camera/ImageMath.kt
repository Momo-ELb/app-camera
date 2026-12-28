package be.elbejjati.camera.diagnostic.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.media.Image
import be.elbejjati.camera.diagnostic.model.FrameStats
import be.elbejjati.camera.diagnostic.model.Plane
import be.elbejjati.camera.diagnostic.model.RawStats
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mesures d'une image et sa version réduite. */
class Look(val stats: FrameStats, val grid: ByteArray)

/** Extrait d'une image ce que les mesures demandent : jamais l'image entière, pour suivre 30 images par seconde. */
object ImageMath {
    private const val DETAIL = 320
    private const val GRID = 80
    private const val RAW_GRID = 120
    private const val CELL = 2
    private const val CELL_VALUES = 4

    fun look(image: Image): Look {
        require(image.format == ImageFormat.YUV_420_888) { "Format inattendu : ${image.format}" }
        val (luma, blue, red) = image.planes
        val overview = grid(luma, image.width, image.height)
        val stats = FrameStats.of(
            detail = detail(luma, image.width, image.height),
            overview = overview,
            blue = grid(blue, image.width / CELL, image.height / CELL),
            red = grid(red, image.width / CELL, image.height / CELL),
        )
        return Look(stats, overview)
    }

    /** Carré central, pixel par pixel. */
    private fun detail(plane: Image.Plane, width: Int, height: Int): Plane {
        val side = minOf(DETAIL, width, height)
        val left = (width - side) / CELL
        val top = (height - side) / CELL
        val values = ByteArray(side * side)
        val buffer = plane.buffer.duplicate()
        for (row in 0 until side) {
            buffer.position((top + row) * plane.rowStride + left)
            buffer.get(values, row * side, side)
        }
        return Plane(side, side, values)
    }

    /** Points répartis sur toute l'image. */
    private fun grid(plane: Image.Plane, width: Int, height: Int): ByteArray {
        val columns = minOf(GRID, width)
        val rows = minOf(GRID, height)
        val buffer = plane.buffer
        return ByteArray(columns * rows) { index ->
            val x = index % columns * width / columns
            val y = index / columns * height / rows
            buffer.get(y * plane.rowStride + x * plane.pixelStride)
        }
    }

    /** Niveaux d'une image RAW : des blocs de 2 × 2 pixels répartis sur le capteur. */
    fun raw(image: Image, sensor: SensorLevels): RawStats {
        val samples = ShortArray(RAW_GRID * RAW_GRID * CELL_VALUES)
        val reader = RawReader(image)
        for (row in 0 until RAW_GRID) for (column in 0 until RAW_GRID) {
            val x = column * (image.width - CELL) / RAW_GRID / CELL * CELL
            val y = row * (image.height - CELL) / RAW_GRID / CELL * CELL
            val start = (row * RAW_GRID + column) * CELL_VALUES
            samples[start] = reader.at(x, y)
            samples[start + 1] = reader.at(x + 1, y)
            samples[start + 2] = reader.at(x, y + 1)
            samples[start + 3] = reader.at(x + 1, y + 1)
        }
        return RawStats.of(samples, sensor.black, sensor.white)
    }

    /** Carré central d'une image RAW, aligné sur le filtre de couleurs. */
    fun rawCrop(image: Image, side: Int): ShortArray {
        val reader = RawReader(image)
        val left = (image.width - side) / CELL / CELL * CELL
        val top = (image.height - side) / CELL / CELL * CELL
        return ShortArray(side * side) { reader.at(left + it % side, top + it / side) }
    }

    fun bytes(values: ShortArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(values)
        return buffer.array()
    }

    /** Contenu d'une image compressée (JPEG, HEIF). */
    fun compressed(image: Image): ByteArray {
        val buffer = image.planes[0].buffer
        return ByteArray(buffer.remaining()).also(buffer::get)
    }

    private class RawReader(image: Image) {
        private val plane = image.planes[0]
        private val values = plane.buffer.duplicate().order(ByteOrder.nativeOrder())

        fun at(x: Int, y: Int): Short = values.getShort(y * plane.rowStride + x * plane.pixelStride)
    }
}

/** Niveaux de noir et de blanc du capteur, pour les quatre pixels du filtre de couleurs. */
class SensorLevels(val black: IntArray, val white: Int) {
    companion object {
        private const val DEFAULT_WHITE = 1023
        private const val POSITIONS = 4

        fun of(info: CameraCharacteristics): SensorLevels {
            val pattern = info.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
            val black = IntArray(POSITIONS) { pattern?.getOffsetForIndex(it % 2, it / 2) ?: 0 }
            return SensorLevels(black, info.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: DEFAULT_WHITE)
        }
    }
}

package be.elbejjati.camera.diagnostic.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.Rect
import be.elbejjati.camera.diagnostic.model.FrameStats
import be.elbejjati.camera.diagnostic.model.Plane
import be.elbejjati.camera.diagnostic.model.Sample
import java.io.ByteArrayOutputStream

/** Mesures sur une photo déjà compressée, avec les mêmes unités que le viseur. */
object JpegMath {
    private const val DETAIL = 512
    private const val GRID = 80
    private const val OVERVIEW_WIDTH = 1000
    private const val PHOTO_QUALITY = 82
    private const val CROP_QUALITY = 92
    private const val RED = 0.299
    private const val GREEN = 0.587
    private const val BLUE = 0.114
    private const val CHROMA_BLUE = 0.564
    private const val CHROMA_RED = 0.713
    private const val CHROMA_ZERO = 128

    fun sample(jpeg: ByteArray): Sample {
        val overview = overview(jpeg)
        val points = IntArray(GRID * GRID) { index ->
            overview.getPixel(index % GRID * overview.width / GRID, index / GRID * overview.height / GRID)
        }
        val crop = center(jpeg)
        val pixels = IntArray(crop.width * crop.height)
        crop.getPixels(pixels, 0, crop.width, 0, 0, crop.width, crop.height)
        val luma = ByteArray(points.size) { luma(points[it]).toInt().toByte() }
        val stats = FrameStats.of(
            detail = Plane(crop.width, crop.height, ByteArray(pixels.size) { luma(pixels[it]).toInt().toByte() }),
            overview = luma,
            blue = ByteArray(points.size) { chroma(Color.blue(points[it]), points[it], CHROMA_BLUE) },
            red = ByteArray(points.size) { chroma(Color.red(points[it]), points[it], CHROMA_RED) },
        )
        overview.recycle()
        crop.recycle()
        return Sample(stats, exposureNs = null, iso = null, grid = FloatArray(points.size) { luma(points[it]).toFloat() })
    }

    /** Photo réduite, pour savoir ce que l'objectif regardait. */
    fun small(jpeg: ByteArray): ByteArray = overview(jpeg).compressed(PHOTO_QUALITY)

    /** Carré central en pleine résolution, pour comparer le grain et la netteté à l'œil. */
    fun crop(jpeg: ByteArray): ByteArray = center(jpeg).compressed(CROP_QUALITY)

    private fun overview(jpeg: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = (bounds.outWidth / OVERVIEW_WIDTH).coerceAtLeast(1) }
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: throw CameraFailure("photo", "illisible")
    }

    private fun center(jpeg: ByteArray): Bitmap {
        val decoder = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
        try {
            val side = minOf(DETAIL, decoder.width, decoder.height)
            val left = (decoder.width - side) / 2
            val top = (decoder.height - side) / 2
            return decoder.decodeRegion(Rect(left, top, left + side, top + side), null)
                ?: throw CameraFailure("photo", "centre illisible")
        } finally {
            decoder.recycle()
        }
    }

    private fun Bitmap.compressed(quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        compress(Bitmap.CompressFormat.JPEG, quality, out)
        recycle()
        return out.toByteArray()
    }

    private fun luma(color: Int) = RED * Color.red(color) + GREEN * Color.green(color) + BLUE * Color.blue(color)

    private fun chroma(channel: Int, color: Int, scale: Double) =
        ((channel - luma(color)) * scale + CHROMA_ZERO).toInt().coerceIn(0, 255).toByte()

    /** Contenu de la gain map d'une photo Ultra HDR : vide, elle vaut la même chose partout. */
    class GainMapStats(val width: Int, val height: Int, val lowest: Int, val highest: Int, val maxRatio: Float) {
        val useful: Boolean get() = highest - lowest > FLAT_MARGIN && maxRatio > 1f
    }

    fun gainMap(jpeg: ByteArray): GainMapStats? {
        val bitmap = overview(jpeg)
        try {
            val map: Gainmap = bitmap.gainmap ?: return null
            val contents = map.gainmapContents
            val readable = if (contents.config == Bitmap.Config.HARDWARE) contents.copy(Bitmap.Config.ARGB_8888, false) else contents
            var lowest = Int.MAX_VALUE
            var highest = Int.MIN_VALUE
            for (index in 0 until GRID * GRID) {
                val color = readable.getPixel(index % GRID * readable.width / GRID, index / GRID * readable.height / GRID)
                // Une gain map à un seul canal est rangée dans l'alpha ou répétée dans les trois couleurs.
                val value = if (readable.config == Bitmap.Config.ALPHA_8) Color.alpha(color) else maxOf(Color.red(color), Color.green(color), Color.blue(color))
                lowest = minOf(lowest, value)
                highest = maxOf(highest, value)
            }
            return GainMapStats(readable.width, readable.height, lowest, highest, map.ratioMax.max())
        } finally {
            bitmap.recycle()
        }
    }

    private const val FLAT_MARGIN = 4
}

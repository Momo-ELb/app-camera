package be.elbejjati.camera.support

import java.nio.ByteBuffer

/** Relit les informations d'un JPEG sans passer par le code qui les écrit. */
class TiffReader private constructor(private val tiff: ByteBuffer) {
    private class Entry(val type: Int, val count: Int, val at: Int)

    private val main = directory(tiff.getInt(4))
    private val exif = main[0x8769]?.let { directory(tiff.getInt(it.at)) }.orEmpty()
    private val gps = main[0x8825]?.let { directory(tiff.getInt(it.at)) }.orEmpty()

    fun text(tag: Int): String? = (main + exif)[tag]?.let(::text)
    fun number(tag: Int): Long? = (main + exif)[tag]?.let { if (it.type == 3) tiff.getShort(it.at).toLong() and 0xFFFF else tiff.getInt(it.at).toLong() }
    fun rational(tag: Int): List<Pair<Long, Long>> = rational((main + exif).getValue(tag))
    fun gpsText(tag: Int): String? = gps[tag]?.let(::text)
    fun gpsRational(tag: Int): List<Pair<Long, Long>> = rational(gps.getValue(tag))

    private fun directory(start: Int): Map<Int, Entry> = (0 until tiff.getShort(start)).associate { index ->
        val at = start + 2 + index * 12
        val type = tiff.getShort(at + 2).toInt()
        val count = tiff.getInt(at + 4)
        val size = count * SIZES.getValue(type)
        (tiff.getShort(at).toInt() and 0xFFFF) to Entry(type, count, if (size <= 4) at + 8 else tiff.getInt(at + 8))
    }

    private fun text(entry: Entry) = ByteArray(entry.count) { tiff.get(entry.at + it) }.toString(Charsets.US_ASCII).trimEnd('\u0000')

    private fun rational(entry: Entry) = List(entry.count) { tiff.getInt(entry.at + it * 8).toLong() to tiff.getInt(entry.at + it * 8 + 4).toLong() }

    companion object {
        private val SIZES = mapOf(1 to 1, 2 to 1, 3 to 2, 4 to 4, 5 to 8, 7 to 1)

        fun of(jpeg: ByteArray): TiffReader {
            val length = (jpeg[4].toInt() and 0xFF shl 8) or (jpeg[5].toInt() and 0xFF)
            check(jpeg.copyOfRange(6, 10).toString(Charsets.US_ASCII) == "Exif")
            return TiffReader(ByteBuffer.wrap(jpeg.copyOfRange(12, 4 + length)).slice())
        }
    }
}

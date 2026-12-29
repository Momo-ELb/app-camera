package be.elbejjati.camera.model

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

data class GeoPoint(val latitude: Double, val longitude: Double, val altitude: Double?, val millis: Long)

/**
 * Ce qu'on sait d'une photo au moment où elle est prise.
 *
 * @param making comment l'app l'a faite, en anglais et sans accent : le commentaire de l'EXIF n'accepte sûrement que ça.
 */
data class ShotInfo(
    val millis: Long,
    val rotation: Int,
    val width: Int = 0,
    val height: Int = 0,
    val exposureNs: Long? = null,
    val iso: Int? = null,
    val aperture: Float? = null,
    val focalMm: Float? = null,
    val focal: Int? = null,
    val place: GeoPoint? = null,
    val making: String? = null,
)

/**
 * Écrit les informations d'une photo que l'app compresse elle-même, comme celles d'une rafale. Le téléphone le fait déjà
 * pour les autres.
 */
class ExifWriter(private val maker: String, private val model: String, private val software: String) {

    /** @param burst identifiant commun aux photos d'une rafale, pour que les galeries les regroupent. */
    fun insert(jpeg: ByteArray, info: ShotInfo, burst: String? = null, zone: ZoneId = ZoneId.systemDefault()): ByteArray {
        require(jpeg.size > 2 && jpeg[0] == SOI_FIRST && jpeg[1] == SOI_SECOND) { "Ce n'est pas un JPEG" }
        val out = ByteArrayOutputStream(jpeg.size + EXTRA)
        out.write(jpeg, 0, 2)
        out.segment(EXIF + tiff(info, zone))
        burst?.let { out.segment(XMP + burstXmp(it).toByteArray()) }
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.segment(content: ByteArray) {
        val length = content.size + 2
        require(length <= MAX_SEGMENT) { "Segment trop long" }
        write(MARKER)
        write(APP1)
        write(length shr BYTE)
        write(length and LOW_BYTE)
        write(content)
    }

    private fun tiff(info: ShotInfo, zone: ZoneId): ByteArray {
        val time = Instant.ofEpochMilli(info.millis).atZone(zone)
        val date = DATE.format(time)
        val offset = OFFSET.format(time)
        val main = Directory()
            .text(0x010F, maker).text(0x0110, model).short(0x0112, orientation(info.rotation))
            .rational(0x011A, 72, 1).rational(0x011B, 72, 1).short(0x0128, 2)
            .text(0x0131, software).text(0x0132, date).short(0x0213, 1)
        val exif = Directory()
        info.exposureNs?.takeIf { it > 0 }?.let { exif.exposure(it) }
        info.aperture?.takeIf { it > 0 }?.let { exif.rational(0x829D, (it * CENTI).roundToLong(), CENTI.toLong()) }
        info.iso?.let { exif.short(0x8827, it) }
        exif.raw(0x9000, "0232".toByteArray()).text(0x9003, date).text(0x9004, date)
            .text(0x9010, offset).text(0x9011, offset).raw(0x9101, byteArrayOf(1, 2, 3, 0))
        info.focalMm?.let { exif.rational(0x920A, (it * CENTI).roundToLong(), CENTI.toLong()) }
        info.making?.let { exif.raw(0x9286, COMMENT + it.toByteArray(Charsets.US_ASCII)) }
        exif.text(0x9291, "%03d".format(Locale.ROOT, time.nano / NANOS_PER_MILLI)).short(0xA001, 1)
        if (info.width > 0) exif.long(0xA002, info.width.toLong()).long(0xA003, info.height.toLong())
        info.focal?.let { exif.short(0xA405, it) }
        return Tiff(main, exif, info.place?.let(::gps)).bytes()
    }

    /** Une pose s'écrit en fraction : 1/125, ou 13/10 au-delà d'une seconde. */
    private fun Directory.exposure(nanos: Long) {
        val seconds = nanos / NANOS
        if (seconds < 1) rational(0x829A, 1, (1 / seconds).roundToLong()) else rational(0x829A, (seconds * DECI).roundToLong(), DECI.toLong())
    }

    private fun gps(place: GeoPoint): Directory {
        val time = Instant.ofEpochMilli(place.millis).atZone(ZoneOffset.UTC)
        val directory = Directory()
            .bytes(0x0000, byteArrayOf(2, 3, 0, 0))
            .text(0x0001, if (place.latitude < 0) "S" else "N").degrees(0x0002, place.latitude)
            .text(0x0003, if (place.longitude < 0) "W" else "E").degrees(0x0004, place.longitude)
        place.altitude?.let {
            directory.bytes(0x0005, byteArrayOf(if (it < 0) 1 else 0)).rational(0x0006, (abs(it) * CENTI).roundToLong(), CENTI.toLong())
        }
        return directory
            .rationals(0x0007, listOf(time.hour.toLong() to 1L, time.minute.toLong() to 1L, time.second.toLong() to 1L))
            .text(0x001D, GPS_DATE.format(time))
    }

    private fun Directory.degrees(tag: Int, value: Double): Directory {
        val total = abs(value)
        val degrees = total.toInt()
        val minutes = ((total - degrees) * SIXTY).toInt()
        val seconds = ((total - degrees) * SIXTY - minutes) * SIXTY
        return rationals(tag, listOf(degrees.toLong() to 1L, minutes.toLong() to 1L, (seconds * SECOND_PARTS).roundToLong() to SECOND_PARTS))
    }

    private fun burstXmp(id: String) = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
        <rdf:Description rdf:about="" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:BurstID="$id"/>
        </rdf:RDF></x:xmpmeta>
    """.trimIndent()

    companion object {
        private const val SOI_FIRST = 0xFF.toByte()
        private const val SOI_SECOND = 0xD8.toByte()
        private const val MARKER = 0xFF
        private const val APP1 = 0xE1
        private const val BYTE = 8
        private const val LOW_BYTE = 0xFF
        private const val MAX_SEGMENT = 0xFFFF
        private const val EXTRA = 2_000
        private const val NANOS = 1e9
        private const val NANOS_PER_MILLI = 1_000_000
        private const val CENTI = 100f
        private const val DECI = 10.0
        private const val SIXTY = 60
        private const val SECOND_PARTS = 10_000L
        private val EXIF = "Exif\u0000\u0000".toByteArray()
        private val COMMENT = "ASCII\u0000\u0000\u0000".toByteArray()
        private val XMP = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray()
        private val DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
        private val GPS_DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.ROOT)
        private val OFFSET = DateTimeFormatter.ofPattern("xxx", Locale.ROOT)

        /** Code EXIF d'une image à tourner de [rotation] degrés dans le sens des aiguilles d'une montre. */
        fun orientation(rotation: Int): Int = when (rotation) {
            SensorView.QUARTER_TURN -> 6
            SensorView.HALF_TURN -> 3
            SensorView.THREE_QUARTERS -> 8
            else -> 1
        }
    }
}

/** Une liste d'informations au format TIFF, triée par numéro comme la norme le demande. */
private class Directory {
    private class Entry(val type: Int, val count: Int, val content: ByteArray)

    private val entries = sortedMapOf<Int, Entry>()

    val size: Int get() = COUNT + entries.size * ENTRY + NEXT + entries.values.sumOf { spare(it) }

    fun text(tag: Int, value: String) = apply { value.toByteArray(Charsets.US_ASCII).let { put(tag, 2, it.size + 1, it + 0) } }
    fun bytes(tag: Int, value: ByteArray) = apply { put(tag, 1, value.size, value) }
    fun raw(tag: Int, value: ByteArray) = apply { put(tag, 7, value.size, value) }
    fun short(tag: Int, value: Int) = apply { put(tag, 3, 1, number(value.toLong().coerceIn(0, MAX_SHORT), 2)) }
    fun long(tag: Int, value: Long) = apply { put(tag, 4, 1, number(value, 4)) }
    fun rational(tag: Int, over: Long, under: Long) = rationals(tag, listOf(over to under))
    fun rationals(tag: Int, values: List<Pair<Long, Long>>) = apply {
        put(tag, 5, values.size, values.fold(ByteArray(0)) { all, (over, under) -> all + number(over, 4) + number(under, 4) })
    }

    private fun put(tag: Int, type: Int, count: Int, content: ByteArray) {
        entries[tag] = Entry(type, count, content)
    }

    /** Place prise après la liste : les valeurs de plus de quatre octets y sont rangées, sur un nombre pair d'octets. */
    private fun spare(entry: Entry) = if (entry.content.size <= INLINE) 0 else entry.content.size + entry.content.size % 2

    fun writeTo(out: ByteArrayOutputStream, start: Int) {
        var at = start + COUNT + entries.size * ENTRY + NEXT
        out.write(number(entries.size.toLong(), 2))
        for ((tag, entry) in entries) {
            out.write(number(tag.toLong(), 2))
            out.write(number(entry.type.toLong(), 2))
            out.write(number(entry.count.toLong(), 4))
            if (entry.content.size <= INLINE) {
                out.write(entry.content.copyOf(INLINE))
            } else {
                out.write(number(at.toLong(), 4))
                at += spare(entry)
            }
        }
        out.write(ByteArray(NEXT))
        for (entry in entries.values.filter { it.content.size > INLINE }) {
            out.write(entry.content)
            if (entry.content.size % 2 != 0) out.write(0)
        }
    }

    companion object {
        private const val COUNT = 2
        private const val ENTRY = 12
        private const val NEXT = 4
        private const val INLINE = 4
        private const val MAX_SHORT = 0xFFFFL

        /** Gros-boutiste, comme l'annonce l'en-tête « MM ». */
        fun number(value: Long, bytes: Int) = ByteArray(bytes) { (value shr (8 * (bytes - 1 - it))).toByte() }
    }
}

/** L'en-tête TIFF puis ses listes. Chacune donne l'adresse de la suivante, connue dès que leur taille l'est. */
private class Tiff(private val main: Directory, private val exif: Directory, private val gps: Directory?) {
    fun bytes(): ByteArray {
        // Les deux adresses font partie de la première liste : on les inscrit d'abord, leur valeur ne change pas sa taille.
        main.long(EXIF_POINTER, 0)
        gps?.let { main.long(GPS_POINTER, 0) }
        val exifAt = HEADER.size + main.size
        val gpsAt = exifAt + exif.size
        main.long(EXIF_POINTER, exifAt.toLong())
        gps?.let { main.long(GPS_POINTER, gpsAt.toLong()) }
        val out = ByteArrayOutputStream()
        out.write(HEADER)
        main.writeTo(out, HEADER.size)
        exif.writeTo(out, exifAt)
        gps?.writeTo(out, gpsAt)
        return out.toByteArray()
    }

    private companion object {
        val HEADER = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8)
        const val EXIF_POINTER = 0x8769
        const val GPS_POINTER = 0x8825
    }
}

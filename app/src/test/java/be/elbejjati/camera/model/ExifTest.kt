package be.elbejjati.camera.model

import be.elbejjati.camera.support.TiffReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Les informations inscrites dans une photo de rafale, relues octet par octet. */
class ExifTest {
    private val writer = ExifWriter("Marque", "Modèle test", "Caméra 0.1")
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0, 2)
    private val info = ShotInfo(
        millis = 1_798_484_652_345L, rotation = 90, width = 4000, height = 3000, exposureNs = 8_000_000, iso = 200, aperture = 1.9f,
        focalMm = 6.08f, focal = 24, place = GeoPoint(-50.8503, 4.3517, 56.5, 1_798_484_652_345L),
    )

    private fun read(info: ShotInfo, burst: String? = null) = TiffReader.of(writer.insert(jpeg, info, burst, ZoneId.of("Europe/Brussels")))

    @Test
    fun `la date, le sens et l'exposition se relisent`() {
        val exif = read(info)
        assertEquals("Marque", exif.text(0x010F))
        assertEquals(6L, exif.number(0x0112))
        assertEquals("2026:12:28 20:04:12", exif.text(0x9003))
        assertEquals("+01:00", exif.text(0x9011))
        assertEquals("345", exif.text(0x9291))
        assertEquals(1L to 125L, exif.rational(0x829A).single())
        assertEquals(200L, exif.number(0x8827))
        assertEquals(190L to 100L, exif.rational(0x829D).single())
        assertEquals(608L to 100L, exif.rational(0x920A).single())
        assertEquals(24L, exif.number(0xA405))
        assertEquals(4000L, exif.number(0xA002))
    }

    @Test
    fun `la position se relit au mètre près, au sud comme au nord`() {
        val exif = read(info)
        assertEquals("S", exif.gpsText(0x0001))
        assertEquals("E", exif.gpsText(0x0003))
        val latitude = exif.gpsRational(0x0002).map { (over, under) -> over.toDouble() / under }.let { (d, m, s) -> d + m / 60 + s / 3600 }
        assertEquals(50.8503, latitude, 0.00001)
        assertEquals("2026:12:28", exif.gpsText(0x001D))
        assertEquals(listOf(19L to 1L, 4L to 1L, 12L to 1L), exif.gpsRational(0x0007))
    }

    @Test
    fun `une pose longue s'écrit en secondes, et ce qu'on ignore n'est pas inventé`() {
        assertEquals(13L to 10L, read(info.copy(exposureNs = 1_300_000_000)).rational(0x829A).single())
        val bare = read(ShotInfo(millis = info.millis, rotation = 0))
        assertEquals(1L, bare.number(0x0112))
        assertNull(bare.number(0x8827))
        assertNull(bare.number(0x8825))
    }

    @Test
    fun `une photo Auto dit comment elle a été faite`() {
        assertEquals("ASCII\u0000\u0000\u0000Auto, 8 images", read(info.copy(making = "Auto, 8 images")).text(0x9286))
        assertNull(read(info).text(0x9286))
    }

    @Test
    fun `les photos d'une rafale portent le même identifiant`() {
        val bytes = writer.insert(jpeg, info, "a1b2", ZoneId.of("UTC"))
        assertTrue("BurstID=\"a1b2\"" in bytes.toString(Charsets.ISO_8859_1))
        assertArrayEquals("l'image n'est pas touchée", jpeg.drop(2).toByteArray(), bytes.takeLast(jpeg.size - 2).toByteArray())
    }

    @Test
    fun `chaque sens de prise de vue a son code`() {
        assertEquals(listOf(1, 6, 3, 8), listOf(0, 90, 180, 270).map(ExifWriter::orientation))
    }

    @Test
    fun `un fichier qui n'est pas un JPEG est refusé`() {
        assertThrows(IllegalArgumentException::class.java) { writer.insert(byteArrayOf(1, 2, 3), info) }
    }
}

package be.elbejjati.camera.diagnostic.camera

import android.graphics.ImageFormat
import android.graphics.Point
import android.graphics.Rect
import android.util.JsonReader
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.diagnostic.model.number
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Tout ce que le téléphone annonce doit s'écrire en JSON strict, lisible par n'importe quel outil. */
@RunWith(AndroidJUnit4::class)
class DescribeTest {
    @Test
    fun `chaque type annoncé par une caméra s'écrit en JSON strict`() {
        val values = listOf(
            null, true, 3, 4L, 2.toByte(), 0.1f, 1e-9, Float.NaN, Double.POSITIVE_INFINITY, "texte \"cité\"",
            Rational(1, 3), Size(4000, 3000), SizeF(8.2f, 6.1f), Range(1, 30), Range(0.6f, 20f), Rect(0, 0, 4, 3), Point(1, 2),
            android.util.Pair(0.5, 1.5), 1 to 2, intArrayOf(1, 2), longArrayOf(3), floatArrayOf(1.5f, Float.NaN), doubleArrayOf(2.0),
            byteArrayOf(1), booleanArrayOf(true, false), arrayOf(Rational(1, 6), Rational(2, 6)), arrayOf(Size(1, 2)), setOf("2", "3"),
        )
        val text = Describe.value(values).toString()
        JsonReader(text.reader()).use { it.skipValue() }
        assertEquals(values.size, (Describe.value(values) as JsonArray).size)
    }

    @Test
    fun `une fraction reste une fraction`() {
        assertEquals("\"1/3\"", Describe.value(Rational(1, 3)).toString())
    }

    @Test
    fun `une longue table est résumée par sa taille et son début`() {
        val summary = Describe.value(FloatArray(5000) { it.toFloat() }) as JsonObject
        assertEquals(5000.0, summary.number("size"))
        assertEquals(12, (summary["start"] as JsonArray).size)
    }

    @Test
    fun `les formats d'image ont un nom lisible`() {
        assertEquals("RAW_SENSOR", Describe.formatName(ImageFormat.RAW_SENSOR))
        assertEquals("JPEG_R", Describe.formatName(ImageFormat.JPEG_R))
        assertEquals("0x999", Describe.formatName(0x999))
    }
}

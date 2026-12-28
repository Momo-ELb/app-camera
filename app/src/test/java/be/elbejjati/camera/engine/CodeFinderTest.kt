package be.elbejjati.camera.engine

import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.YuvPlanes
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

/** De vrais QR codes, posés dans une image comme celle du viseur. */
class CodeFinderTest {
    private val width = 960
    private val height = 720
    private val finder = ZxingCodeFinder()

    /** Un code de 300 points, à 200 points du bord gauche et 150 du haut, sur une table grise. */
    private fun image(text: String?, inverted: Boolean = false, stride: Int = width + 32): YuvPlanes {
        val light = ByteArray(stride * height) { 140.toByte() }
        text?.let {
            val code = QRCodeWriter().encode(it, BarcodeFormat.QR_CODE, SIZE, SIZE)
            for (y in 0 until SIZE) for (x in 0 until SIZE) light[(TOP + y) * stride + LEFT + x] = (if (code[x, y] != inverted) 20 else 235).toByte()
        }
        val grey = ByteBuffer.wrap(ByteArray(width * height / 4) { 128.toByte() })
        return YuvPlanes(width, height, ByteBuffer.wrap(light), stride, grey, grey, width / 2, 1)
    }

    /** Un essai sur deux cherche un code clair sur fond sombre : deux essais suffisent toujours. */
    private fun find(planes: YuvPlanes): CodeHit? = finder.find(planes) ?: finder.find(planes)

    @Test
    fun `un lien se lit, et son contour tombe sur le code`() {
        val hit = find(image("https://cafeduport.example/menu"))
        assertNotNull(hit)
        assertEquals("cafeduport.example", (hit!!.content as CodeContent.Link).host)
        val (topLeft, _, bottomRight, _) = hit.corners
        // La marge blanche autour du code fait partie de l'image : le contour est un peu à l'intérieur du carré.
        assertEquals((LEFT + SIZE / 2f) / width, (topLeft.x + bottomRight.x) / 2, 0.01f)
        assertEquals((TOP + SIZE / 2f) / height, (topLeft.y + bottomRight.y) / 2, 0.01f)
        assertEquals("un contour de presque toute la largeur du code", SIZE * 0.78f / width, bottomRight.x - topLeft.x, 0.08f)
    }

    @Test
    fun `un code en négatif se lit aussi`() = assertEquals("Café du Port", (find(image("WIFI:S:Café du Port;;", inverted = true))?.content as? CodeContent.Wifi)?.name)

    @Test
    fun `une image sans code ne donne rien`() = assertNull(find(image(null)))

    private companion object {
        const val SIZE = 300
        const val LEFT = 200
        const val TOP = 150
    }
}

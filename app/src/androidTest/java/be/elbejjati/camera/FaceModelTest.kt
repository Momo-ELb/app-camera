package be.elbejjati.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import be.elbejjati.camera.engine.BlazeFaceFinder
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.YuvPlanes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/**
 * Le vrai modèle de visages, avec son moteur, sur le portrait officiel d'Eileen Collins (NASA, domaine public) posé dans une
 * image comme celle du viseur, dans les quatre sens.
 */
@RunWith(AndroidJUnit4::class)
class FaceModelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val finder = BlazeFaceFinder(instrumentation.targetContext)
    private val portrait: Bitmap = instrumentation.context.assets.open("portrait_nasa.jpg").use(BitmapFactory::decodeStream)

    /** L'image du capteur, couchée : le portrait y est tourné comme si le téléphone était tenu dans l'autre sens. */
    private fun sensor(rotation: Int): YuvPlanes {
        val turned = Bitmap.createBitmap(portrait, 0, 0, portrait.width, portrait.height, Matrix().apply { postRotate(-rotation.toFloat()) }, true)
        val light = ByteArray(WIDTH * HEIGHT) { 90 }
        val blue = ByteArray(WIDTH * HEIGHT / 4) { 128.toByte() }
        val red = blue.copyOf()
        for (y in 0 until turned.height) for (x in 0 until turned.width) {
            val color = turned.getPixel(x, y)
            val (r, g, b) = Triple(Color.red(color), Color.green(color), Color.blue(color))
            val at = (TOP + y) * WIDTH + LEFT + x
            light[at] = (0.299 * r + 0.587 * g + 0.114 * b).toInt().toByte()
            if (x % 2 == 0 && y % 2 == 0) {
                val chroma = (TOP + y) / 2 * (WIDTH / 2) + (LEFT + x) / 2
                blue[chroma] = (128 - 0.169 * r - 0.331 * g + 0.5 * b).toInt().coerceIn(0, 255).toByte()
                red[chroma] = (128 + 0.5 * r - 0.419 * g - 0.081 * b).toInt().coerceIn(0, 255).toByte()
            }
        }
        return YuvPlanes(WIDTH, HEIGHT, ByteBuffer.wrap(light), WIDTH, ByteBuffer.wrap(blue), ByteBuffer.wrap(red), WIDTH / 2, 1)
    }

    @Test
    fun leVisageEstTrouveDansTousLesSens() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val faces: List<Face> = finder.find(sensor(rotation), rotation)
            assertEquals("à $rotation°", 1, faces.size)
            val face = faces.single()
            assertTrue("deux yeux", face.eyes.size == 2)
            // Dans la photo droite de 384 points, le visage est centré en (169, 91). On le retrouve tourné sur le capteur.
            val (x, y) = when (rotation) {
                90 -> 91f to 384f - 169f
                180 -> 384f - 169f to 384f - 91f
                270 -> 384f - 91f to 169f
                else -> 169f to 91f
            }
            assertEquals("à $rotation°", (LEFT + x) / WIDTH, face.box.center.x, 0.03f)
            assertEquals("à $rotation°", (TOP + y) / HEIGHT, face.box.center.y, 0.03f)
        }
    }

    @Test
    fun uneImageVideNeDonneRien() {
        val grey = ByteBuffer.wrap(ByteArray(WIDTH * HEIGHT / 4) { 128.toByte() })
        val empty = YuvPlanes(WIDTH, HEIGHT, ByteBuffer.wrap(ByteArray(WIDTH * HEIGHT) { 100 }), WIDTH, grey, grey, WIDTH / 2, 1)
        assertEquals(emptyList<Face>(), finder.find(empty, 90))
    }

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 720
        const val LEFT = 200
        const val TOP = 160
    }
}

package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lecture du modèle de visages et passage de son image au capteur. */
class FacesTest {
    private val boxes = FloatArray(FaceDecoder.CELLS * FaceDecoder.VALUES)
    private val scores = FloatArray(FaceDecoder.CELLS) { -20f }

    /** Un visage de [size] points, vu par la case ([column], [row]). */
    private fun face(column: Int, row: Int, size: Float, score: Float, shift: Float = 0f) {
        val cell = row * 48 + column
        scores[cell] = score
        val at = cell * FaceDecoder.VALUES
        boxes[at] = shift
        boxes[at + 2] = size
        boxes[at + 3] = size
        boxes[at + 4] = -size / 4
        boxes[at + 5] = -size / 8
        boxes[at + 6] = size / 4
        boxes[at + 7] = -size / 8
    }

    @Test
    fun `sans visage, la liste est vide`() = assertEquals(emptyList<RawFace>(), FaceDecoder.decode(boxes, scores))

    @Test
    fun `un visage donne sa boîte et ses deux yeux`() {
        face(column = 24, row = 12, size = 48f, score = 4f)
        val face = FaceDecoder.decode(boxes, scores).single()
        assertEquals(24.5f / 48, (face.left + face.right) / 2, 0.001f)
        assertEquals(12.5f / 48, (face.top + face.bottom) / 2, 0.001f)
        assertEquals(0.25f, face.right - face.left, 0.001f)
        assertEquals(2, face.eyes.size)
        assertTrue(face.eyes[0].x < face.eyes[1].x)
        assertEquals(0.982f, face.score, 0.001f)
    }

    @Test
    fun `plusieurs réponses pour un visage n'en font qu'un`() {
        face(24, 12, 48f, 4f)
        face(25, 12, 48f, 2f, shift = -4f)
        face(8, 40, 30f, 3f)
        assertEquals(2, FaceDecoder.decode(boxes, scores).size)
    }

    @Test
    fun `une réponse douteuse est écartée`() {
        face(24, 12, 48f, 0.1f)
        assertTrue(FaceDecoder.decode(boxes, scores).isEmpty())
    }

    /**
     * Vraie sortie du modèle pour le portrait officiel d'Eileen Collins (NASA, domaine public), réduit à 144 points et posé
     * au centre de l'image d'entrée. Son visage est centré sur le point (225, 121) de la photo de 512 points.
     */
    @Test
    fun `sur une vraie photo, le visage et les yeux sont au bon endroit`() {
        javaClass.getResource("/face_output.txt")!!.readText().lines().filter { it.isNotBlank() }.forEach { line ->
            val values = line.split(' ')
            val cell = values[0].toInt()
            scores[cell] = values[1].toFloat()
            repeat(FaceDecoder.VALUES) { boxes[cell * FaceDecoder.VALUES + it] = values[2 + it].toFloat() }
        }
        fun photo(value: Float) = (value * FaceDecoder.INPUT - 24) / 144 * 512
        val face = FaceDecoder.decode(boxes, scores).single()
        assertEquals(225f, photo((face.left + face.right) / 2), 6f)
        assertEquals(121f, photo((face.top + face.bottom) / 2), 6f)
        assertEquals(107f, photo(face.right) - photo(face.left), 6f)
        assertEquals(202f, photo(face.eyes[0].x), 8f)
        assertEquals(249f, photo(face.eyes[1].x), 8f)
    }

    @Test
    fun `téléphone debout, l'image du modèle est redressée et centrée`() {
        val frame = FaceFrame(rotation = 90, ratio = 4f / 3)
        assertNull("marge de gauche", frame.source(0.05f, 0.5f))
        val top = frame.source(0.5f, 0.001f)
        assertNotNull(top)
        assertEquals("le haut de l'image est la gauche du capteur", 0.001f, top!!.x, 0.01f)
        assertEquals(0.5f, top.y, 0.01f)
    }

    @Test
    fun `téléphone couché, l'image garde son sens`() {
        val frame = FaceFrame(rotation = 0, ratio = 4f / 3)
        assertNull("marge du haut", frame.source(0.5f, 0.05f))
        val point = frame.source(0.25f, 0.5f)!!
        assertEquals(0.25f, point.x, 0.001f)
        assertEquals(0.5f, point.y, 0.001f)
    }

    @Test
    fun `la boîte d'un visage revient à sa place sur le capteur`() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val frame = FaceFrame(rotation, 4f / 3)
            val face = frame.toSensor(RawFace(0.4f, 0.3f, 0.6f, 0.5f, listOf(ViewPoint(0.45f, 0.38f), ViewPoint(0.55f, 0.38f)), 0.9f))
            assertEquals("$rotation", frame.source(0.45f, 0.38f), face.eyes[0])
            assertTrue("$rotation", face.box.left < face.box.right && face.box.top < face.box.bottom)
            assertTrue("$rotation", face.eyes.all { it.x in face.box.left..face.box.right && it.y in face.box.top..face.box.bottom })
        }
    }
}

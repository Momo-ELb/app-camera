package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideTest {
    @Test
    fun `le zoom va au plus large, au plus long et revient, d'un pas régulier`() {
        val path = Glide.path(widest = 0.7f, longest = 8f)
        assertEquals(1f, path.last(), 0.001f)
        assertEquals(0.7f, path.min(), 0.001f)
        assertEquals(8f, path.max(), 0.001f)
        assertTrue(path.indexOf(path.min()) < path.indexOf(path.max()))
        assertTrue("jamais un saut", (listOf(1f) + path).zipWithNext().all { (a, b) -> maxOf(a / b, b / a) < 1.045f })
    }

    @Test
    fun `une caméra sans zoom n'a pas de chemin à faire`() = assertEquals(emptyList<Float>(), Glide.path(1f, 1f))

    @Test
    fun `un arrêt et un changement d'objectif se retrouvent, avec leur zoom`() {
        fun at(frame: Int, zoom: Float, lens: String, iso: Int = 100) = Moment(frame * 33_333_333L, zoom, lens, 10_000_000, iso)
        val told = Glide.told(listOf(at(0, 2.9f, "2"), at(1, 2.95f, "2"), at(2, 3f, "3", iso = 150), at(6, 3.1f, "3"), at(5, 3.05f, "3")))
        val switch = told.getValue("switches").jsonArray.single().jsonObject
        assertEquals(listOf("2", "3"), listOf("from", "to").map { switch.text(it) })
        assertEquals("1.5", switch.getValue("light").jsonPrimitive.content)
        val gap = told.getValue("gaps").jsonArray.single().jsonObject
        assertEquals("100.0", gap.getValue("ms").jsonPrimitive.content)
        assertEquals("rien n'a été vu", 0, Glide.told(emptyList()).getValue("switches").jsonArray.size)
    }
}

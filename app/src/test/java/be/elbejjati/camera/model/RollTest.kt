package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** La fiche qui permet de refaire une photo, et ce qu'on lit d'une photo faite. */
class RollTest {
    private val sheet = RollSheet(
        recipe = Recipe(HdrLevel.STRONG, Rendering.CONTRASTED),
        seen = 0.42f,
        frame = ViewFrame(0.951f, 0.001f, -0.002f, -0.004f, 0.006f),
        part = ViewPart(0.8f, 0.6f),
        size = Pixels(4000, 3000),
        info = ShotInfo(
            1_798_484_652_000, 90, 4000, 3000, exposureNs = 8_333_333, iso = 100, aperture = 1.9f, focalMm = 5.4f, focal = 24,
            place = GeoPoint(50.85, 4.35, 20.0, 1_798_484_600_000), making = "Auto 8+0 images",
        ),
        colors = List(12) { it * 0.1f },
        images = 8,
    )

    @Test
    fun `une fiche se relit à l'identique, avec ou sans ce qui manque parfois`() {
        assertEquals(sheet, RollJson.read(RollJson.write(sheet)))
        val bare = sheet.copy(seen = null, info = ShotInfo(5, 0, 4000, 3000, place = GeoPoint(1.0, 2.0, null, 3)))
        assertEquals(bare, RollJson.read(RollJson.write(bare)))
    }

    @Test
    fun `une fiche coupée, étrangère ou incomplète ne sert pas`() {
        val whole = RollJson.write(sheet)
        listOf("", "[]", "{}", whole.dropLast(5), whole.replace("STRONG", "ENORMOUS"), whole.replace("[4000,3000]", "[0,3000]"), whole.replace("\"info\"", "\"other\""))
            .forEach { assertNull(it, RollJson.read(it)) }
        assertNull("une couleur illisible", RollJson.read(whole.replace("0.1,", "\"?\",")))
    }

    @Test
    fun `le commentaire de la photo dit combien d'images l'ont faite`() {
        assertEquals(11, PhotoFacts.images("Auto 8+3 images, reference 2"))
        assertEquals("celle du téléphone n'en dit rien", 1, PhotoFacts.images(null))
        assertEquals(1, PhotoFacts.images("Beach"))
    }
}

package be.elbejjati.camera.model

import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.COMBINED_CAMERA
import be.elbejjati.camera.support.FRONT_CAMERA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** La réglette du zoom et les objectifs du Xperia 1 VIII, avec les valeurs mesurées sur le téléphone. */
class ZoomScaleTest {
    private val scale = ZoomScale(BACK_CAMERA.focals, BACK_CAMERA.lenses)

    @Test
    fun `la réglette arrière porte les focales des maquettes`() {
        assertEquals(listOf(16, 24, 35, 50, 70, 100, 140, 200, 300, 420), scale.marks.map { it.label })
        assertEquals(listOf(16, 24, 70, 140), scale.marks.filter { it.main }.map { it.label })
        val combined = ZoomScale(COMBINED_CAMERA.focals, COMBINED_CAMERA.lenses)
        assertEquals("la caméra combinée va un peu plus loin", listOf(16, 24, 35, 50, 70, 100, 140, 200, 300, 432), combined.marks.map { it.label })
    }

    @Test
    fun `la réglette selfie s'arrête où la caméra s'arrête`() {
        val front = ZoomScale(FRONT_CAMERA.focals, FRONT_CAMERA.lenses)
        assertEquals(listOf(24, 35, 50, 100, 120), front.marks.map { it.label })
        assertEquals(24f, front.focalAt(-1f), 0.01f)
        assertEquals(120f, front.focalAt(2f), 0.01f)
    }

    @Test
    fun `doubler la focale déplace toujours le repère de la même distance`() {
        val first = scale.position(48f) - scale.position(24f)
        val second = scale.position(280f) - scale.position(140f)
        assertEquals(first, second, 0.0001f)
        assertEquals(50f, scale.focalAt(scale.position(50f)), 0.01f)
    }

    @Test
    fun `le repère s'arrête sur une focale gravée, et seulement à côté d'elle`() {
        assertEquals(70f, scale.snap(70.8f, 0.012f), 0f)
        assertEquals(60f, scale.snap(60f, 0.012f), 0f)
    }

    @Test
    fun `un doigt posé au hasard prend la focale gravée la plus proche`() {
        assertEquals(140, scale.nearest(scale.position(150f)).label)
        assertEquals(16, scale.nearest(0f).label)
    }

    @Test
    fun `les touches passent d'une focale gravée à l'autre, sans dépasser`() {
        assertEquals(35f, scale.next(24f, up = true), 0f)
        assertEquals(24f, scale.next(30f, up = false), 0f)
        assertEquals(BACK_CAMERA.focals.endInclusive, scale.next(BACK_CAMERA.focals.endInclusive, up = true), 0.001f)
    }

    @Test
    fun `chaque objectif couvre sa part de la réglette, sans trou`() {
        val spans = BACK_CAMERA.spans()
        assertEquals(listOf(LensRole.ULTRA_WIDE, LensRole.MAIN, LensRole.TELE), spans.map { it.lens.role })
        assertEquals(listOf(24f, 70f), spans.dropLast(1).map { it.to })
        spans.zipWithNext { a, b -> assertEquals(a.to, b.from, 0f) }
    }

    @Test
    fun `l'objectif attendu change exactement à sa focale`() {
        assertEquals(LensRole.ULTRA_WIDE, BACK_CAMERA.expectedLens(23f)?.role)
        assertEquals(LensRole.MAIN, BACK_CAMERA.expectedLens(24f)?.role)
        assertEquals(LensRole.MAIN, BACK_CAMERA.expectedLens(69f)?.role)
        assertEquals(LensRole.TELE, BACK_CAMERA.expectedLens(70f)?.role)
        assertEquals(LensRole.ULTRA_WIDE, BACK_CAMERA.expectedLens(BACK_CAMERA.focals.start)?.role)
    }

    @Test
    fun `chaque focale a sa caméra, et celle-ci sait la montrer`() {
        assertEquals(listOf("4", "4", "2", "2", "3", "3"), listOf(16f, 23f, 24f, 69f, 70f, 420f).map { BACK_CAMERA.part(it)?.id })
        for (mm in listOf(16f, 23.9f, 24f, 69.9f, 70f, 420f)) assertEquals(mm, BACK_CAMERA.part(mm)!!.run { focalFor(zoomFor(mm)) }, 0.01f)
        assertEquals("4", BACK_CAMERA.part(LensRole.ULTRA_WIDE)?.id)
        assertNull("la caméra combinée choisit elle-même", COMBINED_CAMERA.part(70f))
        assertNull(COMBINED_CAMERA.part(LensRole.ULTRA_WIDE))
        val main = BACK_CAMERA.part(24f)!!
        assertTrue(main.shows(24f) && main.shows(144f))
        assertFalse(main.shows(23f) || main.shows(150f))
    }

    @Test
    fun `les focales calculées portent le nom écrit sur la boîte`() {
        assertEquals(24, Focal.equivalent(6.08f, 8.96f, 6.72f))
        assertEquals(16, Focal.equivalent(3.79f, 8f, 6f))
        assertEquals(70, Focal.equivalent(16.18f, 8f, 6f))
        assertEquals(24, Focal.equivalent(3.38f, 4.88f, 3.66f))
        assertEquals(0, Focal.equivalent(3f, 0f, 0f))
        assertEquals(64, Focal.equivalent(14.8f, 8f, 6f))
        assertEquals(listOf(LensRole.ULTRA_WIDE, LensRole.MAIN, LensRole.TELE), listOf(16, 24, 70).map { Focal.role(it, listOf(24, 70, 16)) })
    }

    @Test
    fun `un tiers d'EV vaut quatre pas de la caméra`() {
        assertEquals(4, BACK_CAMERA.exposureSteps(1))
        assertEquals(-24, BACK_CAMERA.exposureSteps(-9))
        assertEquals(6, BACK_CAMERA.exposureThirds)
        assertEquals(0, BACK_CAMERA.copy(exposure = 0..0, exposureStep = 0f).exposureSteps(3))
    }

    @Test
    fun `le zoom demandé reste dans la plage de la caméra`() {
        assertEquals(1f, BACK_CAMERA.zoomFor(24f), 0.0001f)
        assertEquals(BACK_CAMERA.zoom.endInclusive, BACK_CAMERA.zoomFor(2000f), 0f)
        assertTrue(BACK_CAMERA.zoomFor(16f) < 0.7f)
        assertEquals(48f, BACK_CAMERA.focalFor(2f), 0f)
    }
}

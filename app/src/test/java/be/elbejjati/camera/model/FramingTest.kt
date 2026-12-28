package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Du viseur au capteur : un point touché doit tomber au bon endroit, dans les deux sens et avec les deux caméras. */
class FramingTest {
    private fun assertPoint(x: Float, y: Float, point: SensorPoint) {
        assertEquals(x, point.x, 0.0001f)
        assertEquals(y, point.y, 0.0001f)
    }

    @Test
    fun `debout, le haut du viseur est la gauche du capteur`() {
        val view = SensorView(90, Facing.BACK, windowRotation = 0)
        assertTrue(view.portrait)
        assertPoint(0f, 0.5f, view.toSensor(ViewPoint(0.5f, 0f)))
        assertPoint(0.5f, 1f, view.toSensor(ViewPoint(0f, 0.5f)))
    }

    @Test
    fun `couché, le viseur et le capteur sont dans le même sens`() {
        val view = SensorView(90, Facing.BACK, windowRotation = 90)
        assertFalse(view.portrait)
        assertPoint(0.2f, 0.7f, view.toSensor(ViewPoint(0.2f, 0.7f)))
        assertPoint(0.8f, 0.3f, SensorView(90, Facing.BACK, windowRotation = 270).toSensor(ViewPoint(0.2f, 0.7f)))
    }

    @Test
    fun `le selfie est vu dans un miroir`() {
        val view = SensorView(270, Facing.FRONT, windowRotation = 0)
        assertPoint(1f, 0.8f, view.toSensor(ViewPoint(0.2f, 0f)))
    }

    @Test
    fun `l'aller-retour ne déplace pas le point`() {
        for (facing in Facing.entries) for (sensor in listOf(90, 270)) for (window in listOf(0, 90, 180, 270)) {
            val view = SensorView(sensor, facing, window)
            val point = ViewPoint(0.23f, 0.61f)
            val back = view.toView(view.toSensor(point))
            assertEquals("$facing $sensor $window", point.x, back.x, 0.0001f)
            assertEquals("$facing $sensor $window", point.y, back.y, 0.0001f)
        }
    }

    @Test
    fun `une zone du capteur garde ses bords dans l'ordre`() {
        val box = SensorView(90, Facing.BACK, windowRotation = 0).toView(SensorBox(0.1f, 0.2f, 0.4f, 0.6f))
        assertEquals(0.4f, box.left, 0.0001f)
        assertEquals(0.8f, box.right, 0.0001f)
        assertEquals(0.1f, box.top, 0.0001f)
        assertEquals(0.4f, box.bottom, 0.0001f)
        assertEquals(0.6f, box.center.x, 0.0001f)
    }

    @Test
    fun `chaque format garde le plus grand cadre possible`() {
        assertEquals(1f, Format.FOUR_THIRDS.frame(portrait = true).width, 0.001f)
        assertEquals(0.889f, Format.THREE_HALVES.frame(portrait = true).width, 0.001f)
        assertEquals(0.75f, Format.SIXTEEN_NINTHS.frame(portrait = true).width, 0.001f)
        assertEquals(1f, Format.SIXTEEN_NINTHS.frame(portrait = true).height, 0.001f)
        val square = Format.SQUARE.frame(portrait = true)
        assertEquals(0.75f, square.height, 0.001f)
        assertEquals(0.125f, square.top, 0.001f)
        assertEquals(0.75f, Format.SQUARE.frame(portrait = false).width, 0.001f)
        assertEquals(0.75f, Format.SIXTEEN_NINTHS.frame(portrait = false).height, 0.001f)
    }

    @Test
    fun `la photo est tournée pour s'afficher droite`() {
        assertEquals(90, SensorView.photoRotation(90, Facing.BACK, 0))
        assertEquals(180, SensorView.photoRotation(90, Facing.BACK, 90))
        assertEquals(0, SensorView.photoRotation(90, Facing.BACK, 268))
        assertEquals(270, SensorView.photoRotation(270, Facing.FRONT, 0))
        assertEquals(180, SensorView.photoRotation(270, Facing.FRONT, 90))
        assertEquals(0, SensorView.roundToQuarter(355))
    }

    @Test
    fun `deux zones identiques se recouvrent entièrement, deux zones séparées pas du tout`() {
        val box = SensorBox(0f, 0f, 0.5f, 0.5f)
        assertEquals(1f, box.overlap(box), 0.0001f)
        assertEquals(0f, box.overlap(SensorBox(0.6f, 0.6f, 1f, 1f)), 0f)
        assertEquals(1f / 3, box.overlap(SensorBox(0.25f, 0f, 0.75f, 0.5f)), 0.0001f)
        assertEquals(0f, SensorBox(0f, 0f, 0f, 0f).overlap(SensorBox(0f, 0f, 0f, 0f)), 0f)
    }
}

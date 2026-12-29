package be.elbejjati.camera.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.data.Cue
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Cameras
import be.elbejjati.camera.engine.FlashUse
import be.elbejjati.camera.engine.Sharpness
import be.elbejjati.camera.engine.Sight
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.SensorBox
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.ZoomScale
import be.elbejjati.camera.support.APART_CAMERA
import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.FRONT_CAMERA
import be.elbejjati.camera.support.FakeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Focus, exposition, zoom, objectifs et macro. */
@RunWith(AndroidJUnit4::class)
class FramingControlsTest {
    private val point = SensorPoint(0.3f, 0.6f)

    /** Quand la caméra combinée ne supporte pas ce qu'on lui demande. */
    private val apart = Cameras(APART_CAMERA, FRONT_CAMERA)

    @Test
    fun `toucher fait le focus là, et le cadre s'efface sans que le focus bouge`() = onBench {
        open().model.tap(point)
        elapse(FakeEngine.FOCUS_MS)
        assertEquals(listOf(point), engine.focused)
        assertTrue(state.mark!!.shown && state.mark!!.settled)
        assertTrue(Cue.FOCUS in feedback.cues)
        elapse(4_000)
        assertFalse(state.mark!!.shown)
        assertEquals("le focus reste", 0, engine.unfocused)
    }

    @Test
    fun `viser ailleurs rend la main à l'automatique`() = onBench {
        open().model.tap(point)
        elapse(1_000)
        motion.aim(10.0)
        settle()
        assertTrue("un petit mouvement ne change rien", state.mark != null)
        motion.aim(25.0)
        settle()
        assertNull(state.mark)
        assertEquals(1, engine.unfocused)
    }

    @Test
    fun `un point verrouillé suit partout, et chaque verrou s'ouvre seul`() = onBench {
        open().model.focus.hold(point)
        settle()
        assertFalse("la lumière se règle avant d'être verrouillée", engine.controls.lockExposure)
        elapse(FakeEngine.FOCUS_MS)
        assertTrue(engine.controls.lockExposure)
        motion.aim(90.0)
        elapse(10_000)
        assertEquals(Locks(focus = true, exposure = true), state.mark?.locks)
        model.focus.toggleLock(focus = false)
        settle()
        assertFalse(engine.controls.lockExposure)
        model.focus.toggleLock(focus = true)
        settle()
        assertNull("plus rien n'est verrouillé", state.mark)
        assertTrue(engine.unfocused > 0)
    }

    @Test
    fun `reverrouiller le focus le refait au même endroit`() = onBench {
        open().model.focus.hold(point)
        elapse(1_000)
        model.focus.toggleLock(focus = true)
        settle()
        assertEquals(1, engine.unfocused)
        model.focus.toggleLock(focus = true)
        elapse(1_000)
        assertEquals(listOf(point, point), engine.focused)
    }

    @Test
    fun `le soleil éclaircit par tiers, et la lumière d'avant revient ensuite`() = onBench {
        open().model.exposure(-1)
        model.tap(point)
        elapse(500)
        model.focus.brighten(FocusHandler.thirds(state.exposure, 70f))
        settle()
        assertEquals(2, state.exposure)
        assertEquals("deux tiers d'EV font huit pas", 8, engine.controls.exposureSteps)
        model.focus.brighten(99)
        assertEquals(6, state.exposure)
        model.focus.release()
        assertEquals(-1, state.exposure)
    }

    @Test
    fun `un focus raté propose une solution`() = onBench {
        engine.sharp = false
        open().model.tap(point)
        elapse(1_000)
        assertEquals(NoteKind.NOT_SHARP, state.note?.kind)
        model.answer(state.note!!)
        assertNull(state.mark)
        assertNull(state.note)
    }

    @Test
    fun `trop près, l'app propose la macro au lieu de dire que c'est flou`() = onBench {
        engine.sharp = false
        open()
        engine.state.value = engine.state.value.copy(distance = 10f, focus = Sharpness.BLURRED)
        model.zoom.dragStart()
        model.zoom.pinch(2f)
        model.tap(point)
        elapse(1_000)
        assertEquals(NoteKind.TOO_CLOSE, state.note?.kind)
        model.answer(state.note!!)
        settle()
        assertTrue(state.zoom.macro)
        assertEquals("la macro passe par l'ultra grand-angle", "4", engine.state.value.lens)
        assertEquals("sans fermer la caméra", listOf("0"), engine.visited)
    }

    @Test
    fun `le premier cran de la touche photo fait le focus, et le relâcher l'enlève`() = onBench {
        open().model.focus.halfPress()
        elapse(1_000)
        assertEquals(SensorPoint(0.5f, 0.5f), engine.focused.single())
        assertTrue(engine.controls.lockExposure)
        model.focus.halfRelease()
        settle()
        assertNull(state.mark)
        model.tap(point)
        elapse(1_000)
        model.focus.halfPress()
        model.focus.halfRelease()
        assertEquals("un point touché au doigt n'est pas perdu", point, state.mark?.at)
    }

    @Test
    fun `glisser la réglette zoome, avec un cran à chaque focale gravée`() = onBench {
        open()
        assertEquals(24f, state.zoom.mm, 0f)
        model.zoom.dragStart()
        repeat(40) { model.zoom.drag(0.01f) }
        settle()
        assertTrue("${state.zoom.mm}", state.zoom.mm > 80f)
        assertTrue("cran à 35, 50 et 70", feedback.cues.count { it == Cue.NOTCH } >= 3)
        assertEquals(BACK_CAMERA.zoomFor(state.zoom.mm), engine.controls.zoom, 0.001f)
    }

    @Test
    fun `une focale gravée tombe sur son objectif, et y arriver n'arrête pas l'image`() = onBench {
        open().model.zoom.touch(ZoomScale(BACK_CAMERA.focals, BACK_CAMERA.lenses).position(70f))
        elapse(400)
        assertEquals(70f, state.zoom.mm, 0f)
        assertEquals("le Xperia ne prend pas son téléobjectif avant ×3", 3.001f, engine.controls.zoom, 0.001f)
        assertEquals(LensRole.TELE, state.zoom.lens?.role)
        assertTrue(state.live)
        assertEquals(listOf("0"), engine.visited)
    }

    @Test
    fun `toucher un nombre y va d'un mouvement`() = onBench {
        open().model.zoom.touch(1f)
        settle()
        assertTrue("en route", state.zoom.mm < 400f)
        elapse(700)
        assertEquals(BACK_CAMERA.focals.endInclusive, state.zoom.mm, 0.1f)
        model.zoom.step(up = false)
        elapse(400)
        assertEquals(300f, state.zoom.mm, 0f)
    }

    @Test
    fun `l'objectif imposé s'ouvre seul, et sortir de sa plage le libère`() = onBench {
        open()
        assertEquals(LensRole.MAIN, state.zoom.lens?.role)
        assertTrue(model.zoom.canForce)
        model.zoom.toggleLens()
        settle()
        assertEquals("2", engine.aim?.camera?.id)
        assertEquals(1f, engine.controls.zoom, 0.001f)
        model.zoom.touch(1f)
        elapse(700)
        assertNull(state.zoom.single)
        assertEquals("0", engine.aim?.camera?.id)
        model.zoom.toggleLens()
        model.zoom.toggleLens()
        assertNull(state.zoom.forced)
    }

    @Test
    fun `quand le principal remplace le téléobjectif, l'app le dit et propose de l'imposer`() = onBench {
        open().model.zoom.touch(0.5f)
        elapse(500)
        engine.state.value = engine.state.value.copy(lens = "2", brightness = 2f)
        settle()
        assertNull("pas avant d'en être sûr", state.note)
        elapse(1_000)
        engine.state.value = engine.state.value.copy(brightness = 2.5f)
        settle()
        assertEquals(NoteKind.TELE_DARK, state.note?.kind)
        model.answer(state.note!!)
        settle()
        assertEquals("3", engine.aim?.camera?.id)
        assertEquals(LensRole.TELE, state.zoom.forced?.role)
    }

    /** Laisse à l'app le temps de croire ce que dit la caméra. Celle-ci ne le répète pas. */
    private fun Bench.camera(state: CameraState) {
        engine.state.value = state.copy(camera = engine.aim?.camera?.id)
        elapse(700)
    }

    @Test
    fun `de près, la macro prend le relais puis s'en va`() = onBench {
        open()
        camera(CameraState(live = true, lens = "2", distance = 10f, focus = Sharpness.SEARCHING, brightness = 8f))
        assertTrue(state.zoom.macro)
        assertEquals("le cadrage affiché ne change pas", 24f, state.zoom.mm, 0f)
        assertEquals("le principal ne couvre plus ce champ", 0.964f, engine.controls.zoom, 0.001f)
        camera(CameraState(live = true, lens = "4", distance = 3f, focus = Sharpness.SHARP, brightness = 8f))
        assertFalse(state.zoom.macro)
        assertEquals(1f, engine.controls.zoom, 0f)
        assertEquals("l'image ne s'arrête jamais", listOf("0"), engine.visited)
    }

    @Test
    fun `la macro garde le cadrage jusqu'au double du principal, et la quitter pour le téléobjectif ne la prolonge pas`() = onBench(cameras = apart) {
        open().model.zoom.dragStart()
        model.zoom.pinch(1.05f)
        camera(CameraState(live = true, lens = "2", distance = 10f, brightness = 8f))
        assertTrue("à 25 mm aussi", state.zoom.macro)
        assertEquals("le cadrage affiché ne change pas", 25.2f, state.zoom.mm, 0.1f)
        model.zoom.pinch(1.8f)
        elapse(400)
        assertTrue("s'approcher encore ne rend pas l'image floue", state.zoom.macro)
        model.zoom.pinch(1.2f)
        elapse(400)
        assertFalse(state.zoom.macro)
        assertEquals("2", engine.aim?.camera?.id)
        model.zoom.macroOn()
        settle()
        assertEquals("trop serré : la macro revient au cadrage du principal", 24f, state.zoom.mm, 0f)
        model.zoom.touch(0.45f)
        elapse(40)
        assertEquals("le téléobjectif s'ouvre dès le départ", "3", engine.aim?.camera?.id)
    }

    @Test
    fun `un point touché suspend la macro, et l'enlever la laisse partir sans que la caméra dise rien de neuf`() = onBench {
        open().model.tap(point)
        camera(CameraState(live = true, lens = "2", distance = 10f, brightness = 8f))
        assertFalse(state.zoom.macro)
        model.focus.release()
        elapse(700)
        assertTrue(state.zoom.macro)
    }

    @Test
    fun `un focus qui cherche encore à sa limite vaut un sujet trop proche`() = onBench {
        open().model.zoom.dragStart()
        model.zoom.pinch(2.5f)
        camera(CameraState(live = true, lens = "2", distance = 9.5f, focus = Sharpness.SEARCHING, brightness = 8f))
        elapse(400)
        assertFalse("la macro changerait le cadrage", state.zoom.macro)
        assertEquals(NoteKind.TOO_CLOSE, state.note?.kind)
    }

    @Test
    fun `la macro coupée ne revient pas tant que le même sujet est là`() = onBench {
        val close = CameraState(live = true, lens = "2", distance = 10f, brightness = 8f)
        open()
        camera(close)
        model.zoom.macroOff()
        settle()
        camera(close.copy(distance = 0f))
        camera(close)
        camera(close.copy(brightness = 9f))
        assertFalse("le principal se rouvre et cherche sa mise au point : le sujet n'a pas changé", state.zoom.macro)
        camera(close.copy(distance = 2f, focus = Sharpness.SHARP))
        camera(close)
        assertTrue("un autre sujet proche", state.zoom.macro)
    }

    @Test
    fun `la macro automatique se coupe dans les réglages`() = onBench(WELCOMED.copy(macro = false)) {
        open()
        camera(CameraState(live = true, lens = "2", distance = 10f, brightness = 8f))
        assertFalse(state.zoom.macro)
    }

    @Test
    fun `changer de caméra garde le cadrage de chacune`() = onBench {
        open().model.zoom.touch(1f)
        elapse(700)
        model.flip()
        settle()
        assertEquals(Facing.FRONT, engine.aim?.camera?.facing)
        assertEquals(24f, state.zoom.mm, 0f)
        model.flip()
        settle()
        assertEquals(BACK_CAMERA.focals.endInclusive, state.zoom.mm, 0.1f)
    }

    @Test
    fun `le visage guide le focus tant que rien n'est touché`() = onBench {
        val face = Face(SensorBox(0.4f, 0.3f, 0.6f, 0.6f), listOf(SensorPoint(0.45f, 0.4f), SensorPoint(0.55f, 0.4f)), 0.9f)
        open()
        engine.sight.value = Sight(listOf(face))
        settle()
        assertEquals(face.box, engine.controls.subject?.face)
        assertTrue("le focus vise les yeux", engine.controls.subject!!.eyes.height < face.box.height)
        model.tap(point)
        elapse(500)
        assertNull(engine.controls.subject)
    }

    @Test
    fun `un visage qui tremble ne fait pas trembler le focus`() = onBench {
        val face = Face(SensorBox(0.4f, 0.3f, 0.6f, 0.6f), emptyList(), 0.9f)
        val other = Face(SensorBox(0f, 0f, 0.3f, 0.4f), emptyList(), 0.9f)
        open()
        engine.sight.value = Sight(listOf(face))
        settle()
        engine.sight.value = Sight(listOf(face.copy(box = SensorBox(0.405f, 0.3f, 0.605f, 0.6f)), other))
        settle()
        assertEquals("même visage, à peine bougé", face, state.face)
    }

    @Test
    fun `flash, lampe et format arrivent à la caméra`() = onBench {
        open().model.flash(Flash.ON)
        model.format(Format.SIXTEEN_NINTHS)
        settle()
        assertEquals(FlashUse.ON, engine.controls.flash)
        assertEquals(Format.SIXTEEN_NINTHS, engine.aim?.format)
        model.flash(Flash.TORCH_HIGH)
        settle()
        assertEquals(3, engine.controls.torch)
        assertEquals("la lampe ne se retient pas", Flash.ON, settings.settings.value.flash)
        model.stopped()
        assertNull(state.torch)
    }

    @Test
    fun `un format que la caméra n'a pas laisse la place au 4 tiers`() = onBench(WELCOMED.copy(format = Format.SQUARE), cameras = null) {
        open()
        assertEquals(Format.FOUR_THIRDS, state.format)
        assertNull(engine.aim)
    }
}

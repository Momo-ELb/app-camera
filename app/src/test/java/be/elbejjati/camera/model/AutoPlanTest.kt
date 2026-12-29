package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.log2

/** Ce que le mode Auto décide avant de photographier : combien d'images, quelles poses, quelle vitesse, quel recadrage. */
class AutoPlanTest {
    /** L'objectif principal du Xperia 1 VIII. */
    private val main = PoseLimits(100_000L..1_000_000_000L, 25..3200)

    private fun Pose.evBelow(other: Pose) = log2(other.amount / amount)

    @Test
    fun `une pose plus sombre baisse d'abord l'ISO, puis la durée`() {
        val salon = Pose(16_671_000, 400)
        val brief = salon.darker(2.2f, main)
        assertEquals("la durée ne change pas : le sujet garde la même forme", salon.nanos.toDouble(), brief.nanos.toDouble(), salon.nanos * 0.01)
        assertEquals(2.2, brief.evBelow(salon), 0.02)
        val deep = salon.darker(4.6f, main)
        assertEquals(25, deep.iso)
        assertTrue(deep.nanos < salon.nanos)
        assertEquals(4.6, deep.evBelow(salon), 0.02)
    }

    @Test
    fun `en plein soleil, la durée baisse jusqu'à la limite de l'objectif`() {
        val beach = Pose(400_000, 25)
        assertEquals(Pose(100_000, 25), beach.darker(4.6f, main))
        assertEquals("un ISO annoncé trop bas revient dans la plage", 25, Pose(1_000_000, 10).darker(1f, main).iso)
    }

    @Test
    fun `peu d'images en plein jour, davantage quand le bruit monte`() {
        assertEquals(5, AutoPlan.of(Pose(2_000_000, 50), bright = false, main).frames)
        assertEquals(AutoPlan.MANY, AutoPlan.of(Pose(16_000_000, 640), bright = false, main).frames)
        assertEquals("un téléphone chaud en fait moins", 4, AutoPlan.of(Pose(16_000_000, 640), bright = false, main, most = 4).frames)
    }

    @Test
    fun `les poses courtes ne partent que si une partie de l'image est trop claire`() {
        val pose = Pose(8_000_000, 200)
        assertEquals(emptyList<Pose>(), AutoPlan.of(pose, bright = false, main).briefs)
        val briefs = AutoPlan.of(pose, bright = true, main).briefs
        assertEquals(3, briefs.size)
        assertEquals("deux fois la même : la seconde confirme la première", briefs[0], briefs[1])
        assertTrue("puis une bien plus sombre, pour une lampe", briefs[2].evBelow(pose) > 4)
        assertTrue("de la plus longue à la plus courte", briefs.zipWithNext().all { (a, b) -> a.amount >= b.amount })
    }

    @Test
    fun `déjà au plus court, une pose courte ne servirait à rien`() {
        assertEquals(emptyList<Pose>(), AutoPlan.of(Pose(120_000, 25), bright = true, main).briefs)
        assertEquals("seule la plus sombre apporte encore quelque chose", 3, AutoPlan.of(Pose(400_000, 25), bright = true, main).briefs.size)
    }

    private fun ShutterRule.settle(subject: Float, brightness: Float?) = (0 until 40).map { next(subject, brightness, 1.9f, 25) }.last()?.let { 1_000_000_000L / it }

    @Test
    fun `un enfant qui court dans un salon demande une pose courte, un vase non`() {
        assertEquals("un salon bien éclairé", 250L, ShutterRule().settle(0.25f, 8f))
        assertNull(ShutterRule().settle(0f, 8f))
        assertNull("sans mesure de la lumière, le téléphone décide", ShutterRule().settle(0.25f, null))
    }

    @Test
    fun `la lumière limite la vitesse`() {
        assertEquals("il faudrait 1/1000 s, le salon ne permet que 1/250 s", 250L, ShutterRule().settle(0.9f, 6f))
        assertEquals("plus sombre", 100L, ShutterRule().settle(0.9f, 5f))
        assertNull("trop sombre même pour 1/100 s", ShutterRule().settle(0.9f, 3f))
        assertNull("en plein soleil, le téléphone pose déjà plus court", ShutterRule().settle(0.25f, 15f))
        assertEquals("sauf si le sujet va vraiment très vite", 2000L, ShutterRule().settle(3f, 12f))
    }

    @Test
    fun `la pose raccourcit tout de suite et ne se rallonge que si le sujet s'est calmé`() {
        val rule = ShutterRule()
        assertEquals(4_000_000L, rule.next(0.25f, 9f, 1.9f, 25))
        assertEquals("plus vite : aussitôt", 1_000_000L, rule.next(0.9f, 9f, 1.9f, 25))
        repeat(10) { assertEquals("un instant immobile", 1_000_000L, rule.next(0f, 9f, 1.9f, 25)) }
        assertEquals("il repart", 1_000_000L, rule.next(0.9f, 9f, 1.9f, 25))
        repeat(14) { rule.next(0f, 9f, 1.9f, 25) }
        assertNull("calmé pour de bon", rule.next(0f, 9f, 1.9f, 25))
    }

    @Test
    fun `chaque format garde sa part du viseur, et la photo n'est pas étirée`() {
        assertEquals("toute l'image", 0.6f, ViewPart.of(Format.FOUR_THIRDS).height, 1e-6f)
        for (format in Format.entries) {
            val part = ViewPart.of(format)
            assertEquals("$format", format.ratio, part.width / part.height, 1e-4f)
            assertTrue("$format reste dans l'image", part.width <= 0.8f && part.height <= 0.6f + 1e-6f)
            val whole = ViewPart.whole(Pixels(4000, (4000 / format.ratio).toInt()))
            assertEquals("$format, déjà recadrée par le téléphone", format.ratio, whole.width / whole.height, 2e-3f)
            assertEquals("ses coins sont à une demi-diagonale", 1f, hypot(whole.width, whole.height), 1e-4f)
        }
    }

    @Test
    fun `sans mesure, la photo suit les focales annoncées`() {
        val book = FrameBook()
        assertEquals(ViewFrame(), book.frame("2", 1f))
        assertEquals(ViewFrame(scale = 0.5f), book.frame("2", 2f))
        assertEquals("un zoom arrière impossible ne sort pas de l'image", ViewFrame(), book.frame("4", 0.9f))
        assertTrue("à mesurer dès que possible", book.due("2", 1f, 0))
    }

    @Test
    fun `une mesure suit le zoom, et la courbure vient du champ entier`() {
        val book = FrameBook()
        val wide = ViewFrame(scale = 0.9f, x = 0.002f, bend = 0.12f, curl = -0.03f)
        assertTrue(book.learn("4", 1f, wide, trust = 0.8f, nowMs = 1_000))
        assertEquals(wide, book.frame("4", 1f))
        assertEquals("deux fois plus près", 0.45f, book.frame("4", 2f).scale, 1e-4f)
        assertTrue(book.learn("4", 1.4f, ViewFrame(scale = 0.64f, x = 0.01f, bend = 0.3f), trust = 0.8f, nowMs = 2_000))
        val zoomed = book.frame("4", 1.4f)
        assertEquals("le centre a bougé", 0.01f, zoomed.x)
        assertEquals("la courbure du champ entier reste", 0.12f, zoomed.bend)
        assertEquals("l'autre objectif n'en sait rien", ViewFrame(), book.frame("2", 1f))
    }

    @Test
    fun `une mesure douteuse ne change rien`() {
        val book = FrameBook()
        assertFalse("trop peu de points", book.learn("2", 1f, ViewFrame(0.95f), trust = 0.1f, nowMs = 0))
        assertFalse("bien trop loin de la focale", book.learn("2", 1f, ViewFrame(0.7f), trust = 0.9f, nowMs = 0))
        assertFalse("une courbure impossible", book.learn("2", 1f, ViewFrame(bend = 0.6f), trust = 0.9f, nowMs = 0))
        assertEquals(ViewFrame(), book.frame("2", 1f))
    }

    @Test
    fun `presque l'image entière, c'est l'image entière, sans la relire`() {
        val book = FrameBook()
        book.learn("2", 1f, ViewFrame(scale = 0.985f, x = 0.003f, bend = 0.002f), trust = 0.9f, nowMs = 0)
        assertEquals(ViewFrame(), book.frame("2", 1f))
        assertEquals("au zoom, le cadre mesuré sert", 0.4925f, book.frame("2", 2f).scale, 1e-4f)
    }

    @Test
    fun `l'app mesure souvent quand le cadrage change, rarement ensuite`() {
        val book = FrameBook()
        book.learn("2", 1f, ViewFrame(0.98f), trust = 0.9f, nowMs = 10_000)
        assertFalse(book.due("2", 1f, 12_000))
        assertTrue("après cinq secondes", book.due("2", 1f, 15_001))
        assertTrue("le zoom a changé", book.due("2", 1.5f, 10_300))
        assertTrue("un autre objectif", book.due("3", 1f, 10_300))
    }
}

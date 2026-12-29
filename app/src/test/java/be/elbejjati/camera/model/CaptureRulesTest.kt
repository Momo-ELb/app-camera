package be.elbejjati.camera.model

import be.elbejjati.camera.support.BACK_CAMERA
import be.elbejjati.camera.support.COMBINED_CAMERA
import be.elbejjati.camera.support.FRONT_CAMERA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Rafale, noms de fichiers, macro, lampe et place restante. */
class CaptureRulesTest {
    private val brussels = ZoneId.of("Europe/Brussels")

    @Test
    fun `plus on glisse loin, plus la rafale est rapide`() {
        assertNull(BurstSpeed.at(8f))
        assertEquals(BurstSpeed.SLOW, BurstSpeed.at(20f))
        assertEquals(BurstSpeed.MEDIUM, BurstSpeed.at(50f))
        assertEquals(BurstSpeed.FAST, BurstSpeed.at(300f))
        assertEquals(BurstSpeed.entries.size, BurstSpeed.NOTCHES.size)
    }

    @Test
    fun `sur un flux à 30 images par seconde, chaque vitesse garde sa part`() {
        fun kept(speed: BurstSpeed): Int {
            val cadence = Cadence()
            return (0 until 300).count { cadence.keeps(it * 33_333_333L + (it % 3) * 400_000L, speed.perSecond) }
        }
        assertEquals(100.0, kept(BurstSpeed.SLOW).toDouble(), 2.0)
        assertEquals(200.0, kept(BurstSpeed.MEDIUM).toDouble(), 4.0)
        assertEquals(300.0, kept(BurstSpeed.FAST).toDouble(), 3.0)
        assertFalse(Cadence().keeps(0, 0))
    }

    @Test
    fun `après une image perdue, la rafale ne rattrape pas son retard d'un coup`() {
        val cadence = Cadence()
        assertTrue(cadence.keeps(0, 10))
        assertTrue(cadence.keeps(500_000_000, 10))
        assertFalse(cadence.keeps(520_000_000, 10))
        assertTrue(cadence.keeps(600_000_000, 10))
    }

    @Test
    fun `les noms se trient par date, et une rafale reste ensemble`() {
        val millis = 1_798_484_652_000L
        assertEquals("20261228_200412.jpg", FileNames.photo(Naming.DATE, millis, 7, zone = brussels))
        assertEquals("20261228_200412_2.jpg", FileNames.photo(Naming.DATE, millis, 7, again = 2, zone = brussels))
        assertEquals("IMG_0007.jpg", FileNames.photo(Naming.NUMBER, millis, 7, zone = brussels))
        assertEquals("20261228_200412_BURST003.jpg", FileNames.burst(Naming.DATE, millis, 7, 3, brussels))
        assertEquals(8, FileNames.following(7))
        assertEquals(1, FileNames.following(9999))
    }

    @Test
    fun `la macro attend que le sujet reste près, puis revient quand il s'éloigne`() {
        val watch = MacroWatch(BACK_CAMERA)
        assertTrue(watch.possible)
        assertNull(watch.next(active = false, distance = 9.9f, mm = 24f, nowMs = 0))
        assertEquals(true, watch.next(active = false, distance = 9.9f, mm = 24f, nowMs = 500))
        assertNull(watch.next(active = true, distance = 12f, mm = 24f, nowMs = 600))
        assertNull(watch.next(active = true, distance = 5f, mm = 24f, nowMs = 700))
        assertEquals(false, watch.next(active = true, distance = 5f, mm = 24f, nowMs = 1300))
        assertEquals(LensRole.ULTRA_WIDE, BACK_CAMERA.expectedLens(watch.focal)?.role)
    }

    @Test
    fun `un passage rapide devant l'objectif ne déclenche pas la macro`() {
        val watch = MacroWatch(BACK_CAMERA)
        assertNull(watch.next(false, 10f, 24f, 0))
        assertNull(watch.next(false, 2f, 24f, 300))
        assertNull(watch.next(false, 10f, 24f, 500))
    }

    @Test
    fun `un focus qui hésite près de sa limite finit par déclencher la macro`() {
        val watch = MacroWatch(BACK_CAMERA)
        val answers = (0..20).map { watch.next(false, if (it % 3 == 2) 6f else 10f, 24f, it * 100L) }
        assertEquals("deux tiers du temps en butée : le sujet est bien trop près", true, answers.firstNotNullOf { it })
        assertTrue("sans se précipiter", answers.indexOf(true) in 6..12)
    }

    @Test
    fun `juste avant la butée, la macro ne prend pas la place d'une image nette`() {
        val watch = MacroWatch(BACK_CAMERA)
        assertNull(watch.next(false, 9.4f, 24f, 0, sharp = true))
        assertNull(watch.next(false, 9.4f, 24f, 900, sharp = true))
        assertNull(watch.next(false, 9.4f, 24f, 1_000))
        assertEquals("le même endroit, mais flou", true, watch.next(false, 9.4f, 24f, 1_500))
    }

    @Test
    fun `la macro ne change pas un cadrage serré, et n'existe pas en selfie`() {
        val watch = MacroWatch(BACK_CAMERA)
        assertTrue("l'ultra grand-angle ouvert seul recadre jusqu'à 48 mm", watch.covers(48f))
        assertFalse("la caméra combinée, elle, change d'objectif", MacroWatch(COMBINED_CAMERA).covers(28f))
        assertNull(watch.next(false, 10f, 50f, 0))
        assertNull(watch.next(false, 10f, 50f, 900))
        assertFalse(MacroWatch(FRONT_CAMERA).possible)
        assertNull(MacroWatch(FRONT_CAMERA).next(false, 10f, 24f, 900))
    }

    @Test
    fun `la lampe se règle sur les niveaux du téléphone`() {
        assertEquals(listOf(1, 2, 3), TorchPower.entries.map { it.level(3) })
        assertEquals(listOf(1, 1, 1), TorchPower.entries.map { it.level(1) })
        assertEquals(listOf(1, 23, 45), TorchPower.entries.map { it.level(45) })
        assertTrue(Flash.TORCH_LOW.isTorch)
        assertFalse(Flash.AUTO.isTorch)
    }

    @Test
    fun `les photos restantes comptent une réserve, et la carte si elle est choisie`() {
        val phone = PhoneState(phoneFree = PhoneState.RESERVE + 50_000_000, cardFree = PhoneState.RESERVE + 500_000_000)
        assertEquals(10, phone.photosLeft(Storage.PHONE, 5_000_000))
        assertEquals(100, phone.photosLeft(Storage.CARD, 5_000_000))
        assertEquals(10, phone.copy(cardFree = null).photosLeft(Storage.CARD, 5_000_000))
        assertEquals(0, phone.copy(phoneFree = 10).photosLeft(Storage.PHONE, 5_000_000))
        assertTrue(phone.hasCard)
    }

    @Test
    fun `le poids moyen d'une photo s'apprend peu à peu`() {
        val memory = Memory(photoBytes = 8_000_000)
        assertEquals(7_500_000, memory.learn(4_000_000).photoBytes)
    }
}

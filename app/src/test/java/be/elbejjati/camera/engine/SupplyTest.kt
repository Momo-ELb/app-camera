package be.elbejjati.camera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Les images d'une photo, face à une caméra imaginaire qui se fige comme celle du Xperia. */
class SupplyTest {
    /**
     * Les demandes y passent l'une derrière l'autre, comme dans un vrai pilote : elles attendent leur tour, puis l'image se fait. Ce qu'on
     * demande se voit donc neuf images plus tard. Changer d'objectif pendant qu'une image entière est en route la fige.
     */
    private class Phone(edges: List<Float> = EDGES) {
        private class Frame(val zoom: Float, val whole: Boolean, val sequence: Int, val round: Int) {
            var time = 0L
        }

        var time = 0L
        val supply = Supply(edges, own = true, sparing = edges.isNotEmpty()) { time }
        var controls = Controls(ready = true)
        var burst = false
            set(value) {
                field = value
                kept.clear()
                ask()
            }
        private val queue = ArrayDeque<Frame>()
        private val making = ArrayDeque<Frame>()

        /** Les images arrivent après la réponse qui les annonce. */
        private val late = ArrayDeque<Frame>()
        private var asked = Frame(1f, whole = false, sequence = 0, round = 0)

        /** Le téléphone ne dit plus quand une demande est finie. */
        var silent = false

        /** Zooms des images gardées en mémoire. Comme l'app, il les oublie quand elles ne viennent plus. */
        val kept = ArrayDeque<Float>()

        init {
            ask()
        }

        private fun lens(zoom: Float) = "${EDGES.count { it <= zoom }}"

        fun ask() {
            val before = supply.flowing
            val whole = supply.plan(controls, burst)
            if (whole != before) kept.clear()
            val zoom = supply.zoom
            val going = queue + making + late
            check(going.none { it.whole && lens(it.zoom) != lens(zoom) }) { "figée : l'objectif change vers ×$zoom avec une image entière en route" }
            check(!whole || going.all { lens(it.zoom) == lens(zoom) }) { "figée : une image entière demandée pendant que l'objectif change vers ×$zoom" }
            val last = asked.sequence
            asked = Frame(zoom, whole, last + 1, supply.round)
            if (whole) supply.expect(asked.sequence)
            // Remplacée avant d'avoir donné une seule image, une demande est tout de suite dite abandonnée.
            settle(last)
        }

        private fun settle(sequence: Int) {
            if (!silent && sequence != asked.sequence && (queue + making).none { it.sequence == sequence }) supply.settled(sequence)
        }

        fun frame() {
            time += FRAME_NS
            queue += asked.run { Frame(zoom, whole, sequence, round) }
            if (queue.size > QUEUED) making += queue.removeFirst().also {
                it.time = time
                if (it.whole) supply.started(time, it.round)
            }
            if (late.isNotEmpty() && late.first().time < time - (MADE + 1) * FRAME_NS) late.removeFirst().let { if (supply.keeps(it.time) && !burst) keep(it.zoom) }
            if (making.size > MADE) {
                val done = making.removeFirst()
                if (done.whole) late += done
                supply.seen(done.zoom, lens(done.zoom), done.whole, done.round)
                settle(done.sequence)
            }
            if (supply.stale(controls, burst)) ask()
        }

        private fun keep(zoom: Float) {
            kept += zoom
            if (kept.size > RING) kept.removeFirst()
        }

        fun frames(count: Int) = repeat(count) { frame() }

        fun want(zoom: Float = controls.zoom, near: Boolean = controls.near) {
            controls = controls.copy(zoom = zoom, near = near)
            ask()
        }

        /** @return les zooms de ses images. */
        fun photo(frames: Int = 25): List<Float> {
            supply.press(controls.zoom)
            frames(frames)
            return kept.toList().also { supply.done() }
        }
    }

    @Test
    fun `au repos, une caméra à plusieurs objectifs ne donne pas d'images entières, et un doigt sur le déclencheur les fait venir`() {
        val phone = Phone()
        phone.frames(60)
        assertFalse(phone.supply.flowing)
        assertTrue(phone.kept.isEmpty())
        phone.want(near = true)
        assertTrue("sans attendre l'appui", phone.supply.flowing)
        phone.frames(QUEUED + MADE + 6)
        assertTrue("${phone.kept}", phone.kept.size >= 3)
        phone.want(near = false)
        assertTrue("la photo suit de près : elles continuent un peu", phone.supply.flowing)
        phone.frames(10)
        assertFalse(phone.supply.flowing)
    }

    @Test
    fun `une caméra à un seul objectif les donne sans arrêt, tant qu'une photo est possible`() {
        val phone = Phone(edges = emptyList())
        phone.frames(20)
        assertTrue(phone.supply.flowing)
        phone.want(zoom = 2f)
        assertTrue("même pendant un zoom", phone.supply.flowing)
        phone.controls = phone.controls.copy(ready = false)
        phone.frame()
        assertFalse(phone.supply.flowing)
    }

    @Test
    fun `étant donné un appui en plein zoom, alors la photo attend qu'il soit posé et garde ce cadrage`() {
        val phone = Phone()
        phone.frames(30)
        phone.want(zoom = 3.5f)
        phone.frame()
        val photo = phone.photo(frames = 40)
        assertEquals(List(RING) { 3.5f }, photo)
        phone.supply.press(3.5f)
        phone.want(zoom = 0.7f)
        phone.frames(30)
        assertEquals("un zoom demandé pendant la photo attend sa fin", 3.5f, phone.supply.zoom, 0f)
        phone.supply.done()
        phone.frames(40)
        assertEquals(0.7f, phone.supply.zoom, 0f)
        assertTrue("l'objectif a changé après des images entières, et la caméra continue", phone.supply.survived)
    }

    @Test
    fun `étant donné un zoom retenu au bord de l'objectif, quand la photo part, alors elle a le cadrage de l'écran`() {
        val phone = Phone()
        phone.want(near = true)
        phone.frames(30)
        assertTrue(phone.supply.flowing)
        phone.want(zoom = 5f)
        assertTrue("retenu : ${phone.supply.zoom}", phone.supply.zoom < 3f)
        val photo = phone.photo(frames = 60)
        assertEquals(List(RING) { 5f }, photo)
    }

    @Test
    fun `sans changement d'objectif après des images entières, on ne sait pas encore si la caméra les supporte`() {
        val phone = Phone()
        phone.frames(30)
        phone.photo()
        phone.want(zoom = 2f)
        phone.frames(60)
        assertFalse(phone.supply.survived)
    }

    @Test
    fun `une rafale continue pendant un zoom, chez le même objectif`() {
        val phone = Phone()
        phone.frames(30)
        phone.burst = true
        assertTrue(phone.supply.flowing)
        phone.want(zoom = 6f)
        phone.frames(30)
        assertTrue(phone.supply.flowing)
        assertTrue("${phone.supply.zoom}", phone.supply.zoom in 2.8f..2.99f)
        phone.burst = false
        phone.frames(40)
        assertEquals(6f, phone.supply.zoom, 0f)
    }

    @Test
    fun `une image perdue, ou une demande dont le téléphone ne dit plus rien, ne bloque pas le zoom`() {
        val phone = Phone()
        phone.frames(30)
        // Commencée, et jamais arrivée.
        phone.supply.started(phone.time, phone.supply.round)
        phone.want(zoom = 5f)
        assertTrue(phone.supply.zoom < 3f)
        phone.frames(20)
        assertEquals(5f, phone.supply.zoom, 0f)
        phone.silent = true
        phone.photo()
        phone.want(zoom = 1f)
        phone.frames(20)
        assertEquals("elle peut encore venir", 3f, phone.supply.zoom, 0f)
        phone.frames(60)
        assertEquals(1f, phone.supply.zoom, 0f)
    }

    /** Un utilisateur qui fait n'importe quoi, des heures durant : la caméra imaginaire dit elle-même si elle se fige. */
    @Test
    fun `quoi que fassent les doigts, l'objectif ne change jamais avec une image entière en route`() {
        repeat(300) { seed ->
            val random = Random(seed)
            val phone = Phone()
            val photos = ArrayDeque<Float>()
            repeat(400) {
                when (random.nextInt(24)) {
                    0, 1 -> phone.want(zoom = ZOOMS.random(random))
                    2, 3, 4 -> phone.want(zoom = (phone.controls.zoom * (0.9f + 0.2f * random.nextFloat())).coerceIn(0.7f, 12f))
                    5 -> phone.want(near = !phone.controls.near)
                    6 -> photos += phone.controls.zoom.also(phone.supply::press)
                    7, 8 -> if (photos.isNotEmpty()) photos.removeLast().also { phone.supply.done() }
                    9 -> phone.burst = !phone.burst
                }
                phone.frame()
                if (!phone.burst) photos.firstOrNull()?.let { zoom -> assertTrue("des images d'un autre cadrage (essai $seed) : ×$zoom, ${phone.kept}", phone.kept.all { it == zoom }) }
            }
            repeat(photos.size) { phone.supply.done() }
            phone.burst = false
            phone.want(near = false)
            phone.frames(60)
            assertEquals("le zoom finit toujours où l'écran le veut (essai $seed)", phone.controls.zoom, phone.supply.zoom, 0f)
            assertFalse("et plus rien n'est demandé pour rien (essai $seed)", phone.supply.flowing)
            val photo = phone.photo()
            assertEquals("la photo suivante a ses images, au même zoom (essai $seed)", List(RING) { phone.controls.zoom }, photo)
        }
    }

    private companion object {
        const val FRAME_NS = 33_333_333L

        /** Demandes en attente, puis images qui se font : le Xperia montre un zoom environ 300 ms après la demande. */
        const val QUEUED = 5
        const val MADE = 4
        const val RING = 8
        val EDGES = listOf(1f, 3f)
        val ZOOMS = listOf(0.7f, 0.9644f, 1f, 1.5f, 2.9f, 2.95f, 3f, 3.5f, 8.3f)
    }
}

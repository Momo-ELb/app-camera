package be.elbejjati.camera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Les images d'une photo, face à une caméra imaginaire qui se fige comme celle du Xperia. */
class SupplyTest {
    /**
     * Les demandes y passent l'une derrière l'autre, comme dans un vrai pilote : ce qu'on demande se voit [DEPTH] images plus tard. Changer
     * d'objectif pendant qu'une image entière est en route la fige.
     */
    private class Phone(edges: List<Float> = EDGES) {
        private class Frame(val time: Long, val zoom: Float, val whole: Boolean, val sequence: Int, val round: Int)

        var time = 0L
        val supply = Supply(edges, own = true, sparing = edges.isNotEmpty()) { time }
        var controls = Controls(ready = true)
        var burst = false
        private val pipe = ArrayDeque<Frame>()

        /** Les images arrivent après la réponse qui les annonce. */
        private val late = ArrayDeque<Frame>()
        private var asked = Frame(0, 1f, whole = false, sequence = 0, round = 0)

        /** Le téléphone ne dit plus quand une demande est finie. */
        var silent = false

        /** Zooms des images entières gardées depuis la dernière photo. */
        val kept = ArrayList<Float>()

        init {
            ask()
        }

        private fun lens(zoom: Float) = "${EDGES.count { it <= zoom }}"

        fun ask() {
            val whole = supply.plan(controls, burst)
            val zoom = supply.zoom
            val going = pipe + late
            check(going.none { it.whole && lens(it.zoom) != lens(zoom) }) { "figée : l'objectif change vers ×$zoom avec une image entière en route" }
            check(!whole || going.all { lens(it.zoom) == lens(zoom) }) { "figée : une image entière demandée pendant que l'objectif change vers ×$zoom" }
            val before = asked.sequence
            asked = Frame(time, zoom, whole, before + 1, supply.round)
            if (whole) supply.expect(asked.sequence)
            // Remplacée avant d'avoir donné une seule image, une demande est tout de suite dite abandonnée.
            if (!silent && pipe.none { it.sequence == before }) supply.settled(before)
        }

        fun frame() {
            time += FRAME_NS
            pipe += Frame(time, asked.zoom, asked.whole, asked.sequence, asked.round).also { if (it.whole) supply.started(time) }
            if (late.isNotEmpty() && late.first().time < time - (DEPTH + 1) * FRAME_NS) late.removeFirst().let { if (supply.keeps(it.time)) kept += it.zoom }
            if (pipe.size > DEPTH) {
                val done = pipe.removeFirst()
                if (done.whole) late += done
                supply.seen(done.zoom, lens(done.zoom), done.whole, done.round)
                if (!silent && done.sequence != asked.sequence && pipe.none { it.sequence == done.sequence }) supply.settled(done.sequence)
            }
            if (supply.stale(controls, burst)) ask()
        }

        fun frames(count: Int) = repeat(count) { frame() }

        fun want(zoom: Float = controls.zoom, near: Boolean = controls.near) {
            controls = controls.copy(zoom = zoom, near = near)
            ask()
        }

        fun photo(frames: Int = 25): List<Float> {
            supply.press()
            kept.clear()
            frames(frames)
            supply.done()
            return kept.toList()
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
        phone.frames(DEPTH + 5)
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
        assertTrue("$photo", photo.size >= 8 && photo.all { it == 3.5f })
        phone.supply.press()
        phone.want(zoom = 0.7f)
        phone.frames(30)
        assertEquals("un zoom demandé pendant la photo attend sa fin", 3.5f, phone.supply.zoom, 0f)
        phone.supply.done()
        phone.frames(40)
        assertEquals(0.7f, phone.supply.zoom, 0f)
        assertTrue("l'objectif a changé après des images entières, et la caméra continue", phone.supply.survived)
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
        phone.frame()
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
        phone.supply.started(phone.time)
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
            var photos = 0
            repeat(400) {
                when (random.nextInt(24)) {
                    0, 1 -> phone.want(zoom = ZOOMS.random(random))
                    2, 3, 4 -> phone.want(zoom = (phone.controls.zoom * (0.9f + 0.2f * random.nextFloat())).coerceIn(0.7f, 12f))
                    5 -> phone.want(near = !phone.controls.near)
                    6 -> phone.supply.press().also { photos++ }
                    7, 8 -> if (photos > 0) phone.supply.done().also { photos-- }
                    9 -> phone.burst = !phone.burst
                }
                phone.frame()
            }
            repeat(photos) { phone.supply.done() }
            phone.burst = false
            phone.want(near = false)
            phone.frames(60)
            assertEquals("le zoom finit toujours où l'écran le veut (essai $seed)", phone.controls.zoom, phone.supply.zoom, 0f)
            assertFalse("et plus rien n'est demandé pour rien (essai $seed)", phone.supply.flowing)
            val photo = phone.photo()
            assertTrue("la photo suivante a ses images, au même zoom (essai $seed) : $photo", photo.size >= 8 && photo.all { it == phone.controls.zoom })
        }
    }

    private companion object {
        const val FRAME_NS = 33_333_333L
        const val DEPTH = 8
        val EDGES = listOf(1f, 3f)
        val ZOOMS = listOf(0.7f, 0.9644f, 1f, 1.5f, 2.9f, 2.95f, 3f, 3.5f, 8.3f)
    }
}

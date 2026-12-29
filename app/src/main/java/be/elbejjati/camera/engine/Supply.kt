package be.elbejjati.camera.engine

import android.os.SystemClock
import be.elbejjati.camera.model.LensGate

/**
 * Quand la caméra donne les images d'une photo. Avec un seul objectif, elle les donne sans arrêt, et l'app garde les dernières. Avec
 * plusieurs, seulement le temps d'une photo : changer d'objectif pendant qu'une image entière arrive fige le Xperia.
 *
 * Tout se passe sur le fil de la caméra, sauf [keeps].
 *
 * @param edges zooms où cette caméra change d'objectif. @param own la session prévoit des images pour les photos de l'app.
 * @param sparing elle ne les donne que sur demande. @param clock temps écoulé en nanosecondes, compté comme celui des images.
 */
class Supply(edges: List<Float>, private val own: Boolean, private val sparing: Boolean, private val clock: () -> Long = SystemClock::elapsedRealtimeNanos) {
    private val gate = LensGate(edges)

    /** Photos en cours, et leur cadrage : celui de l'écran à l'appui. */
    private var demands = 0
    private var framing: Float? = null

    /** Dernier instant où une photo paraissait proche. */
    private var nearAt: Long? = null

    /** Le viseur demande aussi ces images. */
    var flowing = false
        private set

    /** Les demandes qui rendent des images entières, et ne sont pas finies. Puis l'instant de la dernière. */
    private val pending = HashSet<Int>()
    private var expected = 0L

    /** Instants de la dernière image entière commencée, et de la dernière arrivée. */
    private var begun = Long.MIN_VALUE

    @Volatile
    private var arrived = Long.MIN_VALUE

    /** Instant de la première depuis qu'on les demande : les précédentes montrent une scène passée. */
    @Volatile
    private var since = Long.MAX_VALUE

    /** Objectif qui a donné les dernières, puis nombre d'images du viseur depuis qu'un autre a pris sa place. */
    private var whole: String? = null
    private var crossed = 0

    /** L'objectif a changé après des images entières, et la caméra continue : elle supporte d'en donner. */
    var survived = false
        private set

    /** Le zoom à demander : celui de l'écran, tant qu'il ne risque rien. */
    val zoom: Float get() = gate.zoom

    /** Le zoom est posé : une image entière ne risque rien. */
    val calm: Boolean get() = gate.open

    /** À retenir avec chaque demande, et à rendre à [started] et à [seen] avec ses images. */
    val round: Int get() = gate.round

    /** Une photo commence. La caméra va à ce zoom et y reste jusqu'à [done]. */
    fun press(zoom: Float) {
        demands++
        framing = framing ?: zoom
    }

    fun done() {
        demands--
        if (demands == 0) framing = null
    }

    /** Faut-il refaire la demande du viseur ? Un zoom retenu passe peut-être, et une photo peut commencer ou finir. */
    fun stale(controls: Controls, burst: Boolean): Boolean {
        watch(controls)
        return aimed(controls) != gate.zoom || wanted(controls, burst) != flowing
    }

    /**
     * Prépare la prochaine demande du viseur, au zoom [zoom].
     *
     * @return true si elle doit aussi donner des images entières.
     */
    fun plan(controls: Controls, burst: Boolean): Boolean {
        watch(controls)
        gate.ask(aimed(controls))
        val flow = wanted(controls, burst)
        if (flow != flowing) since = Long.MAX_VALUE
        flowing = flow
        return flow
    }

    /** Où en sont les images entières, et si une photo paraît proche. */
    private fun watch(controls: Controls) {
        val now = clock()
        gate.busy = pending.isNotEmpty() && now - maxOf(begun, expected) < LOST_NS || arrived < begun && now - begun < LATE_NS
        if (controls.near || demands > 0) nearAt = now
    }

    private fun goal(controls: Controls): Float = framing?.takeIf { sparing } ?: controls.zoom

    private fun aimed(controls: Controls): Float = gate.toward(goal(controls))

    private fun wanted(controls: Controls, burst: Boolean): Boolean {
        // Une rafale commencée continue pendant un zoom : il reste alors chez le même objectif.
        if (burst) return flowing || gate.open
        if (!own || !gate.open || sparing && gate.zoom != goal(controls)) return false
        val likely = !sparing || nearAt?.let { clock() - it < LINGER_NS } == true
        return demands > 0 || controls.ready && likely
    }

    /** La demande [sequence] donne des images entières : elles sont en route jusqu'à [settled]. */
    fun expect(sequence: Int) {
        pending += sequence
        expected = clock()
    }

    fun settled(sequence: Int) {
        pending -= sequence
    }

    /** Une image entière commence. @param asked le [round] de sa demande : avec un autre cadrage, elle ne sert plus à rien. */
    fun started(time: Long, asked: Int) {
        begun = maxOf(begun, time)
        if (flowing && asked == gate.round) since = minOf(since, time)
    }

    /**
     * Une image entière est arrivée. Appelé sur le fil des images.
     *
     * @return true si elle montre la scène d'aujourd'hui.
     */
    fun keeps(time: Long): Boolean {
        arrived = time
        return time >= since
    }

    /** Une réponse du viseur est arrivée. @param entire elle vient avec une image entière. @param asked le [round] de sa demande. */
    fun seen(shown: Float, lens: String?, entire: Boolean, asked: Int) {
        gate.seen(shown, lens, asked)
        val changed = whole != null && lens != whole
        if (changed && (entire || ++crossed >= PROOF)) survived = true
        if (!entire) return
        whole = lens
        crossed = 0
    }

    private companion object {
        /** Temps pendant lequel les images continuent après une photo : la suivante arrive souvent aussitôt. */
        const val LINGER_NS = 250_000_000L

        /** Une image commencée et toujours pas là après ce délai s'est perdue. Dans le noir, elle met jusqu'à un tiers de seconde. */
        const val LATE_NS = 600_000_000L

        /** Une demande dont plus rien ne vient depuis ce temps-là ne finira pas. Mieux vaut un risque qu'un zoom bloqué. */
        const val LOST_NS = 2_000_000_000L

        /** Images à recevoir d'un autre objectif avant de dire que tout va bien. */
        const val PROOF = 15
    }
}

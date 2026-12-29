package be.elbejjati.camera.model

/**
 * Dit quand une situation dure assez pour ne plus être un passage. Le focus hésite, la lumière vacille : un court démenti ne remet pas tout
 * à zéro. Il fait reculer le compte, deux fois moins vite qu'il n'avance.
 *
 * @param lasts durée à atteindre, en millisecondes.
 */
class Patience(private val lasts: Long) {
    private var spent = 0L
    private var at = 0L
    private var going = false

    /** La situation a commencé, sans durer assez : il faut la regarder à nouveau bientôt, même si rien ne change. */
    val unsure: Boolean get() = going && spent < lasts

    /** @return true tant que la situation dure, une fois le délai passé. */
    fun passed(happening: Boolean, now: Long): Boolean {
        val step = now - at
        spent = if (going) minOf(spent + step, lasts) else maxOf(spent - step / 2, 0)
        going = happening
        at = now
        return happening && spent >= lasts
    }

    fun reset() {
        spent = 0
        going = false
    }
}

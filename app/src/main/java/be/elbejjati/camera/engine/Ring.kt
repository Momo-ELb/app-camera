package be.elbejjati.camera.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

/** Une image prêtée à plusieurs photos à la fois. Elle retourne à la caméra quand la dernière en a fini. */
class Lent<T>(val value: T, private val giveBack: (T) -> Unit) {
    private val users = AtomicInteger(1)

    fun retain() = apply { users.incrementAndGet() }

    fun release() {
        if (users.decrementAndGet() == 0) giveBack(value)
    }
}

/**
 * Les dernières images de la caméra, gardées en mémoire : la photo est celle de l'instant de l'appui, pas celle d'un tiers de
 * seconde plus tard.
 *
 * @param size images gardées.
 * @param most images que la caméra prête à la fois, celles des photos en cours comprises.
 */
class Ring<T>(private val size: Int, private val most: Int, private val timeOf: (T) -> Long, private val giveBack: (T) -> Unit) {
    private val kept = ArrayDeque<Lent<T>>()
    private var out = 0
    private var closed = false

    /** Compte les images reçues, pour qui en attend une. */
    private val received = MutableStateFlow(0)

    /**
     * Fait de la place pour une image de plus. Il en reste toujours une de libre : sans elle, la caméra s'arrêterait, viseur
     * compris.
     *
     * @return false quand les photos en cours occupent tout : l'image qui arrive ne peut pas être gardée.
     */
    @Synchronized
    fun makeRoom(): Boolean {
        while (kept.size >= size || out >= most - 1 && kept.isNotEmpty()) kept.removeFirst().release()
        return !closed && out < most - 1
    }

    fun add(value: T) {
        synchronized(this) {
            out++
            kept += Lent(value, ::returned)
        }
        received.update { it + 1 }
    }

    private fun returned(value: T) {
        giveBack(value)
        synchronized(this) { out-- }
    }

    /** Instants des images en mémoire, de la plus ancienne à la plus récente. */
    @Synchronized
    fun times(): List<Long> = kept.map { timeOf(it.value) }

    /** Emprunte les images de ces instants. Chacune est à rendre. */
    @Synchronized
    fun take(times: Collection<Long>): List<Lent<T>> = kept.filter { timeOf(it.value) in times }.map { it.retain() }

    /** Attend que [done] soit vrai, en le demandant à nouveau à chaque image reçue. */
    suspend fun await(done: () -> Boolean) {
        received.first { done() }
    }

    /** Rend toutes les images qui n'appartiennent pas à une photo en cours. */
    @Synchronized
    fun close() {
        closed = true
        while (kept.isNotEmpty()) kept.removeFirst().release()
    }

    @Synchronized
    fun clear() {
        while (kept.isNotEmpty()) kept.removeFirst().release()
    }
}

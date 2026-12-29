package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.hypot

/**
 * L'image du viseur en tout petit et en gris : de quoi lire la lumière et le mouvement de la scène.
 *
 * @param timeNs instant de l'image, sur l'horloge de la caméra.
 */
class Glance(val timeNs: Long, val width: Int, val height: Int, val light: ByteArray) {
    init {
        require(light.size >= width * height) { "Image incomplète" }
    }

    /** De 0, noir, à 255, blanc. */
    fun at(x: Int, y: Int): Int = light[y * width + x].toInt() and 0xFF

    /** Clarté du milieu de l'image, de 0 à 1 : la moitié des pixels est plus sombre. */
    fun middle(): Float {
        val counts = IntArray(LEVELS)
        for (i in 0 until width * height) counts[light[i].toInt() and 0xFF]++
        var left = width * height / 2
        return counts.indices.first { level ->
            left -= counts[level]
            left < 0
        } / (LEVELS - 1f)
    }

    /** Part de l'image dont la lumière est dans cette plage. */
    fun share(range: IntRange): Float = (0 until width * height).count { (light[it].toInt() and 0xFF) in range }.toFloat() / (width * height)

    private companion object {
        const val LEVELS = 256
    }
}

/** Dit si la scène dépasse ce qu'une seule pose peut montrer, sans changer d'avis à chaque image. */
class ContrastWatch {
    private var high = false

    fun next(glance: Glance): Boolean {
        val white = glance.share(WHITE)
        val split = glance.share(BRIGHT) > BRIGHT_SHARE && glance.share(DARK) > DARK_SHARE
        high = if (high) white > WHITE_LEFT || split else white > WHITE_SHARE || split
        return high
    }

    private companion object {
        val WHITE = 250..255
        val BRIGHT = 225..255
        val DARK = 0..45
        const val WHITE_SHARE = 0.006f
        const val WHITE_LEFT = 0.002f
        const val BRIGHT_SHARE = 0.05f
        const val DARK_SHARE = 0.15f
    }
}

/**
 * Mouvement d'une scène, en largeurs d'image par seconde.
 *
 * @param hand mouvement de toute l'image : la main, ou un panoramique.
 * @param subject mouvement de ce qui bouge par rapport au reste.
 */
data class Movement(val hand: Float = 0f, val subject: Float = 0f)

/**
 * Mesure le mouvement en cherchant chaque carreau d'une image dans une image un peu plus vieille. Le déplacement le plus commun
 * est celui de la main ; ce qui s'en écarte est un sujet.
 */
object MotionMeter {
    private const val TILE = 16
    private const val REACH = 7

    /** Un carreau dont l'écart ne grandit pas d'au moins cette part quand on le décale n'a rien à suivre : un mur, le ciel. */
    private const val FIRM = 0.5f

    /** Écart, en pixels de la petite image, en dessous duquel un mouvement ne se distingue pas d'une erreur de mesure. */
    private const val STILL = 0.5f

    /** Un sujet couvre au moins deux carreaux : un seul peut se tromper. */
    private const val LEAST = 2

    private class Shift(val x: Float, val y: Float)

    fun between(before: Glance, now: Glance): Movement? {
        val seconds = (now.timeNs - before.timeNs) / 1e9f
        if (seconds <= 0 || before.width != now.width || before.height != now.height) return null
        val shifts = ArrayList<Shift>()
        for (top in REACH..now.height - TILE - REACH step TILE) {
            for (left in REACH..now.width - TILE - REACH step TILE) follow(before, now, left, top)?.let(shifts::add)
        }
        if (shifts.size <= LEAST) return null
        val handX = shifts.map { it.x }.sorted()[shifts.size / 2]
        val handY = shifts.map { it.y }.sorted()[shifts.size / 2]
        val apart = shifts.map { hypot(it.x - handX, it.y - handY) }.sortedDescending()[LEAST - 1]
        val scale = 1 / (now.width * seconds)
        return Movement(hypot(handX, handY) * scale, if (apart > STILL) apart * scale else 0f)
    }

    /** Retrouve un carreau dans l'image d'avant, au dixième de pixel près, ou rend null s'il n'a rien de reconnaissable. */
    private fun follow(before: Glance, now: Glance, left: Int, top: Int): Shift? {
        fun cost(dx: Int, dy: Int, step: Int = 1) = difference(before, now, left, top, dx, dy, step)
        // Une position sur deux et un pixel sur quatre d'abord : bien plus rapide, et assez fin pour savoir où regarder.
        val near = best(0, 0, REACH, 2) { dx, dy -> cost(dx, dy, 2) }
        val (x, y) = best(near.first, near.second, 1, 1) { dx, dy -> cost(dx, dy) }
        val least = cost(x, y)
        // Au bord de la recherche, le vrai minimum est peut-être plus loin : le sujet va très vite.
        if (abs(x) == REACH || abs(y) == REACH) return Shift(-x.toFloat(), -y.toFloat()).takeIf { firm(least, cost(0, 0)) }
        val west = cost(x - 1, y)
        val east = cost(x + 1, y)
        val north = cost(x, y - 1)
        val south = cost(x, y + 1)
        if (!firm(least, minOf((west + east) / 2, (north + south) / 2))) return null
        return Shift(-(x + between(west, least, east)), -(y + between(north, least, south)))
    }

    /** La position au plus petit écart, autour d'un point. À égalité, la plus proche du point : sur un mur, rien ne bouge. */
    private inline fun best(x: Int, y: Int, reach: Int, step: Int, cost: (Int, Int) -> Int): Pair<Int, Int> {
        var least = cost(x, y)
        var bestX = x
        var bestY = y
        for (dy in y - reach / step * step..y + reach step step) for (dx in x - reach / step * step..x + reach step step) {
            if (abs(dx) > REACH || abs(dy) > REACH) continue
            val now = cost(dx, dy)
            if (now < least) {
                least = now
                bestX = dx
                bestY = dy
            }
        }
        return bestX to bestY
    }

    private fun firm(least: Int, around: Int) = around > least * (1 + FIRM) + TILE * TILE / 2

    /** Entre deux positions, l'écart grandit en ligne droite de chaque côté du vrai minimum. */
    private fun between(before: Int, here: Int, after: Int): Float {
        val slope = maxOf(before, after) - here
        return if (slope <= 0) 0f else ((before - after) / (2f * slope)).coerceIn(-0.5f, 0.5f)
    }

    private fun difference(before: Glance, now: Glance, left: Int, top: Int, dx: Int, dy: Int, step: Int): Int {
        var total = 0
        for (y in top until top + TILE step step) for (x in left until left + TILE step step) total += abs(now.at(x, y) - before.at(x + dx, y + dy))
        return total
    }
}

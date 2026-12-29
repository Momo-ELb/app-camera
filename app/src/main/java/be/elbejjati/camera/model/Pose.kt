package be.elbejjati.camera.model

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Durées et sensibilités qu'un objectif accepte. */
data class PoseLimits(val nanos: LongRange, val iso: IntRange)

/** Une pose : sa durée et sa sensibilité. */
data class Pose(val nanos: Long, val iso: Int) {
    /** Lumière enregistrée. Seul le rapport entre deux poses a un sens. */
    val amount: Double get() = nanos.toDouble() * iso

    /**
     * La même scène, [ev] diaphragmes plus sombre, ou aussi sombre que l'objectif le permet. L'ISO baisse d'abord : à durée égale,
     * ce qui bouge garde la même forme, et une lampe qui clignote reste aussi éclairée.
     */
    fun darker(ev: Float, limits: PoseLimits): Pose {
        val wanted = amount / 2.0.pow(ev.toDouble())
        val sensitivity = (wanted / nanos).roundToInt().coerceIn(limits.iso.first, maxOf(iso, limits.iso.first))
        return Pose((wanted / sensitivity).roundToLong().coerceIn(limits.nanos), sensitivity)
    }
}

/**
 * Ce que le mode Auto assemble pour une photo.
 *
 * @param frames images déjà en mémoire au moment de l'appui.
 * @param briefs poses courtes prises juste après, pour ce qui est trop clair.
 */
data class AutoPlan(val frames: Int, val briefs: List<Pose>) {
    companion object {
        /** De quoi retrouver un ciel, puis une lampe : le blanc recule de deux, puis de presque cinq diaphragmes. */
        private val STEPS = listOf(2.2f, 2.2f, 4.6f)
        private const val CLEAN_ISO = 100
        private const val FEW = 5
        const val MANY = 8

        /**
         * @param bright une partie de l'image est trop claire pour la pose du viseur.
         * @param most nombre d'images à ne pas dépasser.
         */
        fun of(pose: Pose, bright: Boolean, limits: PoseLimits, most: Int = MANY): AutoPlan {
            val briefs = if (bright) STEPS.map { pose.darker(it, limits) } else emptyList()
            // Déjà au plus court : une pose à peine plus sombre n'apprendrait rien.
            val useful = briefs.filter { it.amount < pose.amount * WORTHWHILE }
            return AutoPlan((if (pose.iso <= CLEAN_ISO) FEW else MANY).coerceAtMost(most), useful)
        }

        private const val WORTHWHILE = 0.6
    }
}

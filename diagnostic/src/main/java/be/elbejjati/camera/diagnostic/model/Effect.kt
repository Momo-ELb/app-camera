package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Une mesure du viseur : l'image et l'exposition réelle.
 *
 * @param grid l'image réduite à quelques milliers de points. Comparée point par point, elle révèle ce que les moyennes ne
 * voient pas : un recadrage, une déformation, un cadre dessiné par le téléphone.
 */
class Sample(
    val stats: FrameStats,
    val exposureNs: Long?,
    val iso: Int?,
    val grid: FloatArray = FloatArray(0),
) {
    fun toJson(): JsonObject = buildJsonObject {
        stats.toJson().forEach { (name, value) -> put(name, value) }
        exposureNs?.let { put("exposureNs", it) }
        iso?.let { put("iso", it) }
    }
}

/** Une mesure qui a changé, et dans quel sens. */
data class Change(val name: String, val up: Boolean)

/**
 * Compare une mesure à celles du même viseur sans le réglage. Un écart ne compte que s'il dépasse à la fois un seuil fixe
 * et les variations naturelles de la scène (une lampe qui scintille, un nuage qui passe).
 *
 * Un seul essai peut encore tomber sur un hasard : on refait donc tout essai qui a changé quelque chose, et on ne retient
 * que ce qui change deux fois dans le même sens ([confirmed]).
 */
object Effect {
    private const val SPREAD_FACTOR = 4.0
    private const val IMAGE_FACTOR = 1.6
    private const val IMAGE_FLOOR = 1.0

    private class Metric(val name: String, val floor: Double, val relative: Boolean, val read: (Sample) -> Double?)

    private val metrics = listOf(
        Metric("luma", floor = 3.0, relative = false) { it.stats.luma },
        Metric("contrast", floor = 3.0, relative = false) { it.stats.contrast },
        Metric("blue", floor = 1.5, relative = false) { it.stats.blue },
        Metric("red", floor = 1.5, relative = false) { it.stats.red },
        Metric("sharpness", floor = 0.2, relative = true) { it.stats.sharpness },
        Metric("noise", floor = 0.2, relative = true) { it.stats.noise },
        Metric("exposure", floor = 0.15, relative = true) { it.exposureNs?.toDouble() },
        Metric("iso", floor = 0.15, relative = true) { it.iso?.toDouble() },
    )

    /** Ce qui a changé ; « image » si l'image diffère point par point. */
    fun detect(references: List<Sample>, trial: Sample): List<Change> =
        measures(references, trial) + listOfNotNull(Change("image", up = true).takeIf { imageChanged(references, trial) })

    /** Noms de ce qui a changé aux deux essais, dans le même sens. */
    fun confirmed(first: List<Change>, second: List<Change>): List<String> = first.filter { it in second }.map { it.name }

    private fun imageChanged(references: List<Sample>, trial: Sample): Boolean {
        if (references.size < 2) return false
        val usual = references.zipWithNext { a, b -> gap(a.grid, b.grid) }.max()
        val now = references.minOf { gap(it.grid, trial.grid) }
        return now > usual * IMAGE_FACTOR + IMAGE_FLOOR
    }

    private fun gap(first: FloatArray, second: FloatArray): Double {
        if (first.isEmpty() || first.size != second.size) return 0.0
        return first.indices.sumOf { abs(first[it] - second[it]).toDouble() } / first.size
    }

    private fun measures(references: List<Sample>, trial: Sample): List<Change> = metrics.mapNotNull { metric ->
        val base = references.mapNotNull(metric.read)
        val value = metric.read(trial)
        if (base.isEmpty() || value == null) return@mapNotNull null
        val mean = base.average()
        val floor = if (metric.relative) metric.floor * abs(mean) else metric.floor
        val spread = (base.max() - base.min()) * SPREAD_FACTOR
        Change(metric.name, up = value > mean).takeIf { abs(value - mean) > maxOf(floor, spread) }
    }
}

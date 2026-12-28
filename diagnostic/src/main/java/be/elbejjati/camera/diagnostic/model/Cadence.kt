package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val NANOS_PER_MILLI = 1_000_000.0

/**
 * Cadence d'une suite d'images, calculée sur les horodatages du capteur (en nanosecondes) et non sur l'heure d'arrivée :
 * un retard du téléphone à livrer une image ne compte pas comme une image perdue.
 */
data class Cadence(val frames: Int, val fps: Double, val lost: Int, val worstGapMs: Double) {

    fun toJson(): JsonObject = buildJsonObject {
        put("frames", frames)
        put("fps", fps.rounded(2))
        put("lost", lost)
        put("worstGapMs", worstGapMs.rounded(2))
    }

    companion object {
        val NONE = Cadence(frames = 0, fps = 0.0, lost = 0, worstGapMs = 0.0)

        fun of(timestamps: List<Long>): Cadence {
            val sorted = timestamps.distinct().sorted()
            if (sorted.size < 2) return NONE.copy(frames = sorted.size)
            val gaps = sorted.zipWithNext { a, b -> b - a }
            // L'intervalle médian est la vraie période : quelques trous ne le déplacent pas.
            val period = gaps.sorted()[gaps.size / 2].coerceAtLeast(1)
            val lost = gaps.sumOf { ((it.toDouble() / period).roundToInt() - 1).coerceAtLeast(0) }
            return Cadence(
                frames = sorted.size,
                fps = NANOS_PER_SECOND / period,
                lost = lost,
                worstGapMs = gaps.max() / NANOS_PER_MILLI,
            )
        }
    }
}

fun Double.rounded(decimals: Int): Double {
    if (isNaN() || isInfinite()) return 0.0
    var scale = 1.0
    repeat(decimals) { scale *= 10 }
    return Math.round(this * scale) / scale
}

package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Une image du viseur pendant un zoom. @param lens l'objectif qui l'a donnée. */
data class Moment(val nanos: Long, val zoom: Float, val lens: String?, val exposureNs: Long, val iso: Int) {
    /** Lumière que la caméra laisse entrer, à un facteur près. */
    val amount: Double get() = exposureNs.toDouble() * iso
}

/** Un zoom continu, d'un bout à l'autre : l'image s'arrête-t-elle quand l'objectif change ? */
object Glide {
    private const val STEP = 1.04
    private const val NANOS_PER_MILLI = 1e6

    /** Au-delà d'une image et demie à 30 par seconde, il en manque une. */
    private const val GAP_NS = 50_000_000L

    /** Du principal au plus large, puis au plus long, et retour. Chaque pas agrandit l'image d'autant. */
    fun path(widest: Float, longest: Float): List<Float> = listOf(1f, widest, longest, 1f).zipWithNext().flatMap { (from, to) ->
        val steps = abs(ln(to / from.toDouble()) / ln(STEP)).roundToInt()
        (1..steps).map { (from * (to / from.toDouble()).pow(it.toDouble() / steps)).toFloat() }
    }

    fun told(moments: List<Moment>): JsonObject {
        val sorted = moments.sortedBy { it.nanos }
        val start = sorted.firstOrNull()?.nanos ?: 0
        fun millis(nanos: Long) = (nanos / NANOS_PER_MILLI).rounded(1)
        val pairs = sorted.zipWithNext()
        return buildJsonObject {
            Cadence.of(sorted.map { it.nanos }).toJson().forEach { (name, value) -> put(name, value) }
            put("gaps", JsonArray(pairs.filter { (a, b) -> b.nanos - a.nanos > GAP_NS }.map { (a, b) ->
                buildJsonObject {
                    put("atMs", millis(a.nanos - start))
                    put("ms", millis(b.nanos - a.nanos))
                    put("zoom", b.zoom)
                    put("lens", b.lens)
                }
            }))
            put("switches", JsonArray(pairs.filter { (a, b) -> a.lens != b.lens }.map { (a, b) ->
                buildJsonObject {
                    put("atMs", millis(a.nanos - start))
                    put("ms", millis(b.nanos - a.nanos))
                    put("zoom", b.zoom)
                    put("from", a.lens)
                    put("to", b.lens)
                    put("light", if (a.amount > 0) (b.amount / a.amount).rounded(3) else null)
                }
            }))
        }
    }
}

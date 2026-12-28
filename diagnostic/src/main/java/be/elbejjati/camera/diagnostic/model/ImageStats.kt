package be.elbejjati.camera.diagnostic.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

private const val BYTE_MASK = 0xFF
private const val SHORT_MASK = 0xFFFF
private const val DARK_LEVEL = 8
private const val BRIGHT_LEVEL = 250

/**
 * Mesures simples sur une image, assez fines pour dire si un réglage a changé quelque chose : luminosité, contraste,
 * netteté, bruit et couleur moyenne. Luminance et chrominance vont de 0 à 255.
 */
data class FrameStats(
    val luma: Double,
    val contrast: Double,
    val sharpness: Double,
    val noise: Double,
    val blue: Double,
    val red: Double,
    val dark: Double,
    val bright: Double,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("luma", luma.rounded(2))
        put("contrast", contrast.rounded(2))
        put("sharpness", sharpness.rounded(2))
        put("noise", noise.rounded(3))
        put("blue", blue.rounded(2))
        put("red", red.rounded(2))
        put("dark", dark.rounded(4))
        put("bright", bright.rounded(4))
    }

    companion object {
        fun average(all: List<FrameStats>): FrameStats? {
            if (all.isEmpty()) return null
            fun mean(pick: (FrameStats) -> Double) = all.sumOf(pick) / all.size
            return FrameStats(
                luma = mean { it.luma },
                contrast = mean { it.contrast },
                sharpness = mean { it.sharpness },
                noise = mean { it.noise },
                blue = mean { it.blue },
                red = mean { it.red },
                dark = mean { it.dark },
                bright = mean { it.bright },
            )
        }

        /**
         * @param detail carré de luminance pris au centre, en pleine résolution : il sert à la netteté et au bruit.
         * @param overview luminance de toute l'image, échantillonnée : elle sert à la luminosité et au contraste.
         */
        fun of(detail: Plane, overview: ByteArray, blue: ByteArray, red: ByteArray): FrameStats {
            val mean = overview.average { it }
            return FrameStats(
                luma = mean,
                contrast = sqrt(overview.average { (it - mean) * (it - mean) }),
                sharpness = sharpnessOf(detail),
                noise = noiseOf(detail),
                blue = blue.average { it },
                red = red.average { it },
                dark = overview.average { if (it <= DARK_LEVEL) 1.0 else 0.0 },
                bright = overview.average { if (it >= BRIGHT_LEVEL) 1.0 else 0.0 },
            )
        }
    }
}

/** Un carré de luminance, une ligne après l'autre. */
class Plane(val width: Int, val height: Int, val values: ByteArray) {
    operator fun get(x: Int, y: Int): Int = values[y * width + x].toInt() and BYTE_MASK
}

/** Variance du laplacien : plus elle est haute, plus l'image a de détails fins. */
fun sharpnessOf(plane: Plane): Double {
    var sum = 0.0
    var squares = 0.0
    var count = 0
    for (y in 1 until plane.height - 1) for (x in 1 until plane.width - 1) {
        val value = (4 * plane[x, y] - plane[x - 1, y] - plane[x + 1, y] - plane[x, y - 1] - plane[x, y + 1]).toDouble()
        sum += value
        squares += value * value
        count++
    }
    if (count == 0) return 0.0
    val mean = sum / count
    return squares / count - mean * mean
}

/** Écart type du bruit, par la méthode d'Immerkær : son masque ignore les bords droits et les dégradés. */
fun noiseOf(plane: Plane): Double {
    var sum = 0.0
    var count = 0
    for (y in 1 until plane.height - 1) for (x in 1 until plane.width - 1) {
        val corners = plane[x - 1, y - 1] + plane[x + 1, y - 1] + plane[x - 1, y + 1] + plane[x + 1, y + 1]
        val sides = plane[x, y - 1] + plane[x, y + 1] + plane[x - 1, y] + plane[x + 1, y]
        sum += abs(corners - 2 * sides + 4 * plane[x, y])
        count++
    }
    return if (count == 0) 0.0 else sqrt(PI / 2) * sum / (6.0 * count)
}

/** Mesures d'une image RAW : niveau de chaque couleur du filtre, noir retiré, et part de pixels saturés. */
data class RawStats(val levels: List<Double>, val clipped: Double) {
    val mean: Double get() = if (levels.isEmpty()) 0.0 else levels.average()

    fun toJson(): JsonObject = buildJsonObject {
        putJsonArray("levels") { levels.forEach { add(it.rounded(2)) } }
        put("mean", mean.rounded(2))
        put("clipped", clipped.rounded(5))
    }

    companion object {
        /**
         * @param samples blocs de 2 × 2 pixels mis bout à bout : quatre valeurs, une par couleur du filtre.
         * @param black niveau de noir de chacune des quatre positions.
         */
        fun of(samples: ShortArray, black: IntArray, white: Int): RawStats {
            val sums = DoubleArray(CELLS)
            var clipped = 0
            val blocks = samples.size / CELLS
            for (index in 0 until blocks * CELLS) {
                val value = samples[index].toInt() and SHORT_MASK
                sums[index % CELLS] += (value - black[index % CELLS]).toDouble()
                if (value >= white - WHITE_MARGIN) clipped++
            }
            if (blocks == 0) return RawStats(emptyList(), 0.0)
            return RawStats(sums.map { it / blocks }, clipped.toDouble() / (blocks * CELLS))
        }

        private const val CELLS = 4
        private const val WHITE_MARGIN = 4
    }
}

/** Bruit entre deux images RAW de la même scène fixe : l'écart type de leur différence, ramené à une seule image. */
fun rawNoise(first: ShortArray, second: ShortArray): Double {
    val size = minOf(first.size, second.size)
    if (size == 0) return 0.0
    var sum = 0.0
    var squares = 0.0
    for (index in 0 until size) {
        val gap = ((first[index].toInt() and SHORT_MASK) - (second[index].toInt() and SHORT_MASK)).toDouble()
        sum += gap
        squares += gap * gap
    }
    val mean = sum / size
    return sqrt((squares / size - mean * mean) / 2)
}

private inline fun ByteArray.average(pick: (Int) -> Number): Double {
    if (isEmpty()) return 0.0
    var sum = 0.0
    for (byte in this) sum += pick(byte.toInt() and BYTE_MASK).toDouble()
    return sum / size
}

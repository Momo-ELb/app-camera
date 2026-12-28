package be.elbejjati.camera.diagnostic.camera

import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.BlackLevelPattern
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.Face
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Écrit en JSON tout ce que le téléphone annonce, commandes privées comprises, sans perdre d'information utile. */
object Describe {
    private const val LONGEST_LIST = 400
    private const val PREVIEW = 12
    private const val DECIMALS = 6
    private const val NANOS_PER_MILLI = 1e6

    fun value(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(value)
        is Float -> number(value.toDouble())
        is Double -> number(value)
        // Avant Number, dont Rational hérite : écrit comme un nombre, « 1/3 » rendrait tout le rapport illisible.
        is Rational -> JsonPrimitive("${value.numerator}/${value.denominator}")
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Size -> JsonPrimitive("${value.width}x${value.height}")
        is SizeF -> JsonPrimitive("${value.width}x${value.height}")
        is Range<*> -> buildJsonArray {
            add(value(value.lower))
            add(value(value.upper))
        }
        is Rect -> list(listOf(value.left, value.top, value.right, value.bottom))
        is Point -> list(listOf(value.x, value.y))
        is PointF -> list(listOf(value.x, value.y))
        is Pair<*, *> -> list(listOf(value.first, value.second))
        is android.util.Pair<*, *> -> list(listOf(value.first, value.second))
        is Collection<*> -> list(value)
        is StreamConfigurationMap -> streams(value)
        is DynamicRangeProfiles -> list(value.supportedProfiles)
        is BlackLevelPattern -> list(List(CFA_POSITIONS) { value.getOffsetForIndex(it % 2, it / 2) })
        is ColorSpaceTransform -> list(List(MATRIX_CELLS) { value.getElement(it % MATRIX_SIDE, it / MATRIX_SIDE).toDouble() })
        is Face -> face(value)
        else -> array(value) ?: JsonPrimitive(value.toString())
    }

    private fun array(value: Any): JsonElement? = when (value) {
        is IntArray -> list(value.asList())
        is LongArray -> list(value.asList())
        is FloatArray -> list(value.asList())
        is DoubleArray -> list(value.asList())
        is ByteArray -> list(value.asList())
        is BooleanArray -> list(value.asList())
        is Array<*> -> list(value.asList())
        else -> null
    }

    /** JSON n'a ni infini ni NaN : on les écrit en toutes lettres. */
    private fun number(value: Double): JsonPrimitive =
        if (value.isNaN() || value.isInfinite()) JsonPrimitive(value.toString()) else JsonPrimitive(value.rounded(DECIMALS))

    /** Une longue table (ombrage, courbes) est résumée : sa taille et son début suffisent. */
    private fun list(values: Collection<*>): JsonElement = if (values.size <= LONGEST_LIST) {
        JsonArray(values.map(::value))
    } else {
        buildJsonObject {
            put("size", values.size)
            putJsonArray("start") { values.take(PREVIEW).forEach { add(value(it)) } }
        }
    }

    private fun face(face: Face) = buildJsonObject {
        put("bounds", value(face.bounds))
        put("score", face.score)
        put("leftEye", value(face.leftEyePosition))
        put("rightEye", value(face.rightEyePosition))
    }

    fun characteristics(info: CameraCharacteristics): JsonObject = buildJsonObject {
        info.keys.sortedBy { it.name }.forEach { key -> put(key.name, safely { value(info.get(key)) }) }
    }

    /** @param only garde seulement les noms qui commencent ainsi. */
    fun result(result: CaptureResult, only: String = ""): JsonObject = buildJsonObject {
        result.keys.filter { it.name.startsWith(only) }.sortedBy { it.name }.forEach { key ->
            put(key.name, safely { value(result.get(key)) })
        }
    }

    /** Certaines clés privées n'ont pas de type connu d'Android et lèvent une erreur à la lecture : on la note. */
    private inline fun safely(read: () -> JsonElement): JsonElement = try {
        read()
    } catch (@Suppress("TooGenericExceptionCaught") failure: RuntimeException) {
        JsonPrimitive("illisible : ${ProbeRunner.describe(failure)}")
    }

    private fun streams(map: StreamConfigurationMap) = buildJsonObject {
        put("inputFormats", list(map.inputFormats.map(::formatName)))
        putJsonArray("outputs") {
            map.outputFormats.forEach { format ->
                val sizes = map.getOutputSizes(format).orEmpty().toList()
                val slow = map.getHighResolutionOutputSizes(format).orEmpty().toList()
                (sizes + slow).distinct().sortedByDescending { it.width * it.height }.forEach { size ->
                    addJsonObject {
                        put("format", formatName(format))
                        put("size", "${size.width}x${size.height}")
                        put("minFrameMs", map.getOutputMinFrameDuration(format, size) / NANOS_PER_MILLI)
                        put("stallMs", map.getOutputStallDuration(format, size) / NANOS_PER_MILLI)
                    }
                }
            }
        }
        putJsonArray("highSpeed") {
            map.highSpeedVideoSizes.forEach { size ->
                addJsonObject {
                    put("size", "${size.width}x${size.height}")
                    put("fps", list(map.getHighSpeedVideoFpsRangesFor(size).toList()))
                }
            }
        }
    }

    fun formatName(format: Int): String = when (format) {
        ImageFormat.JPEG -> "JPEG"
        ImageFormat.JPEG_R -> "JPEG_R"
        ImageFormat.HEIC -> "HEIC"
        ImageFormat.HEIC_ULTRAHDR -> "HEIC_ULTRAHDR"
        ImageFormat.YUV_420_888 -> "YUV_420_888"
        ImageFormat.YCBCR_P010 -> "YCBCR_P010"
        ImageFormat.RAW_SENSOR -> "RAW_SENSOR"
        ImageFormat.RAW10 -> "RAW10"
        ImageFormat.RAW12 -> "RAW12"
        ImageFormat.RAW_PRIVATE -> "RAW_PRIVATE"
        ImageFormat.PRIVATE -> "PRIVATE"
        ImageFormat.DEPTH16 -> "DEPTH16"
        ImageFormat.DEPTH_JPEG -> "DEPTH_JPEG"
        ImageFormat.DEPTH_POINT_CLOUD -> "DEPTH_POINT_CLOUD"
        PixelFormat.RGBA_8888 -> "RGBA_8888"
        else -> "0x${Integer.toHexString(format)}"
    }

    private const val CFA_POSITIONS = 4
    private const val MATRIX_SIDE = 3
    private const val MATRIX_CELLS = 9
}

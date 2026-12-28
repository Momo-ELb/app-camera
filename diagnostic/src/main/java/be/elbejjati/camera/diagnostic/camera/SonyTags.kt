package be.elbejjati.camera.diagnostic.camera

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.model.SonyCommand
import be.elbejjati.camera.diagnostic.model.SonyCommands
import be.elbejjati.camera.diagnostic.model.SonyType
import be.elbejjati.camera.diagnostic.model.SonyValue
import android.util.Range

/** Envoie et relit les commandes privées du téléphone par l'API publique d'Android (vendor tags). */
class SonyTags(private val info: CameraCharacteristics) {
    private val active: Rect = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT)
    private val declared: Set<String> = info.availableCaptureRequestKeys.map { it.name }.toSet()

    fun isDeclared(command: SonyCommand) = SonyCommands.PREFIX + command.name in declared

    /** Valeur concrète à envoyer sur ce téléphone, ou null s'il ne donne pas de quoi la calculer. */
    fun resolve(value: SonyValue): List<Double>? = when (value) {
        is SonyValue.Numbers -> value.values
        is SonyValue.Now -> listOf(SystemClock.elapsedRealtimeNanos().toDouble())
        is SonyValue.CenterPoint -> listOf(active.exactCenterX().toDouble(), active.exactCenterY().toDouble())
        is SonyValue.CenterArea -> centerArea() + if (value.weighted) listOf(1.0) else emptyList()
        is SonyValue.TopOf -> top(value.characteristic)?.let(::listOf)
    }

    private fun centerArea(): List<Double> {
        val width = active.width() / AREA_SHARE
        val height = active.height() / AREA_SHARE
        val left = active.centerX() - width / 2
        val top = active.centerY() - height / 2
        return listOf(left, top, left + width, top + height).map { it.toDouble() }
    }

    private fun top(name: String): Double? {
        val key = info.keys.firstOrNull { it.name == SonyCommands.PREFIX + name } ?: return null
        return when (val value = info.get(key)) {
            is Range<*> -> (value.upper as? Number)?.toDouble()
            is IntArray -> value.maxOrNull()?.toDouble()
            is FloatArray -> value.maxOrNull()?.toDouble()
            is LongArray -> value.maxOrNull()?.toDouble()
            is Number -> value.toDouble()
            else -> null
        }
    }

    fun set(builder: CaptureRequest.Builder, name: String, values: List<Double>) =
        put(builder, SonyCommands.all.first { it.name == name }.type, name, values)

    private fun put(builder: CaptureRequest.Builder, type: SonyType, name: String, values: List<Double>) {
        val full = SonyCommands.PREFIX + name
        when (type) {
            SonyType.INT -> builder.set(CaptureRequest.Key(full, Int::class.javaObjectType), values.first().toInt())
            SonyType.LONG -> builder.set(CaptureRequest.Key(full, Long::class.javaObjectType), values.first().toLong())
            SonyType.FLOAT -> builder.set(CaptureRequest.Key(full, Float::class.javaObjectType), values.first().toFloat())
            SonyType.FLAG -> builder.set(CaptureRequest.Key(full, Boolean::class.javaObjectType), values.first() != 0.0)
            SonyType.INTS -> builder.set(CaptureRequest.Key(full, IntArray::class.java), IntArray(values.size) { values[it].toInt() })
            SonyType.FLOATS -> builder.set(CaptureRequest.Key(full, FloatArray::class.java), FloatArray(values.size) { values[it].toFloat() })
            SonyType.RECT -> {
                val (left, top, right, bottom) = values.map { it.toInt() }
                builder.set(CaptureRequest.Key(full, Rect::class.java), Rect(left, top, right, bottom))
            }
        }
    }

    /** Ce que le téléphone dit avoir appliqué pour cette commande, ou null s'il n'en dit rien. */
    fun echo(result: CaptureResult, name: String): String? {
        val key = result.keys.firstOrNull { it.name == SonyCommands.PREFIX + name } ?: return null
        return Describe.value(result.get(key)).toString().trim('[', ']')
    }

    fun echoOf(command: SonyCommand, values: List<Double>): String = when (command.type) {
        SonyType.FLOAT, SonyType.FLOATS -> values.joinToString(",") { Describe.value(it.toFloat()).toString() }
        SonyType.FLAG -> (values.first() != 0.0).toString()
        else -> values.joinToString(",") { it.toLong().toString() }
    }

    private companion object {
        const val DEFAULT_WIDTH = 4000
        const val DEFAULT_HEIGHT = 3000
        const val AREA_SHARE = 5
    }
}

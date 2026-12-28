package be.elbejjati.camera.diagnostic.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.util.Range
import be.elbejjati.camera.diagnostic.model.VendorCommands
import be.elbejjati.camera.diagnostic.model.VendorType

/** Envoie et relit les commandes privées du téléphone par l'API publique d'Android. */
class VendorTags(private val info: CameraCharacteristics) {

    /** Commandes que cette caméra annonce, celles du fabricant d'abord. */
    val announced: List<String> = VendorCommands.select(info.availableCaptureRequestKeys.map { it.name }, MAKER)

    /** Plus haute valeur annoncée par une caractéristique privée, ou null. */
    fun top(name: String): Double? {
        val key = info.keys.firstOrNull { it.name == MAKER + name } ?: return null
        val value = info.get(key)
        return if (value is Range<*>) (value.upper as? Number)?.toDouble() else numbers(value)?.maxOrNull()
    }

    /** Android ne dit pas le type d'une commande privée : on le trouve en essayant. */
    fun typeOf(builder: CaptureRequest.Builder, name: String): VendorType? = VendorType.entries.firstOrNull { type ->
        try {
            set(builder, name, type, listOf(0.0))
            true
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun set(builder: CaptureRequest.Builder, name: String, type: VendorType, values: List<Double>) {
        when (type) {
            VendorType.INT -> builder.set(CaptureRequest.Key(name, IntArray::class.java), IntArray(values.size) { values[it].toInt() })
            VendorType.LONG -> builder.set(CaptureRequest.Key(name, LongArray::class.java), LongArray(values.size) { values[it].toLong() })
            VendorType.FLOAT -> builder.set(CaptureRequest.Key(name, FloatArray::class.java), FloatArray(values.size) { values[it].toFloat() })
            VendorType.DOUBLE -> builder.set(CaptureRequest.Key(name, DoubleArray::class.java), values.toDoubleArray())
            VendorType.BYTE -> builder.set(CaptureRequest.Key(name, ByteArray::class.java), ByteArray(values.size) { values[it].toInt().toByte() })
        }
    }

    /**
     * Envoie une commande du fabricant si le téléphone la connaît ; sinon ne fait rien, et la recette continue sans elle.
     *
     * @param name nom sans le préfixe du fabricant.
     */
    fun trySet(builder: CaptureRequest.Builder, name: String, vararg values: Double) {
        val type = typeOf(builder, MAKER + name) ?: return
        set(builder, MAKER + name, type, values.toList())
    }

    /** Ce que le téléphone dit avoir appliqué, ou null s'il n'en dit rien. */
    fun echo(result: CaptureResult, name: String): List<Double>? {
        val key = result.keys.firstOrNull { it.name == name } ?: return null
        return numbers(result.get(key))
    }

    fun makerEcho(result: CaptureResult, name: String): Double? = echo(result, MAKER + name)?.firstOrNull()

    private fun numbers(value: Any?): List<Double>? = when (value) {
        is Number -> listOf(value.toDouble())
        is IntArray -> value.map { it.toDouble() }
        is LongArray -> value.map { it.toDouble() }
        is FloatArray -> value.map { it.toDouble() }
        is DoubleArray -> value.toList()
        is ByteArray -> value.map { it.toDouble() }
        else -> null
    }

    companion object {
        /** Préfixe des commandes du fabricant sur les Xperia. */
        const val MAKER = "com.sonymobile."
    }
}

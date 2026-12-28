package be.elbejjati.camera.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.OrientationEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlin.math.abs
import kotlin.math.acos

/** Direction du haut, dans les axes du téléphone. */
data class Gravity(val x: Float, val y: Float, val z: Float)

/** Où vise le téléphone, sous forme de quaternion. */
class Pose(private val x: Float, private val y: Float, private val z: Float, private val w: Float) {
    /** Angle entre deux visées, en degrés. */
    fun angleTo(other: Pose): Float {
        val dot = abs(x * other.x + y * other.y + z * other.z + w * other.w).coerceAtMost(1f)
        return Math.toDegrees(2.0 * acos(dot.toDouble())).toFloat()
    }
}

interface MotionSource {
    val gravity: Flow<Gravity>
    val pose: Flow<Pose>

    /** Angle du téléphone dans le sens des aiguilles d'une montre. Rien tant qu'il est à plat. */
    val turn: Flow<Int>
}

class SensorMotionSource(private val context: Context) : MotionSource {
    private val sensors = context.getSystemService(SensorManager::class.java)

    // L'horizon doit suivre la main sans à-coups ; la visée, elle, ne sert qu'à voir un grand mouvement.
    override val gravity: Flow<Gravity> = sensor(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_GAME) { Gravity(it[0], it[1], it[2]) }

    override val pose: Flow<Pose> = sensor(Sensor.TYPE_GAME_ROTATION_VECTOR, SensorManager.SENSOR_DELAY_UI) { values ->
        val quaternion = FloatArray(QUATERNION).also { SensorManager.getQuaternionFromVector(it, values) }
        Pose(quaternion[1], quaternion[2], quaternion[3], quaternion[0])
    }

    override val turn: Flow<Int> = callbackFlow {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) trySend(orientation)
            }
        }
        listener.enable()
        awaitClose { listener.disable() }
    }.conflate()

    private fun <T> sensor(type: Int, delay: Int, read: (FloatArray) -> T): Flow<T> = callbackFlow {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(read(event.values))
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensors.getDefaultSensor(type)?.let { sensors.registerListener(listener, it, delay) }
        awaitClose { sensors.unregisterListener(listener) }
    }.conflate()

    private companion object {
        const val QUATERNION = 4
    }
}

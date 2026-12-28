package be.elbejjati.camera.diagnostic.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Range
import android.util.Size
import kotlin.math.abs

/** Choix des tailles et des cadences parmi ce que la caméra annonce. */
object Outputs {
    private const val RATIO_TOLERANCE = 0.02

    fun map(info: CameraCharacteristics): StreamConfigurationMap =
        info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: throw CameraFailure("formats", "aucun flux annoncé")

    fun sizes(info: CameraCharacteristics, format: Int): List<Size> {
        val map = map(info)
        val quick = map.getOutputSizes(format).orEmpty()
        val slow = map.getHighResolutionOutputSizes(format).orEmpty()
        return (quick.toList() + slow).distinct()
    }

    fun largest(info: CameraCharacteristics, format: Int): Size? = sizes(info, format).maxByOrNull { it.width.toLong() * it.height }

    fun closest(info: CameraCharacteristics, format: Int, width: Int, ratio: Double): Size {
        val all = sizes(info, format)
        val shaped = all.filter { abs(it.width.toDouble() / it.height - ratio) < RATIO_TOLERANCE }.ifEmpty { all }
        return shaped.minByOrNull { abs(it.width - width) } ?: throw CameraFailure("formats", "aucune taille en ${Describe.formatName(format)}")
    }

    /** Plage de cadence la plus stable à [fps] : fixe si elle existe, sinon la plus étroite. */
    fun rate(info: CameraCharacteristics, fps: Int): Range<Int>? =
        info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            .filter { it.upper == fps }
            .maxByOrNull { it.lower }

    fun modes(info: CameraCharacteristics, key: CameraCharacteristics.Key<IntArray>): List<Int> = info.get(key)?.toList().orEmpty()
}

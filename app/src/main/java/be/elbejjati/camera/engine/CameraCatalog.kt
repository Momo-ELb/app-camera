package be.elbejjati.camera.engine

import android.hardware.camera2.CameraManager
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Focal
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import java.util.concurrent.ConcurrentHashMap

/** Les caméras du téléphone, triées pour l'app : une arrière qui réunit les objectifs, une avant. */
class CameraCatalog(private val manager: CameraManager) {
    private val ids: List<String> = manager.cameraIdList.toList()
    private val specs = ConcurrentHashMap<String, CameraSpec>()

    val back: CameraInfo? = find(Facing.BACK)
    val front: CameraInfo? = find(Facing.FRONT)

    fun spec(id: String): CameraSpec = specs.getOrPut(id) { CameraSpec(id, manager.getCameraCharacteristics(id)) }

    /** L'objectif ouvert seul. Certains téléphones ne montrent que la caméra combinée : on ne peut alors rien imposer. */
    fun alone(lens: Lens): CameraInfo? =
        if (lens.id in ids && lens.id != back?.id && lens.id != front?.id) spec(lens.id).describe(Facing.BACK, listOf(lens), single = true) else null

    /** La caméra au zoom le plus étendu : celle qui réunit les objectifs quand il y en a une. */
    private fun find(facing: Facing): CameraInfo? {
        val same = ids.map(::spec).filter { it.facing == facing }
        val best = same.maxByOrNull { it.zoom.endInclusive / it.zoom.start + if (it.combined) COMBINED else 0f } ?: return null
        return best.describe(facing, lenses(best, facing))
    }

    private fun lenses(camera: CameraSpec, facing: Facing): List<Lens> {
        if (facing == Facing.FRONT) return listOf(camera.lens(LensRole.FRONT))
        val parts = (if (camera.combined) camera.parts else emptySet()).map(::spec).distinctBy { it.focal }.ifEmpty { listOf(camera) }
        val focals = parts.map { it.focal }
        return parts.map { it.lens(Focal.role(it.focal, focals)) }.sortedBy { it.focal }
    }

    private companion object {
        const val COMBINED = 1000f
    }
}

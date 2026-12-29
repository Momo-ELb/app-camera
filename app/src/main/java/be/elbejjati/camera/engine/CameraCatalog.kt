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

    /** La caméra au zoom le plus étendu : celle qui réunit les objectifs, quand il y en a une. */
    val back: CameraInfo? = find(Facing.BACK)
    val front: CameraInfo? = find(Facing.FRONT)

    /**
     * La caméra arrière dont l'app ouvre elle-même les objectifs, chacun avec son RAW. L'image s'arrête à chaque changement : à n'utiliser que
     * si la caméra combinée ne donne pas d'images entières. Null si l'un d'eux ne s'ouvre pas seul.
     */
    val apart: CameraInfo? = back?.takeIf { it.lenses.size > 1 }?.let { whole ->
        val parts = whole.lenses.mapNotNull { lens -> part(lens)?.takeIf { spec(lens.id).raw != null } }
        if (parts.size == whole.lenses.size) whole.inParts(parts) else null
    }

    fun spec(id: String): CameraSpec = specs.getOrPut(id) { CameraSpec(id, manager.getCameraCharacteristics(id)) }

    /** L'objectif ouvert seul. Certains téléphones ne montrent que la caméra combinée : on ne peut alors rien imposer. */
    fun alone(lens: Lens): CameraInfo? = if (lens.id != back?.id && lens.id != front?.id) part(lens) else null

    private fun part(lens: Lens): CameraInfo? = if (lens.id in ids) spec(lens.id).describe(Facing.BACK, listOf(lens), single = true) else null

    private fun find(facing: Facing): CameraInfo? {
        val same = ids.map(::spec).filter { it.facing == facing }
        val best = same.maxByOrNull { it.zoom.endInclusive / it.zoom.start + if (it.combined) COMBINED else 0f } ?: return null
        return best.describe(facing, lenses(best, facing))
    }

    private fun lenses(camera: CameraSpec, facing: Facing): List<Lens> {
        if (facing == Facing.FRONT) return listOf(camera.lens(LensRole.FRONT))
        val parts = parts(camera)
        if (parts.size < 2) return listOf(camera.lens(LensRole.MAIN))
        val focals = parts.map { it.focal }
        return parts.map { it.lens(Focal.role(it.focal, focals), from = if (it === parts.first()) camera.zoom.start else camera.takes(it)) }
    }

    /** Les objectifs qu'une caméra réunit, du plus large au plus long. */
    private fun parts(camera: CameraSpec): List<CameraSpec> =
        (if (camera.combined) camera.parts else emptySet()).map(::spec).distinctBy { it.focal }.sortedBy { it.focal }

    /** Zooms où cette caméra change d'objectif. */
    fun edges(camera: CameraSpec): List<Float> = parts(camera).drop(1).map { camera.takes(it) }

    /** Zoom où cette caméra prend cet objectif : dès qu'il couvre tout le champ demandé, ou un peu après pour les plus longs. */
    private fun CameraSpec.takes(part: CameraSpec): Float {
        val covers = part.exactFocal / exactFocal
        return if (covers > 1) covers * LATE else covers
    }

    private companion object {
        const val COMBINED = 1000f

        /** Le téléobjectif du Xperia couvre le champ dès ×2,98, et sert à partir de ×3. */
        const val LATE = 1.007f
    }
}

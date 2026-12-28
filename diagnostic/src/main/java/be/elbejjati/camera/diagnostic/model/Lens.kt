package be.elbejjati.camera.diagnostic.model

import kotlin.math.abs
import kotlin.math.hypot

/** Rôle d'une caméra du téléphone, déduit de sa focale et non de son numéro. */
enum class LensRole { LOGICAL, MAIN, ULTRA_WIDE, TELE, FRONT, OTHER }

/**
 * @param focal35 focale équivalente en 24 × 36, en millimètres.
 * @param listed vrai si Android propose cette caméra aux apps ; sinon seule la caméra combinée peut s'en servir.
 */
data class Lens(val id: String, val role: LensRole, val focal35: Double?, val listed: Boolean = true)

/** Ce qu'Android annonce d'une caméra, avant de l'ouvrir. */
data class CameraFacts(
    val id: String,
    val front: Boolean,
    val logical: Boolean,
    val focalMm: Double?,
    val sensorWidthMm: Double?,
    val sensorHeightMm: Double?,
    val listed: Boolean = true,
) {
    val focal35: Double?
        get() {
            val diagonal = hypot(sensorWidthMm ?: return null, sensorHeightMm ?: return null)
            return if (diagonal > 0) focalMm?.let { it * FULL_FRAME_DIAGONAL / diagonal } else null
        }

    private companion object {
        const val FULL_FRAME_DIAGONAL = 43.27
    }
}

object Lenses {
    private const val MAIN_FOCAL = 24.0
    private const val ULTRA_WIDE_BELOW = 20.0
    private const val TELE_ABOVE = 45.0

    /**
     * L'objectif principal est la caméra arrière la plus proche de 24 mm, parmi celles qu'une app peut ouvrir. Sans caméra
     * arrière séparée, la caméra logique en tient lieu : le reste du diagnostic a toujours besoin d'un objectif principal.
     */
    fun assign(cameras: List<CameraFacts>): List<Lens> {
        val single = cameras.filter { !it.front && !it.logical && it.listed }
        val main = single.mapNotNull { camera -> camera.focal35?.let { camera to abs(it - MAIN_FOCAL) } }.minByOrNull { it.second }?.first
            ?: single.firstOrNull()
            ?: cameras.firstOrNull { !it.front }
        return cameras.map { Lens(it.id, roleOf(it, main), it.focal35, it.listed) }
    }

    private fun roleOf(camera: CameraFacts, main: CameraFacts?): LensRole {
        val focal = camera.focal35
        return when {
            camera.id == main?.id -> LensRole.MAIN
            camera.front -> LensRole.FRONT
            camera.logical -> LensRole.LOGICAL
            focal == null -> LensRole.OTHER
            focal < ULTRA_WIDE_BELOW -> LensRole.ULTRA_WIDE
            focal > TELE_ABOVE -> LensRole.TELE
            // L'objectif principal lui-même, quand seule la caméra combinée peut s'en servir.
            else -> LensRole.OTHER
        }
    }
}

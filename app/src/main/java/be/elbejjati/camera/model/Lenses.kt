package be.elbejjati.camera.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Facing { BACK, FRONT }

enum class LensRole { ULTRA_WIDE, MAIN, TELE, FRONT }

/**
 * Un objectif du téléphone.
 *
 * @param focal équivalent 24 × 36, en millimètres.
 * @param nearest mise au point la plus proche, en dioptries (0 : fixe).
 * @param from zoom où la caméra combinée prend cet objectif, ou 0 quand rien n'en change.
 */
data class Lens(val id: String, val role: LensRole, val focal: Int, val nearest: Float = 0f, val aperture: Float = 0f, val from: Float = 0f)

/**
 * Une caméra telle que l'app s'en sert : la caméra arrière combine tous les objectifs, et son zoom passe de l'un à l'autre.
 *
 * @param focal équivalent 24 × 36 au zoom ×1.
 * @param zoom plage du zoom, en facteur.
 * @param exposure corrections d'exposition acceptées, en nombre de pas.
 * @param exposureStep valeur d'un pas, en EV.
 * @param photos taille des photos, pour chaque format que le capteur produit sans perdre de pixels.
 * @param preview taille de l'image du viseur.
 * @param single un seul objectif, ouvert par sa propre caméra.
 * @param parts les mêmes objectifs, chacun avec sa caméra, quand l'app les ouvre elle-même l'un après l'autre. Vide : la caméra
 * combinée s'en charge.
 */
data class CameraInfo(
    val id: String,
    val facing: Facing,
    val focal: Int,
    val zoom: ClosedFloatingPointRange<Float>,
    val lenses: List<Lens>,
    val exposure: IntRange = 0..0,
    val exposureStep: Float = 0f,
    val hasFlash: Boolean = false,
    val torchLevels: Int = 1,
    val sensorOrientation: Int = 90,
    val photos: Map<Format, Pixels> = mapOf(Format.FOUR_THIRDS to Pixels(4000, 3000)),
    val preview: Pixels = Pixels(1440, 1080),
    val single: Boolean = false,
    val parts: List<CameraInfo> = emptyList(),
) {
    val formats: Set<Format> get() = photos.keys

    val focals: ClosedFloatingPointRange<Float> get() = focalFor(zoom.start)..focalFor(zoom.endInclusive)

    /**
     * Les focales et les zooms qui vont ensemble. Les nombres gravés sont arrondis, et le Xperia ne prend son téléobjectif de 70 mm qu'à ×3 :
     * chaque focale gravée tombe donc exactement là où la caméra combinée prend le sien.
     */
    private val steps: List<Pair<Float, Float>> = lenses.filter { it.from > 0 && parts.isEmpty() }.sortedBy { it.focal }.map { it.focal.toFloat() to it.from }
        .ifEmpty { listOf(focal.toFloat() to 1f) }

    /** Facteur de zoom qui donne cette focale. */
    fun zoomFor(mm: Float): Float = steps.follow(mm).coerceIn(zoom.start, zoom.endInclusive)

    fun focalFor(zoom: Float): Float = steps.map { (mm, at) -> at to mm }.follow(zoom)

    /** Suit ces points, reliés comme sur la bague d'un zoom. Au-delà des bouts, les deux grandeurs restent proportionnelles. */
    private fun List<Pair<Float, Float>>.follow(x: Float): Float {
        val next = indexOfFirst { it.first > x }
        val (fromX, fromY) = this[if (next < 0) lastIndex else maxOf(next - 1, 0)]
        if (next <= 0) return fromY * x / fromX
        val (toX, toY) = this[next]
        return fromY * (toY / fromY).pow(ln(x / fromX) / ln(toX / fromX))
    }

    /** Cette caméra peut-elle montrer cette focale ? */
    fun shows(mm: Float): Boolean = mm >= focals.start - EDGE_MM && mm <= focals.endInclusive + EDGE_MM

    fun lens(id: String?): Lens? = lenses.firstOrNull { it.id == id }

    /** L'objectif que la caméra devrait prendre à cette focale : le plus long qui ne la dépasse pas. */
    fun expectedLens(mm: Float): Lens? = lenses.filter { it.focal <= mm + TOLERANCE_MM }.maxByOrNull { it.focal } ?: lenses.minByOrNull { it.focal }

    /** La même caméra, dont l'app ouvre les objectifs l'un après l'autre : chacun donne tout son champ, et le zoom va du premier au dernier. */
    fun inParts(parts: List<CameraInfo>): CameraInfo =
        copy(parts = parts, zoom = parts.minOf { it.focals.start } / focal..parts.maxOf { it.focals.endInclusive } / focal)

    /** La caméra à ouvrir pour cette focale, ou null si la caméra combinée choisit elle-même. */
    fun part(mm: Float): CameraInfo? = expectedLens(mm)?.let { lens -> parts.firstOrNull { it.lens(lens.id) != null } }

    fun part(role: LensRole): CameraInfo? = parts.firstOrNull { part -> part.lenses.any { it.role == role } }

    /** Portion de la réglette que chaque objectif couvre. */
    fun spans(): List<LensSpan> {
        val sorted = lenses.sortedBy { it.focal }
        return sorted.mapIndexed { index, lens ->
            val from = if (index == 0) focals.start else lens.focal.toFloat()
            val to = sorted.getOrNull(index + 1)?.focal?.toFloat() ?: focals.endInclusive
            LensSpan(lens, from.coerceIn(focals), to.coerceIn(focals))
        }
    }

    /** Pas à demander à la caméra pour une correction donnée en tiers d'EV. */
    fun exposureSteps(thirds: Int): Int = if (exposureStep <= 0f) 0 else (thirds / THIRDS / exposureStep).roundToInt().coerceIn(exposure)

    /** Plus grande correction, en tiers d'EV. */
    val exposureThirds: Int get() = (exposure.last * exposureStep * THIRDS + ROUNDING).toInt()

    private companion object {
        const val TOLERANCE_MM = 0.05f
        const val EDGE_MM = 0.5f
        const val THIRDS = 3f
        const val ROUNDING = 0.01f
    }
}

data class LensSpan(val lens: Lens, val from: Float, val to: Float)

/** Focales en équivalent 24 × 36, celles que les photographes connaissent. */
object Focal {
    /** Diagonale d'une image 24 × 36, en millimètres. */
    private const val FULL_FRAME = 43.27f
    private const val CLOSE_ENOUGH = 0.03f
    private val CLASSICS = listOf(13, 14, 15, 16, 18, 20, 21, 24, 26, 28, 35, 40, 50, 60, 70, 75, 77, 85, 100, 105, 120, 135, 200)

    /** Focale équivalente telle quelle, ou 0 si le capteur ne donne pas sa taille. */
    fun exact(focal: Float, width: Float, height: Float): Float = hypot(width, height).let { if (it <= 0f) 0f else focal * FULL_FRAME / it }

    /** Une focale à moins de 3 % d'une valeur connue prend cette valeur : 23,5 mm s'affiche 24 mm, comme sur la boîte. */
    fun equivalent(focal: Float, width: Float, height: Float): Int {
        val exact = exact(focal, width, height)
        if (exact <= 0f) return 0
        val classic = CLASSICS.minBy { abs(it - exact) }
        return if (abs(classic - exact) <= exact * CLOSE_ENOUGH) classic else exact.roundToInt()
    }

    /** Rôle de chaque objectif, d'après sa focale : le principal est le plus proche de 24 mm. */
    fun role(focal: Int, all: List<Int>): LensRole {
        val main = all.minBy { abs(it - MAIN_FOCAL) }
        return when {
            focal == main -> LensRole.MAIN
            focal < main -> LensRole.ULTRA_WIDE
            else -> LensRole.TELE
        }
    }

    private const val MAIN_FOCAL = 25
}

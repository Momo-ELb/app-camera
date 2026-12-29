package be.elbejjati.camera.engine

import android.graphics.Bitmap
import android.view.Surface
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Roll
import be.elbejjati.camera.model.SensorBox
import be.elbejjati.camera.model.SensorPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Caméra et format voulus. En changer rouvre seulement ce qu'il faut. */
data class Aim(val camera: CameraInfo, val format: Format)

enum class FlashUse { OFF, AUTO, ON }

/** Le visage suivi : l'exposition se règle sur lui tout entier, le focus sur ses yeux. */
data class Subject(val face: SensorBox, val eyes: SensorBox)

/**
 * Réglages communs au viseur et à la photo. Ils changent sans rouvrir la caméra.
 *
 * @param camera celle à qui ils s'adressent : pendant qu'une autre s'ouvre, celle qui se ferme garde les siens. Null : celle qui est ouverte.
 * @param torch niveau de la lampe, ou null si elle est éteinte.
 * @param shutterNs durée de pose imposée, ou null pour laisser faire le téléphone.
 * @param ready garder les dernières images en mémoire, pour photographier sans attendre. Cela consomme : l'app s'en passe
 * quand rien ne peut être photographié.
 * @param near une photo arrive sans doute : une caméra qui ne garde rien en mémoire prend de l'avance.
 */
data class Controls(
    val camera: String? = null,
    val zoom: Float = 1f,
    val exposureSteps: Int = 0,
    val flash: FlashUse = FlashUse.OFF,
    val torch: Int? = null,
    val lockExposure: Boolean = false,
    val subject: Subject? = null,
    val shutterNs: Long? = null,
    val ready: Boolean = false,
    val near: Boolean = false,
)

/**
 * Ce que l'app cherche dans l'image, et le sens du téléphone, sans lequel un visage couché passe inaperçu.
 *
 * @param scene lire la lumière et le mouvement, pour le mode Auto.
 */
data class Lookout(val faces: Boolean = false, val codes: Boolean = false, val rotation: Int = 0, val scene: Boolean = false)

/**
 * Ce que la scène demande à la photo.
 *
 * @param contrast une seule pose ne montre pas à la fois le clair et le sombre.
 * @param shutterNs un sujet bouge : durée de pose qui le fige, ou null quand le téléphone choisit bien tout seul.
 */
data class Scene(val contrast: Boolean = false, val shutterNs: Long? = null)

data class Sight(val faces: List<Face> = emptyList(), val code: CodeHit? = null, val scene: Scene = Scene())

enum class Trouble { IN_USE, DISABLED, FAILED }

enum class Sharpness { SEARCHING, SHARP, BLURRED, FIXED }

/**
 * Ce que la caméra dit d'elle-même.
 *
 * @param camera celle qui parle.
 * @param live des images arrivent.
 * @param own elle donne de quoi faire les photos sans elle : l'app s'en charge.
 * @param lens objectif actif.
 * @param distance mise au point, en dioptries.
 * @param brightness lumière de la scène, en EV à 100 ISO : 15 en plein soleil, 5 dans un salon, 0 de nuit.
 */
data class CameraState(
    val camera: String? = null,
    val live: Boolean = false,
    val own: Boolean = false,
    val trouble: Trouble? = null,
    val lens: String? = null,
    val focus: Sharpness = Sharpness.SEARCHING,
    val distance: Float? = null,
    val brightness: Float? = null,
)

/**
 * @param rotation sens de la photo, en degrés dans le sens des aiguilles d'une montre.
 * @param fresh la lumière vient de changer : une image déjà en mémoire ne convient pas.
 * @param recipe rendu du mode Auto, ou null pour la photo simple et rapide que le téléphone compresse lui-même.
 * @param keep garder de quoi changer ce rendu plus tard.
 * @param most nombre d'images à assembler, au plus : un téléphone chaud en fait moins.
 */
data class PhotoRequest(
    val rotation: Int,
    val place: GeoPoint? = null,
    val fresh: Boolean = false,
    val recipe: Recipe? = null,
    val keep: Boolean = false,
    val most: Int = Int.MAX_VALUE,
)

/**
 * Une photo prête à être enregistrée, avec ses informations déjà écrites dedans.
 *
 * @param roll de quoi la refaire avec un autre rendu, si on l'a demandé.
 * @param rescued le traitement de l'app n'a pas abouti : le téléphone a fait la photo à sa place.
 */
class Taken(val jpeg: ByteArray, val millis: Long, val roll: Roll? = null, val rescued: Boolean = false)

/** Ce qui arrive à une photo pendant qu'elle se fait. */
sealed interface Step {
    /** L'image est prise : la suite n'a plus besoin de la caméra. */
    data object Shot : Step

    /** Une seule image, sans traitement, déjà droite. @param images nombre de celles que la photo assemblera. */
    class Glimpse(val image: Bitmap, val images: Int) : Step

    /** [done] images sont assemblées. */
    data class Merged(val done: Int) : Step
}

class CameraFailure(val trouble: Trouble, detail: String, cause: Throwable? = null) : Exception(detail, cause)

data class Cameras(val back: CameraInfo?, val front: CameraInfo?)

/** La caméra vue par l'écran : il dit ce qu'il veut, elle s'arrange pour y arriver. */
interface CameraEngine {
    /** Null tant que le téléphone n'a pas répondu. */
    val cameras: StateFlow<Cameras?>

    /** Cet objectif ouvert seul, pour l'imposer. Null si le téléphone ne le permet pas. */
    fun alone(lens: Lens): CameraInfo?

    val state: StateFlow<CameraState>
    val sight: StateFlow<Sight>

    fun open()
    fun close()
    fun aim(aim: Aim)

    /** Où montrer l'image. Null la retire : la caméra ne s'en sert plus quand la fonction rend la main. */
    fun show(surface: Surface?)
    fun control(controls: Controls)
    fun look(lookout: Lookout)

    /** Reprend la caméra prise par une autre app, ou réessaie après une panne. */
    fun retry()

    /** Règle le focus et l'exposition sur ce point, puis les y garde. @return false si le sujet reste flou. */
    suspend fun focus(at: SensorPoint): Boolean

    /** Rend le focus à l'automatique. */
    fun unfocus()

    /** @param onStep appelé à chaque étape, depuis n'importe quel fil. */
    suspend fun photo(request: PhotoRequest, onStep: (Step) -> Unit = {}): Taken

    /**
     * Prend des photos à la vitesse donnée, tant qu'il y en a une.
     *
     * @param onFrame appelé à chaque photo prise, avant qu'elle soit prête.
     */
    fun burst(request: PhotoRequest, speed: StateFlow<BurstSpeed?>, onFrame: () -> Unit = {}): Flow<Taken>
}

/** Refait une photo du mode Auto avec un autre rendu. La caméra n'y est pour rien : elle peut servir à autre chose, ou être fermée. */
fun interface Reprinter {
    /** @throws CameraFailure si la rafale gardée est illisible, ou si la mémoire manque. */
    suspend fun open(roll: Roll): Reprint
}

/** Une photo rouverte. À fermer. */
interface Reprint : AutoCloseable {
    /** Un aperçu déjà droit. @param side sa largeur quand le téléphone est couché. */
    suspend fun proof(recipe: Recipe, side: Int): Bitmap

    /** La photo entière. */
    suspend fun photo(recipe: Recipe): Taken
}

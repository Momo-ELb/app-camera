package be.elbejjati.camera.engine

import android.view.Surface
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.GeoPoint
import be.elbejjati.camera.model.Lens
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
 * @param torch niveau de la lampe, ou null si elle est éteinte.
 */
data class Controls(
    val zoom: Float = 1f,
    val exposureSteps: Int = 0,
    val flash: FlashUse = FlashUse.OFF,
    val torch: Int? = null,
    val lockExposure: Boolean = false,
    val subject: Subject? = null,
)

/** Ce que l'app cherche dans l'image, et le sens du téléphone, sans lequel un visage couché passe inaperçu. */
data class Lookout(val faces: Boolean = false, val codes: Boolean = false, val rotation: Int = 0)

data class Sight(val faces: List<Face> = emptyList(), val code: CodeHit? = null)

enum class Trouble { IN_USE, DISABLED, FAILED }

enum class Sharpness { SEARCHING, SHARP, BLURRED, FIXED }

/**
 * Ce que la caméra dit d'elle-même.
 *
 * @param live des images arrivent.
 * @param lens objectif actif.
 * @param distance mise au point, en dioptries.
 * @param brightness lumière de la scène, en EV à 100 ISO : 15 en plein soleil, 5 dans un salon, 0 de nuit.
 */
data class CameraState(
    val live: Boolean = false,
    val trouble: Trouble? = null,
    val lens: String? = null,
    val focus: Sharpness = Sharpness.SEARCHING,
    val distance: Float? = null,
    val brightness: Float? = null,
)

/**
 * @param rotation sens de la photo, en degrés dans le sens des aiguilles d'une montre.
 * @param fresh la lumière vient de changer : une image déjà en mémoire ne convient pas.
 */
data class PhotoRequest(val rotation: Int, val place: GeoPoint? = null, val fresh: Boolean = false)

/** Une photo prête à être enregistrée, avec ses informations déjà écrites dedans. */
class Taken(val jpeg: ByteArray, val millis: Long)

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

    /** @param onShutter appelé à l'instant où l'image est prise. */
    suspend fun photo(request: PhotoRequest, onShutter: () -> Unit = {}): Taken

    /**
     * Prend des photos à la vitesse donnée, tant qu'il y en a une.
     *
     * @param onFrame appelé à chaque photo prise, avant qu'elle soit prête.
     */
    fun burst(request: PhotoRequest, speed: StateFlow<BurstSpeed?>, onFrame: () -> Unit = {}): Flow<Taken>
}

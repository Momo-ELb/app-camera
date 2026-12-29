package be.elbejjati.camera.ui

import android.net.Uri
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.engine.Aim
import be.elbejjati.camera.engine.CameraState
import be.elbejjati.camera.engine.Controls
import be.elbejjati.camera.engine.FlashUse
import be.elbejjati.camera.engine.Lookout
import be.elbejjati.camera.engine.Scene
import be.elbejjati.camera.engine.Subject
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.CameraInfo
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.CodeHit
import be.elbejjati.camera.model.Face
import be.elbejjati.camera.model.Facing
import be.elbejjati.camera.model.Flash
import be.elbejjati.camera.model.Format
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Lens
import be.elbejjati.camera.model.LensRole
import be.elbejjati.camera.model.PhoneState
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.SelfieLight
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.SensorView
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.TapAction

enum class Stage { LOADING, WELCOME, TIPS, CAMERA }

/** Réglage ouvert sur la réglette, à la place du zoom. */
enum class Panel { FLASH, TIMER, FORMAT, EXPOSURE }

enum class Sheet { SETTINGS, MORE }

/** Retardateur, et nombre de photos prises à la suite. */
data class Timer(val seconds: Int = 0, val photos: Int = 1) {
    companion object {
        val DELAYS = listOf(0, 2, 3, 5, 10)
        val SERIES = listOf(1, 3, 5, 10)
    }
}

data class Locks(val focus: Boolean, val exposure: Boolean)

/**
 * L'endroit touché. Le focus y reste tant que le téléphone vise la même chose ; le cadre, lui, s'efface vite.
 *
 * @param settled la caméra a fini de régler le focus et l'exposition.
 * @param before correction d'exposition d'avant le toucher, remise quand on quitte ce point.
 */
data class FocusMark(val at: SensorPoint, val locks: Locks? = null, val shown: Boolean = true, val settled: Boolean = false, val before: Int = 0)

/**
 * @param mm focale affichée, en équivalent 24 × 36.
 * @param lens objectif actif.
 * @param part l'objectif que l'app a ouvert, quand elle les ouvre elle-même.
 * @param single l'objectif imposé par l'utilisateur, ouvert seul.
 * @param left l'app passe à un autre objectif : focale de la dernière image du précédent. Elle reste affichée en attendant la suivante.
 */
data class ZoomState(
    val mm: Float = 24f,
    val lens: Lens? = null,
    val part: CameraInfo? = null,
    val single: CameraInfo? = null,
    val macro: Boolean = false,
    val left: Float? = null,
) {
    val forced: Lens? get() = single?.lenses?.singleOrNull()
}

/** Ce que le mode Auto fait de lui-même quand la scène le demande. Un toucher sur sa pastille le refuse. */
enum class Help { HDR, MOTION }

data class BurstState(val speed: BurstSpeed, val taken: Int = 0)

/** Ce que l'app a à dire. Chaque message porte sa solution, sur un bouton. */
data class Note(
    val kind: NoteKind,
    val count: Int = 0,
    val lens: Lens? = null,
    val code: CodeContent? = null,
    val uri: Uri? = null,
    val recipe: Recipe? = null,
)

/**
 * @param rank importance : 0 pour un code, 1 pour un conseil, 2 pour la réponse à un geste, 3 pour la place, 4 pour une panne.
 * @param lasts durée d'affichage, ou null quand le message reste jusqu'à ce que ce soit réglé.
 */
enum class NoteKind(val rank: Int, val lasts: Long?) {
    CODE(0, null),
    TELE_DARK(1, 7_000), TELE_CLOSE(1, 7_000), TOO_CLOSE(1, 6_000), STEP_BACK(1, 5_000), NOT_SHARP(1, 6_000), LOW_BATTERY(1, 8_000), HOT(1, 7_000),
    BURST_DONE(2, 5_000), SETTINGS_SAVED(2, 4_000), SETTINGS_LOADED(2, 4_000), SETTINGS_FAILED(2, 6_000), SETTINGS_UNREADABLE(2, 6_000),
    NO_APP(2, 5_000), COPIED(2, 3_000), LOCATION_REFUSED(2, 8_000), PHOTO_FAILED(2, 6_000),
    LEVEL_WAIT(2, null), LEVEL_SET(2, 4_000), LEVEL_FAILED(2, 7_000),
    RESCUED(2, 6_000), HDR_CHANGED(2, 6_000), RENDERING_CHANGED(2, 6_000), REPRINT_FAILED(2, 6_000), DELETED(2, 6_000), DELETE_FAILED(2, 5_000),
    CARD_FULL(3, 10_000), FULL(3, 10_000),
    CAMERA_SLOW(4, null), CAMERA_BUSY(4, null), CAMERA_DISABLED(4, null), CAMERA_FAILED(4, null);

    /** Répond à un geste : si ce geste vient d'un volet, la réponse s'y affiche. */
    val answers: Boolean get() = rank == 2
}

/** Ce que l'écran demande à Android. */
sealed interface Effect {
    data class ShowPhoto(val uri: Uri) : Effect
    data class SharePhoto(val uri: Uri) : Effect
    data class OpenCode(val code: CodeContent) : Effect
    data class OpenLens(val photo: Uri) : Effect
    data class ShareJournal(val copy: Uri) : Effect
    data object AskCamera : Effect
    data object AskLocation : Effect
    data object AddTile : Effect
    data object ChooseLanguage : Effect
    data object SaveSettings : Effect
    data object LoadSettings : Effect
    data object AppSettings : Effect
    data object StorageSettings : Effect
    data object Close : Effect
}

/** Tout ce que l'écran affiche. La caméra en déduit ses réglages : il n'y a qu'une vérité. */
data class ScreenState(
    val stage: Stage = Stage.LOADING,
    val settings: Settings = Settings(),
    val phone: PhoneState = PhoneState(),
    val camera: CameraInfo? = null,
    val hasFront: Boolean = false,
    val live: Boolean = false,
    val zoom: ZoomState = ZoomState(),
    val panel: Panel? = null,
    val timer: Timer = Timer(),
    /** Lampe allumée. Elle ne fait pas partie des réglages : elle s'éteint en quittant l'app. */
    val torch: Flash? = null,
    /** Correction d'exposition, en tiers d'EV. */
    val exposure: Int = 0,
    val mark: FocusMark? = null,
    val face: Face? = null,
    val code: CodeHit? = null,
    /** Ce que la scène demande au mode Auto. */
    val scene: Scene = Scene(),
    /** Les aides refusées pour cette scène. */
    val refused: Set<Help> = emptySet(),
    /** L'app fait elle-même les photos : le HDR en dépend. */
    val own: Boolean = false,
    val countdown: Int? = null,
    /** Un doigt est sur le déclencheur, ou la touche photo à mi-course. */
    val armed: Boolean = false,
    val burst: BurstState? = null,
    /** Photos prises depuis l'ouverture : l'écran cligne à chaque changement. */
    val shots: Int = 0,
    val light: SelfieLight? = null,
    val last: LastPhoto? = null,
    /** Photos demandées et pas encore enregistrées, de la plus ancienne à la plus récente. */
    val making: List<Making> = emptyList(),
    /** Photo ouverte à la place du viseur. */
    val review: Review? = null,
    val note: Note? = null,
    val sheet: Sheet? = null,
    /** Angle du téléphone, au quart de tour près. */
    val turn: Int = 0,
    /** L'utilisateur a remis le flash malgré une batterie presque vide. */
    val flashAnyway: Boolean = false,
    /** Téléphone verrouillé : ce qui sort de l'app demande d'abord le code. */
    val locked: Boolean = false,
    /** La caméra a été refusée : l'accueil l'explique et propose les réglages d'Android. */
    val cameraRefused: Boolean = false,
    val shutterForced: Boolean = false,
    val crashReports: Boolean = false,
) {
    /** La caméra réellement ouverte : l'objectif imposé, celui que l'app a choisi, ou la combinée. */
    val aimed: CameraInfo? get() = zoom.single ?: zoom.part ?: camera

    /** L'écran montre une image : celle de la caméra, ou la dernière de l'objectif qu'on quitte. */
    val pictured: Boolean get() = live || zoom.left != null

    /** Les aides que la scène demande en ce moment, refusées ou non. */
    val helps: List<Help>
        get() = listOfNotNull(Help.HDR.takeIf { own && scene.contrast && settings.hdr != HdrLevel.OFF }, Help.MOTION.takeIf { scene.shutterNs != null })

    /** Rendu des prochaines photos. */
    val recipe: Recipe get() = Recipe(if (Help.HDR in refused) HdrLevel.OFF else settings.hdr, settings.rendering)

    val format: Format get() = settings.format.takeIf { aimed?.formats.orEmpty().contains(it) } ?: Format.FOUR_THIRDS

    val photosLeft: Int get() = phone.photosLeft(settings.storage, settings.memory.photoBytes)

    val batteryLow: Boolean get() = phone.battery <= PhoneState.LOW_BATTERY && !phone.charging

    val front: Boolean get() = camera?.facing == Facing.FRONT

    /** Le flash ou la lampe tels qu'ils servent en ce moment. La batterie basse ne coupe pas l'éclairage par l'écran. */
    val flash: Flash
        get() {
            val wanted = torch ?: if (front) settings.selfieFlash else settings.flash
            val impossible = batteryLow && !flashAnyway && !front || wanted.isTorch && camera?.hasFlash != true
            return if (impossible) Flash.OFF else wanted
        }

    /** Flash d'origine de cette caméra. */
    val usualFlash: Flash get() = Settings().run { if (front) selfieFlash else flash }

    val photoRotation: Int get() = camera?.let { SensorView.photoRotation(it.sensorOrientation, it.facing, turn) } ?: 0

    val busy: Boolean get() = countdown != null || burst != null

    /**
     * Le zoom change, et l'objectif avec lui. Quand l'app les ouvre elle-même, passer à un autre arrête l'image une demi-seconde : tant que
     * le zoom suit un doigt, celui qui est en place recadre la sienne. La dernière image reste ensuite affichée en attendant la nouvelle.
     *
     * @param goal focale où va le zoom. @param moving il peut encore aller ailleurs.
     */
    fun zoomed(next: ZoomState, goal: Float = next.mm, moving: Boolean = false): ScreenState {
        // Une caméra qui s'ouvre finit de s'ouvrir.
        val kept = zoom.part?.takeIf { moving && (!live || it.shows(goal)) }
        val after = copy(zoom = next.copy(part = if (next.macro) camera?.part(LensRole.ULTRA_WIDE) else kept ?: camera?.part(goal)))
        val opened = after.aimed
        if (opened == null || opened.id == aimed?.id) return after
        return after.copy(live = false, zoom = after.zoom.copy(lens = opened.expectedLens(next.mm), left = zoom.left ?: zoom.mm.takeIf { live }))
    }

    /** Ce que dit la caméra. Juste après en avoir changé, les images viennent encore de la précédente. */
    fun heard(from: CameraState): ScreenState {
        val live = from.live && from.camera == aimed?.id
        return copy(live = live, own = if (live) from.own else own, zoom = if (live || from.trouble != null) zoom.copy(left = null) else zoom)
    }

    fun aim(): Aim? = aimed?.let { Aim(it, format) }

    /** @param macro focale de la macro automatique sur la caméra combinée, juste sous le principal. */
    fun controls(macro: Float): Controls? = aimed?.let { camera ->
        Controls(
            camera = camera.id,
            // Ouvert seul, l'ultra grand-angle garde le cadrage de lui-même ; la caméra combinée ne le prend qu'à cette focale.
            zoom = camera.zoomFor(if (zoom.macro && !camera.single) macro else zoom.mm),
            exposureSteps = camera.exposureSteps(exposure),
            // En selfie, c'est l'écran qui éclaire : la caméra n'en sait rien.
            flash = when (flash.takeIf { camera.hasFlash }) {
                Flash.AUTO -> FlashUse.AUTO
                Flash.ON -> FlashUse.ON
                else -> FlashUse.OFF
            },
            torch = flash.torch?.level(camera.torchLevels),
            lockExposure = mark?.settled == true && mark.locks?.exposure == true,
            subject = face?.takeIf { mark == null }?.let { Subject(it.box, it.gaze) },
            // Une exposition verrouillée ne bouge plus, même si le sujet s'agite.
            shutterNs = scene.shutterNs.takeIf { mark?.locks?.exposure != true && Help.MOTION !in refused },
            ready = live && stage == Stage.CAMERA && sheet == null && review == null && burst == null,
            near = armed || countdown == 1,
        )
    }

    fun lookout(): Lookout {
        val watching = stage == Stage.CAMERA && burst == null
        return Lookout(
            faces = settings.faces && watching,
            codes = settings.codes && watching && camera?.facing == Facing.BACK,
            rotation = photoRotation,
            scene = watching,
        )
    }

    /** Un second toucher change de caméra, sauf quand le premier a déjà pris une photo. */
    val doubleTapFlips: Boolean get() = hasFront && settings.tap == TapAction.FOCUS && !busy
}

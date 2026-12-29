package be.elbejjati.camera.model

/** Lignes posées sur le viseur. */
enum class Grid { NONE, THIRDS, SQUARE, DIAGONALS, GOLDEN }

/** Ce que fait le téléphone quand il arrive droit : on le sait sans regarder le niveau. */
enum class LevelSignal { NONE, VIBRATION, SOUND }

/** Main qui tient le téléphone : les commandes passent de son côté. */
enum class Hand { RIGHT, LEFT }

/** Ce que l'app affiche en haut de l'écran. */
enum class StripItem { PHOTOS, BATTERY, POSITION, FORMAT }

enum class TapAction { FOCUS, FOCUS_AND_SHOOT }

/** Teinte de l'écran quand il éclaire un selfie. */
enum class SelfieLight { COOL, NEUTRAL, WARM }

enum class VolumeKeys { PHOTO, ZOOM, EXPOSURE, VOLUME }

enum class ZoomSpeed(val factor: Float) { SLOW(0.5f), NORMAL(1f), FAST(2f) }

enum class Sounds { ALL, SHUTTER, NONE }

enum class Storage { PHONE, CARD }

enum class Naming { DATE, NUMBER }

/** Délai sans geste avant de fermer l'app. */
enum class SleepDelay(val minutes: Int?) { ONE(1), THREE(3), FIVE(5), NEVER(null) }

/** Flash ou lampe : une seule réglette pour les deux. */
enum class Flash(val torch: TorchPower? = null) {
    OFF, AUTO, ON, TORCH_LOW(TorchPower.LOW), TORCH_MEDIUM(TorchPower.MEDIUM), TORCH_HIGH(TorchPower.HIGH);

    val isTorch: Boolean get() = torch != null
}

/** Puissance de la lampe, en part de ce que le téléphone peut donner. */
enum class TorchPower {
    LOW, MEDIUM, HIGH;

    /** Niveau à demander à un téléphone qui en a [levels]. */
    fun level(levels: Int): Int = when (this) {
        LOW -> 1
        MEDIUM -> (levels + 1) / 2
        HIGH -> levels
    }.coerceIn(1, levels.coerceAtLeast(1))
}

/** Fonctions rangées dans le panneau « Plus », qu'on peut épingler à côté des modes. */
enum class Extra { LENS }

/** Tous les choix de l'utilisateur, sur une seule liste. Les valeurs par défaut suffisent pour photographier. */
data class Settings(
    val grid: Grid = Grid.NONE,
    val level: Boolean = true,
    val levelSignal: LevelSignal = LevelSignal.NONE,
    val hand: Hand = Hand.RIGHT,
    val rotationLocked: Boolean = false,
    val strip: Set<StripItem> = setOf(StripItem.PHOTOS, StripItem.BATTERY),
    val hdr: HdrLevel = HdrLevel.AUTO,
    val rendering: Rendering = Rendering.NATURAL,
    val tap: TapAction = TapAction.FOCUS,
    val faces: Boolean = true,
    val macro: Boolean = true,
    val codes: Boolean = true,
    val selfieLight: SelfieLight = SelfieLight.NEUTRAL,
    val volumeKeys: VolumeKeys = VolumeKeys.PHOTO,
    val zoomSpeed: ZoomSpeed = ZoomSpeed.NORMAL,
    val sounds: Sounds = Sounds.SHUTTER,
    val vibrations: Boolean = true,
    val storage: Storage = Storage.PHONE,
    val naming: Naming = Naming.DATE,
    val position: Boolean = false,
    val sleep: SleepDelay = SleepDelay.THREE,
    val crashReports: Boolean = false,
    val format: Format = Format.FOUR_THIRDS,
    val flash: Flash = Flash.OFF,
    /** En selfie, c'est l'écran qui éclaire : dans le noir, il le fait sans qu'on y pense. */
    val selfieFlash: Flash = Flash.AUTO,
    val pinned: Set<Extra> = emptySet(),
    val memory: Memory = Memory(),
) {
    /** Retour aux valeurs d'origine. L'app garde ce qu'elle a appris : l'accueil déjà vu, le numéro de photo, le zéro du niveau. */
    fun reset() = Settings(memory = memory)
}

/**
 * Ce que l'app retient sans que ce soit un choix : jamais remis à zéro, jamais mis dans une sauvegarde.
 *
 * @param levelZero angle que lit ce téléphone-ci quand il est droit, en degrés.
 */
data class Memory(
    val welcomed: Boolean = false,
    val nextNumber: Int = 1,
    val photoBytes: Long = DEFAULT_PHOTO_BYTES,
    val levelZero: Float = 0f,
) {
    /** Poids moyen d'une photo, corrigé peu à peu par celles qu'on prend : il sert à compter les photos restantes. */
    fun learn(bytes: Long): Memory = copy(photoBytes = (photoBytes * (LEARNING - 1) + bytes) / LEARNING)

    companion object {
        const val DEFAULT_PHOTO_BYTES = 5_000_000L
        private const val LEARNING = 8
    }
}

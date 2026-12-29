package be.elbejjati.camera.diagnostic.model

/** Les quatre groupes de réponses, dans l'ordre de l'écran. */
enum class Group { PHOTO, SETTINGS, VIDEO, PHONE }

/**
 * Une question posée au téléphone. Chacune répond à une ligne « À tester » du recensement ou de la liste « À vérifier »
 * du plan. L'ordre est celui de la grille à l'écran : quatre lignes de huit cases.
 *
 * @property tests tests dont dépend la réponse ; elle ne s'affiche qu'une fois tous terminés.
 */
enum class Question(val group: Group, vararg val tests: String) {
    CAMERAS(Group.PHOTO, "open"),
    RAW_STREAM(Group.PHOTO, "raw"),
    ZERO_LAG(Group.PHOTO, "raw"),
    BURST_JPEG(Group.PHOTO, "burst"),
    BURST_RAW(Group.PHOTO, "bracket"),
    FULL_RESOLUTION(Group.PHOTO, "fullres"),
    ULTRA_HDR(Group.PHOTO, "formats"),
    HEIF(Group.PHOTO, "formats"),
    MACRO(Group.PHOTO, "manual"),
    LENS_CHOICE(
        Group.PHOTO, "open", "zoomcameras", "zoomalone", "zoomshutter", "zoomduo", "zoomduofull", "zoompart", "zoomsessions", "zoompair", "zoomall", "zoomstart",
        "zoomrest", "zoomraw", "fullzoom", "fullcompare", "fullswap", "fullstart",
    ),
    LENS_CORRECTION(Group.PHOTO, "correction"),
    FACE_AND_EYE(Group.PHOTO, "hand.face"),

    MAX_EXPOSURE(Group.SETTINGS, "manual", "beyond"),
    SEMI_AUTO(Group.SETTINGS, "render"),
    WHITE_BALANCE(Group.SETTINGS, "render"),
    RENDERING(Group.SETTINGS, "render"),
    TORCH(Group.SETTINGS, "torch"),
    ANTI_FLICKER(Group.SETTINGS, "render"),
    VENDOR_COMMANDS(Group.SETTINGS, "vendor"),
    VENDOR_PROCESSING(Group.SETTINGS, "vendorphoto", "night"),

    VIDEO_RATES(Group.VIDEO, "video4k24", "video4k25", "video4k30", "video4k50", "video4k60"),
    VIDEO_120(Group.VIDEO, "highspeed"),
    VIDEO_HLG(Group.VIDEO, "videohlg30", "videohlg60"),
    VIDEO_WIDE(Group.VIDEO, "vendorvideo"),
    STABILIZATION(Group.VIDEO, "stabilization", "vendorvideo"),
    MICROPHONES(Group.VIDEO, "microphones"),
    ENDURANCE(Group.VIDEO, "device"),

    SHUTTER_SOUND(Group.PHONE, "device"),
    SHUTTER_KEY(Group.PHONE, "hand.shutterKey"),
    KEY_LAUNCH(Group.PHONE, "hand.keyLaunch"),
    GOOGLE_LENS(Group.PHONE, "device"),
    ACCESSORIES(Group.PHONE, "hand.accessories"),
    ;

    /** Vrai si le test [id] sert à répondre à cette question : « raw » reconnaît « raw.2 », pas « rawx ». */
    fun dependsOn(id: String): Boolean = tests.any { id == it || id.startsWith("$it.") }
}

/** Verdict d'une question : ouvert aux autres apps, en partie, fermé, ou sans réponse. */
enum class Status { OPEN, PARTIAL, CLOSED, UNKNOWN }

/** Mots courts affichés à la place d'une mesure ; l'écran les traduit. */
enum class Word {
    YES, NO, BOTH, ISO_ONLY, SHUTTER_ONLY, IGNORED, EMPTY, CRASHES_AFTER, BLOCKS_CAMERA, NIGHT_ONLY, RESERVED, FREE, FORCED,
    FACE_ONLY, FACE_AND_EYES, USUAL_APP, NOTHING, OTHER_APP, NONE, NOT_TESTED, FAILED,
}

/** Valeur affichée à droite d'une réponse. */
sealed interface Answer {
    /** Texte déjà lisible dans toutes les langues : « 30 fps », « 1 s », « 4K ». */
    data class Measure(val text: String) : Answer

    /** « 5 sur 5 ». */
    data class Ratio(val count: Int, val total: Int) : Answer

    /** « 3 niveaux ». */
    data class Levels(val count: Int) : Answer

    data class Plain(val word: Word) : Answer
}

data class Finding(val question: Question, val status: Status, val answer: Answer) {
    companion object {
        fun unknown(question: Question, word: Word = Word.NOT_TESTED) = Finding(question, Status.UNKNOWN, Answer.Plain(word))
    }
}

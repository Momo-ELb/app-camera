package be.elbejjati.camera.diagnostic.model

import be.elbejjati.camera.diagnostic.engine.Outcome
import be.elbejjati.camera.diagnostic.engine.ProbeRecord
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

/** Tout ce qui a été mesuré jusqu'ici, rangé par test. */
class Evidence(private val records: Map<String, ProbeRecord>, val lenses: List<Lens>) {
    /** Mesures d'un test allé jusqu'au bout. Celles d'un test interrompu restent dans le rapport, sans donner de réponse. */
    fun data(id: String): JsonObject? = records[id]?.takeIf { it.outcome == Outcome.DONE }?.data?.takeIf { it.isNotEmpty() }

    /** Résultat d'un test mené sur un objectif : « raw.2 ». */
    fun on(test: String, lens: Lens?): JsonObject? = lens?.let { data("$test.${it.id}") }

    fun lens(role: LensRole): Lens? = lenses.firstOrNull { it.role == role }

    val main: Lens? get() = lens(LensRole.MAIN)

    val back: List<Lens> get() = lenses.filter { it.role in BACK }

    /** Le test a échoué : on le dit, au lieu de laisser croire qu'il n'a pas eu lieu. */
    fun broke(test: String): Boolean =
        records.any { (id, record) -> (id == test || id.startsWith("$test.")) && record.outcome != Outcome.DONE }

    private companion object {
        val BACK = setOf(LensRole.MAIN, LensRole.ULTRA_WIDE, LensRole.TELE)
    }
}

/**
 * Transforme les mesures en réponses. Fonction pure : le même rapport donne toujours les mêmes réponses, ce qui permet de
 * les recalculer plus tard à partir du fichier partagé.
 */
object Verdicts {
    private const val SMOOTH_FPS = 20.0
    private const val USABLE_FPS = 5.0
    private const val LOST_SHARE = 0.1
    private const val RING_FRAMES = 8
    private const val SHORT_RING_FRAMES = 3
    private const val BURST_FPS = 18.0
    private const val SLOW_BURST_FPS = 8.0
    private const val CLOSE_CM = 25.0
    private const val NEAR_CM = 45.0
    private const val LONG_EXPOSURE_NS = 10e9
    private const val SHORT_EXPOSURE_NS = 0.4e9
    private const val HIGH_SPEED_FPS = 110.0
    private const val MOST_COMMANDS = 0.8
    private const val NANOS = 1e9
    private const val RENDERING_CONTROLS = 3
    private const val STANDARD_MICROPHONES = 2

    fun all(evidence: Evidence): List<Finding> = Question.entries.map { of(it, evidence) }

    fun of(question: Question, evidence: Evidence): Finding = when (question) {
        Question.CAMERAS -> cameras(evidence)
        Question.RAW_STREAM -> rawStream(evidence)
        Question.ZERO_LAG -> zeroLag(evidence)
        Question.BURST_JPEG -> burstJpeg(evidence)
        Question.BURST_RAW -> burstRaw(evidence)
        Question.FULL_RESOLUTION -> fullResolution(evidence)
        Question.ULTRA_HDR -> ultraHdr(evidence)
        Question.HEIF -> heif(evidence)
        Question.MACRO -> macro(evidence)
        Question.LENS_CHOICE -> lensChoice(evidence)
        Question.LENS_CORRECTION -> lensCorrection(evidence)
        Question.FACE_AND_EYE -> faceAndEye(evidence)
        Question.MAX_EXPOSURE -> maxExposure(evidence)
        Question.SEMI_AUTO -> semiAuto(evidence)
        Question.WHITE_BALANCE -> whiteBalance(evidence)
        Question.RENDERING -> rendering(evidence)
        Question.TORCH -> torch(evidence)
        Question.ANTI_FLICKER -> antiFlicker(evidence)
        Question.VENDOR_COMMANDS -> vendorCommands(evidence)
        Question.VENDOR_PROCESSING -> vendorProcessing(evidence)
        Question.VIDEO_RATES -> videoRates(evidence)
        Question.VIDEO_120 -> video120(evidence)
        Question.VIDEO_HLG -> videoHlg(evidence)
        Question.VIDEO_WIDE -> videoWide(evidence)
        Question.STABILIZATION -> stabilization(evidence)
        Question.MICROPHONES -> microphones(evidence)
        Question.ENDURANCE -> endurance(evidence)
        Question.SHUTTER_SOUND -> shutterSound(evidence)
        Question.SHUTTER_KEY -> shutterKey(evidence)
        Question.KEY_LAUNCH -> keyLaunch(evidence)
        Question.GOOGLE_LENS -> googleLens(evidence)
        Question.ACCESSORIES -> accessories(evidence)
    }

    private fun cameras(evidence: Evidence): Finding {
        val answers = evidence.lenses.mapNotNull { evidence.on("open", it)?.flag("opened") }
        if (answers.isEmpty()) return missing(Question.CAMERAS, evidence, "open")
        val opened = answers.count { it }
        return Finding(Question.CAMERAS, share(opened, evidence.lenses.size), Answer.Ratio(opened, evidence.lenses.size))
    }

    private fun rawStream(evidence: Evidence): Finding {
        val main = evidence.on("raw", evidence.main) ?: return missing(Question.RAW_STREAM, evidence, "raw")
        val fps = main.number("fps") ?: 0.0
        val status = when {
            fps < USABLE_FPS -> Status.CLOSED
            isSmooth(main) && evidence.back.all { lens -> evidence.on("raw", lens)?.let(::isSmooth) == true } -> Status.OPEN
            else -> Status.PARTIAL
        }
        return Finding(Question.RAW_STREAM, status, if (fps > 0) fps(fps) else no())
    }

    private fun isSmooth(raw: JsonObject): Boolean {
        val frames = raw.number("frames") ?: 0.0
        return (raw.number("fps") ?: 0.0) >= SMOOTH_FPS && (raw.number("lost") ?: 0.0) <= frames * LOST_SHARE
    }

    private fun zeroLag(evidence: Evidence): Finding {
        val ring = evidence.on("raw", evidence.main)?.obj("ring") ?: return missing(Question.ZERO_LAG, evidence, "raw")
        val held = ring.number("held")?.toInt() ?: 0
        val smooth = (ring.number("fps") ?: 0.0) >= SMOOTH_FPS
        val status = when {
            held >= RING_FRAMES && smooth -> Status.OPEN
            held >= SHORT_RING_FRAMES -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.ZERO_LAG, status, Answer.Measure("$held RAW"))
    }

    /** Quand le téléphone est lent à faire ses JPEG, l'app peut les faire elle-même à partir du YUV, s'il arrive assez vite. */
    private fun burstJpeg(evidence: Evidence): Finding {
        val data = evidence.on("burst", evidence.main) ?: return missing(Question.BURST_JPEG, evidence, "burst")
        val jpeg = data.obj("jpeg")?.number("fps") ?: 0.0
        val yuv = data.obj("yuv")?.number("fps") ?: 0.0
        return when {
            jpeg < BURST_FPS && yuv >= BURST_FPS ->
                Finding(Question.BURST_JPEG, Status.PARTIAL, Answer.Measure("${jpeg.roundToInt()} fps, YUV ${yuv.roundToInt()} fps"))
            else -> Finding(Question.BURST_JPEG, speed(jpeg), if (jpeg > 0) fps(jpeg) else no())
        }
    }

    private fun burstRaw(evidence: Evidence): Finding {
        val data = evidence.on("bracket", evidence.main) ?: return missing(Question.BURST_RAW, evidence, "bracket")
        val fps = data.obj("burst")?.number("fps") ?: 0.0
        val exact = data.obj("preview")?.flag("exact") == true || data.obj("still")?.flag("exact") == true
        val status = when {
            fps <= 0 -> Status.CLOSED
            exact -> speed(fps)
            else -> Status.PARTIAL
        }
        return Finding(Question.BURST_RAW, status, if (fps > 0) fps(fps) else no())
    }

    private fun fullResolution(evidence: Evidence): Finding {
        val data = evidence.on("fullres", evidence.main) ?: return missing(Question.FULL_RESOLUTION, evidence, "fullres")
        val captured = data.flag("captured") == true
        return when {
            captured && data.flag("survived") == true ->
                Finding(Question.FULL_RESOLUTION, Status.OPEN, Answer.Measure("${data.number("megapixels")?.roundToInt() ?: 0} MP"))
            captured -> Finding(Question.FULL_RESOLUTION, Status.PARTIAL, Answer.Plain(Word.CRASHES_AFTER))
            else -> Finding(Question.FULL_RESOLUTION, Status.CLOSED, no())
        }
    }

    private fun ultraHdr(evidence: Evidence): Finding {
        val data = evidence.on("formats", evidence.main)?.obj("ultraHdr") ?: return missing(Question.ULTRA_HDR, evidence, "formats")
        return when {
            data.flag("captured") != true -> Finding(Question.ULTRA_HDR, Status.CLOSED, no())
            data.flag("useful") == true -> Finding(Question.ULTRA_HDR, Status.OPEN, yes())
            else -> Finding(Question.ULTRA_HDR, Status.CLOSED, Answer.Plain(Word.EMPTY))
        }
    }

    private fun heif(evidence: Evidence): Finding {
        val data = evidence.on("formats", evidence.main)?.obj("heif") ?: return missing(Question.HEIF, evidence, "formats")
        return if (data.flag("captured") == true) {
            Finding(Question.HEIF, Status.OPEN, yes())
        } else {
            Finding(Question.HEIF, Status.CLOSED, no())
        }
    }

    private fun macro(evidence: Evidence): Finding {
        val tele = evidence.lens(LensRole.TELE) ?: return Finding.unknown(Question.MACRO)
        val focus = evidence.on("manual", tele)?.obj("focus") ?: return missing(Question.MACRO, evidence, "manual")
        val nearest = focus.number("nearestCm")
        if (focus.flag("honoured") != true || nearest == null) return Finding(Question.MACRO, Status.CLOSED, no())
        val status = when {
            nearest <= CLOSE_CM -> Status.OPEN
            nearest <= NEAR_CM -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.MACRO, status, Answer.Measure("${nearest.roundToInt()} cm"))
    }

    private fun lensChoice(evidence: Evidence): Finding {
        val back = evidence.back
        val answers = back.mapNotNull { evidence.on("open", it)?.flag("opened") }
        if (answers.isEmpty()) return missing(Question.LENS_CHOICE, evidence, "open")
        val opened = answers.count { it }
        return Finding(Question.LENS_CHOICE, share(opened, back.size), Answer.Ratio(opened, back.size))
    }

    private fun lensCorrection(evidence: Evidence): Finding {
        val lens = evidence.lens(LensRole.ULTRA_WIDE) ?: return Finding.unknown(Question.LENS_CORRECTION)
        val modes = evidence.on("correction", lens)?.objects("modes") ?: return missing(Question.LENS_CORRECTION, evidence, "correction")
        val accepted = modes.count { it.flag("honoured") == true }
        // Un seul mode : c'est « désactivée », il n'y a donc rien à régler.
        if (modes.size < 2) return Finding(Question.LENS_CORRECTION, Status.CLOSED, no())
        val status = when {
            accepted >= 2 && modes.any { it.items("effect").isNotEmpty() } -> Status.OPEN
            accepted >= 2 -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.LENS_CORRECTION, status, Answer.Levels(accepted))
    }

    private fun faceAndEye(evidence: Evidence): Finding {
        val data = evidence.data("hand.face") ?: return missing(Question.FACE_AND_EYE, evidence, "hand.face")
        return when {
            data.flag("eyes") == true -> Finding(Question.FACE_AND_EYE, Status.OPEN, Answer.Plain(Word.FACE_AND_EYES))
            data.flag("face") == true -> Finding(Question.FACE_AND_EYE, Status.PARTIAL, Answer.Plain(Word.FACE_ONLY))
            else -> Finding(Question.FACE_AND_EYE, Status.CLOSED, no())
        }
    }

    private fun maxExposure(evidence: Evidence): Finding {
        val exposure = evidence.on("manual", evidence.main)?.obj("exposure") ?: return missing(Question.MAX_EXPOSURE, evidence, "manual")
        val beyond = evidence.on("beyond", evidence.main)?.number("honouredNs") ?: 0.0
        val longest = maxOf(exposure.number("longestNs") ?: 0.0, beyond)
        val status = when {
            longest >= LONG_EXPOSURE_NS -> Status.OPEN
            longest >= SHORT_EXPOSURE_NS -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.MAX_EXPOSURE, status, Answer.Measure(exposureText(longest)))
    }

    private fun semiAuto(evidence: Evidence): Finding {
        val data = evidence.on("render", evidence.main)?.obj("priority") ?: return missing(Question.SEMI_AUTO, evidence, "render")
        val iso = data.flag("iso") == true
        val shutter = data.flag("shutter") == true
        return when {
            iso && shutter -> Finding(Question.SEMI_AUTO, Status.OPEN, Answer.Plain(Word.BOTH))
            iso -> Finding(Question.SEMI_AUTO, Status.PARTIAL, Answer.Plain(Word.ISO_ONLY))
            shutter -> Finding(Question.SEMI_AUTO, Status.PARTIAL, Answer.Plain(Word.SHUTTER_ONLY))
            else -> Finding(Question.SEMI_AUTO, Status.CLOSED, no())
        }
    }

    private fun whiteBalance(evidence: Evidence): Finding {
        val data = evidence.on("render", evidence.main)?.obj("whiteBalance") ?: return missing(Question.WHITE_BALANCE, evidence, "render")
        val low = data.number("minKelvin")?.roundToInt()
        val high = data.number("maxKelvin")?.roundToInt()
        return when {
            data.flag("kelvin") == true && low != null && high != null ->
                Finding(Question.WHITE_BALANCE, Status.OPEN, Answer.Measure("$low–$high K"))
            // Sans réglage en Kelvin, les gains de chaque couleur permettent à l'app de faire le calcul elle-même.
            data.flag("gains") == true -> Finding(Question.WHITE_BALANCE, Status.PARTIAL, Answer.Measure("R G B"))
            else -> Finding(Question.WHITE_BALANCE, Status.CLOSED, no())
        }
    }

    private fun rendering(evidence: Evidence): Finding {
        val data = evidence.on("render", evidence.main) ?: return missing(Question.RENDERING, evidence, "render")
        val working = listOf("noiseReduction", "edge", "tonemap").count { data.flag(it) == true }
        return Finding(Question.RENDERING, share(working, RENDERING_CONTROLS), Answer.Ratio(working, RENDERING_CONTROLS))
    }

    private fun torch(evidence: Evidence): Finding {
        val data = evidence.on("torch", evidence.main) ?: return missing(Question.TORCH, evidence, "torch")
        val levels = data.number("maxLevel")?.toInt() ?: 0
        val status = when {
            levels > 1 && data.flag("changes") == true -> Status.OPEN
            levels > 1 -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.TORCH, status, Answer.Levels(levels))
    }

    private fun antiFlicker(evidence: Evidence): Finding {
        val modes = evidence.on("render", evidence.main)?.obj("antiFlicker") ?: return missing(Question.ANTI_FLICKER, evidence, "render")
        val rates = listOfNotNull("50".takeIf { modes.flag("hz50") == true }, "60".takeIf { modes.flag("hz60") == true })
        return if (rates.isEmpty()) {
            Finding(Question.ANTI_FLICKER, Status.CLOSED, no())
        } else {
            Finding(Question.ANTI_FLICKER, share(rates.size, 2), Answer.Measure(rates.joinToString(" / ") + " Hz"))
        }
    }

    private fun vendorCommands(evidence: Evidence): Finding {
        val data = evidence.on("vendor", evidence.main)?.obj("commands") ?: return missing(Question.VENDOR_COMMANDS, evidence, "vendor")
        val states = data.keys.mapNotNull { data.obj(it)?.text("state") }
        val answering = states.count { it == CommandState.ECHOED.name || it == CommandState.EFFECTIVE.name }
        val status = when {
            answering == 0 -> Status.CLOSED
            answering >= states.size * MOST_COMMANDS && CommandState.EFFECTIVE.name in states -> Status.OPEN
            else -> Status.PARTIAL
        }
        return Finding(Question.VENDOR_COMMANDS, status, if (states.isEmpty()) no() else Answer.Ratio(answering, states.size))
    }

    /**
     * Le traitement compte s'il répond sur l'objectif principal ou sur la caméra combinée. À défaut, le mode nuit du
     * téléphone peut être ouvert à toutes les apps par la voie officielle d'Android.
     */
    private fun vendorProcessing(evidence: Evidence): Finding {
        val tries = listOfNotNull(evidence.on("vendorphoto", evidence.main), evidence.on("vendorphoto", evidence.lens(LensRole.LOGICAL)))
        val night = evidence.on("night", evidence.main)
        if (tries.isEmpty() && night == null) return missing(Question.VENDOR_PROCESSING, evidence, "vendorphoto")
        return when {
            tries.any { it.flag("active") == true && it.flag("visible") == true } -> Finding(Question.VENDOR_PROCESSING, Status.OPEN, yes())
            night?.flag("captured") == true -> Finding(Question.VENDOR_PROCESSING, Status.PARTIAL, Answer.Plain(Word.NIGHT_ONLY))
            tries.any { it.flag("active") == true || it.flag("visible") == true } -> Finding(Question.VENDOR_PROCESSING, Status.PARTIAL, yes())
            else -> Finding(Question.VENDOR_PROCESSING, Status.CLOSED, Answer.Plain(Word.IGNORED))
        }
    }

    private fun videoRates(evidence: Evidence): Finding {
        val rates = listOf(24, 25, 30, 50, 60)
        val tests = rates.associateWith { evidence.on("video4k$it", evidence.main) }
        if (tests.values.all { it == null }) return missing(Question.VIDEO_RATES, evidence, "video4k30")
        val working = rates.filter { tests[it]?.flag("reached") == true }
        val answer = if (working.isEmpty()) no() else Answer.Measure(working.joinToString(" "))
        return Finding(Question.VIDEO_RATES, share(working.size, rates.size), answer)
    }

    private fun video120(evidence: Evidence): Finding {
        val data = evidence.on("highspeed", evidence.main) ?: return missing(Question.VIDEO_120, evidence, "highspeed")
        return when {
            isHighSpeed(data.obj("uhd120")) -> Finding(Question.VIDEO_120, Status.OPEN, Answer.Measure("4K"))
            isHighSpeed(data.obj("hd120")) -> Finding(Question.VIDEO_120, Status.PARTIAL, Answer.Measure("Full HD"))
            data.text("hung") != null -> Finding(Question.VIDEO_120, Status.CLOSED, Answer.Plain(Word.BLOCKS_CAMERA))
            else -> Finding(Question.VIDEO_120, Status.CLOSED, no())
        }
    }

    private fun isHighSpeed(video: JsonObject?) = (video?.number("fps") ?: 0.0) >= HIGH_SPEED_FPS

    private fun videoHlg(evidence: Evidence): Finding {
        val fast = evidence.on("videohlg60", evidence.main)
        val standard = evidence.on("videohlg30", evidence.main)
        if (fast == null && standard == null) return missing(Question.VIDEO_HLG, evidence, "videohlg30")
        return when {
            isHlg(fast) -> Finding(Question.VIDEO_HLG, Status.OPEN, Answer.Measure("4K 60 fps"))
            isHlg(standard) -> Finding(Question.VIDEO_HLG, Status.PARTIAL, Answer.Measure("4K 30 fps"))
            else -> Finding(Question.VIDEO_HLG, Status.CLOSED, no())
        }
    }

    private fun isHlg(video: JsonObject?) = video?.flag("reached") == true && video.flag("hlg") == true

    private fun videoWide(evidence: Evidence): Finding {
        val data = evidence.on("vendorvideo", evidence.main) ?: return missing(Question.VIDEO_WIDE, evidence, "vendorvideo")
        return if (data.flag("wide") == true) {
            Finding(Question.VIDEO_WIDE, Status.OPEN, yes())
        } else {
            Finding(Question.VIDEO_WIDE, Status.CLOSED, Answer.Plain(Word.IGNORED))
        }
    }

    private fun stabilization(evidence: Evidence): Finding {
        val standard = evidence.on("stabilization", evidence.main)?.objects("modes")
            ?: return missing(Question.STABILIZATION, evidence, "stabilization")
        val vendor = evidence.on("vendorvideo", evidence.main)?.objects("stabilization").orEmpty()
        val levels = (standard + vendor).count { it.flag("honoured") == true }
        val status = when {
            levels >= 2 -> Status.OPEN
            levels == 1 -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.STABILIZATION, status, Answer.Levels(levels))
    }

    private fun microphones(evidence: Evidence): Finding {
        val data = evidence.data("microphones") ?: return missing(Question.MICROPHONES, evidence, "microphones")
        val working = data.objects("recordings").count { it.flag("heard") == true }
        val status = when {
            working >= STANDARD_MICROPHONES && data.flag("stereo") == true -> Status.OPEN
            working >= 1 -> Status.PARTIAL
            else -> Status.CLOSED
        }
        return Finding(Question.MICROPHONES, status, Answer.Measure("$working"))
    }

    private fun endurance(evidence: Evidence): Finding {
        val data = evidence.data("device")?.obj("endurance") ?: return missing(Question.ENDURANCE, evidence, "device")
        return when {
            data.flag("found") != true -> Finding(Question.ENDURANCE, Status.CLOSED, no())
            data.flag("open") == true -> Finding(Question.ENDURANCE, Status.OPEN, yes())
            else -> Finding(Question.ENDURANCE, Status.CLOSED, Answer.Plain(Word.RESERVED))
        }
    }

    private fun shutterSound(evidence: Evidence): Finding {
        val forced = evidence.data("device")?.flag("shutterSoundForced") ?: return missing(Question.SHUTTER_SOUND, evidence, "device")
        return if (forced) {
            Finding(Question.SHUTTER_SOUND, Status.CLOSED, Answer.Plain(Word.FORCED))
        } else {
            Finding(Question.SHUTTER_SOUND, Status.OPEN, Answer.Plain(Word.FREE))
        }
    }

    private fun shutterKey(evidence: Evidence): Finding {
        val data = evidence.data("hand.shutterKey") ?: return missing(Question.SHUTTER_KEY, evidence, "hand.shutterKey")
        val levels = listOf("half", "full").count { data.flag(it) == true }
        return Finding(Question.SHUTTER_KEY, share(levels, 2), if (levels == 0) Answer.Plain(Word.NOTHING) else Answer.Levels(levels))
    }

    private fun keyLaunch(evidence: Evidence): Finding {
        val opened = evidence.data("hand.keyLaunch")?.text("opened") ?: return missing(Question.KEY_LAUNCH, evidence, "hand.keyLaunch")
        val word = Word.entries.firstOrNull { it.name == opened } ?: Word.NOTHING
        val status = if (word == Word.OTHER_APP) Status.OPEN else Status.CLOSED
        return Finding(Question.KEY_LAUNCH, status, Answer.Plain(word))
    }

    private fun googleLens(evidence: Evidence): Finding {
        val found = evidence.data("device")?.flag("googleLens") ?: return missing(Question.GOOGLE_LENS, evidence, "device")
        return Finding(Question.GOOGLE_LENS, if (found) Status.OPEN else Status.CLOSED, if (found) yes() else no())
    }

    private fun accessories(evidence: Evidence): Finding {
        val data = evidence.data("hand.accessories") ?: return missing(Question.ACCESSORIES, evidence, "hand.accessories")
        val seen = data.number("devices")?.toInt() ?: 0
        return when {
            data.flag("none") == true -> Finding.unknown(Question.ACCESSORIES, Word.NONE)
            seen > 0 -> Finding(Question.ACCESSORIES, Status.OPEN, Answer.Measure("$seen"))
            else -> Finding(Question.ACCESSORIES, Status.CLOSED, Answer.Plain(Word.NOTHING))
        }
    }

    private fun missing(question: Question, evidence: Evidence, test: String) =
        Finding.unknown(question, if (evidence.broke(test)) Word.FAILED else Word.NOT_TESTED)

    private fun share(count: Int, total: Int) = when {
        count == 0 -> Status.CLOSED
        count >= total -> Status.OPEN
        else -> Status.PARTIAL
    }

    private fun speed(fps: Double) = when {
        fps >= BURST_FPS -> Status.OPEN
        fps >= SLOW_BURST_FPS -> Status.PARTIAL
        else -> Status.CLOSED
    }

    private fun yes() = Answer.Plain(Word.YES)

    private fun no() = Answer.Plain(Word.NO)

    private fun fps(value: Double) = Answer.Measure("${value.roundToInt()} fps")

    /** « 1 s » à partir d'une demi-seconde, « 1/10 s » en dessous. */
    fun exposureText(nanos: Double): String {
        val seconds = nanos / NANOS
        return when {
            seconds <= 0 -> "0 s"
            seconds >= HALF_SECOND -> "${trimmed(seconds.rounded(1))} s"
            else -> "1/${(1 / seconds).roundToInt()} s"
        }
    }

    private fun trimmed(value: Double) = if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    private const val HALF_SECOND = 0.45
}

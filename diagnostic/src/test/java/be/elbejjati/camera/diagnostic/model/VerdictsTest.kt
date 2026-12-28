package be.elbejjati.camera.diagnostic.model

import be.elbejjati.camera.diagnostic.engine.Outcome
import be.elbejjati.camera.diagnostic.engine.ProbeRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Les réponses tirées des mesures : une règle, plusieurs cas. */
class VerdictsTest {
    private val lenses = listOf(
        Lens("0", LensRole.LOGICAL, 24.0),
        Lens("1", LensRole.FRONT, 24.0),
        Lens("2", LensRole.MAIN, 24.0),
        Lens("3", LensRole.TELE, 70.0),
        Lens("4", LensRole.ULTRA_WIDE, 16.0),
    )

    @Test
    fun `sans mesure, chaque question reste sans réponse`() {
        val findings = Verdicts.all(Evidence(emptyMap(), lenses))
        assertEquals(Question.entries, findings.map { it.question })
        assertEquals(setOf(Status.UNKNOWN), findings.map { it.status }.toSet())
    }

    @Test
    fun `un test planté est signalé comme un échec, pas comme un oubli`() {
        val records = mapOf("raw.2" to ProbeRecord("raw.2", Outcome.CRASHED, 0))
        val finding = Verdicts.of(Question.RAW_STREAM, Evidence(records, lenses))
        assertEquals(Finding.unknown(Question.RAW_STREAM, Word.FAILED), finding)
    }

    @Test
    fun `les caméras ouvertes sont comptées`() {
        val open = """{"opened":true}"""
        val shut = """{"opened":false}"""
        assertFinding(Question.CAMERAS, Status.OPEN, Answer.Ratio(5, 5), "open.0" to open, "open.1" to open, "open.2" to open, "open.3" to open, "open.4" to open)
        assertFinding(Question.CAMERAS, Status.PARTIAL, Answer.Ratio(2, 5), "open.0" to open, "open.1" to open, "open.2" to shut)
        assertFinding(Question.LENS_CHOICE, Status.PARTIAL, Answer.Ratio(1, 3), "open.2" to open, "open.3" to shut, "open.4" to shut)
    }

    @Test
    fun `le RAW en continu est ouvert si les trois objectifs suivent`() {
        val smooth = """{"fps":30.0,"frames":90,"lost":1}"""
        val slow = """{"fps":12.0,"frames":36,"lost":0}"""
        assertFinding(Question.RAW_STREAM, Status.OPEN, Answer.Measure("30 fps"), "raw.2" to smooth, "raw.3" to smooth, "raw.4" to smooth)
        assertFinding(Question.RAW_STREAM, Status.PARTIAL, Answer.Measure("30 fps"), "raw.2" to smooth, "raw.3" to slow, "raw.4" to smooth)
        assertFinding(Question.RAW_STREAM, Status.CLOSED, Answer.Plain(Word.NO), "raw.2" to """{"supported":false}""")
    }

    @Test
    fun `la photo de l'instant demande de garder huit images RAW`() {
        assertFinding(Question.ZERO_LAG, Status.OPEN, Answer.Measure("10 RAW"), "raw.2" to """{"ring":{"held":10,"fps":29.9}}""")
        assertFinding(Question.ZERO_LAG, Status.PARTIAL, Answer.Measure("10 RAW"), "raw.2" to """{"ring":{"held":10,"fps":9}}""")
        assertFinding(Question.ZERO_LAG, Status.CLOSED, Answer.Measure("1 RAW"), "raw.2" to """{"ring":{"held":1,"fps":30}}""")
    }

    @Test
    fun `une rafale RAW dont les expositions sont fausses n'est ouverte qu'en partie`() {
        assertFinding(Question.BURST_RAW, Status.OPEN, Answer.Measure("30 fps"), "bracket.2" to """{"burst":{"fps":30},"preview":{"exact":true},"still":{"exact":false}}""")
        assertFinding(Question.BURST_RAW, Status.PARTIAL, Answer.Measure("30 fps"), "bracket.2" to """{"burst":{"fps":30},"preview":{"exact":false}}""")
        assertFinding(Question.BURST_JPEG, Status.PARTIAL, Answer.Measure("10 fps"), "burst.2" to """{"jpeg":{"fps":10.2}}""")
        assertFinding(Question.BURST_JPEG, Status.CLOSED, Answer.Plain(Word.NO), "burst.2" to """{"jpeg":{"fps":0}}""")
    }

    @Test
    fun `un JPEG lent n'est qu'à moitié fermé si le YUV suit, comme sur le Xperia 1 VIII`() {
        assertFinding(
            Question.BURST_JPEG, Status.PARTIAL, Answer.Measure("6 fps, YUV 30 fps"),
            "burst.2" to """{"jpeg":{"fps":5.5},"yuv":{"fps":30.0}}""",
        )
        assertFinding(Question.BURST_JPEG, Status.OPEN, Answer.Measure("30 fps"), "burst.2" to """{"jpeg":{"fps":30},"yuv":{"fps":30}}""")
    }

    @Test
    fun `une mesure interrompue ne donne pas de réponse, même si elle a déjà rendu quelque chose`() {
        val half = ProbeRecord("vendor.2", Outcome.FAILED, 0, Json.parseToJsonElement("""{"commands":{"a":{"state":"IGNORED"}}}""") as JsonObject)
        val finding = Verdicts.of(Question.VENDOR_COMMANDS, Evidence(mapOf("vendor.2" to half), lenses))
        assertEquals(Finding.unknown(Question.VENDOR_COMMANDS, Word.FAILED), finding)
    }

    @Test
    fun `le 48 MP qui plante après la photo est partiel`() {
        assertFinding(Question.FULL_RESOLUTION, Status.OPEN, Answer.Measure("48 MP"), "fullres.2" to """{"captured":true,"survived":true,"megapixels":48.0}""")
        assertFinding(Question.FULL_RESOLUTION, Status.PARTIAL, Answer.Plain(Word.CRASHES_AFTER), "fullres.2" to """{"captured":true,"survived":false}""")
        assertFinding(Question.FULL_RESOLUTION, Status.CLOSED, Answer.Plain(Word.NO), "fullres.2" to """{"captured":false}""")
    }

    @Test
    fun `une gain map vide ferme l'Ultra HDR du téléphone`() {
        assertFinding(Question.ULTRA_HDR, Status.OPEN, Answer.Plain(Word.YES), "formats.2" to """{"ultraHdr":{"captured":true,"useful":true}}""")
        assertFinding(Question.ULTRA_HDR, Status.CLOSED, Answer.Plain(Word.EMPTY), "formats.2" to """{"ultraHdr":{"captured":true,"useful":false}}""")
        assertFinding(Question.HEIF, Status.CLOSED, Answer.Plain(Word.NO), "formats.2" to """{"heif":{"captured":false}}""")
        assertFinding(Question.HEIF, Status.OPEN, Answer.Plain(Word.YES), "formats.2" to """{"heif":{"captured":true}}""")
    }

    @Test
    fun `la macro dépend de la distance réellement tenue`() {
        assertFinding(Question.MACRO, Status.OPEN, Answer.Measure("15 cm"), "manual.3" to """{"focus":{"honoured":true,"nearestCm":15.0}}""")
        assertFinding(Question.MACRO, Status.CLOSED, Answer.Measure("90 cm"), "manual.3" to """{"focus":{"honoured":true,"nearestCm":90}}""")
        assertFinding(Question.MACRO, Status.CLOSED, Answer.Plain(Word.NO), "manual.3" to """{"focus":{"honoured":false,"nearestCm":15}}""")
    }

    @Test
    fun `la correction de l'ultra grand-angle doit changer l'image`() {
        assertFinding(Question.LENS_CORRECTION, Status.OPEN, Answer.Levels(2), "correction.4" to """{"modes":[{"honoured":true,"effect":["luma"]},{"honoured":true}]}""")
        assertFinding(Question.LENS_CORRECTION, Status.PARTIAL, Answer.Levels(2), "correction.4" to """{"modes":[{"honoured":true},{"honoured":true}]}""")
        assertFinding(Question.LENS_CORRECTION, Status.CLOSED, Answer.Levels(1), "correction.4" to """{"modes":[{"honoured":true},{"honoured":false}]}""")
        assertFinding(Question.LENS_CORRECTION, Status.CLOSED, Answer.Plain(Word.NO), "correction.4" to """{"modes":[{"honoured":true}]}""")
    }

    @Test
    fun `la pose maximale retient la plus longue réellement tenue`() {
        assertFinding(Question.MAX_EXPOSURE, Status.PARTIAL, Answer.Measure("1 s"), "manual.2" to """{"exposure":{"longestNs":1.0E9}}""")
        assertFinding(Question.MAX_EXPOSURE, Status.OPEN, Answer.Measure("30 s"), "manual.2" to """{"exposure":{"longestNs":1.0E9}}""", "beyond.2" to """{"honouredNs":3.0E10}""")
        assertFinding(Question.MAX_EXPOSURE, Status.CLOSED, Answer.Measure("1/10 s"), "manual.2" to """{"exposure":{"longestNs":1.0E8}}""")
    }

    @Test
    fun `les vitesses s'écrivent comme sur un appareil photo`() {
        assertEquals("1/8000 s", Verdicts.exposureText(125_000.0))
        assertEquals("0.5 s", Verdicts.exposureText(5e8))
        assertEquals("2.5 s", Verdicts.exposureText(2.5e9))
        assertEquals("0 s", Verdicts.exposureText(0.0))
    }

    @Test
    fun `l'exposition semi-automatique distingue ISO et vitesse`() {
        assertFinding(Question.SEMI_AUTO, Status.OPEN, Answer.Plain(Word.BOTH), "render.2" to """{"priority":{"iso":true,"shutter":true}}""")
        assertFinding(Question.SEMI_AUTO, Status.PARTIAL, Answer.Plain(Word.ISO_ONLY), "render.2" to """{"priority":{"iso":true,"shutter":false}}""")
        assertFinding(Question.SEMI_AUTO, Status.PARTIAL, Answer.Plain(Word.SHUTTER_ONLY), "render.2" to """{"priority":{"iso":false,"shutter":true}}""")
        assertFinding(Question.SEMI_AUTO, Status.CLOSED, Answer.Plain(Word.NO), "render.2" to """{"priority":{}}""")
    }

    @Test
    fun `sans Kelvin, les gains par couleur ouvrent la white balance en partie`() {
        assertFinding(Question.WHITE_BALANCE, Status.OPEN, Answer.Measure("2000–12000 K"), "render.2" to """{"whiteBalance":{"kelvin":true,"minKelvin":2000,"maxKelvin":12000}}""")
        assertFinding(Question.WHITE_BALANCE, Status.PARTIAL, Answer.Measure("R G B"), "render.2" to """{"whiteBalance":{"kelvin":false,"gains":true}}""")
        assertFinding(Question.WHITE_BALANCE, Status.CLOSED, Answer.Plain(Word.NO), "render.2" to """{"whiteBalance":{"gains":false}}""")
    }

    @Test
    fun `bruit, netteté et tone curve comptent pour trois`() {
        assertFinding(Question.RENDERING, Status.PARTIAL, Answer.Ratio(2, 3), "render.2" to """{"noiseReduction":true,"edge":true,"tonemap":false}""")
        assertFinding(Question.RENDERING, Status.CLOSED, Answer.Ratio(0, 3), "render.2" to """{"noiseReduction":false}""")
        assertFinding(Question.ANTI_FLICKER, Status.OPEN, Answer.Measure("50 / 60 Hz"), "render.2" to """{"antiFlicker":{"hz50":true,"hz60":true}}""")
        assertFinding(Question.ANTI_FLICKER, Status.CLOSED, Answer.Plain(Word.NO), "render.2" to """{"antiFlicker":{}}""")
    }

    @Test
    fun `la lampe réglable doit éclairer différemment`() {
        assertFinding(Question.TORCH, Status.OPEN, Answer.Levels(45), "torch.2" to """{"maxLevel":45,"changes":true}""")
        assertFinding(Question.TORCH, Status.PARTIAL, Answer.Levels(45), "torch.2" to """{"maxLevel":45,"changes":false}""")
        assertFinding(Question.TORCH, Status.CLOSED, Answer.Levels(1), "torch.2" to """{"maxLevel":1}""")
    }

    @Test
    fun `les commandes privées sont comptées quand elles répondent`() {
        assertFinding(Question.VENDOR_COMMANDS, Status.PARTIAL, Answer.Ratio(2, 4), "vendor.2" to """{"commands":{"a":{"state":"EFFECTIVE"},"b":{"state":"ECHOED"},"c":{"state":"IGNORED"},"d":{"state":"LISTED"}}}""")
        assertFinding(Question.VENDOR_COMMANDS, Status.CLOSED, Answer.Ratio(0, 1), "vendor.2" to """{"commands":{"a":{"state":"LISTED"}}}""")
        assertFinding(Question.VENDOR_COMMANDS, Status.CLOSED, Answer.Plain(Word.NO), "vendor.2" to """{"commands":{}}""")
        assertFinding(Question.VENDOR_COMMANDS, Status.OPEN, Answer.Ratio(2, 2), "vendor.2" to """{"commands":{"a":{"state":"EFFECTIVE"},"b":{"state":"ECHOED"}}}""")
    }

    @Test
    fun `le traitement photo du téléphone doit s'activer et se voir`() {
        assertFinding(Question.VENDOR_PROCESSING, Status.OPEN, Answer.Plain(Word.YES), "vendorphoto.2" to """{"active":true,"visible":true}""")
        assertFinding(Question.VENDOR_PROCESSING, Status.PARTIAL, Answer.Plain(Word.YES), "vendorphoto.2" to """{"active":true,"visible":false}""")
        assertFinding(
            Question.VENDOR_PROCESSING, Status.PARTIAL, Answer.Plain(Word.NIGHT_ONLY),
            "vendorphoto.2" to """{"active":false,"visible":false}""",
            "night.2" to """{"offered":true,"captured":true}""",
        )
        assertFinding(Question.VENDOR_PROCESSING, Status.CLOSED, Answer.Plain(Word.IGNORED), "vendorphoto.2" to """{"active":false}""")
        assertFinding(
            Question.VENDOR_PROCESSING, Status.OPEN, Answer.Plain(Word.YES),
            "vendorphoto.2" to """{"active":false,"visible":false}""",
            "vendorphoto.0" to """{"active":true,"visible":true}""",
        )
        assertFinding(Question.VIDEO_WIDE, Status.CLOSED, Answer.Plain(Word.IGNORED), "vendorvideo.2" to """{"wide":false}""")
        assertFinding(Question.VIDEO_WIDE, Status.OPEN, Answer.Plain(Word.YES), "vendorvideo.2" to """{"wide":true}""")
    }

    @Test
    fun `la vidéo est jugée sur la cadence obtenue`() {
        val yes = """{"reached":true}"""
        val no = """{"reached":false}"""
        assertFinding(Question.VIDEO_RATES, Status.PARTIAL, Answer.Measure("24 30 60"), "video4k24.2" to yes, "video4k25.2" to no, "video4k30.2" to yes, "video4k60.2" to yes)
        assertFinding(Question.VIDEO_RATES, Status.CLOSED, Answer.Plain(Word.NO), "video4k30.2" to no)
        assertFinding(Question.VIDEO_120, Status.OPEN, Answer.Measure("4K"), "highspeed.2" to """{"hd120":{"fps":119.9},"uhd120":{"fps":119.9}}""")
        assertFinding(Question.VIDEO_120, Status.PARTIAL, Answer.Measure("Full HD"), "highspeed.2" to """{"hd120":{"fps":119.9},"uhd120":{"fps":60}}""")
        assertFinding(Question.VIDEO_120, Status.CLOSED, Answer.Plain(Word.NO), "highspeed.2" to """{"hd120":{"fps":60}}""")
        assertFinding(Question.VIDEO_120, Status.CLOSED, Answer.Plain(Word.BLOCKS_CAMERA), "highspeed.2" to """{"hd120":{"hung":true},"hung":"hd120"}""")
        assertFinding(Question.VIDEO_HLG, Status.OPEN, Answer.Measure("4K 60 fps"), "videohlg60.2" to """{"reached":true,"hlg":true}""")
        assertFinding(Question.VIDEO_HLG, Status.PARTIAL, Answer.Measure("4K 30 fps"), "videohlg60.2" to """{"reached":true,"hlg":false}""", "videohlg30.2" to """{"reached":true,"hlg":true}""")
        assertFinding(Question.VIDEO_HLG, Status.CLOSED, Answer.Plain(Word.NO), "videohlg30.2" to no)
    }

    @Test
    fun `les niveaux de stabilisation d'Android et du fabricant s'ajoutent`() {
        assertFinding(
            Question.STABILIZATION, Status.OPEN, Answer.Levels(3),
            "stabilization.2" to """{"modes":[{"honoured":true},{"honoured":true}]}""",
            "vendorvideo.2" to """{"stabilization":[{"honoured":true},{"honoured":false}]}""",
        )
        assertFinding(Question.STABILIZATION, Status.CLOSED, Answer.Levels(0), "stabilization.2" to """{"modes":[]}""")
    }

    @Test
    fun `les micros comptent s'ils entendent quelque chose`() {
        assertFinding(Question.MICROPHONES, Status.OPEN, Answer.Measure("2"), "microphones" to """{"stereo":true,"recordings":[{"heard":true},{"heard":true},{"heard":false}]}""")
        assertFinding(Question.MICROPHONES, Status.PARTIAL, Answer.Measure("1"), "microphones" to """{"stereo":false,"recordings":[{"heard":true}]}""")
        assertFinding(Question.MICROPHONES, Status.CLOSED, Answer.Measure("0"), "microphones" to """{"recordings":[]}""")
    }

    @Test
    fun `son du déclencheur, Google Lens et endurance viennent de la fiche du téléphone`() {
        val sheet = """{"shutterSoundForced":true,"googleLens":true,"endurance":{"found":true,"open":false}}"""
        assertFinding(Question.SHUTTER_SOUND, Status.CLOSED, Answer.Plain(Word.FORCED), "device" to sheet)
        assertFinding(Question.GOOGLE_LENS, Status.OPEN, Answer.Plain(Word.YES), "device" to sheet)
        assertFinding(Question.ENDURANCE, Status.CLOSED, Answer.Plain(Word.RESERVED), "device" to sheet)
        val other = """{"shutterSoundForced":false,"googleLens":false,"endurance":{"found":true,"open":true}}"""
        assertFinding(Question.SHUTTER_SOUND, Status.OPEN, Answer.Plain(Word.FREE), "device" to other)
        assertFinding(Question.GOOGLE_LENS, Status.CLOSED, Answer.Plain(Word.NO), "device" to other)
        assertFinding(Question.ENDURANCE, Status.OPEN, Answer.Plain(Word.YES), "device" to other)
        assertFinding(Question.ENDURANCE, Status.CLOSED, Answer.Plain(Word.NO), "device" to """{"endurance":{"found":false}}""")
    }

    @Test
    fun `les étapes à la main donnent leur réponse`() {
        assertFinding(Question.SHUTTER_KEY, Status.OPEN, Answer.Levels(2), "hand.shutterKey" to """{"half":true,"full":true}""")
        assertFinding(Question.SHUTTER_KEY, Status.CLOSED, Answer.Plain(Word.NOTHING), "hand.shutterKey" to """{"half":false}""")
        assertFinding(Question.KEY_LAUNCH, Status.CLOSED, Answer.Plain(Word.USUAL_APP), "hand.keyLaunch" to """{"opened":"USUAL_APP"}""")
        assertFinding(Question.KEY_LAUNCH, Status.OPEN, Answer.Plain(Word.OTHER_APP), "hand.keyLaunch" to """{"opened":"OTHER_APP"}""")
        assertFinding(Question.FACE_AND_EYE, Status.OPEN, Answer.Plain(Word.FACE_AND_EYES), "hand.face" to """{"face":true,"eyes":true}""")
        assertFinding(Question.FACE_AND_EYE, Status.PARTIAL, Answer.Plain(Word.FACE_ONLY), "hand.face" to """{"face":true}""")
        assertFinding(Question.FACE_AND_EYE, Status.CLOSED, Answer.Plain(Word.NO), "hand.face" to """{"face":false}""")
        assertFinding(Question.ACCESSORIES, Status.OPEN, Answer.Measure("1"), "hand.accessories" to """{"devices":1}""")
        assertFinding(Question.ACCESSORIES, Status.UNKNOWN, Answer.Plain(Word.NONE), "hand.accessories" to """{"none":true}""")
        assertFinding(Question.ACCESSORIES, Status.CLOSED, Answer.Plain(Word.NOTHING), "hand.accessories" to """{"devices":0}""")
    }

    private fun assertFinding(question: Question, status: Status, answer: Answer, vararg data: Pair<String, String>) {
        val records = data.associate { (id, json) -> id to ProbeRecord(id, Outcome.DONE, 1, Json.parseToJsonElement(json) as JsonObject) }
        assertEquals(Finding(question, status, answer), Verdicts.of(question, Evidence(records, lenses)))
    }
}

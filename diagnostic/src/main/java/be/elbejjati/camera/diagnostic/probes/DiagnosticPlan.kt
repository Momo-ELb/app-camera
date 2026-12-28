package be.elbejjati.camera.diagnostic.probes

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.Probe
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Liste des tests, dans l'ordre. Les plus sûrs d'abord : ceux qui peuvent faire tomber le service caméra (48 MP, poses
 * trop longues, ralenti) passent en dernier, quand tout le reste est déjà mesuré.
 */
class DiagnosticPlan(context: Context, private val lab: CameraLab, files: MeasureFiles) : ProbePlan {
    private val phone = PhoneProbe(context)
    private val sheets = CameraSheetProbe(lab.manager)
    private val opening = OpenProbe(lab, files)
    private val raw = RawProbes(lab, files)
    private val manual = ManualProbe(lab)
    private val render = RenderProbes(lab)
    private val still = StillProbes(lab, files)
    private val video = VideoProbes(lab)
    private val highSpeed = HighSpeedProbe(lab)
    private val night = NightProbe(lab, files)
    private val vendor = VendorProbes(lab, files)
    private val sound = SoundProbe(context)

    override fun lenses(): List<Lens> = sheets.lenses()

    override fun automatic(lenses: List<Lens>): List<Probe> {
        val usable = lenses.filter { it.listed }
        val main = lenses.firstOrNull { it.role == LensRole.MAIN }
        val logical = usable.firstOrNull { it.role == LensRole.LOGICAL }
        return buildList {
            add(Probe("device", ProbeTitle.PHONE, expectedSeconds = 2) { phone.measure() })
            add(Probe("cameras", ProbeTitle.CAMERAS, expectedSeconds = 3) { sheets.measure() })
            lenses.forEach { lens -> add(Probe("open.${lens.id}", ProbeTitle.OPENING, lens.id, expectedSeconds = 5) { opening.measure(lens) }) }
            usable.forEach { lens -> add(Probe("raw.${lens.id}", ProbeTitle.RAW_STREAM, lens.id, expectedSeconds = 8) { raw.stream(lens) }) }
            usable.filter { it != logical }.forEach { lens ->
                add(Probe("manual.${lens.id}", ProbeTitle.MANUAL, lens.id, expectedSeconds = 14) { manual.measure(lens, it) })
            }
            main?.let { addAll(MainTests(it, logical).all()) }
            (logical ?: main)?.let { lens -> add(Probe("zoom", ProbeTitle.LENS_SWITCH, lens.id, expectedSeconds = 14) { opening.lensSwitch(lens) }) }
            usable.firstOrNull { it.role == LensRole.ULTRA_WIDE }?.let { lens ->
                add(Probe("correction.${lens.id}", ProbeTitle.LENS_CORRECTION, lens.id, expectedSeconds = 5) { render.lensCorrection(lens) })
            }
            // Les traitements du téléphone peuvent être réservés à la caméra combinée, qui réunit les trois objectifs.
            logical?.let { lens ->
                add(Probe("vendorphoto.${lens.id}", ProbeTitle.VENDOR_PHOTO, lens.id, expectedSeconds = 18) { vendor.photo(lens) })
                add(Probe("vendor.${lens.id}", ProbeTitle.VENDOR_COMMANDS, lens.id, expectedSeconds = 14) { progress ->
                    vendor.commands(lens, progress, known = main?.let(vendor::announced).orEmpty().toSet())
                })
            }
            add(Probe("microphones", ProbeTitle.MICROPHONES, expectedSeconds = 5) { sound.measure() })
            main?.let { addAll(MainTests(it, logical).risky()) }
        }
    }

    /**
     * Tests menés une seule fois, sur l'objectif principal. Si celui-ci n'annonce pas une fonction mais que la caméra
     * combinée l'annonce, le test passe sur elle : sinon on conclurait à tort que la fonction est fermée.
     */
    private inner class MainTests(private val main: Lens, private val logical: Lens?) {

        fun all(): List<Probe> = buildList {
            add(test("bracket", ProbeTitle.BRACKETING, seconds = 8) { lens, progress -> raw.bracket(lens, progress) })
            add(test("burst", ProbeTitle.BURST, seconds = 10) { lens, progress -> still.burst(lens, progress) })
            add(test("render", ProbeTitle.RENDERING, seconds = 40, revision = 2) { lens, progress -> render.render(lens, progress) })
            add(test("torch", ProbeTitle.TORCH, seconds = 5, offers = ::hasTorchLevels) { lens, _ -> render.torch(lens) })
            add(test("formats", ProbeTitle.FORMATS, seconds = 14, offers = ::hasUltraHdr) { lens, _ -> still.formats(lens) })
            add(test("stabilization", ProbeTitle.STABILIZATION, seconds = 5, offers = ::hasStabilization) { lens, _ -> render.stabilization(lens) })
            VideoProbes.CASES.forEach { (id, case) ->
                add(test(id, ProbeTitle.VIDEO, seconds = 6, offers = { video.isDeclared(it, case) }) { lens, _ -> video.record(lens, case) })
            }
            add(test("vendor", ProbeTitle.VENDOR_COMMANDS, seconds = 180) { lens, progress -> vendor.commands(lens, progress) })
            add(test("vendorphoto", ProbeTitle.VENDOR_PHOTO, seconds = 18) { lens, _ -> vendor.photo(lens) })
            add(test("vendorvideo", ProbeTitle.VENDOR_VIDEO, seconds = 28, revision = 2) { lens, _ -> vendor.video(lens) })
            add(test("night", ProbeTitle.NIGHT, seconds = 12) { lens, _ -> night.measure(lens) })
        }

        fun risky(): List<Probe> = listOf(
            test("fullres", ProbeTitle.FULL_RESOLUTION, seconds = 24, revision = 2, risky = true, offers = ::hasFullResolution) { lens, progress ->
                still.fullResolution(lens, progress)
            },
            test("beyond", ProbeTitle.LONG_EXPOSURE, seconds = 60, revision = 2, risky = true) { lens, _ -> manual.beyond(lens) },
            test("highspeed", ProbeTitle.HIGH_SPEED, seconds = 24, risky = true) { lens, progress -> highSpeed.measure(lens, logical, progress) },
        )

        private fun test(
            id: String,
            title: ProbeTitle,
            seconds: Int,
            revision: Int = 1,
            risky: Boolean = false,
            offers: (CameraCharacteristics) -> Boolean = { true },
            measure: suspend (Lens, ProbeProgress) -> JsonObject,
        ): Probe {
            val lens = listOfNotNull(main, logical).firstOrNull { offers(lab.characteristics(it.id)) } ?: main
            return Probe("$id.${main.id}", title, lens.id, seconds, revision, risky) { progress ->
                JsonObject(measure(lens, progress) + ("camera" to JsonPrimitive(lens.id)))
            }
        }

        private fun hasTorchLevels(info: CameraCharacteristics) = (info.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL) ?: 0) > 1

        private fun hasUltraHdr(info: CameraCharacteristics) = ImageFormat.JPEG_R in Outputs.map(info).outputFormats

        private fun hasStabilization(info: CameraCharacteristics) =
            Outputs.modes(info, CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES).size > 1

        private fun hasFullResolution(info: CameraCharacteristics) =
            info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.getOutputSizes(ImageFormat.JPEG).orEmpty().isNotEmpty()
    }

    override suspend fun cameraAnswers(): Boolean =
        lab.manager.cameraIdList.firstOrNull()?.let { lab.awaitRecovery(it) } != null

    override fun face(lenses: List<Lens>): Probe? = lenses.firstOrNull { it.role == LensRole.FRONT }?.let { lens ->
        Probe("hand.face", ProbeTitle.FACE, lens.id, expectedSeconds = 6) { opening.face(lens) }
    }
}

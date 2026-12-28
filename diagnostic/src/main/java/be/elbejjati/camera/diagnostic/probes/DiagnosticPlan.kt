package be.elbejjati.camera.diagnostic.probes

import android.content.Context
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.Probe
import be.elbejjati.camera.diagnostic.engine.ProbePlan
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeTitle
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import kotlinx.serialization.json.JsonObject

/**
 * Liste des tests, dans l'ordre. Les plus sûrs d'abord : ceux qui peuvent faire tomber le service caméra (48 MP, poses
 * trop longues) passent en dernier, quand tout le reste est déjà mesuré.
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
    private val vendor = VendorProbes(lab, files)
    private val sound = SoundProbe(context)

    override fun lenses(): List<Lens> = sheets.lenses()

    override fun automatic(lenses: List<Lens>): List<Probe> {
        val main = lenses.firstOrNull { it.role == LensRole.MAIN }
        val real = lenses.filter { it.role != LensRole.LOGICAL }
        return buildList {
            add(Probe("device", ProbeTitle.PHONE, expectedSeconds = 2) { phone.measure() })
            add(Probe("cameras", ProbeTitle.CAMERAS, expectedSeconds = 3) { sheets.measure() })
            lenses.forEach { lens -> add(Probe("open.${lens.id}", ProbeTitle.OPENING, lens.id, expectedSeconds = 5) { opening.measure(lens) }) }
            real.forEach { lens -> add(Probe("raw.${lens.id}", ProbeTitle.RAW_STREAM, lens.id, expectedSeconds = 8) { raw.stream(lens) }) }
            real.forEach { lens -> add(Probe("manual.${lens.id}", ProbeTitle.MANUAL, lens.id, expectedSeconds = 14) { manual.measure(lens, it) }) }
            main?.let { addAll(onMain(it)) }
            zoomable(lenses)?.let { lens -> add(Probe("zoom", ProbeTitle.LENS_SWITCH, lens.id, expectedSeconds = 14) { opening.lensSwitch(lens) }) }
            lenses.firstOrNull { it.role == LensRole.ULTRA_WIDE }?.let { lens ->
                add(Probe("correction.${lens.id}", ProbeTitle.LENS_CORRECTION, lens.id, expectedSeconds = 5) { render.lensCorrection(lens) })
            }
            // Les traitements du téléphone peuvent être réservés à la caméra combinée, qui réunit les trois objectifs.
            lenses.firstOrNull { it.role == LensRole.LOGICAL }?.let { lens ->
                add(Probe("vendorphoto.${lens.id}", ProbeTitle.VENDOR_PHOTO, lens.id, expectedSeconds = 14) { vendor.photo(lens) })
            }
            add(Probe("microphones", ProbeTitle.MICROPHONES, expectedSeconds = 5) { sound.measure() })
            main?.let { addAll(risky(it)) }
        }
    }

    private fun zoomable(lenses: List<Lens>) = lenses.firstOrNull { it.role == LensRole.LOGICAL } ?: lenses.firstOrNull { it.role == LensRole.MAIN }

    private fun onMain(lens: Lens): List<Probe> = buildList {
        fun on(id: String, title: ProbeTitle, seconds: Int, measure: suspend (ProbeProgress) -> JsonObject) =
            add(Probe("$id.${lens.id}", title, lens.id, seconds, measure = measure))

        on("bracket", ProbeTitle.BRACKETING, seconds = 8) { raw.bracket(lens, it) }
        on("burst", ProbeTitle.BURST, seconds = 10) { still.burst(lens, it) }
        on("render", ProbeTitle.RENDERING, seconds = 24) { render.render(lens, it) }
        on("torch", ProbeTitle.TORCH, seconds = 5) { render.torch(lens) }
        on("formats", ProbeTitle.FORMATS, seconds = 14) { still.formats(lens) }
        on("stabilization", ProbeTitle.STABILIZATION, seconds = 5) { render.stabilization(lens) }
        VideoProbes.CASES.forEach { (id, case) -> on(id, ProbeTitle.VIDEO, seconds = 6) { video.record(lens, case) } }
        on("vendor", ProbeTitle.VENDOR_COMMANDS, seconds = 100) { vendor.commands(lens, it) }
        on("vendorphoto", ProbeTitle.VENDOR_PHOTO, seconds = 14) { vendor.photo(lens) }
        on("vendorvideo", ProbeTitle.VENDOR_VIDEO, seconds = 20) { vendor.video(lens) }
    }

    private fun risky(lens: Lens): List<Probe> = listOf(
        Probe("fullres.${lens.id}", ProbeTitle.FULL_RESOLUTION, lens.id, expectedSeconds = 14) { still.fullResolution(lens) },
        Probe("beyond.${lens.id}", ProbeTitle.LONG_EXPOSURE, lens.id, expectedSeconds = 40) { manual.beyond(lens) },
    )

    override fun face(lenses: List<Lens>): Probe? = lenses.firstOrNull { it.role == LensRole.FRONT }?.let { lens ->
        Probe("hand.face", ProbeTitle.FACE, lens.id, expectedSeconds = 6) { opening.face(lens) }
    }
}

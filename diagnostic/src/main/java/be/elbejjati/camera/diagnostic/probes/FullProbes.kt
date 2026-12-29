package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.WholeImage
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Glide
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Spot
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Les images entières (YUV) de la caméra combinée, dont l'app fait les photos du mode Auto. Le Xperia se fige si l'objectif change pendant
 * qu'elles arrivent. Restent à savoir comment les demander sans jamais arrêter le viseur, et ce qu'elles valent face au RAW.
 */
class FullProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    /**
     * Un essai sur une caméra tout juste ouverte : s'il la fige, les suivants ont quand même lieu, et ce qui est arrivé avant reste.
     *
     * @param more ce que l'essai a mesuré lui-même.
     */
    private suspend fun essay(id: String, uses: Uses? = null, more: MutableMap<String, JsonElement> = HashMap(), act: suspend (Film) -> Unit): JsonObject {
        var film: Film? = null
        val error = tryOut({ ProbeRunner.describe(it) }) {
            lab.withCamera(id) { camera ->
                val stage = FullStage(camera, uses)
                act(Film(stage, stage.open()).also { film = it })
            }
            null
        }
        val seen = film?.told().orEmpty() + more
        if (error == null) return JsonObject(seen)
        return JsonObject(seen + mapOf("error" to JsonPrimitive(error), "recoveryMs" to JsonPrimitive(lab.awaitRecovery(id))))
    }

    private suspend fun essays(progress: ProbeProgress, all: List<Pair<String, suspend () -> JsonObject>>): JsonObject {
        val told = all.mapIndexed { rank, (name, run) ->
            progress.step(rank, all.size)
            name to run().also { progress.keep(name, it) }
        }
        return JsonObject(told.toMap())
    }

    /** Le zoom de l'app, sans images entières, puis avec elles à chaque arrêt. L'image s'arrête-t-elle, et la caméra tient-elle ? */
    suspend fun zooms(logical: Lens, progress: ProbeProgress): JsonObject {
        val range = lab.characteristics(logical.id).get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val path = Glide.path(range?.lower ?: 1f, minOf(range?.upper ?: 1f, FARTHEST))
        return essays(
            progress,
            listOf(
                "alone" to { essay(logical.id) { it.glide(path) } },
                "spared" to { essay(logical.id) { it.visit(STOPS + STOPS, CALM) } },
                // L'app attend un quart de seconde après un changement d'objectif. Est-ce bien utile ?
                "eager" to { essay(logical.id) { it.visit(STOPS, calm = 0) } },
            ),
        )
    }

    /** Des images entières sans arrêt, même quand l'objectif change. Sans rien annoncer, la caméra se fige : peut-être pas si l'app dit à quoi servent ses flux. */
    suspend fun ways(logical: Lens, progress: ProbeProgress): JsonObject =
        essays(progress, WAYS.map { (name, uses) -> name to { essay(logical.id, uses) { film -> STOPS.forEach { zoom -> film.hold(zoom, whole = true, LEG) } } } })

    /** Pour chaque objectif, les façons de demander les images d'une photo, puis la même scène en RAW. */
    suspend fun compare(logical: Lens, singles: List<Lens>, progress: ProbeProgress): JsonObject {
        val scenes = HashMap<Lens, Scene>()
        val whole = singles.filter { it.role in HOMES }.map { lens -> "whole.${lens.id}" to suspend { whole(logical, lens) { scenes[lens] = it } } }
        val raw = singles.filter { it.role in HOMES }.map { lens ->
            "raw.${lens.id}" to suspend {
                tryOut({ buildJsonObject { put("error", ProbeRunner.describe(it)) } }) { raw(lens, scenes[lens] ?: throw CameraFailure("comparaison", "rien à comparer")) }
            }
        }
        return essays(progress, whole + raw)
    }

    /** Ce que le téléphone a choisi pour cette scène, et l'extrait gardé. */
    private class Scene(val nanos: Long, val iso: Int, val spot: Spot)

    private suspend fun whole(logical: Lens, lens: Lens, onScene: (Scene) -> Unit): JsonObject {
        val zoom = HOMES.getValue(lens.role)
        val count = count(lens)
        val told = LinkedHashMap<String, JsonElement>()
        return essay(logical.id, more = told) { film ->
            val stage = film.stage
            film.reach(zoom, CALM)
            val base = settle(film, zoom)
            told["scene"] = scene(base)
            stage.keeping = true
            // Comme l'app aujourd'hui : elles s'ajoutent au viseur.
            val added = film.wholes(zoom, count)
            told["added"] = added.told
            save("full-${lens.id}-usual", added.looks.take(count))
            stage.spot?.let { onScene(Scene(base.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: FRAME_NS, base.get(CaptureResult.SENSOR_SENSITIVITY) ?: BASE_ISO, it)) }
            // À part du viseur : la caméra accepte-t-elle alors de se passer de ses traitements, et de rendre une image déjà en mémoire ?
            for ((name, template) in TEMPLATES) {
                for (plain in listOf(false, true)) {
                    val take = film.burst(List(count) { stage.request(zoom, listOf(stage.full.surface), template) { memory(); if (plain) plain(stage) } })
                    val title = if (plain) "$name-plain" else name
                    told[title] = JsonObject(take.told + treatment(take.results.lastOrNull()))
                    save("full-${lens.id}-$title", take.looks.take(if (plain && template == CameraDevice.TEMPLATE_PREVIEW) count else FEW))
                }
            }
            film.hold(zoom, whole = false, LEG)
        }
    }

    /** Une image prise avant l'appui, si le téléphone en a gardé. */
    private fun CaptureRequest.Builder.memory() {
        if (get(CaptureRequest.CONTROL_CAPTURE_INTENT) == CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE) set(CaptureRequest.CONTROL_ENABLE_ZSL, true)
    }

    /** Sans réduction de bruit ni netteté : l'app fait les siennes sur l'assemblage. */
    private fun CaptureRequest.Builder.plain(stage: FullStage) {
        if (stage.offers(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, CameraMetadata.NOISE_REDUCTION_MODE_OFF)) {
            set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
        }
        if (stage.offers(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_OFF)) set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
    }

    /** Attend que la lumière et le focus soient trouvés : la comparaison n'a de sens que sur une image calme. */
    private suspend fun settle(film: Film, zoom: Float): TotalCaptureResult {
        var latest: TotalCaptureResult? = null
        for (round in 0 until LONGEST) {
            latest = film.hold(zoom, whole = false, FEW).lastOrNull() ?: latest
            if (latest != null && ZoomStage.settled(latest)) break
        }
        return latest ?: throw CameraFailure("viseur", "aucune image")
    }

    private fun treatment(result: TotalCaptureResult?): JsonObject = buildJsonObject {
        put("noise", result?.get(CaptureResult.NOISE_REDUCTION_MODE))
        put("edge", result?.get(CaptureResult.EDGE_MODE))
        put("exposureNs", result?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
        put("iso", result?.get(CaptureResult.SENSOR_SENSITIVITY))
        put("boost", result?.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST))
        put("curve", curve(result?.get(CaptureResult.TONEMAP_CURVE)))
    }

    private fun scene(result: TotalCaptureResult): JsonObject = JsonObject(
        treatment(result) + mapOf(
            "active" to JsonPrimitive(result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)),
            "zoom" to JsonPrimitive(result.get(CaptureResult.CONTROL_ZOOM_RATIO)),
            "gains" to Describe.value(result.get(CaptureResult.COLOR_CORRECTION_GAINS)?.toString()),
            "transform" to Describe.value(result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.toString()),
        ),
    )

    /** Les points de la courbe, les trois couleurs à la suite : l'app doit la défaire pour retrouver la lumière. */
    private fun curve(curve: TonemapCurve?): JsonElement = Describe.value(
        curve?.let { all -> COLORS.flatMap { color -> List(all.getPointCount(color)) { all.getPoint(color, it) }.flatMap { listOf(it.x, it.y) } } },
    )

    private fun count(lens: Lens) = if (lens.role == LensRole.MAIN) MANY else SOME

    private fun save(name: String, looks: List<WholeImage.Look>) {
        looks.forEachIndexed { index, look -> files.save("$name-$index-${WholeImage.WIDTH}x${WholeImage.HEIGHT}.nv12", look.crop) }
        looks.lastOrNull()?.let { files.save("$name.f32", WholeImage.bytes(it.blocks)) }
    }

    /** La même scène par la caméra de l'objectif, en RAW et avec la même pose. */
    private suspend fun raw(lens: Lens, scene: Scene): JsonObject = lab.withCamera(lens.id) { camera ->
        val view = ZoomStage.view(camera)
        val size = RawProbes.rawSize(camera.info) ?: throw CameraFailure("formats", "aucun RAW")
        val raw = camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = RAW_IMAGES) { WholeImage.raw(it, scene.spot) }
        fun usual(more: CaptureRequest.Builder.() -> Unit = {}): CaptureRequest.Builder.() -> Unit = {
            Outputs.rate(camera.info, ZoomStage.FPS)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            more()
        }
        val session = camera.session((view + raw.surface).map(::OutputConfiguration), camera.request(emptyList(), configure = usual()))
        val shots = session.repeat(camera.request(view, configure = usual()))
        for (round in 0 until LONGEST) if (shots.take(FEW, IMAGES_MS).results.lastOrNull()?.let(ZoomStage::settled) != false) break
        val count = count(lens)
        val asked = SystemClock.elapsedRealtime()
        val same = usual {
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, scene.nanos)
            set(CaptureRequest.SENSOR_SENSITIVITY, scene.iso)
            set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(scene.nanos, FRAME_NS))
        }
        val results = session.burst(List(count) { camera.request(view + raw.surface, configure = same) }).results
        val looks = raw.frames.take(count, IMAGES_MS).map { it.value }
        looks.forEachIndexed { index, look -> files.save("raw-${lens.id}-$index-${WholeImage.WIDTH}x${WholeImage.HEIGHT}.raw16", look.crop) }
        looks.lastOrNull()?.let { files.save("raw-${lens.id}.f32", WholeImage.bytes(it.blocks)) }
        buildJsonObject {
            put("size", "$size")
            put("frames", looks.size)
            put("ms", SystemClock.elapsedRealtime() - asked)
            put("spotX", scene.spot.x)
            put("spotY", scene.spot.y)
            put("exposureNs", results.lastOrNull()?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
            put("iso", results.lastOrNull()?.get(CaptureResult.SENSOR_SENSITIVITY))
            put("mosaic", camera.info.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
        }
    }

    private companion object {
        const val FARTHEST = 8f
        const val IMAGES_MS = 4_000L
        const val FRAME_NS = 33_333_333L
        const val BASE_ISO = 100
        const val RAW_IMAGES = 8

        /** Images d'une rafale : de quoi assembler une photo, ou seulement juger du bruit. */
        const val MANY = 6
        const val SOME = 4
        const val FEW = 2
        const val LEG = 20
        const val LONGEST = 25

        /** Ce que l'app attend avant de demander une image entière. */
        const val CALM = 8

        /** Des allers et retours entre les trois objectifs. */
        val STOPS = listOf(1f, 3.5f, 1f, 0.7f)

        /** Zoom de la caméra combinée où chaque objectif montre presque tout ce qu'il voit. */
        val HOMES = mapOf(LensRole.MAIN to 1f, LensRole.TELE to 3f, LensRole.ULTRA_WIDE to 0.7f)
        val TEMPLATES = listOf("apart" to CameraDevice.TEMPLATE_PREVIEW, "still" to CameraDevice.TEMPLATE_STILL_CAPTURE)
        val COLORS = listOf(TonemapCurve.CHANNEL_RED, TonemapCurve.CHANNEL_GREEN, TonemapCurve.CHANNEL_BLUE)

        /** Usages que le Xperia annonce, du plus prometteur au moins sûr : une vidéo change d'objectif sans s'arrêter. */
        val WAYS = listOf(
            "record" to uses(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD),
            "still" to uses(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE),
            "preview" to uses(CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_PREVIEW),
        )

        fun uses(full: Int) = Uses(
            view = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_PREVIEW,
            photo = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE,
            full = full,
        )
    }
}

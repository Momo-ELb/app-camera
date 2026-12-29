package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.media.Image
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.Shot
import be.elbejjati.camera.diagnostic.camera.WholeImage
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Glide
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Moment
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.pow

/**
 * La caméra combinée avec des images entières (YUV) à la place du RAW. Elle change alors d'objectif sans s'arrêter. Reste à savoir si ces
 * images, débarrassées des traitements du téléphone, valent le RAW : c'est ce que mesurent ces essais.
 */
class FullProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    /** Les trois flux d'un mode Auto sans RAW : le viseur, l'analyse et les images entières. */
    private inner class Stage(private val camera: LabCamera) {
        val view = ZoomStage.view(camera)
        val full: FrameTap<WholeImage.Look> = camera.tap(ImageFormat.YUV_420_888, size(), maxImages = FULL_IMAGES) { WholeImage.yuv(it, keeping) }

        /** Copier le milieu des images coûte du temps : seulement pour celles qui partent dans le rapport. */
        @Volatile
        var keeping = false

        private fun size(): Size = Outputs.closest(camera.info, ImageFormat.YUV_420_888, WIDEST, ZoomStage.RATIO)

        suspend fun open(zoom: Float = 1f): LabSession = camera.session((view + full.surface).map(::OutputConfiguration), start(camera, zoom))

        /** @param neutral sans réduction de bruit ni netteté, avec une courbe connue. */
        fun request(zoom: Float, neutral: Boolean, targets: List<Surface> = view + full.surface, more: CaptureRequest.Builder.() -> Unit = {}) = camera.request(targets) {
            usual(camera)
            zoom(camera, zoom)
            if (neutral) neutral(camera)
            more()
        }
    }

    /** Les réglages à donner dès l'ouverture de la session : le Xperia y range la cadence et le zoom. */
    private fun start(camera: LabCamera, zoom: Float) = camera.request(emptyList()) {
        usual(camera)
        if (CaptureRequest.CONTROL_ZOOM_RATIO in camera.info.availableSessionKeys.orEmpty()) zoom(camera, zoom)
    }

    private fun CaptureRequest.Builder.usual(camera: LabCamera) {
        Outputs.rate(camera.info, ZoomStage.FPS)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
    }

    private fun CaptureRequest.Builder.zoom(camera: LabCamera, zoom: Float) {
        set(CaptureRequest.CONTROL_ZOOM_RATIO, camera.info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.clamp(zoom) ?: 1f)
    }

    private fun CaptureRequest.Builder.neutral(camera: LabCamera) {
        fun has(key: CameraCharacteristics.Key<IntArray>, mode: Int) = mode in Outputs.modes(camera.info, key)
        if (has(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, CameraMetadata.NOISE_REDUCTION_MODE_OFF)) {
            set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
        }
        if (has(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_OFF)) set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
        if (has(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)) {
            set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(CURVE, CURVE, CURVE))
        }
    }

    private fun CaptureRequest.Builder.manual(nanos: Long, iso: Int) {
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, nanos)
        set(CaptureRequest.SENSOR_SENSITIVITY, iso)
        set(CaptureRequest.SENSOR_FRAME_DURATION, FRAME_NS)
    }

    /** Zoome d'un bout à l'autre à la vitesse d'un doigt, avec les traitements du téléphone puis sans : l'image s'arrête-t-elle ? */
    suspend fun glides(logical: Lens): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = Stage(camera)
        val range = camera.info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val path = Glide.path(range?.lower ?: 1f, minOf(range?.upper ?: 1f, FARTHEST))
        buildJsonObject {
            put("size", "${stage.full.size}")
            put("usual", glide(stage, path, neutral = false))
            put("neutral", glide(stage, path, neutral = true))
            put("edges", edges(stage))
        }
    }

    /**
     * À quel zoom la caméra change-t-elle d'objectif, dans un sens puis dans l'autre ? La macro automatique veut l'ultra grand-angle juste sous
     * ×1, et la focale gravée de 70 mm veut le téléobjectif.
     */
    private suspend fun edges(stage: Stage): JsonArray {
        val session = stage.open()
        return JsonArray(EDGES.map { zoom ->
            val latest = session.repeat(stage.request(zoom, neutral = true)).take(ANSWERED, ZoomStage.SILENCE_MS).results.lastOrNull()
            buildJsonObject {
                put("zoom", zoom)
                put("applied", latest?.get(CaptureResult.CONTROL_ZOOM_RATIO))
                put("lens", latest?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
            }
        })
    }

    private suspend fun glide(stage: Stage, path: List<Float>, neutral: Boolean): JsonObject {
        val asked = SystemClock.elapsedRealtime()
        val session = stage.open()
        val answers = arrayListOf(session.repeat(stage.request(1f, neutral)))
        val before = answers.single().take(WARM_UP, ZoomStage.SILENCE_MS).results
        val opened = SystemClock.elapsedRealtime() - asked
        stage.full.drain()
        for (zoom in path) {
            // Comme l'écran : une nouvelle demande par image, sans attendre la réponse à la précédente.
            answers += session.repeat(stage.request(zoom, neutral))
            delay(FRAME_MS)
        }
        delay(LAG_MS)
        val results = before.takeLast(1) + answers.flatMap { it.arrived() }.results
        return JsonObject(
            Glide.told(results.map(::moment)) + mapOf(
                "openMs" to JsonPrimitive(opened),
                "asked" to JsonPrimitive(path.size),
                "full" to JsonPrimitive(stage.full.drain().size),
                "curve" to JsonPrimitive(results.count { it.get(CaptureResult.TONEMAP_MODE) == CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE }),
            ),
        )
    }

    private fun ReceiveChannel<Shot>.arrived() = generateSequence { tryReceive().getOrNull() }.toList()

    private fun moment(result: TotalCaptureResult) = Moment(
        nanos = result.timestamp ?: 0,
        zoom = result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: 1f,
        lens = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID),
        exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0,
        iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
    )

    /**
     * Pour chaque objectif, la même scène en images entières puis en RAW : une rafale à assembler, et la clarté de toute l'image à plusieurs
     * expositions. Si la courbe demandée est la seule appliquée, l'une se déduit de l'autre.
     */
    suspend fun compare(logical: Lens, singles: List<Lens>, progress: ProbeProgress): JsonObject {
        val told = ArrayList<JsonObject>()
        val poses = HashMap<Lens, Pair<Long, Int>>()
        lab.withCamera(logical.id) { camera ->
            val stage = Stage(camera)
            val session = stage.open()
            for (lens in singles) {
                val zoom = HOMES[lens.role] ?: continue
                val (facts, pose) = whole(stage, session, lens, zoom)
                told += facts
                poses[lens] = pose
                progress.keep("whole", JsonArray(told))
            }
        }
        val raws = singles.filter { it in poses }.map { lens -> raw(lens, poses.getValue(lens)) }
        return buildJsonObject {
            put("whole", JsonArray(told))
            put("raw", JsonArray(raws))
        }
    }

    /** @return ce qui a été mesuré, et la pose choisie par le téléphone. */
    private suspend fun whole(stage: Stage, session: LabSession, lens: Lens, zoom: Float): Pair<JsonObject, Pair<Long, Int>> {
        val name = "full-${lens.id}"
        val base = settle(session.repeat(stage.request(zoom, neutral = true)))
        val pose = (base.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: FRAME_NS / 2) to (base.get(CaptureResult.SENSOR_SENSITIVITY) ?: BASE_ISO)
        val count = if (lens.role == LensRole.MAIN) MANY else SOME
        val kept = burst(stage, "$name-x1", count)
        val steps = DIVISORS.map { (pose.first / it).coerceAtLeast(SHORTEST_NS) }
        stage.full.drain()
        val ladder = session.burst(steps.map { nanos -> stage.request(zoom, neutral = true, listOf(stage.full.surface)) { manual(nanos, pose.second) } }).results
        val looks = stage.full.frames.take(steps.size * WAITED, IMAGES_MS).associateBy { it.timestamp }
        val found = ladder.mapNotNull { result -> looks[result.timestamp]?.value?.let { result to it } }
        found.forEachIndexed { index, (_, look) -> files.save("$name-pose$index.f32", WholeImage.bytes(look.blocks)) }
        // Le rendu habituel du téléphone, pour savoir ce qu'il ajoute.
        val usual = session.repeat(stage.request(zoom, neutral = false)).take(CALM, IMAGES_MS).results.lastOrNull()
        usual?.timestamp?.let { stage.full.at(it, IMAGES_MS) }?.let { files.save("$name-usual.f32", WholeImage.bytes(it.value.blocks)) }
        val closer = if (lens.role == LensRole.MAIN) closer(stage, session, name) else 0
        return buildJsonObject {
            put("lens", lens.id)
            put("zoom", zoom)
            put("active", base.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
            put("exposureNs", pose.first)
            put("iso", pose.second)
            put("frames", kept)
            put("closer", closer)
            put("steps", JsonArray(found.map { (result, _) -> JsonPrimitive(result.get(CaptureResult.SENSOR_EXPOSURE_TIME)) }))
            put("gains", Describe.value(base.get(CaptureResult.COLOR_CORRECTION_GAINS)?.toString()))
            put("transform", Describe.value(base.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.toString()))
            put("curve", base.get(CaptureResult.TONEMAP_MODE))
            put("noise", base.get(CaptureResult.NOISE_REDUCTION_MODE))
            put("edge", base.get(CaptureResult.EDGE_MODE))
        } to pose
    }

    /** Le principal recadré deux fois : le téléphone y met-il plus de détail qu'un simple agrandissement ? */
    private suspend fun closer(stage: Stage, session: LabSession, name: String): Int {
        settle(session.repeat(stage.request(2f, neutral = true)))
        return burst(stage, "$name-x2", SOME)
    }

    private suspend fun burst(stage: Stage, name: String, count: Int): Int {
        stage.keeping = true
        stage.full.drain()
        val crops = stage.full.frames.take(count + 1, IMAGES_MS).mapNotNull { it.value.middle }.take(count)
        stage.keeping = false
        crops.forEachIndexed { index, crop -> files.save("$name-$index-${WholeImage.WIDTH}x${WholeImage.HEIGHT}.nv12", crop) }
        return crops.size
    }

    /** Attend que la lumière et le focus soient trouvés : la comparaison n'a de sens que sur une image calme. */
    private suspend fun settle(shots: ReceiveChannel<Shot>): TotalCaptureResult {
        var latest = shots.take(CALM, IMAGES_MS).results.lastOrNull() ?: throw CameraFailure("viseur", "aucune image")
        for (round in 0 until LONGEST) {
            if (ZoomStage.settled(latest)) break
            latest = shots.take(1, IMAGES_MS).results.firstOrNull() ?: break
        }
        return latest
    }

    /** La même scène par la caméra de l'objectif, en RAW et avec la même pose. */
    private suspend fun raw(lens: Lens, pose: Pair<Long, Int>): JsonObject = lab.withCamera(lens.id) { camera ->
        val view = ZoomStage.view(camera)
        val size = RawProbes.rawSize(camera.info) ?: throw CameraFailure("formats", "aucun RAW")
        val raw = camera.tap(ImageFormat.RAW_SENSOR, size, maxImages = FULL_IMAGES) { WholeImage.raw(it) }
        val session = camera.session((view + raw.surface).map(::OutputConfiguration), camera.request(emptyList()) { usual(camera) })
        settle(session.repeat(camera.request(view) { usual(camera) }))
        val count = if (lens.role == LensRole.MAIN) MANY else SOME
        val results = session.burst(List(count) { camera.request(view + raw.surface) { usual(camera); manual(pose.first, pose.second) } }).results
        val looks = raw.frames.take(count, IMAGES_MS)
        looks.forEachIndexed { index, look -> look.value.middle?.let { files.save("rawburst-${lens.id}-$index-${WholeImage.WIDTH}x${WholeImage.HEIGHT}.raw16", it) } }
        looks.lastOrNull()?.let { files.save("rawburst-${lens.id}.f32", WholeImage.bytes(it.value.blocks)) }
        buildJsonObject {
            put("lens", lens.id)
            put("size", "$size")
            put("frames", looks.size)
            put("exposureNs", results.lastOrNull()?.get(CaptureResult.SENSOR_EXPOSURE_TIME))
            put("iso", results.lastOrNull()?.get(CaptureResult.SENSOR_SENSITIVITY))
            put("mosaic", camera.info.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
        }
    }

    /** Ouvre la session directement à ce zoom. À ×8,3, une session plus chargée est restée muette : l'app part donc de ×1. Est-ce utile ? */
    suspend fun starts(logical: Lens, progress: ProbeProgress): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = Stage(camera)
        val starts = ArrayList<JsonObject>()
        var silent = false
        for (zoom in STARTS) {
            val asked = SystemClock.elapsedRealtime()
            val shots = stage.open(zoom).repeat(stage.request(zoom, neutral = true))
            val first = shots.take(1, ZoomStage.SILENCE_MS).results
            val waited = SystemClock.elapsedRealtime() - asked
            val results = first + shots.take(LEG, ZoomStage.SILENCE_MS).results
            starts += buildJsonObject {
                put("zoom", zoom)
                put("firstMs", waited)
                put("frames", results.size)
                put("full", stage.full.drain().size)
                put("lens", results.lastOrNull()?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
            }
            progress.keep("starts", JsonArray(starts))
            silent = results.size <= LEG
            if (silent) break
        }
        buildJsonObject {
            put("silent", silent)
            put("starts", JsonArray(starts))
        }
    }

    /** Change de session sans fermer la caméra combinée : le temps sans image entre les images entières et le RAW, dans les deux sens. */
    suspend fun swaps(logical: Lens, singles: List<Lens>, progress: ProbeProgress): JsonObject = lab.withCamera(logical.id) { camera ->
        val stage = Stage(camera)
        val legs = ArrayList<JsonObject>()
        var latest: Long? = null
        // Un RAW par objectif, ouvert à la taille de son capteur, et celui de la caméra combinée.
        val raws = (listOf<Lens?>(null) + singles).associateWith { part ->
            val info = part?.let { lab.characteristics(it.id) } ?: camera.info
            camera.tap(ImageFormat.RAW_SENSOR, RawProbes.rawSize(info) ?: throw CameraFailure("formats", "aucun RAW"), maxImages = FEW_IMAGES) { }.surface
        }

        suspend fun leg(title: String, extra: Surface, zoom: Float, part: Lens?): Boolean {
            val asked = SystemClock.elapsedRealtime()
            val targets = stage.view + extra
            val told = tryOut({ failure -> buildJsonObject { put("error", ProbeRunner.describe(failure)) } }) {
                val outputs = targets.map { surface -> OutputConfiguration(surface).also { output -> part?.let { output.setPhysicalCameraId(it.id) } } }
                val session = camera.session(outputs, start(camera, zoom))
                val ready = SystemClock.elapsedRealtime() - asked
                val results = session.repeat(camera.request(targets) { usual(camera); zoom(camera, zoom) }).take(LEG, ZoomStage.SILENCE_MS).results
                val times = results.mapNotNull { it.timestamp }
                buildJsonObject {
                    put("sessionMs", ready)
                    put("frames", results.size)
                    val left = latest
                    if (left != null && times.isNotEmpty()) put("gapMs", ((times.first() - left) / NANOS_PER_MILLI).rounded(1))
                    put("focal", results.lastOrNull()?.get(CaptureResult.LENS_FOCAL_LENGTH))
                }.also { latest = times.lastOrNull() ?: latest }
            }
            legs += JsonObject(mapOf("to" to JsonPrimitive(title), "zoom" to JsonPrimitive(zoom)) + told)
            progress.keep("legs", JsonArray(legs))
            return "error" in told || told["frames"] == JsonPrimitive(LEG)
        }

        var alive = leg("full", stage.full.surface, 1f, null) && leg("raw", raws.getValue(null), 1f, null) && leg("full", stage.full.surface, 1f, null)
        for (part in singles) {
            val zoom = HOMES[part.role] ?: continue
            alive = alive && leg("raw ${part.id}", raws.getValue(part), zoom, part) && leg("full", stage.full.surface, zoom, null)
        }
        buildJsonObject {
            put("silent", !alive)
            put("legs", JsonArray(legs))
        }
    }

    private companion object {
        const val WIDEST = 4_000
        const val FULL_IMAGES = 8
        const val FEW_IMAGES = 4
        const val FARTHEST = 8f
        const val WARM_UP = 20
        const val FRAME_MS = 33L
        const val FRAME_NS = 33_333_333L
        const val SHORTEST_NS = 125_000L

        /** Le zoom demandé se voit environ 300 ms plus tard. */
        const val LAG_MS = 700L
        const val IMAGES_MS = 4_000L
        const val CALM = 15
        const val LONGEST = 45
        const val MANY = 8
        const val SOME = 4
        const val LEG = 15

        /** D'autres images peuvent arriver entre celles qu'on attend. */
        const val WAITED = 5
        const val BASE_ISO = 100
        const val NANOS_PER_MILLI = 1e6
        val DIVISORS = listOf(1L, 2L, 4L, 8L, 16L)
        val EDGES = listOf(1f, 0.99f, 0.98f, 0.97f, 0.95f, 0.97f, 0.98f, 0.99f, 1f, 2.9f, 2.94f, 2.96f, 2.98f, 3f, 2.98f, 2.96f, 2.94f, 2.9f)
        val STARTS = listOf(0.7f, 3.5f, 8.3f)

        /** Le temps qu'un nouveau zoom se voie, et quelques images de plus. */
        const val ANSWERED = 13

        /** Zoom de la caméra combinée où chaque objectif montre presque tout ce qu'il voit. */
        val HOMES = mapOf(LensRole.MAIN to 1f, LensRole.TELE to 3f, LensRole.ULTRA_WIDE to 0.7f)

        /** La courbe que l'app demande (`ViewCurve`), en soixante-quatre points plus serrés dans l'ombre. */
        val CURVE = FloatArray(2 * 64) { index ->
            val part = index / 2 / 63f
            val light = part * (0.25f + 0.75f * part)
            if (index % 2 == 0) light else level(light)
        }

        fun level(light: Float): Float {
            val bend = 0.18f.pow(1.48f) * (1 / 0.18f - 1)
            val shown = light.pow(1.48f).let { it / (it + bend) * (1 + bend) }
            return if (shown <= 0.0031308f) 12.92f * shown else 1.055f * shown.pow(1 / 2.4f) - 0.055f
        }
    }
}

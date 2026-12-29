package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.media.Image
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.LabSession
import be.elbejjati.camera.diagnostic.camera.Loop
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.Shot
import be.elbejjati.camera.diagnostic.camera.WholeImage
import be.elbejjati.camera.diagnostic.camera.results
import be.elbejjati.camera.diagnostic.camera.timestamp
import be.elbejjati.camera.diagnostic.model.Cadence
import be.elbejjati.camera.diagnostic.model.Glide
import be.elbejjati.camera.diagnostic.model.Moment
import be.elbejjati.camera.diagnostic.model.Spot
import be.elbejjati.camera.diagnostic.model.rounded
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

/** Ce que l'app annonce de l'usage de ses flux : le viseur et l'analyse, la photo du téléphone, les images entières. */
internal class Uses(val view: Int, val photo: Int, val full: Int)

/**
 * La session de l'app sur la caméra combinée, flux pour flux et réglage pour réglage : le viseur, l'analyse, la photo du téléphone et les
 * images entières. La 0.3.2 en demandait moins que l'app, et n'a donc pas vu ce qui attendait celle-ci.
 *
 * @param uses null si l'app n'annonce rien, comme aujourd'hui.
 */
internal class FullStage(private val camera: LabCamera, private val uses: Uses? = null) {
    /** Que garder des images entières. Les lire prend du temps : rien pendant un zoom. */
    @Volatile
    var keeping = false

    /** L'extrait à garder, choisi dans la première image et le même pour toutes celles de cet objectif. */
    @Volatile
    var spot: Spot? = null
    private val view = ZoomStage.view(camera)
    private val photo = camera.tap(ImageFormat.JPEG, whole(ImageFormat.JPEG), PHOTO_IMAGES) { }
    val full: FrameTap<WholeImage.Look?> = camera.tap(ImageFormat.YUV_420_888, whole(ImageFormat.YUV_420_888), FULL_IMAGES, measure = ::look)
    private val info = camera.info

    private fun whole(format: Int): Size = Outputs.closest(camera.info, format, WIDEST, ZoomStage.RATIO)

    private fun look(image: Image): WholeImage.Look? = if (keeping) WholeImage.yuv(image, spot ?: WholeImage.spot(image).also { spot = it }) else null

    suspend fun open(): LabSession {
        val flows = view.map { it to uses?.view } + (photo.surface to uses?.photo) + (full.surface to uses?.full)
        val outputs = flows.map { (surface, use) -> OutputConfiguration(surface).also { output -> use?.let { output.streamUseCase = it.toLong() } } }
        return camera.session(outputs, camera.request(emptyList()) { rate() })
    }

    /** Le zoom que la caméra peut vraiment donner. */
    fun possible(zoom: Float): Float = info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.clamp(zoom) ?: 1f

    /** Ce que le viseur demande en boucle. */
    fun viewfinder(zoom: Float, whole: Boolean): CaptureRequest = request(zoom, if (whole) view + full.surface else view)

    fun request(zoom: Float, targets: List<Surface>, template: Int = CameraDevice.TEMPLATE_PREVIEW, more: CaptureRequest.Builder.() -> Unit = {}): CaptureRequest =
        camera.request(targets, template) {
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_ZOOM_RATIO, possible(zoom))
            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0)
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            if (info.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true) set(CaptureRequest.CONTROL_AE_LOCK, false)
            if (offers(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
            rate()
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
            if (offers(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            areas()
            more()
        }

    fun offers(key: CameraCharacteristics.Key<IntArray>, mode: Int) = mode in Outputs.modes(info, key)

    /** La cadence de l'app : 30 images par seconde, moins dans le noir. */
    private fun CaptureRequest.Builder.rate() {
        val rates: List<Range<Int>> = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().filter { it.upper == ZoomStage.FPS }
        rates.minByOrNull { if (it.lower < SLOWEST) ZoomStage.FPS else it.lower }?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
    }

    private fun CaptureRequest.Builder.areas() {
        val array = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val whole = arrayOf(MeteringRectangle(Rect(0, 0, array.width(), array.height()), MeteringRectangle.METERING_WEIGHT_DONT_CARE))
        if ((info.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) set(CaptureRequest.CONTROL_AF_REGIONS, whole)
        if ((info.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) set(CaptureRequest.CONTROL_AE_REGIONS, whole)
    }

    private companion object {
        const val WIDEST = 4_000
        const val PHOTO_IMAGES = 4
        const val FULL_IMAGES = 16
        const val SLOWEST = 10
    }
}

/** Des images entières reçues ensemble. @param told quand elles ont été prises et sont arrivées, depuis la demande. */
internal class Take(val results: List<TotalCaptureResult>, val looks: List<WholeImage.Look>, val told: JsonObject)

/** Un essai : ce qu'il demande, et tout ce que la caméra envoie jusqu'à la fin, ou jusqu'à ce qu'elle se fige. */
internal class Film(val stage: FullStage, val session: LabSession) {
    private val seen = ConcurrentLinkedQueue<Shot>()
    private val stops = ArrayList<JsonObject>()
    private var full = 0

    private fun ask(zoom: Float, whole: Boolean): Loop = session.loop(stage.viewfinder(zoom, whole), seen)

    /** @throws CameraFailure si la caméra se tait avant. */
    private suspend fun Loop.next(frames: Int): List<TotalCaptureResult> = List(frames) {
        // Une session met du temps à donner sa première image, et bien moins à donner les suivantes.
        val patience = if (seen.isEmpty()) FIRST_MS else SILENCE_MS
        withTimeoutOrNull(patience) { shots.receive() } ?: throw CameraFailure("viseur", "aucune image en $patience ms")
    }.results

    suspend fun hold(zoom: Float, whole: Boolean, frames: Int): List<TotalCaptureResult> = ask(zoom, whole).next(frames)

    /** Comme un doigt sur la réglette : une nouvelle demande par image, sans attendre la réponse à la précédente. */
    suspend fun glide(path: List<Float>) {
        hold(1f, whole = false, WARM_UP)
        for (zoom in path) {
            ask(zoom, whole = false)
            delay(FRAME_MS)
        }
        hold(1f, whole = false, WARM_UP)
    }

    /**
     * Comme l'app : des images entières une fois le zoom posé, et plus aucune en route quand l'objectif change.
     *
     * @param calm images à voir au zoom voulu, par le même objectif, avant d'en demander.
     */
    suspend fun visit(zooms: List<Float>, calm: Int) = zooms.forEach { zoom ->
        val asked = SystemClock.elapsedRealtime()
        val shown = reach(zoom, calm)
        val reached = SystemClock.elapsedRealtime() - asked
        val take = wholes(zoom, VISIT)
        stops += JsonObject(
            mapOf(
                "zoom" to JsonPrimitive(zoom),
                "reachedMs" to JsonPrimitive(reached),
                "lens" to JsonPrimitive(shown.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)),
                "after" to JsonPrimitive(take.results.lastOrNull()?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)),
            ) + take.told,
        )
    }

    /** Va à ce zoom, et attend que l'image le montre. */
    suspend fun reach(zoom: Float, calm: Int): TotalCaptureResult {
        val loop = ask(zoom, whole = false)
        val goal = stage.possible(zoom)
        var lens: String? = null
        var same = 0
        var latest: TotalCaptureResult? = null
        for (frame in 0 until LONGEST) {
            val shown = loop.next(1).firstOrNull() ?: continue
            latest = shown
            val there = abs((shown.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: goal) / goal - 1) < SAME_ZOOM
            val by = shown.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
            same = if (there && by == lens) same + 1 else 0
            lens = by
            if (there && same >= calm) break
        }
        return latest ?: throw CameraFailure("viseur", "aucune réponse à ×$zoom")
    }

    /** Ajoute les images entières au viseur, puis les retire, et attend la dernière. */
    suspend fun wholes(zoom: Float, frames: Int): Take {
        stage.full.drain()
        val asked = SystemClock.elapsedRealtimeNanos()
        val loop = ask(zoom, whole = true)
        val results = loop.next(frames)
        val left = SystemClock.elapsedRealtimeNanos()
        ask(zoom, whole = false)
        withTimeoutOrNull(DRAIN_MS) { loop.ended.await() }
        val all = results + generateSequence { loop.shots.tryReceive().getOrNull() }.toList().results
        val images = arrived(all)
        val drained = ((SystemClock.elapsedRealtimeNanos() - left) / NANOS_PER_MILLI).rounded(1)
        return Take(all, images.mapNotNull { it.value }, JsonObject(timed(asked, all, images) + ("drainMs" to JsonPrimitive(drained))))
    }

    /** Une rafale d'images entières à côté du viseur, qui continue. */
    suspend fun burst(requests: List<CaptureRequest>): Take {
        stage.full.drain()
        val asked = SystemClock.elapsedRealtimeNanos()
        val results = session.burst(requests, BURST_MS).results
        val images = arrived(results)
        return Take(results, images.mapNotNull { it.value }, timed(asked, results, images))
    }

    /** Attend les images de ces réponses-là. */
    private suspend fun arrived(results: List<TotalCaptureResult>): List<FrameTap.Frame<WholeImage.Look?>> {
        val times = results.mapNotNull { it.timestamp }.toSet()
        val images = ArrayList<FrameTap.Frame<WholeImage.Look?>>()
        withTimeoutOrNull(DRAIN_MS) { while (images.count { it.timestamp in times } < times.size) images += stage.full.frames.receive() }
        full += images.size
        return images.sortedBy { it.timestamp }
    }

    /** Une image commencée avant la demande sort de la mémoire du téléphone : son délai est négatif. */
    private fun timed(asked: Long, results: List<TotalCaptureResult>, images: List<FrameTap.Frame<*>>): JsonObject = buildJsonObject {
        fun since(nanos: Long) = ((nanos - asked) / NANOS_PER_MILLI).rounded(1)
        put("results", results.size)
        put("images", images.size)
        put("startsMs", JsonArray(images.take(STARTS).map { JsonPrimitive(since(it.timestamp)) }))
        images.minOfOrNull { it.arrivedNs }?.let { put("firstArrivedMs", since(it)) }
        images.maxOfOrNull { it.arrivedNs }?.let { put("lastArrivedMs", since(it)) }
        put("worstGapMs", Cadence.of(images.map { it.timestamp }).worstGapMs.rounded(1))
    }

    fun told(): JsonObject = JsonObject(
        Glide.told(seen.toList().results.map(::moment)) + mapOf(
            "failed" to JsonPrimitive(seen.count { it.failure != null }),
            "full" to JsonPrimitive(full + stage.full.drain().size),
            "stops" to JsonArray(stops),
        ),
    )

    private fun moment(result: TotalCaptureResult) = Moment(
        nanos = result.timestamp ?: 0,
        zoom = result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: 1f,
        lens = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID),
        exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0,
        iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
    )

    private companion object {
        /** L'app s'inquiète après le même silence. */
        const val SILENCE_MS = 1_500L
        const val FIRST_MS = 4_000L
        const val DRAIN_MS = 1_000L
        const val BURST_MS = 2_500L
        const val WARM_UP = 20
        const val FRAME_MS = 33L
        const val VISIT = 10

        /** Le zoom demandé se voit environ 300 ms plus tard : bien au-delà, il ne viendra plus. */
        const val LONGEST = 45
        const val SAME_ZOOM = 0.002f
        const val STARTS = 8
        const val NANOS_PER_MILLI = 1e6
    }
}

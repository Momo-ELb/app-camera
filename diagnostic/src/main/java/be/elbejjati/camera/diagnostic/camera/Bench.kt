package be.elbejjati.camera.diagnostic.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import be.elbejjati.camera.diagnostic.model.Change
import be.elbejjati.camera.diagnostic.model.Effect
import be.elbejjati.camera.diagnostic.model.FrameStats
import be.elbejjati.camera.diagnostic.model.Sample
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Résultat d'un essai : le téléphone dit-il avoir appliqué le réglage, et l'image a-t-elle changé ? */
class Trial(val label: String, val honoured: Boolean, val effect: List<String>, val sample: Sample) {
    fun toJson(): JsonObject = buildJsonObject {
        put("label", label)
        put("honoured", honoured)
        putJsonArray("effect") { effect.forEach { add(it) } }
        put("sample", sample.toJson())
    }
}

/**
 * Banc d'essai : un viseur fixe sur lequel on change un seul réglage à la fois. Chaque essai est suivi d'un retour à la
 * normale, qui sert de comparaison et prouve que la caméra répond encore.
 */
class Bench(
    private val camera: LabCamera,
    private val session: LabSession,
    private val tap: FrameTap<Look>,
    private val base: CaptureRequest.Builder.() -> Unit = {},
) {
    private val references = ArrayDeque<Sample>()

    /** Faux si la scène ne se stabilise jamais, par exemple sous une lampe qui scintille : l'attendre serait inutile. */
    private var settles = false

    /** Dernier résultat complet reçu, pour lire ce que les mesures ne résument pas. */
    var last: TotalCaptureResult? = null
        private set

    /** Attend que l'exposition et la white balance automatiques se stabilisent. */
    suspend fun converge(): TotalCaptureResult {
        val shots = session.repeat(camera.request(listOf(tap.surface), configure = base))
        var latest: TotalCaptureResult? = null
        for (round in 0 until MAX_ROUNDS) {
            latest = shots.take(ROUND, FRAME_TIMEOUT_MS).results.lastOrNull() ?: throw CameraFailure("viseur", "aucune image")
            if (round > 0 && isStable(latest)) break
        }
        val result = checkNotNull(latest)
        settles = isStable(result)
        references.clear()
        repeat(REFERENCES) { reference() }
        return result
    }

    private fun isStable(result: CaptureResult): Boolean {
        val exposure = result.get(CaptureResult.CONTROL_AE_STATE)
        val color = result.get(CaptureResult.CONTROL_AWB_STATE)
        return exposure in SETTLED_EXPOSURE && color in SETTLED_COLOR
    }

    suspend fun sample(settle: Int = SETTLE, configure: CaptureRequest.Builder.() -> Unit = {}): Sample {
        val shots = start(configure)
        return measure(shots, shots.take(settle, FRAME_TIMEOUT_MS).results)
    }

    private fun start(configure: CaptureRequest.Builder.() -> Unit): ReceiveChannel<Shot> {
        tap.drain()
        return session.repeat(
            camera.request(listOf(tap.surface)) {
                base()
                configure()
            },
        )
    }

    private suspend fun measure(shots: ReceiveChannel<Shot>, passed: List<TotalCaptureResult>): Sample {
        val kept = shots.take(KEEP, FRAME_TIMEOUT_MS).results
        if (kept.isEmpty()) throw CameraFailure("viseur", "plus d'image après ${passed.size}")
        val looks = looksAt(kept.mapNotNull { it.timestamp }.toSet())
        val result = kept.last().also { last = it }
        return Sample(
            stats = FrameStats.average(looks.map { it.stats }) ?: throw CameraFailure("viseur", "images introuvables"),
            exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
            iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
            grid = averageGrid(looks),
        )
    }

    private suspend fun looksAt(timestamps: Set<Long>): List<Look> {
        val found = ArrayList<Look>()
        while (found.size < timestamps.size) {
            val frame = tap.frames.take(1, IMAGE_TIMEOUT_MS).firstOrNull() ?: break
            if (frame.timestamp in timestamps) found += frame.value
        }
        return found
    }

    private fun averageGrid(looks: List<Look>): FloatArray {
        val size = looks.firstOrNull()?.grid?.size ?: 0
        return FloatArray(size) { index -> looks.sumOf { it.grid[index].toInt() and BYTE_MASK }.toFloat() / looks.size }
    }

    /**
     * Mesure le viseur sans aucun réglage. Après un essai qui a touché à l'exposition, la caméra met quelques images à
     * revenir : mesurée trop tôt, la comparaison masquerait l'effet de cet essai et du suivant.
     */
    suspend fun reference(): Sample {
        val shots = start {}
        val passed = shots.take(SETTLE, FRAME_TIMEOUT_MS).results.toMutableList()
        while (settles && passed.size < LONGEST_RETURN && passed.lastOrNull()?.let(::isStable) == false) {
            passed += shots.take(1, FRAME_TIMEOUT_MS).results.firstOrNull() ?: break
        }
        val sample = measure(shots, passed)
        references.addLast(sample)
        if (references.size > REFERENCES) references.removeFirst()
        return sample
    }

    /**
     * Essaie un réglage. S'il change quelque chose, l'essai est refait et seul ce qui se répète est retenu.
     *
     * @param honoured compare ce que le téléphone dit avoir appliqué à ce qui était demandé.
     */
    suspend fun trial(
        label: String,
        settle: Int = SETTLE,
        honoured: (TotalCaptureResult) -> Boolean,
        configure: CaptureRequest.Builder.() -> Unit,
    ): Trial {
        val first = compare(settle, honoured, configure)
        if (first.changes.isEmpty()) return Trial(label, first.honoured, emptyList(), first.sample)
        val second = compare(settle, honoured, configure)
        return Trial(label, second.honoured, Effect.confirmed(first.changes, second.changes), second.sample)
    }

    private class Comparison(val sample: Sample, val honoured: Boolean, val changes: List<Change>)

    private suspend fun compare(
        settle: Int,
        honoured: (TotalCaptureResult) -> Boolean,
        configure: CaptureRequest.Builder.() -> Unit,
    ): Comparison {
        val sample = sample(settle, configure)
        val accepted = last?.let(honoured) ?: false
        val before = references.toList()
        return Comparison(sample, accepted, Effect.detect(before + reference(), sample))
    }

    companion object {
        private const val ROUND = 6
        private const val MAX_ROUNDS = 12
        private const val REFERENCES = 3
        private const val KEEP = 3
        private const val LONGEST_RETURN = 40
        private const val BYTE_MASK = 0xFF
        private const val FRAME_TIMEOUT_MS = 4_000L
        private const val IMAGE_TIMEOUT_MS = 600L

        /** Images laissées passer avant de mesurer. */
        const val SETTLE = 4

        /** Quand l'exposition automatique doit réagir au réglage. */
        const val SETTLE_EXPOSURE = 16

        private val SETTLED_EXPOSURE = setOf(
            CaptureResult.CONTROL_AE_STATE_CONVERGED,
            CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,
            CaptureResult.CONTROL_AE_STATE_LOCKED,
        )
        private val SETTLED_COLOR = setOf(CaptureResult.CONTROL_AWB_STATE_CONVERGED, CaptureResult.CONTROL_AWB_STATE_LOCKED)

        /** Taille du viseur de test : la plus proche de [width], au format 4:3 ou 16:9 selon [ratio]. */
        fun previewSize(info: CameraCharacteristics, width: Int = 1440, ratio: Double = 4.0 / 3): Size =
            Outputs.closest(info, ImageFormat.YUV_420_888, width, ratio)
    }
}

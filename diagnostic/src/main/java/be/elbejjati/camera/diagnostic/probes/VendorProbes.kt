package be.elbejjati.camera.diagnostic.probes

import android.graphics.ImageFormat
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.os.SystemClock
import be.elbejjati.camera.diagnostic.camera.Bench
import be.elbejjati.camera.diagnostic.camera.CameraFailure
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Describe
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.JpegMath
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.Trial
import be.elbejjati.camera.diagnostic.camera.VendorTags
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.Change
import be.elbejjati.camera.diagnostic.model.CommandState
import be.elbejjati.camera.diagnostic.model.Effect
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.Sample
import be.elbejjati.camera.diagnostic.model.VendorCommand
import be.elbejjati.camera.diagnostic.model.VendorCommands
import be.elbejjati.camera.diagnostic.model.flag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

/** Les commandes privées du téléphone répondent-elles à une autre app que celle du fabricant ? */
class VendorProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    /**
     * Essaie une par une les commandes que le téléphone annonce. Si l'une fait tomber la caméra, elle est notée et on
     * reprend à la suivante. Passé le temps prévu, les dernières sont seulement listées.
     */
    suspend fun commands(lens: Lens, progress: ProbeProgress): JsonObject {
        val names = VendorTags(lab.characteristics(lens.id)).announced
        val waiting = ArrayDeque(names)
        val done = LinkedHashMap<String, JsonObject>()
        val end = SystemClock.elapsedRealtime() + BUDGET_MS
        while (waiting.isNotEmpty() && SystemClock.elapsedRealtime() < end) {
            try {
                lab.withCamera(lens.id) { camera ->
                    onBench(camera) { bench, tags ->
                        while (waiting.isNotEmpty() && SystemClock.elapsedRealtime() < end) {
                            progress.step(done.size, names.size)
                            val name = waiting.first()
                            done[name] = tryCommand(camera, bench, tags, name)
                            waiting.removeFirst()
                        }
                    }
                }
            } catch (stop: CancellationException) {
                throw stop
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                currentCoroutineContext().ensureActive()
                val guilty = waiting.removeFirstOrNull() ?: throw failure
                done[guilty] = crashed(failure)
                lab.awaitRecovery(lens.id) ?: throw failure
            }
        }
        waiting.forEach { done[it] = buildJsonObject { put("state", CommandState.LISTED.name) } }
        return buildJsonObject { put("commands", JsonObject(done)) }
    }

    private fun crashed(failure: Exception) = buildJsonObject {
        put("state", CommandState.REFUSED.name)
        put("crash", ProbeRunner.describe(failure))
    }

    private suspend fun <T> onBench(camera: LabCamera, block: suspend (Bench, VendorTags) -> T): T {
        val tap = camera.previewTap()
        val bench = Bench(camera, camera.session(listOf(tap.surface)), tap)
        bench.converge()
        return block(bench, VendorTags(camera.info))
    }

    private suspend fun tryCommand(camera: LabCamera, bench: Bench, tags: VendorTags, name: String): JsonObject {
        val usual = bench.last?.let { tags.echo(it, name) }
        val type = tags.typeOf(camera.device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW), name)
        val command = type?.takeUnless { VendorCommands.isUntouched(name) }?.let { VendorCommand(name, it, usual) }
        val trials = command?.let { known -> VendorCommands.trials(known).map { tryValue(bench, tags, known, it) } }.orEmpty()
        val state = VendorCommands.stateOf(
            tested = trials.isNotEmpty(),
            accepted = trials.any { it.accepted },
            echoed = trials.any { it.echoed },
            changed = trials.any { it.effect.isNotEmpty() },
        )
        return buildJsonObject {
            put("state", state.name)
            put("type", type?.name)
            put("usual", Describe.value(usual))
            put("trials", JsonArray(trials.map { it.toJson() }))
        }
    }

    private class CommandTrial(
        val value: List<Double>,
        val accepted: Boolean,
        val echo: List<Double>?,
        val echoed: Boolean = false,
        val trial: Trial? = null,
        val error: String? = null,
    ) {
        val effect: List<String> get() = trial?.effect.orEmpty()

        fun toJson() = buildJsonObject {
            put("value", Describe.value(value))
            put("accepted", accepted)
            put("echo", Describe.value(echo))
            put("effect", Describe.value(effect))
            error?.let { put("error", it) }
            // L'ampleur du changement aide à comprendre ce que fait la commande.
            trial?.takeIf { it.effect.isNotEmpty() }?.let {
                put("sample", it.sample.toJson())
                put("usual", it.usual.toJson())
            }
        }
    }

    private suspend fun tryValue(bench: Bench, tags: VendorTags, command: VendorCommand, values: List<Double>): CommandTrial {
        var echo: List<Double>? = null
        fun refused(cause: Exception) = CommandTrial(values, accepted = false, echo, error = ProbeRunner.describe(cause))
        return try {
            val trial = bench.trial(command.name, settle(command.name), honoured = { result ->
                echo = tags.echo(result, command.name)
                echo?.let { isSame(it, values) } ?: false
            }) { tags.set(this, command.name, command.type, values) }
            CommandTrial(values, accepted = true, echo, trial.honoured, trial)
        } catch (cause: IllegalArgumentException) {
            refused(cause)
        } catch (cause: UnsupportedOperationException) {
            refused(cause)
        }
    }

    private fun isSame(got: List<Double>, asked: List<Double>) =
        got.size == asked.size && got.zip(asked).all { (a, b) -> abs(a - b) <= abs(b) * ECHO_TOLERANCE }

    /** Ce qui touche à l'exposition met plus longtemps à se voir. */
    private fun settle(name: String) = if (EXPOSURE.any { it in name.lowercase() }) Bench.SETTLE_EXPOSURE else Bench.SETTLE

    /**
     * Le traitement photo complet du téléphone, demandé par ses commandes privées : HDR, réduction de bruit multi-images et
     * nuit en automatique. Deux photos ainsi demandées sont comparées à des photos ordinaires prises avant, entre et après
     * elles, qui donnent la variation normale d'une photo à l'autre.
     */
    suspend fun photo(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val tags = VendorTags(camera.info)
        val offered = PHOTO_RECIPE.keys.filter { tags.knows(camera, it) }
        if (offered.isEmpty()) return@withCamera notOffered(offered)
        val plain = arrayListOf(takePhoto(camera, tags, recipe = false))
        val full = ArrayList<Taken>()
        repeat(2) {
            full += takePhoto(camera, tags, recipe = true)
            plain += takePhoto(camera, tags, recipe = false)
        }
        files.save("compare-${lens.id}-android${MeasureFiles.PHOTO}", JpegMath.crop(plain.last().jpeg))
        files.save("compare-${lens.id}-vendor${MeasureFiles.PHOTO}", JpegMath.crop(full.last().jpeg))
        val usual = plain.map { it.sample }
        val effect = Effect.confirmed(Effect.detect(usual, full.first().sample), Effect.detect(usual, full.last().sample))
        buildJsonObject {
            put("offered", Describe.value(offered))
            put("active", ACTIVE.any { tags.makerEcho(full.last().result, it) == 1.0 })
            put("visible", effect.isNotEmpty())
            put("effect", Describe.value(effect))
            put("android", JsonArray(plain.map { it.toJson() }))
            put("vendor", JsonArray(full.map { it.toJson() }))
            put("androidResult", Describe.result(plain.last().result, only = VendorTags.MAKER))
            put("vendorResult", Describe.result(full.last().result, only = VendorTags.MAKER))
        }
    }

    /** Aucune commande de la recette n'existe sur ce téléphone : il n'y a rien à comparer. */
    private fun notOffered(offered: List<String>) = buildJsonObject {
        put("offered", Describe.value(offered))
        put("active", false)
        put("visible", false)
    }

    private fun VendorTags.knows(camera: LabCamera, name: String) =
        typeOf(camera.device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW), VendorTags.MAKER + name) != null

    private class Taken(val jpeg: ByteArray, val result: TotalCaptureResult, val delayMs: Long) {
        val sample: Sample = JpegMath.sample(jpeg)

        fun toJson() = JsonObject(sample.toJson() + ("delayMs" to JsonPrimitive(delayMs)))
    }

    private suspend fun takePhoto(camera: LabCamera, tags: VendorTags, recipe: Boolean): Taken {
        val size = Outputs.largest(camera.info, ImageFormat.JPEG) ?: throw CameraFailure("photo", "aucun JPEG")
        val preview = camera.previewTap()
        val photo = camera.tap(ImageFormat.JPEG, size, measure = ImageMath::compressed)
        fun CaptureRequest.Builder.apply() {
            if (recipe) PHOTO_RECIPE.forEach { (name, value) -> tags.trySet(this, name, value) }
        }
        val parameters = camera.request(emptyList()) { apply() }
        val outputs = listOf(OutputConfiguration(preview.surface), OutputConfiguration(photo.surface))
        val session = camera.session(outputs, parameters.takeIf { recipe })
        Bench(camera, session, preview) { apply() }.converge()
        if (recipe) {
            val prepare = camera.request(listOf(preview.surface)) {
                apply()
                tags.trySet(this, "control.snapshotPrepare", PREPARE_EXPOSURE)
            }
            session.capture(prepare)
        }
        val start = SystemClock.elapsedRealtime()
        val still = camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
            apply()
            if (recipe) tags.trySet(this, "request.shutterTimestamp", SystemClock.elapsedRealtimeNanos().toDouble())
        }
        val shot = session.capture(still, PHOTO_MS)
        val jpeg = photo.frames.take(1, PHOTO_MS).firstOrNull()?.value ?: throw CameraFailure("photo", shot.failure ?: "aucune image")
        return Taken(jpeg, shot.result ?: throw CameraFailure("photo", "sans résultat"), SystemClock.elapsedRealtime() - start)
    }

    /** Vidéo : stabilisation renforcée et Dynamic range Wide, demandées dès l'ouverture de la session. */
    suspend fun video(lens: Lens): JsonObject {
        val sessions = VideoSessions(lens)
        val stabilization = STABILIZATION.map { mode -> sessions.trial("control.videoStabilizationMode", mode) }
        val wide = sessions.trial("control.videoMultiFrameHdrMode", 1.0)
        val lut = lut(lens)
        return buildJsonObject {
            put("stabilization", JsonArray(stabilization))
            put("wide", wide.flag("honoured") == true)
            put("wideTrial", wide)
            put("lut", lut)
        }
    }

    /**
     * Essais qui demandent chacun leur session. Rouvrir une session suffit à changer un peu l'image : chaque essai est donc
     * comparé aux sessions ordinaires d'avant et d'après.
     */
    private inner class VideoSessions(private val lens: Lens) {
        private var usual: List<Sample>? = null

        suspend fun trial(name: String, value: Double): JsonObject = try {
            val first = compare(name, value)
            if (first.changes.isEmpty()) {
                describe(name, value, first, emptyList())
            } else {
                val second = compare(name, value)
                describe(name, value, second, Effect.confirmed(first.changes, second.changes))
            }
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            currentCoroutineContext().ensureActive()
            usual = null
            lab.awaitRecovery(lens.id)
            buildJsonObject {
                put("command", name)
                put("value", value)
                put("honoured", false)
                put("error", ProbeRunner.describe(failure))
            }
        }

        private suspend fun compare(name: String, value: Double): Comparison {
            val before = usual ?: measure(emptyMap()).samples
            val trial = measure(mapOf(name to value))
            // Inutile de comparer si le téléphone ne connaît pas la commande : rien n'a été envoyé.
            val after = if (trial.known) measure(emptyMap()).samples else before
            usual = after
            return Comparison(trial, if (trial.known) Effect.detect(before + after, trial.samples.last()) else emptyList())
        }

        private fun describe(name: String, value: Double, last: Comparison, effect: List<String>): JsonObject {
            val echo = last.trial.echo(name)
            return buildJsonObject {
                put("command", name)
                put("value", value)
                put("offered", last.trial.known)
                put("echo", echo)
                put("effect", Describe.value(effect))
                // Certaines commandes ne sont jamais relues : l'image tranche. Une valeur relue différente est un refus.
                put("honoured", effect.isNotEmpty() && (echo == null || echo == value))
            }
        }

        private suspend fun measure(commands: Map<String, Double>): VideoSamples = lab.withCamera(lens.id) { camera ->
            val tags = VendorTags(camera.info)
            val tap = camera.previewTap(Bench.previewSize(camera.info, VIDEO_WIDTH, VIDEO_RATIO))
            fun CaptureRequest.Builder.apply() = (VIDEO_USECASE + commands).forEach { (name, value) -> tags.trySet(this, name, value) }
            val parameters = camera.request(listOf(tap.surface), CameraDevice.TEMPLATE_RECORD) { apply() }
            val session = camera.session(listOf(OutputConfiguration(tap.surface)), parameters)
            val bench = Bench(camera, session, tap) { apply() }
            bench.converge()
            VideoSamples(List(VIDEO_SAMPLES) { bench.sample() }, commands.keys.all { tags.knows(camera, it) }, tags, bench.last)
        }
    }

    private class Comparison(val trial: VideoSamples, val changes: List<Change>)

    private class VideoSamples(val samples: List<Sample>, val known: Boolean, private val tags: VendorTags, private val result: TotalCaptureResult?) {
        fun echo(name: String) = result?.let { tags.makerEcho(it, name) }
    }

    /**
     * LUT appliquée par le téléphone au viseur, si la commande est annoncée. On envoie une table qui inverse les couleurs ;
     * si l'image change, l'app pourra afficher ses looks sans calcul.
     */
    private suspend fun lut(lens: Lens): JsonObject {
        val side = VendorTags(lab.characteristics(lens.id)).top("control.maxStreamLutSize")?.toInt() ?: 0
        if (side !in 2..LARGEST_LUT) return buildJsonObject { put("side", side) }
        return try {
            lab.withCamera(lens.id) { camera ->
                onBench(camera) { bench, tags ->
                    bench.trial("lut", honoured = { tags.makerEcho(it, "control.previewStreamLutMode") == 1.0 }) {
                        tags.trySet(this, "control.previewStreamLutMode", 1.0)
                        tags.trySet(this, "control.previewStreamLutData", *invertedColors(side))
                    }.toJson()
                }
            }
        } catch (stop: CancellationException) {
            throw stop
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            currentCoroutineContext().ensureActive()
            lab.awaitRecovery(lens.id)
            buildJsonObject {
                put("side", side)
                put("error", ProbeRunner.describe(failure))
            }
        }
    }

    private fun invertedColors(side: Int) = DoubleArray(side * side * side * COLORS) { index ->
        val point = index / COLORS
        val position = when (index % COLORS) {
            0 -> point % side
            1 -> point / side % side
            else -> point / side / side
        }
        1.0 - position / (side - 1.0)
    }

    private companion object {
        const val BUDGET_MS = 240_000L
        const val ECHO_TOLERANCE = 0.001
        const val PHOTO_MS = 15_000L
        const val PREPARE_EXPOSURE = 2.0
        const val VIDEO_WIDTH = 1920
        const val VIDEO_RATIO = 16.0 / 9
        const val VIDEO_SAMPLES = 2
        const val LARGEST_LUT = 65
        const val COLORS = 3
        val STABILIZATION = listOf(1.0, 2.0, 3.0)
        val VIDEO_USECASE = mapOf("control.usecase" to 2.0)
        val EXPOSURE = listOf("exposure", "aemode", "aeregion", "sensitivity", "iso", "hdr", "lowlight")

        /** Tous les traitements en automatique. */
        val PHOTO_RECIPE = mapOf(
            "control.usecase" to 1.0,
            "control.aeMode" to 1.0,
            "control.stillHdrMode" to 2.0,
            "control.multiFrameNrMode" to 1.0,
            "control.highQualitySnapshotMode" to 1.0,
            "control.lowLightShotMode" to 1.0,
            "control.vagueControlMode" to 1.0,
            "control.hybridZoomMode" to 1.0,
        )

        /** Mesures du téléphone qui prouvent que son traitement multi-images s'est déclenché. */
        val ACTIVE = listOf("control.stillHdrState", "control.lowLightShotState")
    }
}

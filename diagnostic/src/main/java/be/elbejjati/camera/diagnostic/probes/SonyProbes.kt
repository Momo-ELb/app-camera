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
import be.elbejjati.camera.diagnostic.camera.FrameTap
import be.elbejjati.camera.diagnostic.camera.ImageMath
import be.elbejjati.camera.diagnostic.camera.JpegMath
import be.elbejjati.camera.diagnostic.camera.LabCamera
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.SonyTags
import be.elbejjati.camera.diagnostic.camera.take
import be.elbejjati.camera.diagnostic.engine.MeasureFiles
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.engine.ProbeRunner
import be.elbejjati.camera.diagnostic.model.CommandState
import be.elbejjati.camera.diagnostic.model.Effect
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.Sample
import be.elbejjati.camera.diagnostic.model.SonyCommand
import be.elbejjati.camera.diagnostic.model.SonyCommands
import be.elbejjati.camera.diagnostic.model.SonyValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Les commandes privées de Sony répondent-elles à une autre app que la sienne ? */
class SonyProbes(private val lab: CameraLab, private val files: MeasureFiles) {

    /** Essaie les 98 commandes une par une. Si l'une fait tomber la caméra, elle est notée et on reprend à la suivante. */
    suspend fun commands(lens: Lens, progress: ProbeProgress): JsonObject {
        val waiting = ArrayDeque(SonyCommands.all)
        val done = LinkedHashMap<String, JsonObject>()
        while (waiting.isNotEmpty()) {
            try {
                lab.withCamera(lens.id) { camera ->
                    onBench(camera) { bench, tags ->
                        while (waiting.isNotEmpty()) {
                            progress.step(done.size, SonyCommands.all.size)
                            val command = waiting.first()
                            done[command.name] = tryCommand(bench, tags, command)
                            waiting.removeFirst()
                        }
                    }
                }
            } catch (stop: CancellationException) {
                throw stop
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                currentCoroutineContext().ensureActive()
                val guilty = waiting.removeFirstOrNull() ?: throw failure
                done[guilty.name] = crashed(failure)
                lab.awaitRecovery(lens.id) ?: throw failure
            }
        }
        return buildJsonObject { put("commands", JsonObject(done)) }
    }

    private fun crashed(failure: Exception) = buildJsonObject {
        put("state", CommandState.REFUSED.name)
        put("crash", ProbeRunner.describe(failure))
    }

    private suspend fun <T> onBench(camera: LabCamera, block: suspend (Bench, SonyTags) -> T): T =
        FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = ImageMath::look).use { tap ->
            val bench = Bench(camera, camera.session(listOf(tap.surface)), tap)
            bench.converge()
            block(bench, SonyTags(camera.info))
        }

    private suspend fun tryCommand(bench: Bench, tags: SonyTags, command: SonyCommand): JsonObject {
        val declared = tags.isDeclared(command)
        val values = command.trials.mapNotNull(tags::resolve)
        val usual = bench.last?.let { tags.echo(it, command.name) }
        val trials = values.map { tryValue(bench, tags, command, it, usual) }
        val state = SonyCommands.stateOf(
            declared = declared,
            tested = trials.isNotEmpty(),
            accepted = trials.any { it.accepted },
            echoed = trials.any { it.echoed },
            changed = trials.any { it.effect.isNotEmpty() },
        )
        return buildJsonObject {
            put("state", state.name)
            put("declared", declared)
            put("usual", usual)
            put("trials", JsonArray(trials.map { it.toJson() }))
        }
    }

    private class CommandTrial(val value: String, val accepted: Boolean, val echo: String?, val echoed: Boolean, val effect: List<String>, val error: String?) {
        fun toJson() = buildJsonObject {
            put("value", value)
            put("accepted", accepted)
            put("echo", echo)
            put("effect", Describe.value(effect))
            put("error", error)
        }
    }

    private suspend fun tryValue(bench: Bench, tags: SonyTags, command: SonyCommand, values: List<Double>, usual: String?): CommandTrial {
        val asked = tags.echoOf(command, values)
        var echo: String? = null
        return try {
            val trial = bench.trial(command.name, settle(command), honoured = { result ->
                echo = tags.echo(result, command.name)
                echo == asked
            }) {
                command.companions.forEach { (name, companion) -> tags.set(this, name, companion.values) }
                tags.set(this, command.name, values)
            }
            // Une réponse déjà identique avant l'essai ne prouve rien.
            CommandTrial(asked, accepted = true, echo, echoed = trial.honoured && asked != usual, trial.effect, error = null)
        } catch (refused: IllegalArgumentException) {
            CommandTrial(asked, accepted = false, echo, echoed = false, emptyList(), ProbeRunner.describe(refused))
        } catch (refused: UnsupportedOperationException) {
            CommandTrial(asked, accepted = false, echo, echoed = false, emptyList(), ProbeRunner.describe(refused))
        }
    }

    /** Ce qui touche à l'exposition met plus longtemps à se voir. */
    private fun settle(command: SonyCommand) =
        if (EXPOSURE.any { it in command.name.lowercase() }) Bench.SETTLE_EXPOSURE else Bench.SETTLE

    /**
     * La recette complète d'une photo de l'app de Sony : HDR, réduction de bruit multi-images et nuit en automatique. On la
     * compare à deux photos ordinaires, qui donnent la variation normale d'une photo à l'autre.
     */
    suspend fun photo(lens: Lens): JsonObject = lab.withCamera(lens.id) { camera ->
        val tags = SonyTags(camera.info)
        val plain = List(2) { takePhoto(camera, tags, recipe = false) }
        val sony = takePhoto(camera, tags, recipe = true)
        files.save("compare-${lens.id}-android${MeasureFiles.PHOTO}", JpegMath.crop(plain.last().jpeg))
        files.save("compare-${lens.id}-sony${MeasureFiles.PHOTO}", JpegMath.crop(sony.jpeg))
        val effect = Effect.detect(plain.map { it.sample }, sony.sample)
        buildJsonObject {
            put("active", ACTIVE.any { (name, value) -> tags.echo(sony.result, name) == value })
            put("visible", effect.isNotEmpty())
            put("effect", Describe.value(effect))
            put("android", plain.last().sample.toJson())
            put("sony", sony.sample.toJson())
            put("androidMs", plain.last().delayMs)
            put("sonyMs", sony.delayMs)
            put("androidResult", Describe.result(plain.last().result, only = SonyCommands.PREFIX))
            put("sonyResult", Describe.result(sony.result, only = SonyCommands.PREFIX))
        }
    }

    private class Taken(val jpeg: ByteArray, val result: TotalCaptureResult, val delayMs: Long) {
        val sample: Sample = JpegMath.sample(jpeg)
    }

    private suspend fun takePhoto(camera: LabCamera, tags: SonyTags, recipe: Boolean): Taken {
        val size = Outputs.largest(camera.info, ImageFormat.JPEG) ?: throw CameraFailure("photo", "aucun JPEG")
        val preview = FrameTap(ImageFormat.YUV_420_888, Bench.previewSize(camera.info), lab.frameHandler, measure = ImageMath::look)
        val photo = FrameTap(ImageFormat.JPEG, size, lab.frameHandler, measure = ImageMath::compressed)
        preview.use {
            photo.use {
                fun CaptureRequest.Builder.apply() {
                    if (recipe) PHOTO_RECIPE.forEach { (name, value) -> tags.trySet(this, name, value) }
                }
                val parameters = camera.request(emptyList()) { apply() }
                val outputs = listOf(OutputConfiguration(preview.surface), OutputConfiguration(photo.surface))
                val session = camera.session(outputs, parameters.takeIf { recipe })
                Bench(camera, session, preview) { apply() }.converge()
                if (recipe) {
                    session.capture(camera.request(listOf(preview.surface)) {
                        apply()
                        tags.trySet(this, "control.snapshotPrepare", PREPARE_EXPOSURE)
                    })
                }
                val start = SystemClock.elapsedRealtime()
                val shot = session.capture(camera.request(listOf(photo.surface), CameraDevice.TEMPLATE_STILL_CAPTURE) {
                    apply()
                    if (recipe) tags.trySet(this, "request.shutterTimestamp", SystemClock.elapsedRealtimeNanos().toDouble())
                }, PHOTO_MS)
                val jpeg = photo.frames.take(1, PHOTO_MS).firstOrNull()?.value ?: throw CameraFailure("photo", shot.failure ?: "aucune image")
                return Taken(jpeg, shot.result ?: throw CameraFailure("photo", "sans résultat"), SystemClock.elapsedRealtime() - start)
            }
        }
    }

    /** Une commande inconnue du téléphone est laissée de côté : la recette continue sans elle. */
    private fun SonyTags.trySet(builder: CaptureRequest.Builder, name: String, value: Double) {
        try {
            set(builder, name, listOf(value))
        } catch (_: IllegalArgumentException) {
            return
        }
    }

    /** Vidéo : stabilisation renforcée et Dynamic range Wide, avec la session préparée comme le fait l'app de Sony. */
    suspend fun video(lens: Lens): JsonObject {
        val stabilization = SONY_STABILIZATION.map { mode -> videoTrial(lens, "control.videoStabilizationMode", mode) }
        val wide = videoTrial(lens, "control.videoMultiFrameHdrMode", 1.0)
        val lut = lut(lens)
        return buildJsonObject {
            put("stabilization", JsonArray(stabilization.map { it.json }))
            put("wide", wide.changed)
            put("wideTrial", wide.json)
            put("lut", lut)
        }
    }

    private class VideoTrial(val changed: Boolean, val json: JsonObject)

    private suspend fun videoTrial(lens: Lens, name: String, value: Double): VideoTrial = try {
        val usual = videoSamples(lens, emptyMap(), REFERENCE_SAMPLES)
        val trial = videoSamples(lens, mapOf("control.usecase" to USECASE_VIDEO, name to value), count = 1)
        val effect = Effect.detect(usual.samples, trial.samples.single())
        val echo = trial.echo(name)
        VideoTrial(effect.isNotEmpty(), buildJsonObject {
            put("command", name)
            put("value", value)
            put("echo", echo)
            put("effect", Describe.value(effect))
            put("honoured", effect.isNotEmpty() && echo == value.toInt().toString())
        })
    } catch (stop: CancellationException) {
        throw stop
    } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
        currentCoroutineContext().ensureActive()
        lab.awaitRecovery(lens.id)
        VideoTrial(changed = false, buildJsonObject {
            put("command", name)
            put("value", value)
            put("honoured", false)
            put("error", ProbeRunner.describe(failure))
        })
    }

    private class VideoSamples(val samples: List<Sample>, private val tags: SonyTags, private val result: TotalCaptureResult?) {
        fun echo(name: String) = result?.let { tags.echo(it, name) }
    }

    private suspend fun videoSamples(lens: Lens, commands: Map<String, Double>, count: Int): VideoSamples = lab.withCamera(lens.id) { camera ->
        val tags = SonyTags(camera.info)
        val size = Bench.previewSize(camera.info, VIDEO_WIDTH, VIDEO_RATIO)
        FrameTap(ImageFormat.YUV_420_888, size, lab.frameHandler, measure = ImageMath::look).use { tap ->
            fun CaptureRequest.Builder.apply() = commands.forEach { (name, value) -> tags.trySet(this, name, value) }
            val parameters = camera.request(listOf(tap.surface), CameraDevice.TEMPLATE_RECORD) { apply() }
            val session = camera.session(listOf(OutputConfiguration(tap.surface)), parameters.takeIf { commands.isNotEmpty() })
            val bench = Bench(camera, session, tap) { apply() }
            bench.converge()
            VideoSamples(List(count) { bench.sample() }, tags, bench.last)
        }
    }

    /**
     * LUT appliquée par le téléphone au viseur : Sony déclare la commande sans jamais s'en servir. On envoie une table qui
     * inverse les couleurs ; si l'image change, l'app pourra afficher ses looks sans calcul.
     */
    private suspend fun lut(lens: Lens): JsonObject {
        val declared = SonyTags(lab.characteristics(lens.id)).resolve(SonyValue.TopOf("control.maxStreamLutSize"))
        val side = declared?.firstOrNull()?.toInt() ?: 0
        if (side !in 2..LARGEST_LUT) return buildJsonObject { put("side", side) }
        val table = List(side * side * side * COLORS) { index ->
            val point = index / COLORS
            val position = when (index % COLORS) {
                0 -> point % side
                1 -> point / side % side
                else -> point / side / side
            }
            1.0 - position / (side - 1.0)
        }
        return try {
            lab.withCamera(lens.id) { camera ->
                onBench(camera) { bench, tags ->
                    bench.trial("lut", honoured = { tags.echo(it, "control.previewStreamLutMode") == "1" }) {
                        tags.set(this, "control.previewStreamLutMode", listOf(1.0))
                        tags.set(this, "control.previewStreamLutData", table)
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

    private companion object {
        const val PHOTO_MS = 15_000L
        const val PREPARE_EXPOSURE = 2.0
        const val USECASE_VIDEO = 2.0
        const val VIDEO_WIDTH = 1920
        const val VIDEO_RATIO = 16.0 / 9
        const val REFERENCE_SAMPLES = 3
        const val LARGEST_LUT = 65
        const val COLORS = 3
        val SONY_STABILIZATION = listOf(1.0, 2.0, 3.0)
        val EXPOSURE = listOf("exposure", "aemode", "aeregion", "sensitivity", "hdr", "lowlight")

        /** Valeurs que l'app de Sony envoie en mode Photo automatique. */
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
        val ACTIVE = listOf("control.stillHdrState" to "1", "control.lowLightShotState" to "1")
    }
}

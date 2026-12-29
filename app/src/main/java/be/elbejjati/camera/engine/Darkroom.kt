package be.elbejjati.camera.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Journal
import be.elbejjati.camera.model.Palette
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Roll
import be.elbejjati.camera.model.RollSheet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.pow
import kotlin.math.roundToInt

/** L'app n'a pas pu finir sa photo : mémoire pleine, ou images inutilisables. */
class ProcessingFailure(detail: String, cause: Throwable) : Exception(detail, cause)

/**
 * La chambre noire du mode Auto : elle assemble une rafale, puis en tire la photo. Chaque étape a son fil. Les images
 * retournent donc à la caméra le plus vite possible, et les photos à développer attendent leur tour sans bloquer le déclencheur.
 */
class Darkroom(private val fusion: Fusion, private val exif: ExifWriter, private val journal: Journal) : Reprinter {
    private val assembling = thread("assemble", Process.THREAD_PRIORITY_DISPLAY)
    private val developing = thread("develop", Process.THREAD_PRIORITY_DEFAULT)

    /** Refaire une photo n'attend pas celles qui viennent d'être prises. */
    private val reprinting = thread("reprint", Process.THREAD_PRIORITY_DISPLAY)

    // Le moteur C++ répartit le travail entre les cœurs : ses fils prennent la priorité de celui-ci.
    private fun thread(name: String, priority: Int): CoroutineDispatcher = Handler(HandlerThread(name, priority).apply { start() }.looper).asCoroutineDispatcher(name)

    /**
     * @param sheet ce qu'on sait déjà de la photo. Ses couleurs et sa pose viendront de l'image de référence.
     * @param keep garder de quoi changer son rendu plus tard.
     * @throws ProcessingFailure si elle ne peut pas être finie.
     */
    suspend fun photo(burst: RawBurst, sheet: RollSheet, keep: Boolean, onStep: (Step) -> Unit): Taken {
        val readings = burst.frames.map { it.reading }
        val images = burst.frames.size
        val watch = Stopwatch()
        val (before, negative) = burst.use {
            withContext(assembling) {
                val before = watch.lap("show") { guarded { glimpse(burst, sheet) } }
                onStep(Step.Glimpse(before, images))
                before to watch.lap("merge") { guarded { following(onStep) { assemble(burst, it) } } }
            }
        }
        return negative.use {
            withContext(developing) {
                val reading = readings[negative.reference]
                val known = sheet.copy(
                    colors = colors(reading, burst).toList(),
                    images = images,
                    info = sheet.info.copy(exposureNs = reading.exposureNs, iso = reading.iso, aperture = reading.aperture, focalMm = reading.focalMm),
                )
                val jpeg = watch.lap("develop") { guarded { negative.print(known, known.recipe) } }
                val roll = if (keep) watch.lap("keep") { guarded { Roll(told(known, burst, negative, ""), before.jpeg(BEFORE_QUALITY), negative.pack()) } } else null
                val making = story(burst, negative, known, watch.toString())
                journal.note("Photo $making")
                Taken(exif.insert(jpeg, known.info.copy(making = making + tint(reading))), known.info.millis, roll)
            }
        }
    }

    /** Ce que la photo refaite dira d'elle-même : la même chose, sans les durées. */
    private fun told(sheet: RollSheet, burst: RawBurst, negative: Fusion.Negative, times: String) =
        sheet.copy(info = sheet.info.copy(making = story(burst, negative, sheet, times)))

    override suspend fun open(roll: Roll): Reprint = withContext(reprinting) {
        try {
            Reopened(roll.sheet, guarded { fusion.unpack(roll.negative) })
        } catch (failed: ProcessingFailure) {
            throw failed.toFailure()
        }
    }

    private inner class Reopened(private val sheet: RollSheet, private val negative: Fusion.Negative) : Reprint {
        override suspend fun proof(recipe: Recipe, side: Int): Bitmap = printing {
            val width = side.coerceAtMost(sheet.size.width)
            createBitmap(width, (width / sheet.size.ratio).roundToInt()).also { negative.develop(sheet, recipe, it) }.upright(sheet.info.rotation)
        }

        override suspend fun photo(recipe: Recipe): Taken = printing {
            val jpeg = negative.print(sheet, recipe)
            val making = sheet.info.making?.let { "$it, again $recipe" }
            Taken(exif.insert(jpeg, sheet.info.copy(making = making)), sheet.info.millis)
        }

        private suspend fun <T> printing(work: () -> T): T = withContext(reprinting) {
            try {
                guarded(work)
            } catch (failed: ProcessingFailure) {
                throw failed.toFailure()
            }
        }

        // Sur le fil des aperçus, après le dernier : l'un ne ferme pas ce que l'autre lit.
        override fun close() = reprinting.dispatch(EmptyCoroutineContext) { negative.close() }
    }

    private fun ProcessingFailure.toFailure() = CameraFailure(Trouble.FAILED, message.orEmpty(), this)

    /** Note la durée de chaque étape. */
    private class Stopwatch {
        private val began = SystemClock.elapsedRealtime()
        private val laps = LinkedHashMap<String, Long>()

        inline fun <T> lap(name: String, work: () -> T): T {
            val start = SystemClock.elapsedRealtime()
            return work().also { laps[name] = SystemClock.elapsedRealtime() - start }
        }

        /** Ce qui n'est à personne, c'est l'attente derrière les photos d'avant. */
        override fun toString() = (laps + ("wait" to SystemClock.elapsedRealtime() - began - laps.values.sum())).entries.joinToString(" ") { "${it.key} ${it.value}" }
    }

    /**
     * Comment la photo a été faite, pour comprendre un défaut sans avoir le téléphone en main : les images, la mise au point en dioptries, le
     * bruit mesuré, le cadre, et les durées en millisecondes.
     */
    private fun story(burst: RawBurst, negative: Fusion.Negative, sheet: RollSheet, times: String): String {
        val brief = burst.frames.count { it.reading.brief }
        val shown = burst.frames[negative.reference].reading
        val frame = sheet.frame
        return "Auto %d+%d images%s%s, reference %d, %s %.1f, limit %.1f, noise %.1e %.1e x%.1f, lens %s x%.2f, frame %.3f %.3f %.3f %.3f %.3f, seen %.2f, %s %s".format(
            Locale.ROOT, burst.frames.size - brief, brief, if (burst.lit) ", flash" else "", if (burst.developed) ", developed" else "", negative.reference, shown.sharpness, shown.distance ?: 0f, negative.limit,
            negative.noise.shot, negative.noise.read, negative.corners, burst.aim.lens, burst.aim.zoom, frame.scale, frame.x, frame.y, frame.bend, frame.curl, sheet.seen ?: -1f,
            sheet.recipe.hdr, sheet.recipe.rendering,
        ) + if (times.isEmpty()) "" else ", ms gather ${burst.gatheredMs} $times"
    }

    /** Les couleurs que le téléphone annonce avec l'image : de quoi refaire le calcul sans lui. */
    private fun tint(reading: Reading) = reading.colors?.joinToString(" ", prefix = ", colors ") { "%.3f".format(Locale.ROOT, it) }.orEmpty()

    /** L'image de l'appui, seule : l'écran la montre pendant que la photo se fait. */
    private fun glimpse(burst: RawBurst, sheet: RollSheet): Bitmap {
        val frame = burst.nearest.first()
        val image = createBitmap(GLIMPSE, (GLIMPSE / sheet.size.ratio).roundToInt())
        val shot = RawShot(frame.image.value, frame.amount, preference = 1f, burst.tones(frame))
        fusion.glimpse(shot, burst.sensor, noise(frame.reading.iso ?: BASE_ISO), sheet.copy(colors = colors(frame.reading, burst).toList()), image)
        return image.upright(sheet.info.rotation)
    }

    private fun assemble(burst: RawBurst, progress: ByteBuffer): Fusion.Negative {
        val shots = burst.frames.map { frame ->
            RawShot(frame.image.value, frame.amount, if (frame.reading.brief) 0f else preference(burst.nearest.indexOf(frame)), burst.tones(frame))
        }
        val pressed = burst.nearest.first().reading
        return fusion.assemble(shots, burst.sensor, noise(pressed.iso ?: BASE_ISO), colors(pressed, burst), progress)
    }

    private fun RawBurst.tones(frame: RawFrame) = frame.reading.tones.takeIf { developed }

    /** Dit où en est l'assemblage, qui ne s'arrête pas pour le dire lui-même. */
    private suspend fun <T> following(onStep: (Step) -> Unit, work: (ByteBuffer) -> T): T = coroutineScope {
        val done = ByteBuffer.allocateDirect(Int.SIZE_BYTES).order(ByteOrder.nativeOrder())
        val follower = launch(Dispatchers.Default) {
            var told = 0
            while (true) {
                done.getInt(0).takeIf { it > told }?.let {
                    told = it
                    onStep(Step.Merged(it))
                }
                delay(FOLLOW_MS)
            }
        }
        try {
            work(done).also { onStep(Step.Merged(done.getInt(0))) }
        } finally {
            follower.cancel()
        }
    }

    private fun colors(reading: Reading, burst: RawBurst): FloatArray {
        val announced = reading.colors ?: return NEUTRAL
        val better = burst.sensor.palette?.improve(announced) ?: announced
        return if (burst.developed) Palette.instead(announced, better) else better
    }

    private fun Fusion.Negative.print(sheet: RollSheet, recipe: Recipe): ByteArray {
        val bitmap = sheet.size.run { createBitmap(width, height) }
        try {
            develop(sheet, recipe, bitmap)
            return bitmap.jpeg(QUALITY)
        } finally {
            bitmap.recycle()
        }
    }

    private fun Bitmap.jpeg(quality: Int): ByteArray = ByteArrayOutputStream(USUAL_BYTES).also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** Le capteur est couché dans le téléphone. @param rotation degrés dans le sens des aiguilles d'une montre. */
    private fun Bitmap.upright(rotation: Int): Bitmap =
        if (rotation == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(rotation.toFloat()) }, false)

    private inline fun <T> guarded(work: () -> T): T = try {
        work()
    } catch (short: OutOfMemoryError) {
        throw ProcessingFailure("mémoire pleine", short)
    } catch (wrong: IllegalArgumentException) {
        throw ProcessingFailure("rafale inutilisable", wrong)
    }

    private companion object {
        const val QUALITY = 95
        const val BEFORE_QUALITY = 90
        const val USUAL_BYTES = 6_000_000
        const val BASE_ISO = 100

        /** Largeur de l'image seule : celle du viseur. */
        const val GLIMPSE = 1440
        const val FOLLOW_MS = 24L

        /** Les couleurs de l'image, telles quelles. */
        val NEUTRAL = floatArrayOf(1f, 1f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /**
         * Le viseur montre une image vieille d'un dixième de seconde : les trois plus proches conviennent aussi bien à l'instant de
         * l'appui, et la plus nette l'emporte.
         */
        fun preference(rank: Int): Float = if (rank < 3) 1f else if (rank < 5) 0.8f else 0f

        /**
         * Bruit de départ, d'après les images du Xperia : il grandit avec l'ISO. Chaque rafale mesure ensuite le sien ; celui-ci ne
         * sert que pour une image seule.
         */
        fun noise(iso: Int) = RawNoise(shot = 1.15e-6f * iso, read = 1e-7f + 1.2e-6f * (iso / 1000f).pow(2))
    }
}

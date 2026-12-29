package be.elbejjati.camera.engine

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Pixels
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.ShotInfo
import be.elbejjati.camera.model.ViewFrame
import be.elbejjati.camera.model.ViewPart
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.pow

/**
 * La chambre noire du mode Auto : elle assemble une rafale d'images RAW, puis en tire la photo. Chaque étape a son fil. Les images
 * retournent donc à la caméra le plus vite possible, et les photos à développer attendent leur tour sans bloquer le déclencheur.
 */
class Darkroom(private val fusion: Fusion, private val exif: ExifWriter) {
    private val assembling = thread("assemble", Process.THREAD_PRIORITY_DISPLAY)
    private val developing = thread("develop", Process.THREAD_PRIORITY_DEFAULT)

    // Le moteur C++ répartit le travail entre les cœurs : ses fils prennent la priorité de celui-ci.
    private fun thread(name: String, priority: Int) = Handler(HandlerThread(name, priority).apply { start() }.looper).asCoroutineDispatcher(name)

    /**
     * @param frame où lire dans les images ce que montrait le viseur, et @param part ce qu'en garde le format de la photo.
     * @param size taille de la photo : celle que promet la caméra, même au zoom.
     * @param info ce qu'on sait de la photo, à part sa pose et sa taille.
     */
    suspend fun photo(burst: RawBurst, recipe: Recipe, frame: ViewFrame, part: ViewPart, size: Pixels, info: ShotInfo): ByteArray {
        val frames = burst.frames.map { it.reading }
        val negative = burst.use { withContext(assembling) { guarded { assemble(it) } } }
        return negative.use {
            withContext(developing) {
                val reading = frames[negative.reference]
                val jpeg = guarded { print(size) { negative.develop(reading.colors ?: NEUTRAL, recipe.hdr, recipe.rendering, frame, part, it) } }
                exif.insert(jpeg, info.copy(width = size.width, height = size.height, exposureNs = reading.exposureNs, iso = reading.iso, aperture = reading.aperture, focalMm = reading.focalMm))
            }
        }
    }

    private fun assemble(burst: RawBurst): Fusion.Negative {
        val usual = burst.frames.filter { !it.reading.brief }
        val shots = burst.frames.map { frame ->
            val plane = frame.image.value.planes[0]
            RawShot(plane.buffer, plane.rowStride, frame.amount, if (frame.reading.brief) 0f else preference(usual.lastIndex - usual.indexOf(frame)))
        }
        val last = usual.last().reading
        return fusion.assemble(shots, burst.sensor, noise(last.iso ?: BASE_ISO), last.colors ?: NEUTRAL)
    }

    private inline fun print(size: Pixels, develop: (Bitmap) -> Unit): ByteArray {
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            develop(bitmap)
            return ByteArrayOutputStream(USUAL_BYTES).also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** Une photo impossible à finir se dit comme une panne de la caméra : l'utilisateur sait qu'il faut la refaire. */
    private inline fun <T> guarded(work: () -> T): T = try {
        work()
    } catch (short: OutOfMemoryError) {
        throw CameraFailure(Trouble.FAILED, "mémoire pleine", short)
    } catch (wrong: IllegalArgumentException) {
        throw CameraFailure(Trouble.FAILED, "rafale inutilisable", wrong)
    }

    private companion object {
        const val QUALITY = 95
        const val USUAL_BYTES = 6_000_000
        const val BASE_ISO = 100

        /** Sans mesure des couleurs, l'image du capteur telle quelle vaut mieux que rien. */
        val NEUTRAL = floatArrayOf(1f, 1f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /**
         * Le viseur montre une image vieille d'un dixième de seconde : les trois dernières conviennent aussi bien à l'instant de
         * l'appui, et la plus nette l'emporte.
         */
        fun preference(age: Int): Float = if (age < 3) 1f else if (age < 5) 0.8f else 0f

        /**
         * Bruit de départ, d'après les images du Xperia : il grandit avec l'ISO. Chaque rafale mesure ensuite le sien ; celui-ci ne
         * sert que pour une image seule.
         */
        fun noise(iso: Int) = RawNoise(shot = 1.15e-6f * iso, read = 1e-7f + 1.2e-6f * (iso / 1000f).pow(2))
    }
}

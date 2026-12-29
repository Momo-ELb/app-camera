package be.elbejjati.camera.engine

import android.graphics.Bitmap
import android.media.Image
import be.elbejjati.camera.model.Glance
import be.elbejjati.camera.model.RawSensor
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.RollSheet
import be.elbejjati.camera.model.ToneCurve
import be.elbejjati.camera.model.ViewFrame
import java.nio.ByteBuffer

/**
 * Une image à assembler : RAW, ou déjà développée par le téléphone. La première a un plan, la seconde trois.
 *
 * @param exposure lumière enregistrée, dans une unité commune à la rafale.
 * @param preference chance de servir de référence : 0 pour jamais, 1 pour l'instant de l'appui.
 * @param tones courbe de tons d'une image développée, ou null pour une image RAW.
 */
class RawShot(image: Image, val exposure: Float, val preference: Float, tones: ToneCurve?) {
    val planes: List<ByteBuffer> = image.planes.map { it.buffer }

    /** De quoi retrouver la lumière d'une image développée. */
    val undone: FloatArray = tones?.undone ?: FloatArray(0)

    /** Octets d'une ligne à la suivante, puis la même chose pour les couleurs, et d'une couleur à la suivante. */
    val strides: List<Int> = image.planes.run { listOf(first().rowStride, last().rowStride, last().pixelStride) }
}

/** Bruit attendu d'une image : variance = shot × lumière + read, en part du blanc. */
class RawNoise(val shot: Float, val read: Float)

/** Le moteur d'assemblage, écrit en C++ dans `src/main/cpp`. */
class Fusion {
    /**
     * Aligne et assemble une rafale. Les images peuvent être rendues à la caméra dès que la fonction rend la main.
     *
     * @param colors gains du rouge, du vert et du bleu, puis la matrice vers le sRGB, ligne par ligne. Une image développée les a déjà.
     * @param progress quatre octets où lire, pendant ce temps, le nombre d'images déjà assemblées.
     */
    fun assemble(shots: List<RawShot>, sensor: RawSensor, noise: RawNoise, colors: FloatArray, progress: ByteBuffer? = null): Negative {
        val address = assemble(
            planes = shots.flatMap { it.planes }.toTypedArray(),
            strides = shots.flatMap { it.strides }.toIntArray(),
            exposures = FloatArray(shots.size) { shots[it].exposure },
            preferences = FloatArray(shots.size) { shots[it].preference },
            sensor = sensor.numbers(),
            levels = sensor.levels(noise),
            colors = colors,
            undone = FloatArray(shots.sumOf { it.undone.size }).also { all -> shots.fold(0) { at, shot -> (at + shot.undone.size).also { shot.undone.copyInto(all, at) } } },
            progress = progress,
        )
        return Negative(address)
    }

    /** Montre une image seule, telle que le capteur l'a vue, à la taille de [into]. Bien plus rapide qu'une photo. */
    fun glimpse(shot: RawShot, sensor: RawSensor, noise: RawNoise, sheet: RollSheet, into: Bitmap) =
        glimpse(shot.planes.toTypedArray(), shot.strides.toIntArray(), sensor.numbers(), sensor.levels(noise), sheet.colors.toFloatArray(), shot.undone, sheet.seen ?: UNKNOWN, sheet.view(), into)

    /** Retrouve une rafale assemblée d'après ses octets. @throws IllegalArgumentException s'ils sont abîmés. */
    fun unpack(bytes: ByteArray): Negative = Negative(unpackAll(bytes))

    private fun RawSensor.levels(noise: RawNoise) = floatArrayOf(black, white, noise.shot, noise.read)

    private fun RollSheet.view() = frame.toArray() + floatArrayOf(part.width, part.height)

    private fun RawSensor.numbers() = intArrayOf(size.width, size.height, *mosaic.toIntArray())

    /**
     * Cherche dans une image RAW ce que montrait le viseur au même instant.
     *
     * @return le cadre trouvé, et la part de l'image sur laquelle il s'appuie.
     */
    fun survey(raw: Image, sensor: RawSensor, view: Glance, guess: ViewFrame): Pair<ViewFrame, Float> {
        val plane = raw.planes[0]
        val found = survey(plane.buffer, plane.rowStride, sensor.numbers(), sensor.levels(RawNoise(0f, 0f)), view.light, view.width, view.height, guess.toArray())
        return ViewFrame.of(found) to found.last()
    }

    /** Une rafale assemblée. Elle occupe de la mémoire que Kotlin ne voit pas : il faut la fermer. */
    inner class Negative internal constructor(private var address: Long) : AutoCloseable {
        private val facts = describe(address)

        /** Rang de l'image de référence dans la rafale. */
        val reference: Int get() = facts[0].toInt()

        /** Lumière la plus forte que la rafale sait mesurer, le blanc de la référence valant 1. */
        val limit: Float get() = facts[1]

        /** Bruit d'une image, tel que la rafale l'a mesuré, et sa hausse dans les coins. */
        val noise: RawNoise get() = RawNoise(facts[2], facts[3])
        val corners: Float get() = facts[4]

        /** Tire une photo de la taille de [into], avec ce rendu. */
        fun develop(sheet: RollSheet, recipe: Recipe, into: Bitmap) =
            develop(open(), sheet.colors.toFloatArray(), recipe.hdr.ordinal, recipe.rendering.ordinal, sheet.seen ?: UNKNOWN, sheet.view(), into)

        /** Les octets à garder pour la développer plus tard. */
        fun pack(): ByteArray = pack(open())

        private fun open(): Long = address.also { check(it != 0L) { "Négatif déjà fermé" } }

        override fun close() {
            if (address != 0L) close(address)
            address = 0
        }
    }

    @Suppress("LongParameterList")
    private external fun assemble(planes: Array<ByteBuffer>, strides: IntArray, exposures: FloatArray, preferences: FloatArray, sensor: IntArray, levels: FloatArray, colors: FloatArray, undone: FloatArray, progress: ByteBuffer?): Long

    @Suppress("LongParameterList")
    private external fun glimpse(planes: Array<ByteBuffer>, strides: IntArray, sensor: IntArray, levels: FloatArray, colors: FloatArray, undone: FloatArray, seen: Float, view: FloatArray, bitmap: Bitmap)
    private external fun describe(negative: Long): FloatArray

    @Suppress("LongParameterList")
    private external fun develop(negative: Long, colors: FloatArray, hdr: Int, look: Int, seen: Float, view: FloatArray, bitmap: Bitmap)

    @Suppress("LongParameterList")
    private external fun survey(image: ByteBuffer, stride: Int, sensor: IntArray, levels: FloatArray, view: ByteArray, width: Int, height: Int, guess: FloatArray): FloatArray
    private external fun pack(negative: Long): ByteArray
    private external fun unpackAll(bytes: ByteArray): Long
    private external fun close(negative: Long)

    private companion object {
        const val UNKNOWN = -1f

        init {
            System.loadLibrary("camera_fusion")
        }
    }
}

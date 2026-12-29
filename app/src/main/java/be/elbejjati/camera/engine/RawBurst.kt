package be.elbejjati.camera.engine

import android.media.Image
import be.elbejjati.camera.model.RawSensor
import kotlin.math.abs

/** Une image pour une photo, et ce que la caméra en dit. */
class RawFrame(val image: Lent<Image>, val reading: Reading, val amount: Float)

/** Une image RAW prise au même instant qu'une image du viseur, à rendre après s'en être servi. */
class Sighted(val image: Lent<Image>, val sensor: RawSensor, val lens: String, val zoom: Float)

/** L'objectif actif, et l'agrandissement par rapport à son champ entier. */
data class LensAim(val lens: String, val zoom: Float)

/**
 * Tout ce qu'il faut pour faire une photo sans la caméra : elle peut continuer, ou se fermer.
 *
 * @param frames de la plus ancienne à la plus récente, puis les poses courtes.
 * @param sensor celui de l'objectif actif. @param gatheredMs temps passé à réunir ces images depuis l'appui.
 * @param developed le téléphone les a développées : elles ont déjà leurs couleurs, et le cadrage du viseur.
 * @param seen clarté que le téléphone donne à l'image de l'éclair, de 0 à 1, pour une photo au flash.
 * @param instant celui de l'image que montrait le viseur à l'appui.
 */
class RawBurst(
    val frames: List<RawFrame>,
    val sensor: RawSensor,
    val aim: LensAim,
    val gatheredMs: Long,
    val developed: Boolean,
    private val streams: AutoCloseable,
    val seen: Float? = null,
    private val instant: Long? = null,
) : AutoCloseable {
    /** Les images à la pose normale, de la plus proche de l'appui à la plus lointaine. */
    val nearest: List<RawFrame> = frames.filter { !it.reading.brief }.let { usual ->
        val pressed = instant ?: usual.lastOrNull()?.image?.value?.timestamp ?: 0
        usual.sortedBy { abs(it.image.value.timestamp - pressed) }
    }

    /** Éclairée par le flash. */
    val lit: Boolean get() = frames.first().reading.lit

    override fun close() {
        frames.forEach { it.image.release() }
        // Le lecteur se ferme après ses images : dans l'autre ordre, elles disparaîtraient pendant qu'on les lit.
        streams.close()
    }
}

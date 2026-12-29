package be.elbejjati.camera.engine

import android.media.Image
import be.elbejjati.camera.model.RawCrop
import be.elbejjati.camera.model.RawSensor

/** Une image RAW et ce que la caméra en dit. */
class RawFrame(val image: Lent<Image>, val reading: Reading, val amount: Float)

/**
 * Tout ce qu'il faut pour faire une photo sans la caméra : elle peut continuer, ou se fermer.
 *
 * @param frames de la plus ancienne à la plus récente, puis les poses courtes.
 * @param sensor celui de l'objectif actif. @param crop partie de l'image que montrait le viseur.
 */
class RawBurst(val frames: List<RawFrame>, val sensor: RawSensor, val crop: RawCrop, private val streams: AutoCloseable) : AutoCloseable {
    override fun close() {
        frames.forEach { it.image.release() }
        // Le lecteur se ferme après ses images : dans l'autre ordre, elles disparaîtraient pendant qu'on les lit.
        streams.close()
    }
}

package be.elbejjati.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import be.elbejjati.camera.data.LastPhoto
import be.elbejjati.camera.model.PhotoFacts
import be.elbejjati.camera.model.Recipe

/**
 * Une photo demandée, et pas encore enregistrée.
 *
 * @param shot l'image est prise.
 * @param glimpse une seule image, sans traitement : elle montre déjà la photo.
 * @param images nombre d'images à assembler, ou 0 tant qu'on ne le sait pas. @param merged celles qui le sont déjà.
 */
data class Making(val id: Int, val shot: Boolean = false, val glimpse: Bitmap? = null, val images: Int = 0, val merged: Int = 0) {
    /** Chemin parcouru, de 0 à 1. Le développement qui suit l'assemblage prend plus de temps que lui. */
    val part: Float get() = if (images == 0) BEGUN else if (merged < images) BEGUN + (HALFWAY - BEGUN) * merged / images else NEARLY

    private companion object {
        const val BEGUN = 0.06f
        const val HALFWAY = 0.4f
        const val NEARLY = 0.94f
    }
}

/**
 * La photo ouverte à la place du viseur.
 *
 * @param uri sa place dans la galerie, ou null tant qu'elle se fait. @param making son numéro dans la file, dans ce cas.
 * @param recipe son rendu, ou null quand il ne se change pas ou plus.
 * @param loaded tout ce qu'on peut savoir d'elle est là.
 * @param before une seule image, sans traitement. @param shows ce que montre l'écran en ce moment.
 * @param previous la photo prise avant elle.
 */
data class Review(
    val uri: Uri? = null,
    val making: Int? = null,
    val image: Bitmap? = null,
    val facts: PhotoFacts = PhotoFacts(),
    val recipe: Recipe? = null,
    val loaded: Boolean = false,
    val before: Bitmap? = null,
    val shows: Shows = Shows.PHOTO,
    val previous: LastPhoto? = null,
) {
    enum class Shows { PHOTO, BEFORE }

    val shown: Bitmap? get() = before.takeIf { shows == Shows.BEFORE } ?: image
}

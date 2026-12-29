package be.elbejjati.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.model.PhotoFacts
import be.elbejjati.camera.model.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/** @param storage endroit où la photo est vraiment allée : la carte peut être pleine, ou retirée. */
data class Saved(val uri: Uri, val storage: Storage)

/** Une photo en petit : la dernière prise, ou la précédente. */
data class LastPhoto(val uri: Uri, val image: Bitmap?)

/** Une photo ouverte à la taille de l'écran. */
class Shown(val image: Bitmap, val facts: PhotoFacts)

interface PhotoStore {
    /** Enregistre la photo, sur le téléphone si la carte n'en veut pas. */
    suspend fun save(photo: Taken, name: String, storage: Storage): Saved
    suspend fun preview(saved: Saved, photo: Taken): LastPhoto

    /**
     * La photo de l'app la plus récente.
     *
     * @param since les photos plus anciennes que cet instant n'existent pas : qui tient un téléphone verrouillé n'a pas à les voir.
     */
    suspend fun last(since: Long = 0): LastPhoto?

    /** Prête la photo à une autre app, le temps qu'elle la lise. La galerie n'en sait rien. */
    suspend fun lend(photo: Taken): Uri

    /** @return null si la photo n'est plus là, ou ne se lit pas. */
    suspend fun show(photo: Uri): Shown?
    suspend fun small(photo: Uri): LastPhoto

    /** La photo de l'app prise juste avant celle-ci, ou juste après. @param since comme pour [last]. */
    suspend fun beside(photo: Uri, older: Boolean, since: Long = 0): Uri?

    /** Refait la photo, à la même place dans la galerie. @throws IOException si elle n'est plus là, ou s'il n'y a plus de place. */
    suspend fun replace(photo: Uri, by: Taken)

    /** Met la photo dans la corbeille de la galerie, ou l'en sort. @return false si Android refuse. */
    suspend fun trash(photo: Uri, trashed: Boolean): Boolean
}

/** Les photos vont dans DCIM/Camera, là où toutes les galeries et les sauvegardes les cherchent. */
class MediaPhotoStore(private val context: Context) : PhotoStore {
    private val resolver = context.contentResolver

    override suspend fun save(photo: Taken, name: String, storage: Storage): Saved = withContext(Dispatchers.IO) {
        val card = if (storage == Storage.CARD) context.card()?.mediaStoreVolumeName else null
        val onCard = card?.let {
            try {
                write(photo, name, it)
            } catch (refused: IOException) {
                Log.w(TAG, "Carte SD pleine ou retirée", refused)
                null
            } catch (gone: IllegalArgumentException) {
                Log.w(TAG, "Carte SD retirée", gone)
                null
            }
        }
        if (onCard != null) Saved(onCard, Storage.CARD) else Saved(write(photo, name, MediaStore.VOLUME_EXTERNAL_PRIMARY), Storage.PHONE)
    }

    private fun write(photo: Taken, name: String, volume: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.DATE_TAKEN, photo.millis)
            // Tant que l'écriture dure, aucune galerie ne montre un fichier à moitié écrit.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(volume), values) ?: throw IOException("Pas de place dans $volume")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Écriture refusée")).use { it.write(photo.jpeg) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (failed: IOException) {
            resolver.delete(uri, null, null)
            throw failed
        }
        // Une photo n'a qu'une adresse, qu'elle vienne d'être prise ou qu'on la retrouve dans la galerie.
        return ContentUris.withAppendedId(ALL, ContentUris.parseId(uri))
    }

    override suspend fun preview(saved: Saved, photo: Taken): LastPhoto = withContext(Dispatchers.Default) {
        LastPhoto(saved.uri, small(ImageDecoder.createSource(ByteBuffer.wrap(photo.jpeg))))
    }

    // Sans autorisation de lire la galerie, Android ne rend que les photos de l'app : c'est ce qu'il faut ici.
    override suspend fun last(since: Long): LastPhoto? = withContext(Dispatchers.IO) {
        val date = MediaStore.MediaColumns.DATE_TAKEN
        query(arrayOf(MediaStore.MediaColumns._ID), "$date >= ?", arrayOf("$since"), "$date DESC, ${MediaStore.MediaColumns._ID} DESC")
            ?.let { small(ContentUris.withAppendedId(ALL, it)) }
    }

    override suspend fun lend(photo: Taken): Uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, LENT)
        // La précédente a déjà été lue : une seule photo attend dans ce dossier.
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("Pas de place pour $folder")
        val file = File(folder, "${photo.millis}.jpg").apply { writeBytes(photo.jpeg) }
        FileProvider.getUriForFile(context, "${context.packageName}.$LENT", file)
    }

    override suspend fun show(photo: Uri): Shown? = withContext(Dispatchers.IO) {
        decode(ImageDecoder.createSource(resolver, photo), SCREEN)?.let { Shown(it, facts(photo)) }
    }

    override suspend fun small(photo: Uri): LastPhoto = withContext(Dispatchers.IO) { LastPhoto(photo, small(ImageDecoder.createSource(resolver, photo))) }

    private fun facts(photo: Uri): PhotoFacts = try {
        val exif = resolver.openInputStream(photo)?.use(::ExifInterface)
        PhotoFacts(
            focal = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it > 0 },
            aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)?.toFloat()?.takeIf { it > 0 },
            exposureNs = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)?.let { (it * NANOS).roundToLong() }?.takeIf { it > 0 },
            iso = exif?.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)?.takeIf { it > 0 },
            images = PhotoFacts.images(exif?.getAttribute(ExifInterface.TAG_USER_COMMENT)),
        )
    } catch (unreadable: IOException) {
        Log.w(TAG, "Informations illisibles", unreadable)
        PhotoFacts()
    }

    override suspend fun beside(photo: Uri, older: Boolean, since: Long): Uri? = withContext(Dispatchers.IO) {
        val id = ContentUris.parseId(photo)
        val taken = query(arrayOf(MediaStore.MediaColumns.DATE_TAKEN), "${MediaStore.MediaColumns._ID} = ?", arrayOf("$id")) ?: return@withContext null
        val side = if (older) "<" else ">"
        val order = if (older) "DESC" else "ASC"
        val date = MediaStore.MediaColumns.DATE_TAKEN
        // Deux photos peuvent porter le même instant : leur numéro les départage.
        query(
            arrayOf(MediaStore.MediaColumns._ID), "($date $side ? OR ($date = ? AND ${MediaStore.MediaColumns._ID} $side ?)) AND $date >= ?",
            arrayOf("$taken", "$taken", "$id", "$since"), "$date $order, ${MediaStore.MediaColumns._ID} $order",
        )?.let { ContentUris.withAppendedId(ALL, it) }
    }

    /** Le premier nombre trouvé parmi les photos de l'app. */
    private fun query(columns: Array<String>, where: String, values: Array<String>, order: String? = null): Long? =
        resolver.query(ALL, columns, where, values, order)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override suspend fun replace(photo: Uri, by: Taken): Unit = withContext(Dispatchers.IO) {
        try {
            (resolver.openOutputStream(photo, "wt") ?: throw IOException("Écriture refusée")).use { it.write(by.jpeg) }
        } catch (refused: SecurityException) {
            throw IOException("La photo n'est plus à l'app", refused)
        }
    }

    override suspend fun trash(photo: Uri, trashed: Boolean): Boolean = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
        // Sans cette précision, Android ne trouve plus une photo déjà dans la corbeille.
        val everywhere = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        try {
            resolver.update(photo, values, everywhere) > 0
        } catch (refused: SecurityException) {
            Log.w(TAG, "Corbeille refusée", refused)
            false
        }
    }

    /** Une photo abîmée ou effacée entre-temps laisse le bouton vide, sans plus. */
    private fun small(source: ImageDecoder.Source): Bitmap? = decode(source, THUMBNAIL)

    /** @param side petit côté voulu, à peu près. */
    private fun decode(source: ImageDecoder.Source, side: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.setTargetSampleSize((minOf(info.size.width, info.size.height) / side).coerceAtLeast(1))
        }
    } catch (unreadable: IOException) {
        Log.w(TAG, "Photo illisible", unreadable)
        null
    }

    private companion object {
        const val TAG = "Photos"
        const val MIME = "image/jpeg"
        const val THUMBNAIL = 180

        /** Petit côté d'une photo montrée à la place du viseur : au moins celui de l'écran. */
        const val SCREEN = 1080
        const val NANOS = 1e9
        val ALL: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

        /** Dossier des photos prêtées, déclaré dans res/xml/lent_files.xml. */
        const val LENT = "lent"
        val FOLDER = "${Environment.DIRECTORY_DCIM}/Camera"
    }
}

/** La carte SD, si le téléphone en a une en ce moment. */
fun Context.card(): StorageVolume? = getSystemService(StorageManager::class.java).storageVolumes
    .firstOrNull { it.isRemovable && it.state == Environment.MEDIA_MOUNTED && it.mediaStoreVolumeName != null }

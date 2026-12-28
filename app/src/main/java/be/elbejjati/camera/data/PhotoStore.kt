package be.elbejjati.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.model.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** @param storage endroit où la photo est vraiment allée : la carte peut être pleine, ou retirée. */
data class Saved(val uri: Uri, val storage: Storage)

/** Dernière photo prise, pour le bouton de la galerie. */
data class LastPhoto(val uri: Uri, val image: Bitmap?)

interface PhotoStore {
    /** Enregistre la photo, sur le téléphone si la carte n'en veut pas. */
    suspend fun save(photo: Taken, name: String, storage: Storage): Saved
    suspend fun preview(saved: Saved, photo: Taken): LastPhoto
    suspend fun last(): LastPhoto?

    /** Prête la photo à une autre app, le temps qu'elle la lise. La galerie n'en sait rien. */
    suspend fun lend(photo: Taken): Uri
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
        return uri
    }

    override suspend fun preview(saved: Saved, photo: Taken): LastPhoto = withContext(Dispatchers.Default) {
        LastPhoto(saved.uri, small(ImageDecoder.createSource(ByteBuffer.wrap(photo.jpeg))))
    }

    override suspend fun last(): LastPhoto? = withContext(Dispatchers.IO) {
        val all = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val columns = arrayOf(MediaStore.MediaColumns._ID)
        // Sans autorisation de lire la galerie, Android ne rend que les photos de l'app : c'est ce qu'il faut ici.
        resolver.query(all, columns, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
            if (cursor.moveToFirst()) ContentUris.withAppendedId(all, cursor.getLong(0)) else null
        }?.let { LastPhoto(it, small(ImageDecoder.createSource(resolver, it))) }
    }

    override suspend fun lend(photo: Taken): Uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, LENT)
        // La précédente a déjà été lue : une seule photo attend dans ce dossier.
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("Pas de place pour $folder")
        val file = File(folder, "${photo.millis}.jpg").apply { writeBytes(photo.jpeg) }
        FileProvider.getUriForFile(context, "${context.packageName}.$LENT", file)
    }

    /** Une photo abîmée ou effacée entre-temps laisse le bouton vide, sans plus. */
    private fun small(source: ImageDecoder.Source): Bitmap? = try {
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val side = minOf(info.size.width, info.size.height)
            decoder.setTargetSampleSize((side / THUMBNAIL).coerceAtLeast(1))
        }
    } catch (unreadable: IOException) {
        Log.w(TAG, "Vignette illisible", unreadable)
        null
    }

    private companion object {
        const val TAG = "Photos"
        const val MIME = "image/jpeg"
        const val THUMBNAIL = 180

        /** Dossier des photos prêtées, déclaré dans res/xml/lent_photos.xml. */
        const val LENT = "lent"
        val FOLDER = "${Environment.DIRECTORY_DCIM}/Camera"
    }
}

/** La carte SD, si le téléphone en a une en ce moment. */
fun Context.card(): StorageVolume? = getSystemService(StorageManager::class.java).storageVolumes
    .firstOrNull { it.isRemovable && it.state == Environment.MEDIA_MOUNTED && it.mediaStoreVolumeName != null }

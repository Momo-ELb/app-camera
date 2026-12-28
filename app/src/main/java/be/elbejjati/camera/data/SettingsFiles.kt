package be.elbejjati.camera.data

import android.content.Context
import android.net.Uri
import android.util.Log
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.SettingsJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Sauvegarde des réglages dans un fichier choisi par l'utilisateur, et retour. */
interface SettingsFiles {
    suspend fun save(to: Uri, settings: Settings): Boolean

    /** @return null si ce fichier n'est pas une sauvegarde. */
    suspend fun load(from: Uri): Settings?
}

class ContentSettingsFiles(private val context: Context) : SettingsFiles {
    override suspend fun save(to: Uri, settings: Settings): Boolean = withContext(Dispatchers.IO) {
        attempt { context.contentResolver.openOutputStream(to, "wt")?.use { it.write(SettingsJson.write(settings, withMemory = false).encodeToByteArray()) } } != null
    }

    override suspend fun load(from: Uri): Settings? = withContext(Dispatchers.IO) {
        attempt { context.contentResolver.openInputStream(from)?.use { it.readNBytes(LONGEST) } }?.let { SettingsJson.read(it.decodeToString()) }
    }

    private fun <T> attempt(block: () -> T?): T? = try {
        block()
    } catch (refused: IOException) {
        Log.w(TAG, "Fichier de réglages", refused)
        null
    } catch (refused: SecurityException) {
        Log.w(TAG, "Fichier de réglages", refused)
        null
    }

    private companion object {
        const val TAG = "Reglages"

        /** Une sauvegarde tient en un kilo-octet : au-delà, c'est un autre fichier. */
        const val LONGEST = 64_000
    }
}

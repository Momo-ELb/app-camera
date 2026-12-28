package be.elbejjati.camera.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.SettingsJson
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

interface SettingsStore {
    val settings: Flow<Settings>
    suspend fun update(change: (Settings) -> Settings)
}

/** Les réglages dans un seul fichier, remplacé d'un coup : une coupure pendant l'écriture laisse l'ancien intact. */
class FileSettingsStore(context: Context) : SettingsStore {
    private val store: DataStore<Settings> = DataStoreFactory.create(
        serializer = SettingsSerializer,
        // Un fichier illisible ne doit pas empêcher de photographier : on repart des valeurs d'origine.
        corruptionHandler = ReplaceFileCorruptionHandler { Settings() },
        produceFile = { File(context.filesDir, "settings.json") },
    )

    override val settings: Flow<Settings> = store.data

    override suspend fun update(change: (Settings) -> Settings) {
        store.updateData(change)
    }
}

object SettingsSerializer : Serializer<Settings> {
    override val defaultValue = Settings()

    override suspend fun readFrom(input: InputStream): Settings =
        SettingsJson.read(input.readBytes().decodeToString()) ?: throw CorruptionException("Réglages illisibles")

    override suspend fun writeTo(t: Settings, output: OutputStream) = output.write(SettingsJson.write(t).encodeToByteArray())
}

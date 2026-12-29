package be.elbejjati.camera.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import be.elbejjati.camera.model.Journal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Le journal technique, que l'utilisateur peut envoyer à qui l'aide. */
interface JournalStore : Journal {
    /** Prête une copie à une autre app. */
    suspend fun lend(): Uri
}

/** Il reste dans le téléphone, et ne part que si l'utilisateur le partage. Ni photo ni position : seulement ce que la caméra a répondu. */
class FileJournal(private val context: Context) : JournalStore {
    private val file = File(context.filesDir, "journal.txt")

    // Une ligne après l'autre, sans faire attendre la caméra.
    private val writing = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + writing)

    override fun note(text: String) {
        Log.i(TAG, text)
        val line = "${LocalDateTime.now().format(TIME)} $text\n"
        scope.launch { write(line) }
    }

    private fun write(line: String) {
        try {
            // Plein, il garde sa seconde moitié : c'est la panne la plus récente qui compte.
            if (file.length() > MOST_BYTES) file.writeText(file.readText().takeLast(MOST_BYTES / 2).substringAfter('\n'))
            file.appendText(line)
        } catch (full: IOException) {
            Log.w(TAG, "Journal pas écrit", full)
        }
    }

    override suspend fun lend(): Uri = withContext(writing) {
        val folder = File(context.cacheDir, FOLDER)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Pas de place pour $folder")
        val copy = File(folder, "camera-journal.txt")
        if (file.exists()) file.copyTo(copy, overwrite = true) else copy.writeText("")
        FileProvider.getUriForFile(context, "${context.packageName}.lent", copy)
    }

    private companion object {
        const val TAG = "Camera"
        const val MOST_BYTES = 200_000

        /** Dossier de la copie prêtée, déclaré dans res/xml/lent_files.xml. */
        const val FOLDER = "journal"
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    }
}

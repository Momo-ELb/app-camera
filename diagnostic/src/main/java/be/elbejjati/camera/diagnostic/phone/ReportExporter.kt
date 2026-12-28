package be.elbejjati.camera.diagnostic.phone

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import be.elbejjati.camera.diagnostic.engine.Report
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

/** Écrit le rapport et rend son adresse, à donner à l'app choisie par l'utilisateur. */
fun interface ReportExporter {
    fun export(report: Report, files: List<File>, name: String): Uri
}

/**
 * Le rapport est gardé dans l'app pour le partage, et copié dans Téléchargements : on peut ainsi le joindre à la main si
 * l'app voulue n'apparaît pas dans la liste de partage.
 */
class FileReportExporter @Inject constructor(@ApplicationContext private val context: Context) : ReportExporter {

    override fun export(report: Report, files: List<File>, name: String): Uri {
        val folder = File(context.cacheDir, FOLDER).apply { mkdirs() }
        folder.listFiles().orEmpty().forEach { it.delete() }
        // Écrit sous un autre nom, puis renommé : un rapport à moitié écrit ne porte jamais son nom définitif.
        val draft = File(folder, "$name.part")
        draft.outputStream().use { report.writeTo(it, files) }
        val file = File(folder, name)
        if (!draft.renameTo(file)) throw IOException("Le rapport n'a pas pu être enregistré")
        copyToDownloads(file)
        return FileProvider.getUriForFile(context, "${context.packageName}.reports", file)
    }

    private fun copyToDownloads(file: File) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, MIME)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Téléchargements refuse le fichier")
        val out = resolver.openOutputStream(target) ?: throw IOException("Téléchargements ne s'ouvre pas")
        out.use { file.inputStream().use { source -> source.copyTo(it) } }
    }

    companion object {
        const val MIME = "application/zip"
        private const val FOLDER = "reports"
    }
}

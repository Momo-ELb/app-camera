package be.elbejjati.camera.diagnostic.engine

import java.io.File

/** Petits fichiers joints au rapport : photos réduites et extraits RAW. Les photos peuvent être laissées de côté. */
class MeasureFiles(private val folder: File) {

    fun save(name: String, bytes: ByteArray) {
        folder.mkdirs()
        File(folder, name).writeBytes(bytes)
    }

    fun list(withPhotos: Boolean): List<File> =
        folder.listFiles().orEmpty().filter { withPhotos || !it.name.endsWith(PHOTO) }.sortedBy { it.name }

    fun clear() {
        folder.listFiles().orEmpty().forEach { it.delete() }
    }

    companion object {
        const val PHOTO = ".jpg"
    }
}

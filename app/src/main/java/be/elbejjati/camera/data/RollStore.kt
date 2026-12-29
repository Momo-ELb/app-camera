package be.elbejjati.camera.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.util.Log
import be.elbejjati.camera.model.HdrLevel
import be.elbejjati.camera.model.Recipe
import be.elbejjati.camera.model.Rendering
import be.elbejjati.camera.model.Roll
import be.elbejjati.camera.model.RollJson
import be.elbejjati.camera.model.RollSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Ce qu'on garde d'une photo sans rouvrir sa rafale. @param before une seule image, sans traitement, en JPEG. */
class RollHead(val sheet: RollSheet, val before: ByteArray)

/** De quoi changer le rendu des dernières photos. */
interface RollStore {
    suspend fun keep(photo: Uri, roll: Roll)

    /** @return null quand l'app n'a plus, ou n'a jamais eu, les images d'origine de cette photo. */
    suspend fun find(photo: Uri): RollHead?
    suspend fun load(photo: Uri): Roll?

    /** La photo a maintenant ce rendu. */
    suspend fun mark(photo: Uri, recipe: Recipe)
    suspend fun forget(photo: Uri)
}

/**
 * Un fichier par photo, de six à neuf mégaoctets, dans le dossier qu'Android peut vider quand la place manque : la photo, elle, reste dans
 * la galerie. Le rendu du moment est écrit à une place fixe, pour le changer sans tout réécrire.
 */
class CacheRollStore(context: Context, private val most: Int = MOST) : RollStore {
    private val folder = File(context.cacheDir, "rolls")

    // Un fichier à la fois : on ne lit pas celui qui s'efface.
    private val filing = Dispatchers.IO.limitedParallelism(1)

    private fun file(photo: Uri) = File(folder, "${ContentUris.parseId(photo)}.roll")

    override suspend fun keep(photo: Uri, roll: Roll): Unit = trying(Unit) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Pas de place pour $folder")
        // Écrite à côté, puis mise à sa place : un arrêt de l'app ne laisse pas une rafale coupée.
        val fresh = File(folder, "neuve")
        DataOutputStream(fresh.outputStream().buffered()).use { out ->
            val sheet = RollJson.write(roll.sheet).toByteArray()
            out.writeInt(MAGIC)
            out.writeByte(roll.sheet.recipe.hdr.ordinal)
            out.writeByte(roll.sheet.recipe.rendering.ordinal)
            out.writeInt(sheet.size)
            out.write(sheet)
            out.writeInt(roll.before.size)
            out.write(roll.before)
            out.write(roll.negative)
        }
        if (!fresh.renameTo(file(photo))) throw IOException("${file(photo)} refusé")
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(most).forEach { it.delete() }
    }

    override suspend fun find(photo: Uri): RollHead? = read(photo) { head, _ -> head }

    override suspend fun load(photo: Uri): Roll? = read(photo) { head, rest -> Roll(head.sheet, head.before, rest.readBytes()) }

    private suspend fun <T> read(photo: Uri, use: (RollHead, DataInputStream) -> T): T? = trying(null) {
        val file = file(photo).takeIf { it.exists() } ?: return@trying null
        DataInputStream(file.inputStream().buffered()).use { rest ->
            if (rest.readInt() != MAGIC) return@trying null
            val hdr = HdrLevel.entries.getOrNull(rest.readByte().toInt())
            val rendering = Rendering.entries.getOrNull(rest.readByte().toInt())
            val sheet = RollJson.read(rest.block(file).decodeToString())
            if (hdr == null || rendering == null || sheet == null) null else use(RollHead(sheet.copy(recipe = Recipe(hdr, rendering)), rest.block(file)), rest)
        }
    }

    /** @throws IOException si le fichier annonce plus d'octets qu'il n'en a. */
    private fun DataInputStream.block(file: File): ByteArray {
        val size = readInt()
        if (size < 0 || size > file.length()) throw IOException("$file abîmé")
        return ByteArray(size).also(::readFully)
    }

    override suspend fun mark(photo: Uri, recipe: Recipe): Unit = trying(Unit) {
        val file = file(photo).takeIf { it.exists() } ?: return@trying
        RandomAccessFile(file, "rw").use {
            it.seek(Int.SIZE_BYTES.toLong())
            it.writeByte(recipe.hdr.ordinal)
            it.writeByte(recipe.rendering.ordinal)
        }
    }

    override suspend fun forget(photo: Uri): Unit = trying(Unit) { file(photo).delete() }

    /** Sans ce fichier, la photo garde simplement le rendu qu'elle a. */
    private suspend fun <T> trying(otherwise: T, work: () -> T): T = withContext(filing) {
        try {
            work()
        } catch (failed: IOException) {
            Log.w(TAG, "Rafale gardée inutilisable", failed)
            otherwise
        }
    }

    companion object {
        private const val TAG = "Rafales"

        /** « ROL1 ». Un autre nombre, écrit par une autre version, ne se lit pas. */
        private const val MAGIC = 0x524F4C31

        /** Photos dont le rendu peut encore changer. */
        const val MOST = 20
    }
}

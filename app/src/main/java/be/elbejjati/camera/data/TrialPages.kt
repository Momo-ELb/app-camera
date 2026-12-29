package be.elbejjati.camera.data

import android.content.Context
import androidx.core.content.edit
import be.elbejjati.camera.engine.Outcome
import be.elbejjati.camera.engine.Trials
import be.elbejjati.camera.engine.Verdict

/**
 * Les essais de la caméra, gardés d'une ouverture de l'app à l'autre.
 *
 * @param version de l'app et du téléphone : quand elle change, tout est à réessayer.
 */
class TrialPages(context: Context, private val version: String) : Trials.Pages {
    private val file by lazy { context.getSharedPreferences("essais", Context.MODE_PRIVATE) }

    override fun load(): Map<String, Verdict> {
        if (file.getString(VERSION, null) != version) return emptyMap()
        return file.all.mapNotNull { (what, text) -> read(text.toString())?.let { what to it } }.toMap()
    }

    private fun read(text: String): Verdict? {
        val (name, boot) = text.split(' ', limit = 2).takeIf { it.size == 2 } ?: return null
        val outcome = Outcome.entries.find { it.name == name } ?: return null
        return boot.toIntOrNull()?.let { Verdict(outcome, it) }
    }

    // Écrit avant de rendre la main : si l'essai bloque le téléphone, il en reste une trace.
    override fun save(all: Map<String, Verdict>) = file.edit(commit = true) {
        clear()
        putString(VERSION, version)
        all.forEach { (what, verdict) -> putString(what, "${verdict.outcome} ${verdict.boot}") }
    }

    private companion object {
        const val VERSION = "version"
    }
}

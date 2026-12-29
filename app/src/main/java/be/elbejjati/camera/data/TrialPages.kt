package be.elbejjati.camera.data

import android.content.Context
import androidx.core.content.edit
import be.elbejjati.camera.engine.Outcome
import be.elbejjati.camera.engine.Trials

/**
 * Les essais de la caméra, gardés d'une ouverture de l'app à l'autre.
 *
 * @param version de l'app et du téléphone : quand elle change, tout est à réessayer.
 */
class TrialPages(context: Context, private val version: String) : Trials.Pages {
    private val file by lazy { context.getSharedPreferences("essais", Context.MODE_PRIVATE) }

    override fun load(): Map<String, Outcome> {
        if (file.getString(VERSION, null) != version) return emptyMap()
        return file.all.filterKeys { it != VERSION }.mapNotNull { (what, outcome) -> Outcome.entries.find { it.name == outcome }?.let { what to it } }.toMap()
    }

    // Écrit avant de rendre la main : si l'essai bloque le téléphone, il en reste une trace.
    override fun save(all: Map<String, Outcome>) = file.edit(commit = true) {
        clear()
        putString(VERSION, version)
        all.forEach { (what, outcome) -> putString(what, outcome.name) }
    }

    private companion object {
        const val VERSION = "version"
    }
}

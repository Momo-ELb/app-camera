package be.elbejjati.camera.data

import be.elbejjati.camera.engine.Taken
import be.elbejjati.camera.model.FileNames
import be.elbejjati.camera.model.Naming
import be.elbejjati.camera.model.Settings
import be.elbejjati.camera.model.Storage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** @param redirected la carte n'en a pas voulu : la photo est sur le téléphone. */
data class Kept(val saved: Saved, val redirected: Boolean)

/** Nomme chaque photo et l'enregistre. Deux photos n'ont jamais le même nom, même prises dans la même seconde. */
class PhotoKeeper(private val photos: PhotoStore, private val settings: SettingsStore, private val watch: PhoneWatch) {
    private val names = Mutex()
    private var lastName = ""
    private var again = 0

    suspend fun keep(photo: Taken): Kept {
        val (name, wanted) = names.withLock {
            val now = settings.settings.first()
            val first = FileNames.photo(now.naming, photo.millis, now.memory.nextNumber)
            again = if (first == lastName) again + 1 else 0
            lastName = first
            take(now, photo)
            FileNames.photo(now.naming, photo.millis, now.memory.nextNumber, again) to now.storage
        }
        return save(photo, name, wanted)
    }

    /** Un nom commun pour toute la rafale, à demander avant la première photo. */
    suspend fun burst(millis: Long): Burst = names.withLock {
        val now = settings.settings.first()
        if (now.naming == Naming.NUMBER) settings.update { it.copy(memory = it.memory.copy(nextNumber = FileNames.following(it.memory.nextNumber))) }
        Burst(now, millis)
    }

    inner class Burst(private val settings: Settings, private val millis: Long) {
        /** @param rank place de la photo dans la rafale, à partir de 1. */
        suspend fun keep(photo: Taken, rank: Int): Kept =
            save(photo, FileNames.burst(settings.naming, millis, settings.memory.nextNumber, rank), settings.storage)
    }

    private suspend fun take(now: Settings, photo: Taken) = settings.update {
        val memory = it.memory.learn(photo.jpeg.size.toLong())
        it.copy(memory = if (now.naming == Naming.NUMBER) memory.copy(nextNumber = FileNames.following(memory.nextNumber)) else memory)
    }

    private suspend fun save(photo: Taken, name: String, wanted: Storage): Kept {
        val saved = photos.save(photo, name, wanted)
        watch.refresh()
        val redirected = saved.storage != wanted
        // Les suivantes vont directement au téléphone : réessayer la carte à chaque fois ferait perdre du temps.
        if (redirected) settings.update { it.copy(storage = saved.storage) }
        return Kept(saved, redirected)
    }
}

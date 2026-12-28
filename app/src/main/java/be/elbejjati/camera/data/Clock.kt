package be.elbejjati.camera.data

import android.os.SystemClock

/** L'heure, que les tests avancent à leur gré. */
interface Clock {
    /** Temps qui passe, sans jamais reculer. */
    val elapsed: Long

    /** Date et heure du téléphone. */
    val wall: Long
}

object SystemTime : Clock {
    override val elapsed: Long get() = SystemClock.elapsedRealtime()
    override val wall: Long get() = System.currentTimeMillis()
}

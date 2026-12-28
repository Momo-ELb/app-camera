package be.elbejjati.camera.data

/** Rapports de crash. L'app s'en passe tant que le projet Firebase n'existe pas, et n'envoie rien sans accord. */
interface CrashReports {
    /** Faux dans une version compilée sans Firebase : le réglage n'est alors pas proposé. */
    val available: Boolean

    fun allow(allowed: Boolean)
}

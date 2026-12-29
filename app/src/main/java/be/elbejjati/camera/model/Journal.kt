package be.elbejjati.camera.model

/** Le journal technique : ce que la caméra a répondu. Il aide à comprendre une panne sans avoir le téléphone en main. */
fun interface Journal {
    fun note(text: String)
}

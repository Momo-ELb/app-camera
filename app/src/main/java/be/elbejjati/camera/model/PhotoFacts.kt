package be.elbejjati.camera.model

/** Ce qu'on lit d'une photo, au-dessus d'elle. @param images nombre d'images assemblées. */
data class PhotoFacts(val focal: Int? = null, val aperture: Float? = null, val exposureNs: Long? = null, val iso: Int? = null, val images: Int = 1) {
    companion object {
        private val STORY = Regex("Auto (\\d+)\\+(\\d+) images")

        /** Le commentaire que l'app écrit dans ses photos dit combien d'images les ont faites. */
        fun images(comment: String?): Int = STORY.find(comment.orEmpty())?.destructured?.let { (usual, brief) -> usual.toInt() + brief.toInt() } ?: 1
    }
}

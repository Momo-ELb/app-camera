package be.elbejjati.camera.model

/**
 * Macro automatique. Le principal ne fait plus le point à moins de 10 cm ; l'ultra grand-angle, si. Quand le sujet reste
 * trop près, l'app passe à celui-ci et recadre : l'image garde le même cadrage. Elle revient quand le sujet s'éloigne.
 */
class MacroWatch(private val camera: CameraInfo) {
    private val main = camera.lenses.firstOrNull { it.role == LensRole.MAIN }
    private val wide = camera.lenses.firstOrNull { it.role == LensRole.ULTRA_WIDE }
    private var since: Long? = null

    /** La caméra peut-elle s'approcher plus avec un autre objectif ? */
    val possible: Boolean = main != null && wide != null && wide.nearest > main.nearest && camera.zoom.start < 1f

    /** Focale de la macro : juste sous le principal, là où la caméra prend encore l'ultra grand-angle. */
    val focal: Float get() = camera.focal * JUST_BELOW

    /** En dessous de cette mise au point, en dioptries, le sujet s'est vraiment éloigné. */
    val far: Float = (main?.nearest ?: 0f) * FAR_AGAIN

    /**
     * @param distance mise au point actuelle, en dioptries.
     * @param mm focale affichée.
     * @return true pour entrer en macro, false pour en sortir, null pour ne rien changer.
     */
    fun next(active: Boolean, distance: Float?, mm: Float, nowMs: Long): Boolean? {
        val wanted = if (!possible || distance == null || main == null) null else if (active) leaves(distance) else enters(distance, mm)
        if (wanted == null) {
            since = null
            return null
        }
        val start = since ?: nowMs.also { since = it }
        if (nowMs - start < PATIENCE_MS) return null
        since = null
        return wanted
    }

    private fun enters(distance: Float, mm: Float): Boolean? =
        true.takeIf { distance >= main!!.nearest * TOO_CLOSE && mm >= camera.focal && mm <= camera.focal * WIDEST }

    private fun leaves(distance: Float): Boolean? = false.takeIf { distance < far }

    companion object {
        /** Une autre focale changerait le cadrage : l'app le propose alors au lieu de le faire. */
        private const val WIDEST = 1.05f
        private const val JUST_BELOW = 0.99f
        private const val TOO_CLOSE = 0.95f
        private const val FAR_AGAIN = 0.7f
        private const val PATIENCE_MS = 450L
    }
}

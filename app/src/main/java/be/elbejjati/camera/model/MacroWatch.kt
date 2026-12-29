package be.elbejjati.camera.model

/**
 * Macro automatique. Le principal ne fait plus le point à moins de 10 cm ; l'ultra grand-angle, si. Quand le sujet reste
 * trop près, l'app passe à celui-ci et recadre : l'image garde le même cadrage. Elle revient quand le sujet s'éloigne.
 */
class MacroWatch(private val camera: CameraInfo) {
    private val main = camera.lenses.firstOrNull { it.role == LensRole.MAIN }
    private val wide = camera.lenses.firstOrNull { it.role == LensRole.ULTRA_WIDE }
    private val nearest = main?.nearest ?: 0f
    private val patience = Patience(PATIENCE_MS)
    private var entered = false

    /** La caméra peut-elle s'approcher plus avec un autre objectif ? */
    val possible: Boolean = main != null && wide != null && wide.nearest > main.nearest && camera.zoom.start < 1f

    /** Focale de la macro sur la caméra combinée : le principal ne couvre plus ce champ, elle prend donc l'ultra grand-angle. */
    val focal: Float get() = camera.focal * JUST_BELOW

    /** En dessous de cette mise au point, en dioptries, le sujet s'est vraiment éloigné. */
    val far: Float = nearest * FAR_AGAIN

    /**
     * Focale la plus longue que la macro montre sans changer le cadrage. Ouvert par sa propre caméra, l'ultra grand-angle recadre jusqu'au
     * double du principal ; au-delà, il lui reste trop peu de pixels. La caméra combinée, elle, ne le prend qu'à la focale du principal.
     */
    private val longest = camera.focal * if (camera.parts.isEmpty()) COMBINED_ZOOM else OWN_ZOOM

    /** La situation a peut-être changé, sans qu'on en soit sûr. */
    val unsure: Boolean get() = patience.unsure

    fun covers(mm: Float): Boolean = mm >= camera.focal - EDGE_MM && mm <= longest + EDGE_MM

    /**
     * @param distance mise au point actuelle, en dioptries.
     * @param mm focale affichée.
     * @param sharp l'image est au point.
     * @return true pour entrer en macro, false pour en sortir, null pour ne rien changer.
     */
    fun next(active: Boolean, distance: Float?, mm: Float, nowMs: Long, sharp: Boolean = false): Boolean? {
        if (active != entered) {
            entered = active
            patience.reset()
        }
        val wanted = possible && distance != null && if (active) distance < far else tooClose(distance, sharp) && covers(mm)
        if (!patience.passed(wanted, nowMs)) return null
        patience.reset()
        return !active
    }

    /** L'objectif est en butée, ou il en est tout près sans y arriver. */
    private fun tooClose(distance: Float, sharp: Boolean) = distance >= nearest * AT_LIMIT || !sharp && distance >= nearest * NEAR_LIMIT

    private companion object {
        const val COMBINED_ZOOM = 1.05f
        const val OWN_ZOOM = 2f
        const val EDGE_MM = 0.5f
        const val JUST_BELOW = 0.96f
        const val AT_LIMIT = 0.98f
        const val NEAR_LIMIT = 0.9f
        const val FAR_AGAIN = 0.7f
        const val PATIENCE_MS = 450L
    }
}

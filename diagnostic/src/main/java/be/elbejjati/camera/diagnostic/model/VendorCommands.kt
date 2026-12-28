package be.elbejjati.camera.diagnostic.model

/** Type d'une commande privée, tel que le téléphone l'accepte. */
enum class VendorType { INT, LONG, FLOAT, DOUBLE, BYTE }

/**
 * Commande propre au fabricant (vendor tag), annoncée par le téléphone lui-même à toute app qui le demande.
 *
 * @param usual valeur en cours avant l'essai, si le téléphone la donne. Sa longueur est aussi celle attendue.
 */
data class VendorCommand(val name: String, val type: VendorType, val usual: List<Double>?)

/** Résultat d'un essai, du plus fermé au plus ouvert. */
enum class CommandState { LISTED, REFUSED, IGNORED, ECHOED, EFFECTIVE }

/** Choix des commandes à essayer et des valeurs à leur donner, sans rien savoir d'elles que ce que le téléphone annonce. */
object VendorCommands {
    private const val STANDARD = "android."
    private const val NANOS_PER_FRAME = 2_000_000.0

    /** Réglages d'usine ou de mise au point du matériel : on vérifie leur présence, on n'y touche pas. */
    private val UNTOUCHED = listOf("calibration", "factory", "debug", "tuning", "dump", "test")

    /** @param maker préfixe du fabricant : ses commandes passent avant celles du processeur. */
    fun select(names: List<String>, maker: String): List<String> =
        names.filterNot { it.startsWith(STANDARD) }.distinct().sortedWith(compareBy({ !it.startsWith(maker) }, { it }))

    fun isUntouched(name: String) = UNTOUCHED.any { it in name.lowercase() }

    /** Deux valeurs différentes de l'actuelle : assez pour voir si la commande agit, assez peu pour que le test reste court. */
    fun trials(command: VendorCommand): List<List<Double>> {
        val usual = command.usual
        // Une liste garde sa longueur : seul son premier élément change.
        if (usual != null && usual.size > 1) return listOf(listOf(usual.first() + 1) + usual.drop(1))
        val current = usual?.firstOrNull()
        val candidates = when (command.type) {
            VendorType.INT, VendorType.BYTE -> listOf(1.0, 2.0, 0.0)
            VendorType.FLOAT, VendorType.DOUBLE -> listOf(1.0, 2.0, 0.5)
            VendorType.LONG -> listOf(NANOS_PER_FRAME, NANOS_PER_FRAME * 2)
        }
        val limit = if (command.type == VendorType.BYTE) 1 else 2
        return candidates.filter { it != current }.take(limit).map { listOf(it) }
    }

    /** État retenu pour une commande d'après tous ses essais. */
    fun stateOf(tested: Boolean, accepted: Boolean, echoed: Boolean, changed: Boolean): CommandState = when {
        !tested -> CommandState.LISTED
        !accepted -> CommandState.REFUSED
        changed -> CommandState.EFFECTIVE
        echoed -> CommandState.ECHOED
        else -> CommandState.IGNORED
    }
}

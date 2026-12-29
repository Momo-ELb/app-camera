package be.elbejjati.camera.model

/** Jusqu'où l'app rapproche le ciel et les ombres. L'ordre est celui du moteur d'assemblage. */
enum class HdrLevel { OFF, AUTO, STRONG }

/** Couleurs et contrastes de la photo. L'ordre est celui du moteur d'assemblage. */
enum class Rendering { NATURAL, CONTRASTED }

/** Rendu voulu pour une photo du mode Auto. */
data class Recipe(val hdr: HdrLevel = HdrLevel.AUTO, val rendering: Rendering = Rendering.NATURAL)

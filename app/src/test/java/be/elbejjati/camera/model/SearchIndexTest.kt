package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchIndexTest {
    private val texts = mapOf(
        "grille" to listOf("Grille", "Des lignes pour placer l’horizon et le sujet", "Tiers", "Nombre d’or"),
        "niveau" to listOf("Niveau", "Horizon droit, et photos prises à plat"),
        "veille" to listOf("Mise en veille", "L’app se ferme si tu ne touches à rien"),
        "main" to listOf("Main qui tient le téléphone", "", "Droite", "Gauche", "gaucher"),
    )

    @Test
    fun `un mot de l'explication suffit`() = assertEquals(listOf("grille", "niveau"), SearchIndex.find("horizon", texts))

    @Test
    fun `les accents et les majuscules ne comptent pas`() {
        assertEquals(listOf("main"), SearchIndex.find("TELEPHONE", texts))
        assertEquals(listOf("niveau"), SearchIndex.find("nivéau", texts))
    }

    @Test
    fun `le début d'un mot suffit`() = assertEquals(listOf("main"), SearchIndex.find("gauch", texts))

    @Test
    fun `le nom passe avant l'explication`() {
        val sleep = mapOf("sons" to listOf("Sons", "Signal de veille"), "veille" to listOf("Mise en veille"))
        assertEquals(listOf("veille", "sons"), SearchIndex.find("veille", sleep))
    }

    @Test
    fun `tous les mots doivent répondre`() {
        assertEquals(listOf("grille"), SearchIndex.find("nombre or", texts))
        assertEquals(emptyList<String>(), SearchIndex.find("grille violette", texts))
        assertEquals(emptyList<String>(), SearchIndex.find("  ", texts))
    }
}

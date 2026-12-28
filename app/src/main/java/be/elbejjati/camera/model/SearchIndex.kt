package be.elbejjati.camera.model

import java.text.Normalizer

/**
 * Recherche dans les réglages, sans tenir compte des accents ni des majuscules. Chaque réglage répond aussi à des mots qui
 * ne sont pas dans son nom : « horizon » trouve le niveau et la grille.
 */
object SearchIndex {
    private val MARKS = Regex("\\p{Mn}+")
    private val APART = Regex("[^\\p{L}\\p{N}]+")

    /**
     * @param texts pour chaque réglage : son nom d'abord, puis son explication, ses choix et ses synonymes.
     * @return les réglages trouvés, ceux dont le nom répond en premier.
     */
    fun <T> find(query: String, texts: Map<T, List<String>>): List<T> {
        val words = words(query)
        if (words.isEmpty()) return emptyList()
        return texts.mapNotNull { (key, list) -> rank(words, list)?.let { key to it } }.sortedBy { it.second }.map { it.first }
    }

    /** Chaque mot cherché doit commencer un mot du réglage. Le rang est celui du texte qui répond, 0 pour le nom. */
    private fun rank(words: List<String>, texts: List<String>): Int? {
        val known = texts.map(::words)
        val ranks = words.map { word -> known.indexOfFirst { text -> text.any { it.startsWith(word) } } }
        return if (ranks.any { it < 0 }) null else ranks.max()
    }

    private fun words(text: String): List<String> =
        MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase().split(APART).filter { it.isNotEmpty() }
}

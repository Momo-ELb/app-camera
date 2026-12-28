package be.elbejjati.camera.diagnostic.spec

import be.elbejjati.camera.diagnostic.model.Group
import be.elbejjati.camera.diagnostic.model.Question
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Engagements du projet, vérifiés sur les fichiers eux-mêmes. */
class ProjectSpecTest {
    private val sources = File("src/main")
    private val manifest = File(sources, "AndroidManifest.xml").readText()

    @Test
    fun `étant donné la promesse « rien ne quitte le téléphone », quand on lit le manifeste, alors Internet n'est pas demandé`() {
        assertFalse("android.permission.INTERNET" in manifest)
        assertFalse("ACCESS_FINE_LOCATION" in manifest)
        assertTrue("android:allowBackup=\"false\"" in manifest)
    }

    @Test
    fun `étant donné l'écran verrouillé, quand une activité s'y affiche, alors c'est seulement celle qui ne montre rien`() {
        val locked = Regex("""<activity[^>]*showWhenLocked="true"[^>]*>""").findAll(manifest).map { it.value }.toList()
        assertEquals(1, locked.size)
        assertTrue(".CameraEntryActivity" in locked.single())
        assertTrue("android:enabled=\"false\"" in locked.single())
    }

    @Test
    fun `étant donné la grille de l'écran, quand on compte les questions, alors elle est pleine`() {
        assertEquals(32, Question.entries.size)
        assertEquals(listOf(12, 8, 7, 5), Group.entries.map { group -> Question.entries.count { it.group == group } })
        assertTrue(Question.entries.all { it.tests.isNotEmpty() })
    }

    @Test
    fun `étant donné trois langues, quand un texte existe en anglais, alors il existe partout avec les mêmes valeurs`() {
        val english = texts("values")
        for (language in listOf("values-fr", "values-nl")) {
            val translated = texts(language)
            assertEquals("Textes de $language", english.keys, translated.keys)
            english.forEach { (name, text) -> assertEquals("$language/$name", placeholders(text), placeholders(translated.getValue(name))) }
        }
    }

    /** Les pluriels comptent autant de textes que de formes ; seules les formes communes aux langues sont comparées. */
    private fun texts(folder: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(sources, "res/$folder/strings.xml"))
        val strings = document.getElementsByTagName("string").elements().associate { it.getAttribute("name") to it.textContent }
        val plurals = document.getElementsByTagName("plurals").elements().flatMap { plural ->
            plural.getElementsByTagName("item").elements()
                .filter { it.getAttribute("quantity") != "many" }
                .map { "${plural.getAttribute("name")}/${it.getAttribute("quantity")}" to it.textContent }
        }
        return strings + plurals
    }

    private fun org.w3c.dom.NodeList.elements() = (0 until length).map { item(it) as Element }

    private fun placeholders(text: String) = Regex("""%\d\$[ds]""").findAll(text).map { it.value }.sorted().toList()
}

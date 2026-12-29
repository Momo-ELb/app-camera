package be.elbejjati.camera.spec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Engagements du projet, vérifiés sur les fichiers eux-mêmes. */
class ProjectSpecTest {
    private val sources = File("src/main")
    private val manifest = File(sources, "AndroidManifest.xml").readText()
    private val code = sources.walk().filter { it.extension == "kt" }.associateWith { it.readText() }

    @Test
    fun `étant donné la promesse « rien ne quitte le téléphone », quand on lit le manifeste, alors Internet n'est pas demandé`() {
        assertFalse("android.permission.INTERNET" in manifest)
        assertTrue("les rapports de crash attendent l'accord", Regex("""crashlytics_collection_enabled"\s+android:value="false"""").containsMatchIn(manifest))
    }

    @Test
    fun `étant donné les autorisations annoncées, quand on lit le manifeste, alors il n'y en a pas une de plus`() {
        val asked = Regex("""<uses-permission android:name="android\.permission\.(\w+)""").findAll(manifest).map { it.groupValues[1] }.toSet()
        val shooting = setOf("CAMERA", "VIBRATE", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION")
        // Finir les photos quand on quitte l'app juste après, et le dire si cela dure.
        assertEquals(shooting + setOf("FOREGROUND_SERVICE", "POST_NOTIFICATIONS"), asked)
    }

    @Test
    fun `étant donné les droits du fabricant, quand on lit le code, alors aucune de ses commandes privées n'y est nommée`() {
        val private = Regex("""com\.(sony|sonymobile|sonyericsson)\.[a-z]""", RegexOption.IGNORE_CASE)
        code.forEach { (file, text) -> assertFalse(file.path, private.containsMatchIn(text)) }
        assertFalse(private.containsMatchIn(manifest))
    }

    @Test
    fun `étant donné un pilote fragile, quand la cadence change, alors c'est seulement avec la session`() {
        val writers = code.filterValues { "CONTROL_AE_TARGET_FPS_RANGE," in it }.keys.map { it.name }
        assertEquals("la cadence ne s'écrit qu'à un endroit", listOf("Requests.kt"), writers)
        val requests = code.entries.first { it.key.name == "Requests.kt" }.value
        assertEquals(1, Regex("CONTROL_AE_TARGET_FPS_RANGE").findAll(requests).count())
    }

    @Test
    fun `étant donné un pilote qui s'arrête sur une pose trop longue, quand l'app en impose une, alors elle reste dans la plage annoncée`() {
        val writers = code.flatMap { (file, text) -> text.lines().filter { "SENSOR_EXPOSURE_TIME," in it }.map { file.name to it } }
        assertEquals("la pose ne s'écrit qu'à un endroit", listOf("Requests.kt"), writers.map { it.first })
        assertTrue("coerceIn(spec.poses.nanos)" in writers.single().second)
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

    @Test
    fun `étant donné la règle « jamais de texte en dur », quand on lit les écrans, alors chaque texte vient des ressources`() {
        val literal = Regex("""(?<![A-Za-z])Text\(\s*"([^"$]*[A-Za-zÀ-ÿ][^"]*)"""")
        val spoken = Regex("""(contentDescription|stateDescription|paneTitle) = "[^"$]""")
        code.filterKeys { "/ui/" in it.path }.forEach { (file, text) ->
            assertFalse("${file.name} : ${literal.find(text)?.value}", literal.containsMatchIn(text))
            assertFalse("${file.name} : ${spoken.find(text)?.value}", spoken.containsMatchIn(text))
        }
    }

    @Test
    fun `étant donné ce que l'app reprend d'ailleurs, quand on la livre, alors les licences sont dedans`() {
        val folder = File(sources, "assets/licenses")
        listOf("Apache-2.0.txt", "Barlow-OFL.txt", "Barlow-Semi-Condensed-OFL.txt", "README.txt").forEach { assertTrue(it, File(folder, it).length() > 100) }
    }

    /** Les pluriels comptent autant de textes que de formes ; seules les formes communes aux langues sont comparées. */
    private fun texts(folder: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(sources, "res/$folder/strings.xml"))
        val strings = document.getElementsByTagName("string").elements().filter { it.getAttribute("translatable") != "false" }
            .associate { it.getAttribute("name") to it.textContent }
        val plurals = document.getElementsByTagName("plurals").elements().flatMap { plural ->
            plural.getElementsByTagName("item").elements()
                .filter { it.getAttribute("quantity") != "many" }
                .map { "${plural.getAttribute("name")}/${it.getAttribute("quantity")}" to it.textContent }
        }
        return strings + plurals
    }

    private fun NodeList.elements() = (0 until length).map { item(it) as Element }

    private fun placeholders(text: String) = Regex("""%\d\$[ds]""").findAll(text).map { it.value }.sorted().toList()
}

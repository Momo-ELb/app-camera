package be.elbejjati.camera.diagnostic.engine

import be.elbejjati.camera.diagnostic.model.Answer
import be.elbejjati.camera.diagnostic.model.Finding
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.Question
import be.elbejjati.camera.diagnostic.model.Status
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.model.objects
import be.elbejjati.camera.diagnostic.model.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ReportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val report = Report(
        phone = "Xperia",
        stamp = "app 0.1.0, Android 16",
        lenses = listOf(Lens("2", LensRole.MAIN, 24.0), Lens("9", LensRole.OTHER, null)),
        records = listOf(ProbeRecord("raw.2", Outcome.DONE, 40), ProbeRecord("fullres.2", Outcome.CRASHED, 0, error = "tombé")),
        findings = listOf(
            Finding(Question.CAMERAS, Status.OPEN, Answer.Ratio(5, 5)),
            Finding(Question.TORCH, Status.OPEN, Answer.Levels(45)),
            Finding(Question.RAW_STREAM, Status.OPEN, Answer.Measure("30 fps")),
            Finding.unknown(Question.MACRO, Word.FAILED),
        ),
    )

    @Test
    fun `le résumé tient en quelques lignes et cite les tests ratés`() {
        val lines = report.summary().lines()
        assertTrue("CAMERAS = OPEN, 5/5" in lines)
        assertTrue("RAW_STREAM = OPEN, 30 fps" in lines)
        assertTrue("MACRO = UNKNOWN, FAILED" in lines)
        assertTrue("! fullres.2 CRASHED tombé" in lines)
    }

    @Test
    fun `le fichier partagé contient les mesures, le résumé et les photos`() {
        val photo = folder.newFile("photo-2.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val bytes = ByteArrayOutputStream().also { report.writeTo(it, listOf(photo)) }.toByteArray()
        val entries = unzip(bytes)
        assertEquals(listOf("rapport.json", "resume.txt", "mesures/photo-2.jpg"), entries.keys.toList())
        assertEquals(3, entries.getValue("mesures/photo-2.jpg").size)
        val json = Json.parseToJsonElement(entries.getValue("rapport.json").decodeToString()) as JsonObject
        assertEquals("Xperia", json.text("phone"))
        assertEquals(2, json.objects("records").size)
        assertEquals("MAIN", json.objects("lenses").first().text("role"))
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
    }
}

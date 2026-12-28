package be.elbejjati.camera.diagnostic

import android.Manifest
import android.media.MediaCodec
import android.util.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.camera.Outputs
import be.elbejjati.camera.diagnostic.camera.VideoCase
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.number
import be.elbejjati.camera.diagnostic.model.text
import be.elbejjati.camera.diagnostic.probes.VideoProbes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Un vrai enregistrement, de la caméra à l'encodeur. L'émulateur n'encode pas la 4K : sans cet essai en petit, le chemin
 * vidéo du diagnostic ne serait parcouru pour la première fois que sur le téléphone.
 */
@RunWith(AndroidJUnit4::class)
class VideoPathTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val lab = CameraLab(InstrumentationRegistry.getInstrumentation().targetContext)
    private val id = lab.manager.cameraIdList.first()

    @Test
    fun uneCadenceAnnonceeEstEnregistree() = checkRecording(fps = 30, way = "RANGE")

    @Test
    fun uneCadenceNonAnnonceeEstReglee() = checkRecording(fps = 25, way = "MANUAL")

    private fun checkRecording(fps: Int, way: String) {
        val result = record(fps)
        assertTrue("Images encodées : $result", (result.number("frames") ?: 0.0) >= fps)
        assertTrue("Débit : $result", (result.number("megabits") ?: 0.0) > 0)
        assertEquals("Façon : $result", way, result.text("way"))
    }

    private fun record(fps: Int): JsonObject = runBlocking {
        VideoProbes(lab).record(Lens(id, LensRole.MAIN, focal35 = null), VideoCase(smallSize(), fps, bitrate = BITRATE))
    }

    /** La plus grande taille que l'encodeur logiciel d'Android accepte. */
    private fun smallSize(): Size = Outputs.map(lab.characteristics(id)).getOutputSizes(MediaCodec::class.java)
        .filter { it.width <= SOFTWARE_LIMIT && it.height <= SOFTWARE_LIMIT }
        .maxBy { it.width * it.height }

    private companion object {
        const val SOFTWARE_LIMIT = 512
        const val BITRATE = 1_000_000
    }
}

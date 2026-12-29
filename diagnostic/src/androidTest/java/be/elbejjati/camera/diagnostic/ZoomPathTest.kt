package be.elbejjati.camera.diagnostic

import android.Manifest
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import be.elbejjati.camera.diagnostic.camera.CameraLab
import be.elbejjati.camera.diagnostic.engine.ProbeProgress
import be.elbejjati.camera.diagnostic.model.Lens
import be.elbejjati.camera.diagnostic.model.LensRole
import be.elbejjati.camera.diagnostic.model.objects
import be.elbejjati.camera.diagnostic.model.text
import be.elbejjati.camera.diagnostic.probes.DuoProbe
import be.elbejjati.camera.diagnostic.probes.ZoomProbes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Les essais du zoom qui demandent plusieurs objectifs. L'émulateur n'en a qu'un à l'arrière : la caméra avant tient ici le rôle du second.
 * Seul compte le déroulement, le résultat n'a de sens que sur un vrai téléphone.
 */
@RunWith(AndroidJUnit4::class)
class ZoomPathTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val lab = CameraLab(InstrumentationRegistry.getInstrumentation().targetContext)
    private val kept = HashMap<String, JsonElement>()
    private val progress = object : ProbeProgress {
        override fun step(done: Int, total: Int) = Unit
        override fun keep(name: String, value: JsonElement) {
            kept[name] = value
        }
    }
    private val first = Lens("0", LensRole.MAIN, 24.0)
    private val second = Lens("1", LensRole.TELE, 70.0)

    private fun told(name: String, data: JsonObject) = data.also { Log.i("ZoomPathTest", "$name : $it") }

    private fun canOpenAll() = runBlocking { listOf(first, second).forEach { assertNotNull(lab.awaitRecovery(it.id)) } }

    @Test
    fun deuxObjectifsALaFoisDonnentToujoursUneReponse() = runBlocking {
        assumeTrue(lab.manager.cameraIdList.toList().containsAll(listOf(first.id, second.id)))
        for (busy in listOf(false, true)) {
            val changes = told("busy $busy", DuoProbe(lab).measure(first, second, busy, progress)).objects("changes")
            assertTrue("$changes", changes.isNotEmpty() && changes.all { it.text("refused") != null || "beside" in it && "after" in it })
            assertEquals("gardé même si la suite échoue", changes, kept["changes"]?.let { JsonObject(mapOf("changes" to it)).objects("changes") })
        }
        canOpenAll()
    }

    @Test
    fun laCameraCombineeZoomeAvecSonRawAuReposOuUneSessionNeuve() = runBlocking {
        val combined = Lens(second.id, LensRole.LOGICAL, 24.0)
        assumeTrue(combined.id in lab.manager.cameraIdList)
        val zoom = ZoomProbes(lab)
        assertTrue(told("rest", zoom.rest(combined)).objects("steps").isNotEmpty())
        assertTrue(told("restarts", zoom.restarts(combined, progress)).objects("sessions").isNotEmpty())
        canOpenAll()
    }
}

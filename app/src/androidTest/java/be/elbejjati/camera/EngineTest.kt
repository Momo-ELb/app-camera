package be.elbejjati.camera

import android.Manifest
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import be.elbejjati.camera.engine.Aim
import be.elbejjati.camera.engine.Camera2Engine
import be.elbejjati.camera.engine.Lookout
import be.elbejjati.camera.engine.PhotoRequest
import be.elbejjati.camera.engine.Watchman
import be.elbejjati.camera.model.BurstSpeed
import be.elbejjati.camera.model.ExifWriter
import be.elbejjati.camera.model.Format
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Le moteur seul, sur la caméra de l'émulateur : l'analyse reçoit bien des images. La scène de l'émulateur n'a ni visage ni
 * QR code, donc l'écran ne peut pas le dire.
 */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    /** Durée d'une recherche : un modèle lent laisse à la session le temps de se fermer pendant qu'il lit l'image. */
    @Volatile
    private var slowness = 0L
    private val searches = AtomicInteger()
    private val scans = AtomicInteger()
    private val size = MutableStateFlow(0 to 0)
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine = Camera2Engine(
        manager = app.getSystemService(CameraManager::class.java),
        watchman = Watchman(
            faces = { planes, _ ->
                size.value = planes.width to planes.height
                SystemClock.sleep(slowness)
                planes.light(ByteArray(planes.lightSize))
                searches.incrementAndGet()
                emptyList()
            },
            codes = {
                scans.incrementAndGet()
                null
            },
        ),
        exif = ExifWriter("Test", "Test", "Test"),
    )
    private val handler = Handler(HandlerThread("viseur").apply { start() }.looper)
    private lateinit var viewfinder: ImageReader

    @Before
    fun open() = runBlocking {
        val camera = withTimeout(OPEN_MS) { engine.cameras.filterNotNull().first() }.run { back ?: front }!!
        viewfinder = ImageReader.newInstance(camera.preview.width, camera.preview.height, ImageFormat.PRIVATE, 4, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        viewfinder.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
        engine.aim(Aim(camera, Format.FOUR_THIRDS))
        engine.look(Lookout(faces = true, codes = true, rotation = 90))
        engine.show(viewfinder.surface)
        engine.open()
        withTimeout(OPEN_MS) { engine.state.first { it.live } }
        Unit
    }

    @After
    fun close() {
        engine.close()
        engine.show(null)
        viewfinder.close()
    }

    private fun seesAgain(moment: String) {
        val (faces, codes) = searches.get() to scans.get()
        val limit = SystemClock.elapsedRealtime() + SIGHT_MS
        while (searches.get() < faces + 3 || scans.get() < codes + 3) {
            assertTrue("$moment : ${searches.get() - faces} recherches de visages, ${scans.get() - codes} de QR codes", SystemClock.elapsedRealtime() < limit)
            SystemClock.sleep(50)
        }
    }

    @Test
    fun lAnalyseRecoitDesImagesAvantEtApresUnePhoto() = runBlocking {
        seesAgain("à l'ouverture")
        val (width, height) = size.value
        assertTrue("$width × $height", width in 320..960 && height in 240..width)
        assertTrue("une vraie photo", engine.photo(PhotoRequest(90)).jpeg.size > 10_000)
        seesAgain("après une photo")
    }

    @Test
    fun uneRafaleSuspendLAnalysePuisLaRend() = runBlocking {
        seesAgain("à l'ouverture")
        val speed = MutableStateFlow<BurstSpeed?>(BurstSpeed.SLOW)
        val taken = AtomicInteger()
        val photos = async { engine.burst(PhotoRequest(90), speed) { if (taken.incrementAndGet() >= 3) speed.value = null }.toList() }
        val kept = withTimeout(BURST_MS) { photos.await() }.size
        assertTrue("$kept photos", kept >= 3)
        assertEquals("autant de photos que d'images prises", taken.get(), kept)
        withTimeout(OPEN_MS) { engine.state.first { it.live } }
        seesAgain("après la rafale")
    }

    @Test
    fun fermerPendantUneRechercheNeFaitRienTomber() = runBlocking {
        slowness = 70
        repeat(8) {
            seesAgain("tour $it")
            engine.close()
            withTimeout(OPEN_MS) { engine.state.first { state -> !state.live } }
            engine.open()
            withTimeout(OPEN_MS) { engine.state.first { state -> state.live } }
        }
        seesAgain("à la fin")
    }

    private companion object {
        const val OPEN_MS = 30_000L
        const val SIGHT_MS = 15_000L
        const val BURST_MS = 40_000L
    }
}

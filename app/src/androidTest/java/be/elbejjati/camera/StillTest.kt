package be.elbejjati.camera

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import be.elbejjati.camera.model.Pixels
import be.elbejjati.camera.ui.viewfinder.Picture
import be.elbejjati.camera.ui.viewfinder.Preview
import be.elbejjati.camera.ui.viewfinder.Still
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Pendant qu'un objectif s'ouvre, l'écran garde la dernière image du précédent. Seul un vrai écran sait en faire une copie. */
@RunWith(AndroidJUnit4::class)
class StillTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var surface by mutableStateOf<Surface?>(null)
    private var left by mutableStateOf<Float?>(null)
    private var mm by mutableFloatStateOf(24f)

    /** Envoie une image, comme le ferait la caméra, et lui laisse le temps d'arriver à l'écran. */
    private fun send(draw: Canvas.() -> Unit) {
        surface!!.run { unlockCanvasAndPost(lockCanvas(null).apply(draw)) }
        SystemClock.sleep(SHOWN_MS)
    }

    /** L'objectif change : l'app garde l'image affichée. */
    private fun leave(from: Float) {
        left = from
        compose.waitForIdle()
        SystemClock.sleep(SHOWN_MS)
    }

    /** Attend ces couleurs au milieu et dans un coin de l'écran. */
    private fun shows(what: String, middle: Int, corner: Int) {
        val limit = SystemClock.elapsedRealtime() + WAIT_MS
        while (true) {
            compose.waitForIdle()
            val (here, there) = compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap().run { getPixel(width / 2, height / 2) to getPixel(width / 12, height / 12) }
            if (here looksLike middle && there looksLike corner) return
            assertTrue("$what : #%08X au milieu, #%08X dans le coin".format(here, there), SystemClock.elapsedRealtime() < limit)
            SystemClock.sleep(POLL_MS)
        }
    }

    private infix fun Int.looksLike(other: Int) =
        abs(Color.red(this) - Color.red(other)) < CLOSE && abs(Color.green(this) - Color.green(other)) < CLOSE && abs(Color.blue(this) - Color.blue(other)) < CLOSE

    @Test
    fun laDerniereImageSuitLeZoomPuisSEfface() {
        compose.setContent {
            val picture = remember { Picture() }
            Box(Modifier.size(180.dp, 240.dp).clipToBounds().testTag(TAG)) {
                Preview(Pixels(WIDTH, HEIGHT), picture, { surface = it }, Modifier.fillMaxSize())
                Still(picture, left, mm, Modifier.fillMaxSize())
            }
        }
        compose.waitUntil("surface prête", WAIT_MS) { surface != null }
        // Un carré rouge au milieu d'un fond bleu.
        send {
            drawColor(Color.BLUE)
            drawRect(WIDTH / 4f, HEIGHT / 4f, WIDTH * 3 / 4f, HEIGHT * 3 / 4f, Paint().apply { color = Color.RED })
        }
        leave(from = 24f)
        send { drawColor(Color.GREEN) }
        shows("la dernière image cache la suivante", Color.RED, Color.BLUE)
        mm = 60f
        shows("elle grandit avec le zoom", Color.RED, Color.RED)
        mm = 16f
        shows("elle rapetisse avec lui, et la suivante apparaît autour", Color.RED, Color.GREEN)
        left = null
        shows("elle lui laisse la place", Color.GREEN, Color.GREEN)

        mm = 24f
        leave(from = 24f)
        send { drawColor(Color.YELLOW) }
        shows("la fois d'après garde l'image d'après", Color.GREEN, Color.GREEN)
        left = null
        shows("puis s'efface aussi", Color.YELLOW, Color.YELLOW)
    }

    private companion object {
        const val TAG = "viseur"
        const val WIDTH = 1440
        const val HEIGHT = 1080
        const val WAIT_MS = 10_000L
        const val SHOWN_MS = 500L
        const val POLL_MS = 100L
        const val CLOSE = 24
    }
}

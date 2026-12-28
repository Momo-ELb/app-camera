package be.elbejjati.camera

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import be.elbejjati.camera.ui.CameraApp
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.PhotoKeys
import be.elbejjati.camera.ui.theme.CameraTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model: CameraViewModel by viewModels()
    private val keys by lazy { PhotoKeys(model) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overLockScreen(intent)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.attributes = window.attributes.apply {
            // L'écran tourne sans fondu ni image figée : le viseur ne s'arrête pas.
            rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
        }
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
        }
        setContent { CameraTheme { CameraApp(model, this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        overLockScreen(intent)
    }

    /** L'app s'ouvre par-dessus l'écran verrouillé seulement quand on l'a demandée de là. */
    private fun overLockScreen(intent: Intent) {
        val asked = intent.action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
        setShowWhenLocked(asked)
        setTurnScreenOn(asked)
    }

    override fun onStart() {
        super.onStart()
        val allowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        model.started(allowed, locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked)
    }

    override fun onStop() {
        model.stopped()
        super.onStop()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = keys.handle(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = keys.handle(event) || super.onKeyUp(keyCode, event)

    override fun onUserInteraction() {
        super.onUserInteraction()
        model.touched()
    }
}

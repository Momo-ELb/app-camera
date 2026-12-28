package be.elbejjati.camera.diagnostic

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.elbejjati.camera.diagnostic.model.KeyPress
import be.elbejjati.camera.diagnostic.model.Word
import be.elbejjati.camera.diagnostic.phone.FileReportExporter
import be.elbejjati.camera.diagnostic.ui.DiagnosticActions
import be.elbejjati.camera.diagnostic.ui.DiagnosticEvent
import be.elbejjati.camera.diagnostic.ui.DiagnosticScreen
import be.elbejjati.camera.diagnostic.ui.DiagnosticViewModel
import be.elbejjati.camera.diagnostic.ui.Stage
import be.elbejjati.camera.diagnostic.ui.theme.DiagnosticTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity(), DiagnosticActions {
    private val model: DiagnosticViewModel by viewModels()

    /** Sans micro, seul le test des micros échoue : la caméra suffit pour commencer. */
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.CAMERA] == true || hasCamera()) model.start() else model.cameraDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.stage is Stage.Running) { keepScreenOn(state.stage is Stage.Running) }
            LaunchedEffect(Unit) { model.events.collect(::handle) }
            DiagnosticTheme { DiagnosticScreen(state, this) }
        }
    }

    /** De retour des réglages, l'autorisation a pu changer. */
    override fun onResume() {
        super.onResume()
        model.onVisible(true)
        if (hasCamera()) model.cameraAllowed()
    }

    override fun onStop() {
        super.onStop()
        model.onVisible(false)
    }

    /** La touche photo n'arrive qu'à l'activité ; elle est transmise à l'étape qui l'attend. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = transmit(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = transmit(event) || super.onKeyUp(keyCode, event)

    private fun transmit(event: KeyEvent): Boolean {
        val press = KeyPress(event.keyCode, event.scanCode, event.action == KeyEvent.ACTION_DOWN, event.repeatCount, event.eventTime)
        return model.onKey(press, external = event.device?.isExternal == true)
    }

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun handle(event: DiagnosticEvent) = when (event) {
        is DiagnosticEvent.Share -> send(event.report)
        is DiagnosticEvent.Copy -> getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), event.summary))
    }

    private fun send(report: Uri) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType(FileReportExporter.MIME)
            .putExtra(Intent.EXTRA_STREAM, report)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, getString(R.string.share_report)))
    }

    override fun start() = permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))

    override fun launchTests() = model.launchTests()

    override fun stop() = model.pause()

    override fun restart() = model.restart()

    override fun openSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun skip() = model.skip()

    override fun keepShutterKey() = model.keepShutterKey()

    override fun answerLaunch(opened: Word) = model.answerLaunch(opened)

    override fun startFace() = model.startFace()

    override fun checkAccessories() = model.checkAccessories()

    override fun noAccessories() = model.noAccessories()

    override fun includePhotos(include: Boolean) = model.includePhotos(include)

    override fun share() = model.share()

    override fun copySummary() = model.copySummary()
}

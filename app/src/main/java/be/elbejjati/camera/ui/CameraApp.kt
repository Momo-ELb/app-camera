package be.elbejjati.camera.ui

import android.Manifest
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.elbejjati.camera.ui.sheets.Welcome
import be.elbejjati.camera.ui.sheets.WelcomeActions
import be.elbejjati.camera.ui.sheets.WelcomeState
import be.elbejjati.camera.ui.theme.Tones

private const val CAMERA = Manifest.permission.CAMERA
private val PLACE = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
private const val JSON = "application/json"

/** L'app entière, et ses échanges avec Android : autorisations, fichiers, autres apps. */
@Composable
fun CameraApp(model: CameraViewModel, activity: ComponentActivity) {
    val state by model.state.collectAsStateWithLifecycle()
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        val granted = answers[CAMERA] == true
        val hopeless = !granted && !activity.shouldShowRequestPermissionRationale(CAMERA) && state.stage == Stage.CAMERA
        if (PLACE.any { it in answers }) model.locationAnswered(PLACE.any { answers[it] == true })
        // Android ne pose plus la question après deux refus : ses réglages sont alors le seul chemin.
        if (hopeless) model.ask(Effect.AppSettings) else model.permission(granted)
    }
    val place = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers -> model.locationAnswered(answers.values.any { it }) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON)) { it?.let(model::saveSettings) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::loadSettings) }
    val outside = remember(activity) { Outside(activity) }
    LaunchedEffect(model) {
        model.effects.collect { effect ->
            when (effect) {
                Effect.AskCamera -> camera.launch(arrayOf(CAMERA))
                Effect.AskLocation -> place.launch(PLACE.toTypedArray())
                Effect.SaveSettings -> save.launch(outside.backupName())
                Effect.LoadSettings -> load.launch(arrayOf(JSON, "*/*"))
                Effect.Close -> activity.finish()
                else -> outside.open(effect)?.let { model.notes.show(Note(it)) }
            }
        }
    }
    WindowRules(state, activity)
    ReportDrawnWhen { state.live || state.stage == Stage.WELCOME }
    Box(Modifier.fillMaxSize().background(Tones.Ground)) {
        when (state.stage) {
            Stage.LOADING -> Unit
            Stage.WELCOME -> {
                val portrait = LocalConfiguration.current.let { it.screenHeightDp >= it.screenWidthDp }
                val wanted = if (state.settings.position) arrayOf(CAMERA) + PLACE else arrayOf(CAMERA)
                Welcome(WelcomeState(state.settings, state.crashReports, state.cameraRefused), portrait, welcomeActions(model) { camera.launch(wanted) })
            }
            Stage.TIPS, Stage.CAMERA -> CameraScreen(model, state)
        }
    }
}

private fun welcomeActions(model: CameraViewModel, allow: () -> Unit) = object : WelcomeActions {
    // La question d'Android viendra avec celle de la caméra : une seule fois, pas deux.
    override fun position(wanted: Boolean) = model.change { copy(position = wanted) }
    override fun crashReports(allowed: Boolean) = model.change { copy(crashReports = allowed) }
    override fun allowCamera() = allow()
    override fun openAppSettings() = model.ask(Effect.AppSettings)
}

/** Ce que l'app demande à sa fenêtre : rester allumée, tourner ou pas, éclairer un visage. */
@Composable
private fun WindowRules(state: ScreenState, activity: ComponentActivity) {
    val awake = state.stage == Stage.CAMERA
    val lit = state.light != null
    val locked = state.settings.rotationLocked
    SideEffect {
        val window = activity.window
        if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val brightness = if (lit) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window.attributes.screenBrightness != brightness) window.attributes = window.attributes.apply { screenBrightness = brightness }
        val orientation = if (locked) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        if (activity.requestedOrientation != orientation) activity.requestedOrientation = orientation
    }
}

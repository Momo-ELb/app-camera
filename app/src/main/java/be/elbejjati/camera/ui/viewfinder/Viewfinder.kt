package be.elbejjati.camera.ui.viewfinder

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.elbejjati.camera.R
import be.elbejjati.camera.model.SensorPoint
import be.elbejjati.camera.model.SensorView
import be.elbejjati.camera.model.ViewPoint
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.FocusHandler
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones

/**
 * L'image, et ce qui se pose dessus. Au repos, rien ne la couvre.
 *
 * @param rotation rotation de la fenêtre, en degrés.
 */
@Composable
fun Viewfinder(state: ScreenState, rotation: Int, model: CameraViewModel, modifier: Modifier = Modifier) {
    val camera = state.camera
    Box(modifier.clipToBounds().background(Tones.Recess)) {
        if (camera == null) return@Box
        val view = remember(camera, rotation) { SensorView(camera.sensorOrientation, camera.facing, rotation) }
        val picture = remember { Picture() }
        key(camera.preview) { Preview(camera.preview, picture, model::surface, Modifier.fillMaxSize()) }
        Still(picture, state.zoom.left, state.zoom.mm, Modifier.fillMaxSize())
        FrameAndGrid(state.format, state.settings.grid, view.portrait, Modifier.fillMaxSize())
        if (state.settings.level && state.pictured && state.sheet == null) LiveLevel(model, rotation)
        Found(state.face.takeIf { state.mark == null }, state.code, view, Modifier.fillMaxSize())
        TouchLayer(state, view, model)
        state.mark?.takeIf { it.shown }?.let { mark ->
            val most = state.aimed?.exposureThirds?.coerceAtLeast(1) ?: 1
            FocusFrame(mark, view.toView(mark.at), state.exposure / most.toFloat(), Modifier.fillMaxSize())
        }
        Cover(state.pictured, Modifier.fillMaxSize())
        Blink(state.shots, Modifier.fillMaxSize())
        Countdown(state.countdown, Modifier.fillMaxSize())
        if (state.review == null) Foot(state, model)
    }
}

@Composable
private fun LiveLevel(model: CameraViewModel, rotation: Int) {
    val tilt = remember(rotation) { model.level.tilt(rotation) }.collectAsStateWithLifecycle(null)
    Level(tilt, Modifier.fillMaxSize())
}

/** En bas de l'image : un message, sinon les verrous, sinon ce que l'app fait d'elle-même. Jamais deux choses à la fois. */
@Composable
private fun BoxScope.Foot(state: ScreenState, model: CameraViewModel) {
    val mark = state.mark
    // Un volet ouvert couvre le bas de l'image : il affiche lui-même la réponse.
    val note = state.note?.takeUnless { state.sheet != null && it.kind.answers }
    if (state.note == null && mark?.locks != null) {
        LockChips(mark, model.focus::toggleLock, Modifier.align(Alignment.BottomCenter).padding(12.dp))
    } else if (state.note == null && state.burst == null) {
        Row(Modifier.align(Alignment.BottomStart).padding(12.dp), Arrangement.spacedBy(8.dp)) {
            if (state.zoom.macro) MacroChip(model.zoom::macroOff)
            // À côté de la macro, une seule aide tient sur l'image : le mouvement, qui se joue à l'instant même.
            state.helps.takeLast(if (state.zoom.macro) 1 else 2).forEach { help ->
                HelpChip(help, help in state.refused, state.scene.shutterNs, { model.toggle(help) })
            }
        }
    }
    NoteCard(note, model::answer, model.notes::expire, Modifier.align(Alignment.BottomCenter).padding(12.dp))
}

/** Reçoit les gestes, et les traduit en points du capteur : ils restent justes quand l'écran tourne. */
@Composable
private fun BoxScope.TouchLayer(state: ScreenState, view: SensorView, model: CameraViewModel) {
    val current by rememberUpdatedState(state)
    val sensor by rememberUpdatedState(view)
    var startExposure by remember { mutableIntStateOf(0) }
    val actions = remember(model) {
        object : ViewfinderActions {
            override fun tap(at: ViewPoint) = model.tap(sensor.toSensor(at))
            override fun doubleTap() {
                if (current.doubleTapFlips) model.flip()
            }

            override fun hold(at: ViewPoint) {
                if (!current.busy) model.focus.hold(sensor.toSensor(at))
            }

            override fun slide(distance: Float, starting: Boolean) {
                if (current.mark == null) return
                if (starting) startExposure = current.exposure
                model.focus.brighten(FocusHandler.thirds(startExposure, distance))
            }

            override fun pinch(factor: Float, starting: Boolean) {
                if (current.busy) return
                if (starting) model.zoom.dragStart()
                model.zoom.pinch(factor)
            }

            override fun twoFingerTap() = model.focus.release()
        }
    }
    val name = stringResource(R.string.viewfinder)
    val focus = stringResource(R.string.focus_center)
    val lock = stringResource(R.string.lock_center)
    val release = stringResource(R.string.back_to_auto)
    Box(
        Modifier
            .matchParentSize()
            .testTag(TestTags.VIEWFINDER)
            .viewfinderGestures { actions }
            .semantics {
                contentDescription = name
                onClick(focus) {
                    model.tap(CENTER)
                    true
                }
                customActions = listOf(
                    CustomAccessibilityAction(lock) {
                        model.focus.hold(CENTER)
                        true
                    },
                    CustomAccessibilityAction(release) {
                        model.focus.release()
                        true
                    },
                )
            },
    )
}

private val CENTER = SensorPoint(0.5f, 0.5f)

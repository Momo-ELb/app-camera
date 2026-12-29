package be.elbejjati.camera.ui.review

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.R
import be.elbejjati.camera.ui.CameraViewModel
import be.elbejjati.camera.ui.Review
import be.elbejjati.camera.ui.ReviewHandler
import be.elbejjati.camera.ui.ScreenState
import be.elbejjati.camera.ui.TestTags
import be.elbejjati.camera.ui.theme.Tones
import be.elbejjati.camera.ui.theme.Type
import be.elbejjati.camera.ui.viewfinder.NoteCard
import kotlin.math.abs

/** La photo, par-dessus l'image de la caméra. Garder le doigt dessus montre ce qu'elle était avant le traitement. */
@Composable
fun ReviewPane(state: ScreenState, model: CameraViewModel, modifier: Modifier = Modifier) {
    val review = state.review
    // La dernière photo reste affichée pendant qu'elle s'efface.
    var shown by remember { mutableStateOf(review) }
    if (review != null) shown = review
    AnimatedVisibility(review != null, modifier, enter = fadeIn(tween(QUICK_MS)), exit = fadeOut(tween(QUICK_MS))) {
        Box(Modifier.fillMaxSize().background(Tones.Recess)) {
            Crossfade(shown?.shown, animationSpec = tween(QUICK_MS), label = "photo") { Photo(it) }
            TouchLayer(model.review)
            if (shown?.shows == Review.Shows.BEFORE) BeforeLabel(Modifier.align(Alignment.TopStart).padding(12.dp))
            // Un volet ouvert affiche lui-même la réponse à ses gestes.
            val note = state.note?.takeUnless { state.sheet != null && it.kind.answers }
            NoteCard(note, model::answer, model.notes::expire, Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
    }
}

@Composable
private fun Photo(image: Bitmap?) {
    if (image == null) return
    Image(remember(image) { image.asImageBitmap() }, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
}

@Composable
private fun BeforeLabel(modifier: Modifier) = Text(
    stringResource(R.string.before_help),
    modifier.clip(RoundedCornerShape(20.dp)).background(Tones.Veil).padding(horizontal = 15.dp, vertical = 9.dp).semantics { liveRegion = LiveRegionMode.Polite },
    style = Type.Pill,
    color = Tones.Ink,
)

@Composable
private fun TouchLayer(actions: ReviewHandler) {
    val name = stringResource(R.string.photo_shown)
    val previous = stringResource(R.string.photo_previous)
    val next = stringResource(R.string.photo_next)
    Box(
        Modifier
            .fillMaxSize()
            .testTag(TestTags.REVIEW)
            .pointerInput(actions) { photoGestures(actions) }
            .semantics {
                contentDescription = name
                customActions = listOf(
                    CustomAccessibilityAction(previous) {
                        actions.turn(older = true)
                        true
                    },
                    CustomAccessibilityAction(next) {
                        actions.turn(older = false)
                        true
                    },
                )
            },
    )
}

/** Un doigt posé montre l'avant ; un doigt qui glisse vers la gauche fait venir la photo d'avant, comme dans une galerie. */
private suspend fun PointerInputScope.photoGestures(actions: ReviewHandler) = awaitEachGesture {
    val down = awaitFirstDown()
    var held = false
    var turned = false
    var pressed = true
    while (pressed) {
        val change = if (held || turned) awaitPointerEvent().changes else withTimeoutOrNull(HOLD_MS) { awaitPointerEvent().changes }
        val finger = change?.firstOrNull { it.id == down.id }
        if (change == null) {
            held = true
            actions.before(true)
        } else if (finger == null) {
            break
        } else {
            pressed = finger.pressed
            val across = finger.position.x - down.position.x
            if (!held && !turned && abs(across) > SWIPE_DP * density && abs(across) > 2 * abs(finger.position.y - down.position.y)) {
                turned = true
                actions.turn(older = across < 0)
            }
            finger.consume()
        }
    }
    if (held) actions.before(false)
}

private const val QUICK_MS = 140
private const val HOLD_MS = 180L
private const val SWIPE_DP = 48

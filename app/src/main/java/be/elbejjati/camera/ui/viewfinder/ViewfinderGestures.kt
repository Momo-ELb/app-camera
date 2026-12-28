package be.elbejjati.camera.ui.viewfinder

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import be.elbejjati.camera.model.ViewPoint
import kotlin.math.abs

/** Ce qu'on peut faire du doigt sur l'image. */
interface ViewfinderActions {
    fun tap(at: ViewPoint)
    fun doubleTap()
    fun hold(at: ViewPoint)

    /** @param distance glissement vers le haut depuis le début du geste, en dp. */
    fun slide(distance: Float, starting: Boolean)
    fun pinch(factor: Float, starting: Boolean)
    fun twoFingerTap()
}

/**
 * Tous les gestes du viseur dans une seule boucle. Le toucher répond dès que le doigt se lève, sans attendre un éventuel
 * second : le focus part tout de suite, et un double toucher change ensuite de caméra.
 */
fun Modifier.viewfinderGestures(actions: () -> ViewfinderActions): Modifier = pointerInput(Unit) {
    var lastTap = 0L
    var lastPlace = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown()
        val end = follow(down.position, down.uptimeMillis, actions())
        if (end == Gesture.TAP) {
            val again = down.uptimeMillis - lastTap < DOUBLE_MS && (down.position - lastPlace).getDistance() < DOUBLE_DP * density
            if (again) actions().doubleTap() else actions().tap(place(down.position))
            lastTap = if (again) 0 else down.uptimeMillis
            lastPlace = down.position
        }
        if (end == Gesture.TWO_FINGER_TAP) actions().twoFingerTap()
    }
}

private enum class Gesture { TAP, TWO_FINGER_TAP, OTHER }

private fun AwaitPointerEventScope.place(at: Offset) =
    ViewPoint((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f))

/** Suit le geste jusqu'à ce que tous les doigts soient levés. */
private suspend fun AwaitPointerEventScope.follow(start: Offset, startMs: Long, actions: ViewfinderActions): Gesture {
    var kind: Kind = Kind.WAITING
    var fingers = 1
    var spread = 1f
    var now = startMs
    while (true) {
        val event = nextEvent(kind, HOLD_MS - (now - startMs))
        if (event == null) {
            // Le doigt n'a pas bougé pendant une demi-seconde : verrouiller.
            if (fingers == 1) actions.hold(place(start))
            kind = Kind.DONE
            continue
        }
        now = event.changes.first().uptimeMillis
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        fingers = maxOf(fingers, pressed.size)
        if (pressed.size >= 2) {
            val zoom = event.calculateZoom()
            spread *= zoom
            if (kind == Kind.PINCH) actions.pinch(zoom, starting = false)
            if (kind == Kind.WAITING && abs(spread - 1) > PINCH_SLOP) {
                kind = Kind.PINCH
                actions.pinch(spread, starting = true)
            }
        } else if (fingers == 1) {
            val moved = start - pressed.first().position
            if (kind == Kind.SLIDE) actions.slide(moved.y / density, starting = false)
            if (kind == Kind.WAITING && moved.getDistance() > SLIDE_SLOP * density) {
                kind = Kind.SLIDE
                actions.slide(moved.y / density, starting = true)
            }
        }
        event.changes.forEach { it.consume() }
    }
    return if (kind != Kind.WAITING) Gesture.OTHER else if (fingers == 1) Gesture.TAP else Gesture.TWO_FINGER_TAP
}

private enum class Kind { WAITING, SLIDE, PINCH, DONE }

/** @return null quand rien n'a bougé pendant [patience] millisecondes. */
private suspend fun AwaitPointerEventScope.nextEvent(kind: Kind, patience: Long): PointerEvent? =
    if (kind == Kind.WAITING) withTimeoutOrNull(patience.coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()

private const val HOLD_MS = 480L
private const val DOUBLE_MS = 320L
private const val DOUBLE_DP = 48f
private const val SLIDE_SLOP = 8f
private const val PINCH_SLOP = 0.04f

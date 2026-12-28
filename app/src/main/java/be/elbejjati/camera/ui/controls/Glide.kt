package be.elbejjati.camera.ui.controls

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import be.elbejjati.camera.ui.Lay
import kotlinx.coroutines.channels.Channel

/**
 * Un réglage changé d'un seul geste : le doigt se pose sur son bouton, glisse et se lève. La réglette s'ouvre au-dessus de lui
 * et tourne du même chemin, comme une molette, puis se referme.
 */
@Stable
class Glide {
    /** Chemin du doigt le long de la réglette, en dp. Null quand aucun doigt ne glisse. */
    var distance by mutableStateOf<Float?>(null)
        private set

    /** Exposition au moment où le doigt s'est posé. */
    var from = 0
        private set

    /** Un geste vif finit avant que la réglette soit affichée : sa fin l'attend ici. */
    private val ends = Channel<Float>(Channel.CONFLATED)

    fun begin(from: Int) {
        ends.tryReceive()
        this.from = from
        distance = 0f
    }

    fun move(distance: Float) {
        this.distance = distance
    }

    /** @param lifted false quand Android a repris le geste pour lui : rien n'est alors choisi. */
    fun end(lifted: Boolean) {
        distance?.takeIf { lifted }?.let(ends::trySend)
        distance = null
    }

    suspend fun onEnd(act: (Float) -> Unit) {
        for (distance in ends) act(distance)
    }
}

/**
 * Glisser à partir d'un bouton ouvre sa réglette et la tourne. Un simple toucher reste un toucher.
 *
 * @param from exposition du moment.
 * @param onBegin ouvre la réglette, ou rend false quand ce n'est pas le moment.
 */
fun Modifier.glides(lay: Lay, glide: Glide, from: () -> Int, onBegin: () -> Boolean): Modifier = pointerInput(lay, glide) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = lay.along(down.position, density)
        val slid = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
        if (slid != null && onBegin()) {
            glide.begin(from())
            glide.move(lay.along(slid.position, density) - start)
            val lifted = drag(slid.id) { change ->
                glide.move(lay.along(change.position, density) - start)
                change.consume()
            }
            glide.end(lifted)
        }
    }
}

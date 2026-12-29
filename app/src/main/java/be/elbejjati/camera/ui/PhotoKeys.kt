package be.elbejjati.camera.ui

import android.view.KeyEvent

/**
 * La touche photo et les touches de volume. Le premier cran fait le focus, le second prend la photo ; les télécommandes
 * Bluetooth se font passer pour la touche de volume.
 */
class PhotoKeys(private val model: CameraViewModel) {
    /** @return true si la touche a servi. */
    fun handle(event: KeyEvent): Boolean {
        val pressed = event.action == KeyEvent.ACTION_DOWN
        val repeated = event.repeatCount > 0
        if (model.state.value.stage != Stage.CAMERA) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_FOCUS -> focus(pressed, repeated)
            KeyEvent.KEYCODE_CAMERA -> shoot(pressed, repeated)
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN ->
                return model.volume(event.keyCode == KeyEvent.KEYCODE_VOLUME_UP, pressed, repeated)
            else -> return false
        }
        return true
    }

    private fun focus(pressed: Boolean, repeated: Boolean) {
        if (repeated) return
        // La touche photo ramène toujours au viseur, comme sur un appareil photo.
        model.toViewfinder()
        model.shutter.arm(pressed)
        if (pressed) model.focus.halfPress() else model.focus.halfRelease()
    }

    private fun shoot(pressed: Boolean, repeated: Boolean) {
        if (repeated) return
        model.toViewfinder()
        if (pressed) model.shutter.keyDown() else model.shutter.keyUp()
    }
}

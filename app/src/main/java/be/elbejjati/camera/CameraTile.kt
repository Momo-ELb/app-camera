package be.elbejjati.camera

import android.app.PendingIntent
import android.content.Intent
import android.provider.MediaStore
import android.service.quicksettings.TileService

/** La tuile des réglages rapides : deux gestes depuis n'importe où, même téléphone verrouillé. */
class CameraTile : TileService() {
    override fun onClick() {
        val action = if (isLocked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        val open = Intent(action).setClass(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }
}

package be.elbejjati.camera.data

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import be.elbejjati.camera.R
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Garde l'app en vie quand on la quitte avant que ses photos soient finies. */
fun interface Backstage {
    /** @param left photos qui restent à finir. À 0, Android peut de nouveau arrêter l'app. */
    fun finishing(left: Int)
}

class SystemBackstage(private val context: Context) : Backstage {
    override fun finishing(left: Int) {
        val before = FinishingService.left.value
        FinishingService.left.value = left
        // Déjà là, le service suit ce nombre de lui-même, et s'arrête à zéro.
        if (left == 0 || before > 0) return
        try {
            context.startForegroundService(Intent(context, FinishingService::class.java))
        } catch (late: ForegroundServiceStartNotAllowedException) {
            FinishingService.left.value = 0
            Log.w(TAG, "Trop tard pour garder l'app en vie", late)
        }
    }

    private companion object {
        const val TAG = "Coulisses"
    }
}

/**
 * Un court service au premier plan, le temps de finir. Android n'en montre la notification que s'il dure plus de dix secondes, et seulement
 * si l'utilisateur a autorisé celles de l'app.
 */
class FinishingService : Service() {
    private val scope = MainScope()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val most = left.value.coerceAtLeast(1)
        show(most, most)
        scope.launch {
            left.first { now ->
                if (now > 0) show(now, maxOf(now, most))
                now == 0
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun show(left: Int, most: Int) = startForeground(ID, notification(left, most), ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)

    private fun notification(left: Int, most: Int): Notification {
        val channel = NotificationChannel(CHANNEL, getString(R.string.finishing_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(resources.getQuantityString(R.plurals.photos_making, left, left))
            .setContentText(getString(R.string.finishing_text))
            .setProgress(most, most - left, most == 1)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .build()
    }

    /** Trois minutes ont passé : Android demande de finir. Les photos encore en route continuent, sans garantie. */
    override fun onTimeout(startId: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        internal val left = MutableStateFlow(0)
        private const val CHANNEL = "finishing"
        private const val ID = 1
    }
}

package be.elbejjati.camera.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import be.elbejjati.camera.model.PhoneState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import java.io.File

interface PhoneWatch {
    val phone: Flow<PhoneState>

    /** Recompte la place libre, après une photo par exemple. */
    fun refresh()
}

class SystemPhoneWatch(private val context: Context) : PhoneWatch {
    private val rounds = MutableStateFlow(0)

    private val battery: Flow<Intent> = announcements(IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    /** Carte SD mise ou retirée. Ces annonces portent une adresse « file: » : sans la nommer, le filtre ne les verrait pas. */
    private val card: Flow<Intent?> = announcements(
        IntentFilter(Intent.ACTION_MEDIA_MOUNTED).apply {
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addDataScheme("file")
        },
    )

    private fun announcements(filter: IntentFilter): Flow<Intent> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(intent)
            }
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)?.let(::trySend)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    private val heat: Flow<Int> = callbackFlow {
        val power = context.getSystemService(PowerManager::class.java)
        val listener = PowerManager.OnThermalStatusChangedListener { trySend(it) }
        // Android l'appelle tout de suite une première fois, avec la température du moment.
        power.addThermalStatusListener(listener)
        awaitClose { power.removeThermalStatusListener(listener) }
    }

    override val phone: Flow<PhoneState> =
        combine(battery, card.onStart { emit(null) }, rounds, heat.onStart { emit(PowerManager.THERMAL_STATUS_NONE) }) { state, _, _, heat ->
            read(state).copy(hot = heat >= PowerManager.THERMAL_STATUS_SEVERE)
        }.flowOn(Dispatchers.IO)

    override fun refresh() = rounds.update { it + 1 }

    private fun read(battery: Intent): PhoneState {
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, PERCENT)
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, scale)
        return PhoneState(
            battery = level * PERCENT / scale.coerceAtLeast(1),
            charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            phoneFree = free(Environment.getExternalStorageDirectory()),
            cardFree = context.card()?.directory?.let(::free),
        )
    }

    private fun free(folder: File): Long = try {
        StatFs(folder.path).availableBytes
    } catch (_: IllegalArgumentException) {
        // La carte vient d'être retirée.
        0
    }

    private companion object {
        const val PERCENT = 100
    }
}

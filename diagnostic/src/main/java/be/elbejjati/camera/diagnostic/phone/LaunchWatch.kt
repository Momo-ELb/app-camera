package be.elbejjati.camera.diagnostic.phone

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import be.elbejjati.camera.diagnostic.CameraEntryActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Dit si le téléphone a ouvert notre app à la place de l'app photo habituelle. */
interface LaunchWatch {
    /** Dernière demande reçue (nom de l'intent), ou null. */
    val launched: StateFlow<String?>

    /** Présente ou retire l'app parmi les apps photo du téléphone. */
    fun offer(available: Boolean)

    fun record(action: String)
}

/**
 * L'app ne se présente comme app photo que pendant l'étape « Lancement » : le reste du temps, rien ne change dans les
 * choix habituels du téléphone.
 */
@Singleton
class SystemLaunchWatch @Inject constructor(@ApplicationContext private val context: Context) : LaunchWatch {
    private val received = MutableStateFlow<String?>(null)
    override val launched: StateFlow<String?> = received.asStateFlow()

    override fun offer(available: Boolean) {
        if (available) received.value = null
        val state = if (available) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, CameraEntryActivity::class.java),
            state,
            PackageManager.DONT_KILL_APP,
        )
    }

    override fun record(action: String) {
        received.value = action
    }
}

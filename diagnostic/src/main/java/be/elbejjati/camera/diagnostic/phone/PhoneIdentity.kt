package be.elbejjati.camera.diagnostic.phone

import android.os.Build
import be.elbejjati.camera.diagnostic.BuildConfig

/**
 * @property name nom affiché et écrit dans le rapport. Le nom donné par l'utilisateur à son téléphone n'est pas repris :
 * il contient souvent un prénom.
 * @property stamp version de l'app et du système : un diagnostic commencé avec une autre version repart de zéro.
 */
data class PhoneIdentity(val name: String, val stamp: String) {
    companion object {
        fun current() = PhoneIdentity(
            name = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            stamp = "Diagnostic ${BuildConfig.VERSION_NAME} · ${Build.DISPLAY}",
        )
    }
}

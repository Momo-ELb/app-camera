package be.elbejjati.camera.diagnostic.phone

import android.os.Build
import be.elbejjati.camera.diagnostic.BuildConfig

/**
 * @property name nom affiché et écrit dans le rapport. Le nom donné par l'utilisateur à son téléphone n'est pas repris :
 * il contient souvent un prénom.
 * @property stamp version de l'app et du système. Après une mise à jour de l'app, les réponses encore valables sont gardées ;
 * après une mise à jour du système, tout est redemandé, car le téléphone a pu changer.
 */
data class PhoneIdentity(val name: String, val stamp: String) {
    fun isSameSystem(earlier: String) = earlier.substringAfterLast(SEPARATOR) == stamp.substringAfterLast(SEPARATOR)

    companion object {
        private const val SEPARATOR = " · "

        fun current() = PhoneIdentity(
            name = "${Build.MANUFACTURER} ${Build.MODEL}${SEPARATOR}Android ${Build.VERSION.RELEASE}",
            stamp = "Diagnostic ${BuildConfig.VERSION_NAME}$SEPARATOR${Build.DISPLAY}",
        )
    }
}

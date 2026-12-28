package be.elbejjati.camera.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics

/** Rapports envoyés à Crashlytics. L'envoi est coupé dans le manifeste et ne s'ouvre qu'avec l'accord de l'utilisateur. */
class AppCrashReports(context: Context) : CrashReports {
    override val available = FirebaseApp.getApps(context).isNotEmpty()

    override fun allow(allowed: Boolean) {
        if (!available) return
        FirebaseCrashlytics.getInstance().run {
            isCrashlyticsCollectionEnabled = allowed
            if (!allowed) deleteUnsentReports()
        }
    }
}

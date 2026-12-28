package be.elbejjati.camera.data

import android.content.Context

/** Version sans Firebase : aucun rapport, et aucun accès à Internet. */
class AppCrashReports(@Suppress("UNUSED_PARAMETER") context: Context) : CrashReports {
    override val available = false
    override fun allow(allowed: Boolean) = Unit
}

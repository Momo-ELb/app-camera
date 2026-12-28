package be.elbejjati.camera.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import be.elbejjati.camera.model.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

interface PlaceSource {
    val allowed: Boolean

    /** Position du téléphone, tant qu'on l'écoute. */
    val place: Flow<GeoPoint>
}

/** La position vient d'Android lui-même, sans passer par un service extérieur. */
class SystemPlaceSource(private val context: Context) : PlaceSource {
    private val locations = context.getSystemService(LocationManager::class.java)

    override val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // L'autorisation est vérifiée juste avant.
    @SuppressLint("MissingPermission")
    override val place: Flow<GeoPoint> = callbackFlow {
        val listener = LocationListener { trySend(it.point()) }
        val provider = LocationManager.FUSED_PROVIDER
        if (allowed && locations.hasProvider(provider)) {
            locations.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < RECENT_MS }?.let { trySend(it.point()) }
            val request = LocationRequest.Builder(EVERY_MS).setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).build()
            locations.requestLocationUpdates(provider, request, context.mainExecutor, listener)
        }
        awaitClose { locations.removeUpdates(listener) }
    }

    private fun Location.point() = GeoPoint(latitude, longitude, altitude.takeIf { hasAltitude() }, time)

    private companion object {
        const val EVERY_MS = 10_000L
        const val RECENT_MS = 5 * 60_000L
    }
}

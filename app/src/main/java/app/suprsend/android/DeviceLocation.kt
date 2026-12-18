package app.suprsend.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import app.suprsend.user.LocationPermission
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The device location for the "set location" button, from the framework LocationManager (no Play services). */
internal object DeviceLocation {

    /** Asked for together; either one is enough. */
    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private const val MAX_AGE_MS = 2 * 60 * 1000L
    private const val FIX_TIMEOUT_MS = 15_000L

    fun hasPermission(context: Context): Boolean = PERMISSIONS.any { isGranted(context, it) }

    /** The app's permission state in SuprSend's terms, sent along with the location. */
    fun permission(context: Context): LocationPermission = when {
        !hasPermission(context) -> LocationPermission.DENIED
        // Before Android 10, a location permission also covers the background.
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> LocationPermission.ALWAYS
        isGranted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> LocationPermission.ALWAYS
        else -> LocationPermission.WHILE_USING
    }

    /** The location precision the user granted: "fine" (precise) or "coarse" (approximate). Call only with [hasPermission]. */
    fun precision(context: Context): String =
        if (isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)) "fine" else "coarse"

    /**
     * The newest last known fix if it's under 2 minutes old, else the first new fix from any provider (waiting up to
     * 15 s), else the last known fix however old. Null when location is off or there has never been a fix. Call only
     * with [hasPermission].
     */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): Location? {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        // Only the providers the granted permission allows: with coarse location only, GPS isn't listed.
        val providers = manager.getProviders(true)
        val lastKnown = providers.mapNotNull { manager.getLastKnownLocation(it) }.maxBy { it.time }
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < MAX_AGE_MS) return lastKnown

        // Every provider at once, as any one can be slow or silent: GPS indoors, or the Play services "fused" provider
        // on emulators. Passive only reports other apps' fixes.
        val active = providers.filter { it != LocationManager.PASSIVE_PROVIDER }
        if (active.isEmpty()) return lastKnown
        return withTimeoutOrNull(FIX_TIMEOUT_MS) { firstFix(manager, active) } ?: lastKnown
    }

    /** The first fix any of [providers] reports, or null once all of them are turned off. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // requestSingleUpdate: its replacement, getCurrentLocation, needs API 30
    private suspend fun firstFix(manager: LocationManager, providers: List<String>): Location? {
        val listeners = mutableListOf<LocationListener>()
        try {
            return suspendCancellableCoroutine { continuation ->
                // Callbacks run on the main looper, like this coroutine, so the counter needs no lock.
                var disabled = 0
                for (provider in providers) {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            if (continuation.isActive) continuation.resume(location)
                        }

                        override fun onProviderDisabled(provider: String) {
                            if (++disabled == providers.size && continuation.isActive) continuation.resume(null)
                        }

                        // Before API 30 these have no default implementation; a missing override crashes when called.
                        override fun onProviderEnabled(provider: String) = Unit

                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    }
                    listeners += listener
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }
            }
        } finally {
            listeners.forEach { manager.removeUpdates(it) }
        }
    }

    private fun isGranted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

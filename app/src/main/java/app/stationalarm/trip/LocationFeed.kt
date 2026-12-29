package app.stationalarm.trip

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.util.Log
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * The phone's location, from Google Play services. If that goes quiet or fails, the phone's own GPS is
 * used as well. Google Play services may also be missing right after a restart, before the first unlock.
 */
@SuppressLint("MissingPermission") // Tracking runs only with the location permission. See ask() for the rest.
open class LocationFeed(context: Context, private val onLocation: (Location) -> Unit) {
    private val google by lazy { LocationServices.getFusedLocationProviderClient(context) }
    private val phone = context.getSystemService(LocationManager::class.java)
    private val mainThread = Looper.getMainLooper()

    private var intervalMs = 0L
    private var usesPhoneGps = false

    val locationIsOn: Boolean
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            phone.isLocationEnabled
        } else {
            phone.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                phone.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }

    /** Starts the locations, or changes how often they come. */
    open fun setInterval(ms: Long) {
        if (ms == intervalMs) return
        intervalMs = ms
        askGoogle()
        if (usesPhoneGps) askPhone()
    }

    /** For when locations stopped coming: asks Google again, and the phone's own GPS too. */
    open fun recover() {
        usesPhoneGps = true
        askGoogle()
        askPhone()
    }

    /** One extra location as soon as possible. */
    open fun askNow() = ask {
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(0)
            .build()
        google.getCurrentLocation(request, null).addOnSuccessListener { location ->
            if (location != null && intervalMs > 0) onLocation(location)
        }
    }

    open fun stop() {
        intervalMs = 0
        usesPhoneGps = false
        ask { google.removeLocationUpdates(fromGoogle) }
        ask { phone.removeUpdates(fromPhone) }
    }

    // A new request replaces the one before it, here and in askPhone().
    private fun askGoogle() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(minOf(intervalMs, FASTEST_MS))
            .setMaxUpdateAgeMillis(0)
            .build()
        try {
            google.requestLocationUpdates(request, fromGoogle, mainThread).addOnFailureListener(::onGoogleFailed)
        } catch (e: RuntimeException) {
            onGoogleFailed(e)
        }
    }

    private fun onGoogleFailed(error: Exception) {
        Log.w(TAG, "No location from Google Play services", error)
        if (intervalMs > 0 && !usesPhoneGps) {
            usesPhoneGps = true
            askPhone()
        }
    }

    private fun askPhone() = ask {
        phone.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, fromPhone, mainThread)
    }

    /** A failed request must not close the app. Without locations, the "location lost" warning rings in time. */
    private fun ask(request: () -> Unit) {
        try {
            request()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not ask for a location", e)
        }
    }

    private val fromGoogle = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) = result.locations.forEach(onLocation)
    }

    private val fromPhone = object : LocationListener {
        override fun onLocationChanged(location: Location) = onLocation(location)

        // Android 10 and older crash if these three are missing.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Only called by Android 9 and older")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private companion object {
        /** Other apps may be asking for locations too. Those are free, so take them, but not more often. */
        const val FASTEST_MS = 3_000L
    }
}

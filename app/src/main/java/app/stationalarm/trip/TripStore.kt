package app.stationalarm.trip

import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.net.Uri
import android.os.SystemClock

/**
 * The running trip, saved on the phone, so it survives the app being closed and the phone restarting.
 * The service writes to it. The screens only read it.
 */
class TripStore(context: Context) {
    // This storage can be read right after a restart, before the phone is unlocked.
    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences("trip", Context.MODE_PRIVATE)

    /** Null when no trip is running. */
    val trip: Trip?
        get() = Trip(
            name = prefs.getString(NAME, null) ?: return null,
            lat = double(LAT) ?: return null,
            lon = double(LON) ?: return null,
            radiusM = double(RADIUS_M) ?: return null,
            unit = DistanceUnit.valueOf(prefs.getString(UNIT, null) ?: return null),
        )

    /** The last known location of this trip. */
    val lastFix: Fix?
        get() {
            // The time is saved by the clock, because the time since phone start begins again after a restart.
            val ageMs = (System.currentTimeMillis() - prefs.getLong(FIX_CLOCK_MS, 0)).coerceAtLeast(0)
            return Fix(
                lat = double(FIX_LAT) ?: return null,
                lon = double(FIX_LON) ?: return null,
                accuracyM = double(FIX_ACCURACY_M) ?: return null,
                timeMs = SystemClock.elapsedRealtime() - ageMs,
            )
        }

    val topSpeedMps: Double
        get() = double(TOP_SPEED_MPS) ?: 0.0

    /** Set while the alarm rings, so it rings again if the phone closes the app in the middle. */
    var ringing: AlarmReason?
        get() = prefs.getString(RINGING, null)?.let(AlarmReason::valueOf)
        set(value) = edit { putString(RINGING, value?.name) }

    /** The user's alarm volume, while the alarm has it turned up. */
    var volumeBefore: Int?
        get() = if (prefs.contains(VOLUME_BEFORE)) prefs.getInt(VOLUME_BEFORE, 0) else null
        set(value) = edit { if (value == null) remove(VOLUME_BEFORE) else putInt(VOLUME_BEFORE, value) }

    /** The sound the user chose. Null means the phone's own ringtone. */
    var ringtone: Uri?
        get() = prefs.getString(RINGTONE, null)?.let(Uri::parse)
        set(value) = edit { putString(RINGTONE, value?.toString()) }

    fun begin(trip: Trip, from: Fix) {
        edit {
            putString(NAME, trip.name)
            putString(LAT, trip.lat.toString())
            putString(LON, trip.lon.toString())
            putString(RADIUS_M, trip.radiusM.toString())
            putString(UNIT, trip.unit.name)
            remove(RINGING)
        }
        saveProgress(from, from.speedMps ?: 0.0)
    }

    fun saveProgress(last: Fix, topSpeedMps: Double) {
        val ageMs = SystemClock.elapsedRealtime() - last.timeMs
        edit {
            putString(FIX_LAT, last.lat.toString())
            putString(FIX_LON, last.lon.toString())
            putString(FIX_ACCURACY_M, last.accuracyM.toString())
            putLong(FIX_CLOCK_MS, System.currentTimeMillis() - ageMs)
            putString(TOP_SPEED_MPS, topSpeedMps.toString())
        }
    }

    fun end() = edit {
        listOf(
            NAME, LAT, LON, RADIUS_M, UNIT, RINGING,
            FIX_LAT, FIX_LON, FIX_ACCURACY_M, FIX_CLOCK_MS, TOP_SPEED_MPS,
        ).forEach { remove(it) }
    }

    /** Calls [listener] after every change. The caller has to keep a reference to it. */
    fun observe(listener: OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun stopObserving(listener: OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    private fun double(key: String): Double? = prefs.getString(key, null)?.toDouble()

    private fun edit(changes: SharedPreferences.Editor.() -> Unit) = prefs.edit().apply(changes).apply()

    private companion object {
        const val NAME = "name"
        const val LAT = "lat"
        const val LON = "lon"
        const val RADIUS_M = "radiusM"
        const val UNIT = "unit"
        const val FIX_LAT = "fixLat"
        const val FIX_LON = "fixLon"
        const val FIX_ACCURACY_M = "fixAccuracyM"
        const val FIX_CLOCK_MS = "fixClockMs"
        const val TOP_SPEED_MPS = "topSpeedMps"
        const val RINGING = "ringing"
        const val VOLUME_BEFORE = "volumeBefore"
        const val RINGTONE = "ringtone"
    }
}

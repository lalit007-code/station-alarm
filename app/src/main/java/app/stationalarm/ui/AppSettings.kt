package app.stationalarm.ui

import android.content.Context
import androidx.core.content.edit
import app.stationalarm.map.LatLon
import app.stationalarm.map.ProviderMemory
import app.stationalarm.search.Place
import app.stationalarm.trip.DistanceUnit
import org.json.JSONArray
import org.json.JSONObject

/** What the app remembers between trips. The running trip itself is in TripStore. */
class AppSettings(context: Context) : ProviderMemory {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    override var prefersOsm: Boolean
        get() = prefs.getBoolean("prefersOsm", false)
        set(value) = prefs.edit { putBoolean("prefersOsm", value) }

    override var googleLimitUntilMs: Long
        get() = prefs.getLong("googleLimitUntilMs", 0)
        set(value) = prefs.edit { putLong("googleLimitUntilMs", value) }

    var isFirstStart: Boolean
        get() = prefs.getBoolean("isFirstStart", true)
        set(value) = prefs.edit { putBoolean("isFirstStart", value) }

    /** The distance as the user typed it. */
    var distance: String
        get() = prefs.getString("distance", null) ?: "2"
        set(value) = prefs.edit { putString("distance", value) }

    var unit: DistanceUnit
        get() = prefs.getString("unit", null)?.let(DistanceUnit::valueOf) ?: DistanceUnit.KM
        set(value) = prefs.edit { putString("unit", value.name) }

    /** The name of the sound in TripStore. Finding it out takes too long to do it at every start. */
    var soundName: String?
        get() = prefs.getString("soundName", null)
        set(value) = prefs.edit { putString("soundName", value) }

    /** Where the user was last time, so that the map can start there. */
    var lastSeen: LatLon?
        get() = prefs.getString("lastSeen", null)?.split(",")
            ?.let { (lat, lon) -> LatLon(lat.toDouble(), lon.toDouble()) }
        set(value) = prefs.edit { putString("lastSeen", value?.let { "${it.lat},${it.lon}" }) }

    /** For the phone settings that only the user can check. */
    fun isTicked(setting: PhoneSetting): Boolean = prefs.getBoolean("ticked_${setting.name}", false)

    fun setTicked(setting: PhoneSetting, isTicked: Boolean) =
        prefs.edit { putBoolean("ticked_${setting.name}", isTicked) }

    /** The last destinations, the newest first. */
    val recent: List<Place>
        get() = savedRecent().map { it.toPlace() }

    fun remember(place: Place) {
        val point = place.point ?: return
        val saved = savedRecent()
        val known = saved.find { it.toPlace().run { name == place.name && this.point == point } }
        val entry = known ?: JSONObject()
            .put("name", place.name)
            .put("detail", place.detail)
            .put("id", place.id)
            .put("lat", point.lat)
            .put("lon", point.lon)
            .put("keepUntilMs", if (place.isFromGoogle) System.currentTimeMillis() + KEEP_GOOGLE_MS else Long.MAX_VALUE)
        val newest = (listOf(entry) + (saved - setOfNotNull(known))).take(KEEP_COUNT)
        prefs.edit { putString("recent", JSONArray(newest).toString()) }
    }

    private fun savedRecent(): List<JSONObject> {
        val saved = JSONArray(prefs.getString("recent", null) ?: "[]")
        return List(saved.length()) { saved.getJSONObject(it) }
            .filter { System.currentTimeMillis() < it.getLong("keepUntilMs") }
    }

    private fun JSONObject.toPlace() =
        Place(getString("name"), getString("detail"), LatLon(getDouble("lat"), getDouble("lon")), id = optString("id"))

    private companion object {
        const val KEEP_COUNT = 5

        /** Google allows apps to keep its coordinates for 30 days. */
        const val KEEP_GOOGLE_MS = 30L * 24 * 60 * 60_000
    }
}

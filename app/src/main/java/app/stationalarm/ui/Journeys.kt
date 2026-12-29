package app.stationalarm.ui

import android.content.Context
import androidx.core.content.edit
import app.stationalarm.map.LatLon
import app.stationalarm.trip.DistanceUnit
import app.stationalarm.trip.distanceM
import org.json.JSONArray
import org.json.JSONObject

/** A place with the user's own name for it, like "Home". The [label] says what the map calls it, if it has a name there. */
data class Stop(val name: String, val point: LatLon, val label: String = "")

/** A saved way between two places. The alarm rings within [distance] of [to]. It is kept as the user typed it. */
data class Journey(val from: Stop, val to: Stop, val distance: String, val unit: DistanceUnit) {
    val title: String
        get() = "${from.name} → ${to.name}"

    fun back() = copy(from = to, to = from)
}

/** The saved journeys. They stay on the phone, so they work without internet. No two have the same title. */
class Journeys(context: Context) {
    private val prefs = context.getSharedPreferences("journeys", Context.MODE_PRIVATE)

    val all: List<Journey>
        get() {
            val saved = JSONArray(prefs.getString("journeys", null) ?: "[]")
            return List(saved.length()) { saved.getJSONObject(it).toJourney() }
        }

    /** All places of the journeys, each one once. */
    val stops: List<Stop>
        get() = all.flatMap { listOf(it.from, it.to) }.distinct()

    /** The journey that begins closest to the user is most likely the next one. */
    fun nearestFirst(here: LatLon?): List<Journey> =
        if (here == null) all else all.sortedBy { metresBetween(here, it.from.point) }

    fun find(title: String): Journey? = all.find { it.title.equals(title, ignoreCase = true) }

    fun add(journey: Journey, index: Int = all.size) =
        save(all.toMutableList().apply { add(index.coerceAtMost(size), journey) })

    fun replace(old: Journey, new: Journey) = save(all.map { if (it == old) new else it })

    fun remove(journey: Journey) = save(all - journey)

    private fun save(journeys: List<Journey>) =
        prefs.edit { putString("journeys", JSONArray(journeys.map { it.toJson() }).toString()) }

    private fun Journey.toJson() = JSONObject()
        .put("from", from.toJson())
        .put("to", to.toJson())
        .put("distance", distance)
        .put("unit", unit.name)

    private fun Stop.toJson() = JSONObject()
        .put("name", name)
        .put("lat", point.lat)
        .put("lon", point.lon)
        .put("label", label)

    private fun JSONObject.toJourney() = Journey(
        from = getJSONObject("from").toStop(),
        to = getJSONObject("to").toStop(),
        distance = getString("distance"),
        unit = DistanceUnit.valueOf(getString("unit")),
    )

    private fun JSONObject.toStop() =
        Stop(getString("name"), LatLon(getDouble("lat"), getDouble("lon")), getString("label"))
}

fun metresBetween(a: LatLon, b: LatLon): Double = distanceM(a.lat, a.lon, b.lat, b.lon)

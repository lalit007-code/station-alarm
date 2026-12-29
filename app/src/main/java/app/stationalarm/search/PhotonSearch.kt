package app.stationalarm.search

import app.stationalarm.map.LatLon
import app.stationalarm.trip.distanceM
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject

/** Search in OpenStreetMap, through the free Photon server. It needs no key. */
class PhotonSearch(private val http: Http = Web) : PlaceSearch {

    override fun suggest(text: String, near: LatLon?) = flow {
        // Stations first, because they are what this app is for. The server refuses two requests at once.
        val stations = ask(withoutStationWords(text), near, STATIONS)
        emit(stations.withoutRepeats())
        emit((stations + ask(text, near)).withoutRepeats())
    }

    override suspend fun locate(place: Place): LatLon = place.point ?: throw SearchException("No point")

    private suspend fun ask(text: String, near: LatLon?, filter: String = ""): List<Place> {
        val url = buildString {
            append("https://photon.komoot.io/api/?lang=en&limit=10&q=").append(URLEncoder.encode(text, "UTF-8"))
            // Results near the user come first. About 10 km is exact enough for that.
            if (near != null) append(String.format(Locale.US, "&lat=%.1f&lon=%.1f", near.lat, near.lon))
            append(filter)
        }
        var response = http.send(Request(url))
        if (response.code == BUSY) {
            delay(RETRY_MS)
            response = http.send(Request(url))
        }
        if (response.code != 200) throw SearchException("Photon answered ${response.code}")
        return try {
            parse(response.body)
        } catch (e: JSONException) {
            throw SearchException("Photon sent something unexpected", cause = e)
        }
    }

    private fun parse(body: String): List<Place> {
        val features = JSONObject(body).getJSONArray("features")
        return List(features.length()) { i ->
            val feature = features.getJSONObject(i)
            val info = feature.getJSONObject("properties")
            val coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates")
            val name = info.optString("name").ifEmpty { info.optString("street") }
            val town = listOf("city", "district", "county").map(info::optString).firstOrNull { it.isNotEmpty() }
            val country = info.optString("country").takeIf { info.optString("countrycode") != "IN" }
            Place(
                name = name,
                detail = listOfNotNull(town, info.optString("state"), country)
                    .filter { it.isNotEmpty() && it != name }.distinct().joinToString(", "),
                point = LatLon(coordinates.getDouble(1), coordinates.getDouble(0)),
                isStation = info.optString("osm_key") == "railway",
            )
        }.filter { it.name.isNotEmpty() }
    }

    private companion object {
        const val STATIONS = "&osm_tag=railway:station&osm_tag=railway:halt"
        const val BUSY = 503
        const val RETRY_MS = 1_000L
    }
}

/** "Kanpur railway station" is only called "Kanpur Central" on the map, so these words would get in the way. */
fun withoutStationWords(text: String): String {
    val name = text.replace(Regex("\\b(railway|rail|rly|metro|station|stn)\\b", RegexOption.IGNORE_CASE), " ")
        .trim().replace(Regex("\\s+"), " ")
    return if (name.length >= 3) name else text
}

/** One station is often on the map more than once, such as for each metro line. */
fun List<Place>.withoutRepeats(): List<Place> = fold(emptyList()) { kept, place ->
    val isRepeat = kept.any { other ->
        other.name.equals(place.name, ignoreCase = true) && other.point != null && place.point != null &&
            distanceM(other.point.lat, other.point.lon, place.point.lat, place.point.lon) < 2000
    }
    if (isRepeat) kept else kept + place
}

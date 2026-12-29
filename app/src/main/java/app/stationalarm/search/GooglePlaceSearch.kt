package app.stationalarm.search

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.stationalarm.map.LatLon
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject

/** Google's Places API (New). [identity] holds the headers for a key that only works in this app. */
class GooglePlaceSearch(
    private val key: String,
    private val identity: Map<String, String>,
    private val http: Http = Web,
) : PlaceSearch {
    /** Google counts a whole search as one if its requests carry the same token. */
    private var session = UUID.randomUUID().toString()

    override fun suggest(text: String, near: LatLon?) = flow {
        // Google finds out by itself in which area the user is.
        val question = JSONObject().put("input", text).put("sessionToken", session).put("languageCode", "en")
        val answer = ask("$SERVER/v1/places:autocomplete", json = question.toString())
        emit(parse(answer))
    }

    private fun parse(answer: JSONObject): List<Place> {
        val suggestions = answer.optJSONArray("suggestions") ?: return emptyList()
        return List(suggestions.length()) { suggestions.getJSONObject(it).optJSONObject("placePrediction") }
            .filterNotNull()
            .map { place ->
                val text = place.getJSONObject("structuredFormat")
                val types = place.optJSONArray("types")?.toString().orEmpty()
                Place(
                    name = text.getJSONObject("mainText").getString("text"),
                    detail = text.optJSONObject("secondaryText")?.optString("text").orEmpty(),
                    point = null,
                    isStation = "station" in types,
                    id = place.getString("placeId"),
                )
            }
    }

    override suspend fun locate(place: Place): LatLon {
        val id = URLEncoder.encode(place.id, "UTF-8")
        // Only the location, because Google charges more for a name.
        val answer = ask("$SERVER/v1/places/$id?sessionToken=$session", mapOf("X-Goog-FieldMask" to "location"))
        session = UUID.randomUUID().toString() // The search is over.
        val location = answer.getJSONObject("location")
        return LatLon(location.getDouble("latitude"), location.getDouble("longitude"))
    }

    private suspend fun ask(url: String, headers: Map<String, String> = emptyMap(), json: String? = null): JSONObject {
        val response = http.send(Request(url, identity + headers + ("X-Goog-Api-Key" to key), json))
        try {
            val answer = JSONObject(response.body)
            if (response.code == 200) return answer
            val reason = answer.optJSONObject("error")?.optString("message").orEmpty()
            throw SearchException("Google answered ${response.code}: $reason", limitReached = response.code == 429)
        } catch (e: JSONException) {
            throw SearchException("Google sent something unexpected (${response.code})", cause = e)
        }
    }

    companion object {
        private const val SERVER = "https://places.googleapis.com"

        /** Tells Google which app is asking: its name, and the SHA-1 of the key it is signed with. */
        fun identityOf(context: Context): Map<String, String> {
            val packages = context.packageManager
            val signature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners?.firstOrNull()
            } else {
                @Suppress("DEPRECATION")
                packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
            } ?: return emptyMap()
            val sha1 = MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
            return mapOf(
                "X-Android-Package" to context.packageName,
                "X-Android-Cert" to sha1.joinToString("") { "%02X".format(it) },
            )
        }
    }
}

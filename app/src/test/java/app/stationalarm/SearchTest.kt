package app.stationalarm

import app.stationalarm.map.LatLon
import app.stationalarm.map.Provider
import app.stationalarm.map.ProviderMemory
import app.stationalarm.map.ProviderSwitch
import app.stationalarm.search.GooglePlaceSearch
import app.stationalarm.search.Http
import app.stationalarm.search.PhotonSearch
import app.stationalarm.search.Place
import app.stationalarm.search.PlaceSearch
import app.stationalarm.search.Request
import app.stationalarm.search.Response
import app.stationalarm.search.SearchException
import app.stationalarm.search.SwitchingSearch
import app.stationalarm.search.withoutStationWords
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The search, with made-up answers from the servers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SearchTest {
    private val sent = mutableListOf<Request>()

    /** Answers the requests one after the other. The last answer is repeated. */
    private fun server(vararg answers: Response) = Http { request ->
        sent += request
        answers[minOf(sent.size, answers.size) - 1]
    }

    private fun PlaceSearch.find(text: String, near: LatLon? = null): List<List<Place>> =
        runBlocking { suggest(text, near).toList() }

    // OpenStreetMap

    private fun feature(name: String, lat: Double, lon: Double, key: String = "railway", more: String = "") =
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[$lon,$lat]},
            "properties":{"osm_key":"$key","name":"$name","countrycode":"IN","country":"India"$more}}"""

    private fun photon(vararg features: String) = Response(200, """{"features":[${features.joinToString(",")}]}""")

    @Test
    fun `stations come first, then other places`() {
        val station = feature("New Delhi", 28.6430, 77.2197, more = ""","city":"New Delhi","state":"Delhi"""")
        val city = feature("New Delhi", 28.6139, 77.2090, key = "place", more = ""","state":"Delhi"""")
        val search = PhotonSearch(server(photon(station), photon(station, city)))

        val (first, second) = search.find("new delhi station", near = LatLon(28.5712, 77.3219))
        assertEquals(listOf(Place("New Delhi", "Delhi", LatLon(28.6430, 77.2197), isStation = true)), first)
        assertEquals(listOf(true, false), second.map { it.isStation })

        assertTrue(sent[0].url.contains("&q=new+delhi&"))
        assertTrue(sent[0].url.contains("osm_tag=railway:station"))
        assertTrue(sent[1].url.contains("&q=new+delhi+station&"))
        assertFalse(sent[1].url.contains("osm_tag"))
        assertTrue("the location is rounded", sent[0].url.contains("&lat=28.6&lon=77.3"))
    }

    @Test
    fun `the same station is shown once`() {
        val answer = photon(
            feature("Rajiv Chowk", 28.6328, 77.2197),
            feature("Rajiv Chowk", 28.6334, 77.2189),
            feature("Rajiv Chowk", 28.4089, 77.0418), // Another one, in Gurugram
        )
        assertEquals(2, PhotonSearch(server(answer)).find("rajiv chowk").last().size)
    }

    @Test
    fun `places without a name are left out, and countries are shown only abroad`() {
        val street = """{"geometry":{"coordinates":[77.0,28.0]},"properties":{"street":"MG Road","county":"Gurugram"}}"""
        val nothing = """{"geometry":{"coordinates":[77.0,28.0]},"properties":{}}"""
        val abroad = """{"geometry":{"coordinates":[85.3,27.7]},
            "properties":{"name":"Thamel","city":"Kathmandu","country":"Nepal","countrycode":"NP"}}"""
        val places = PhotonSearch(server(photon(), photon(street, nothing, abroad))).find("abc").last()
        assertEquals(listOf("MG Road" to "Gurugram", "Thamel" to "Kathmandu, Nepal"), places.map { it.name to it.detail })
    }

    @Test
    fun `a busy server is asked once more`() {
        val busy = Response(503, "")
        assertEquals(1, PhotonSearch(server(busy, photon(feature("Howrah", 22.58, 88.34)))).find("howrah").last().size)
        sent.clear()
        assertThrows(SearchException::class.java) { PhotonSearch(server(busy)).find("howrah") }
        assertEquals(2, sent.size)
    }

    @Test
    fun `an answer that is not JSON is an error, not a crash`() {
        assertThrows(SearchException::class.java) { PhotonSearch(server(Response(200, "<html>"))).find("howrah") }
        val google = GooglePlaceSearch("key", emptyMap(), server(Response(502, "<html>")))
        assertThrows(SearchException::class.java) { google.find("howrah") }
    }

    @Test
    fun `words for station are left out, unless nothing else is left`() {
        assertEquals("kanpur", withoutStationWords("kanpur railway station"))
        assertEquals("Hazrat Nizamuddin", withoutStationWords("Hazrat Nizamuddin Rly Stn"))
        assertEquals("metro station", withoutStationWords("metro station"))
        assertEquals("Stationery shop", withoutStationWords("Stationery shop"))
    }

    // Google

    private val suggestions = Response(
        200,
        """{"suggestions":[
            {"placePrediction":{"placeId":"abc","types":["train_station","transit_station"],
             "structuredFormat":{"mainText":{"text":"New Delhi"},"secondaryText":{"text":"Ajmeri Gate, Delhi"}}}},
            {"queryPrediction":{"text":{"text":"new delhi hotels"}}},
            {"placePrediction":{"placeId":"def","structuredFormat":{"mainText":{"text":"India Gate"}}}}
        ]}""",
    )

    @Test
    fun `Google sends names first, and the point when it is chosen`() {
        val point = Response(200, """{"location":{"latitude":28.6430,"longitude":77.2197}}""")
        val search = GooglePlaceSearch("my-key", mapOf("X-Android-Package" to "app.stationalarm"), server(suggestions, point))

        val places = search.find("new delhi").single()
        assertEquals(listOf("New Delhi" to "Ajmeri Gate, Delhi", "India Gate" to ""), places.map { it.name to it.detail })
        assertEquals(listOf(true, false), places.map { it.isStation })
        assertEquals(LatLon(28.6430, 77.2197), runBlocking { search.locate(places[0]) })
        search.find("agra")

        val (question, details, nextQuestion) = sent
        assertEquals("my-key", question.headers["X-Goog-Api-Key"])
        assertEquals("app.stationalarm", question.headers["X-Android-Package"])
        val session = JSONObject(question.json!!).getString("sessionToken")
        assertEquals("https://places.googleapis.com/v1/places/abc?sessionToken=$session", details.url)
        assertEquals("location", details.headers["X-Goog-FieldMask"])
        assertNotEquals("a new search is a new session", session, JSONObject(nextQuestion.json!!).getString("sessionToken"))
    }

    @Test
    fun `Google with no results answers with nothing at all`() {
        assertEquals(listOf(emptyList<Place>()), GooglePlaceSearch("key", emptyMap(), server(Response(200, "{}"))).find("xyz"))
    }

    private val limit = Response(429, """{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}""")
    private val badKey = Response(400, """{"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT"}}""")

    @Test
    fun `only 429 means that the limit is reached`() {
        fun error(answer: Response) = assertThrows(SearchException::class.java) {
            GooglePlaceSearch("key", emptyMap(), server(answer)).find("agra")
        }
        assertTrue(error(limit).limitReached)
        assertFalse(error(badKey).limitReached)
    }

    // Both

    private class Memory : ProviderMemory {
        override var prefersOsm = false
        override var googleLimitUntilMs = 0L
    }

    private val provider = ProviderSwitch(hasGoogleKey = true, Memory())
    private val failures = mutableListOf<Boolean>()

    private fun switching(google: Http, isOnline: Boolean = true) = SwitchingSearch(
        provider = provider,
        google = GooglePlaceSearch("key", emptyMap(), google),
        osm = PhotonSearch { photon(feature("Agra Cantt", 27.1578, 77.9907)) },
        isOnline = { isOnline },
        onGoogleFailed = {
            failures += it
            provider.onGoogleFailed(it)
        },
    )

    @Test
    fun `when Google fails, the same search goes on with OpenStreetMap`() {
        val search = switching(google = server(limit))
        assertEquals("Agra Cantt", search.find("agra").last().single().name)
        assertEquals(listOf(true), failures)
        search.find("agra")
        assertEquals("Google is not asked again", 1, sent.size)
    }

    @Test
    fun `without internet it does not switch`() {
        val search = switching(google = { throw SearchException("No connection") }, isOnline = false)
        assertThrows(SearchException::class.java) { search.find("agra") }
        assertEquals(Provider.GOOGLE, provider.current)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `when Google cannot tell where a result is, it switches and the user has to choose again`() {
        val search = switching(google = server(suggestions, badKey))
        val chosen = search.find("new delhi").single().first()
        assertThrows(SearchException::class.java) { runBlocking { search.locate(chosen) } }
        assertEquals(Provider.OSM, provider.current)
        assertEquals("Agra Cantt", search.find("agra").last().single().name)
    }
}

package app.stationalarm

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.Intent
import android.graphics.PointF
import android.location.Location
import android.location.LocationManager
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.core.view.isVisible
import app.stationalarm.alarm.AlarmActivity
import app.stationalarm.map.Camera
import app.stationalarm.map.LatLon
import app.stationalarm.map.MapEngine
import app.stationalarm.map.MapEvents
import app.stationalarm.map.Provider
import app.stationalarm.map.Target
import app.stationalarm.search.Http
import app.stationalarm.search.Place
import app.stationalarm.search.Response
import app.stationalarm.search.SearchException
import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.DistanceUnit
import app.stationalarm.trip.Fix
import app.stationalarm.trip.Trip
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import app.stationalarm.ui.AppSettings
import app.stationalarm.ui.Journey
import app.stationalarm.ui.Journeys
import app.stationalarm.ui.MainActivity
import app.stationalarm.ui.Outside
import app.stationalarm.ui.PhoneSetting
import app.stationalarm.ui.PhoneSettings
import app.stationalarm.ui.SetupActivity
import app.stationalarm.ui.Stop
import app.stationalarm.ui.metresBetween
import com.google.android.material.chip.Chip
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Uses the real screens like a person does. Only the map and the internet are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class ScreensTest {
    /** Remembers what the screen told the map. */
    private class FakeMap(context: Context, val provider: Provider, val start: Camera, val events: MapEvents) : MapEngine {
        /** The touches that the map got. */
        val touches = mutableListOf<Int>()
        override val view = object : View(context) {
            override fun onTouchEvent(event: MotionEvent) = true.also { touches += event.actionMasked }
        }
        var target: Target? = null
        var me: Location? = null
        var camera: Camera? = null
        var fits = 0
        override fun showTarget(target: Target?) { this.target = target }
        override fun showMe(location: Location) { me = location }

        // North is up, and New Delhi is at 360, 570.
        override fun toScreen(point: LatLon) =
            PointF(((point.lon - WEST) * PIXELS).toFloat(), ((NORTH - point.lat) * PIXELS).toFloat())
        override fun toMap(x: Float, y: Float) = LatLon(NORTH - y / PIXELS, WEST + x / PIXELS)

        override fun moveTo(camera: Camera) { this.camera = camera }
        override fun fit(target: Target, me: LatLon?) { fits++ }
        override fun setPadding(top: Int, bottom: Int) = Unit
        override fun onLowMemory() = Unit
    }

    private companion object {
        const val NORTH = 28.7000
        const val WEST = 77.1837
        const val PIXELS = 10_000.0
    }

    private val app = RuntimeEnvironment.getApplication()
    private val store = TripStore(app)
    private val settings = AppSettings(app)
    private val locations = app.getSystemService(LocationManager::class.java)
    private val maps = mutableListOf<FakeMap>()
    private val map get() = maps.last()
    private val newDelhi = LatLon(28.6430, 77.2197)

    private var answer: () -> Response = { photonAnswer }
    private val photonAnswer = Response(
        200,
        """{"features":[{"geometry":{"coordinates":[77.2197,28.6430]},
            "properties":{"osm_key":"railway","name":"New Delhi","state":"Delhi","countrycode":"IN"}}]}""",
    )

    private lateinit var controller: ActivityController<MainActivity>
    private val screen get() = controller.get()

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        shadowOf(locations).setLocationEnabled(true)
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        setOnline(true)
        settings.isFirstStart = false
        useKey("")
        letPass(seconds = 3600)
    }

    @After
    fun tearDown() {
        MainActivity.outside = Outside()
    }

    // Helpers

    private fun letPass(seconds: Long = 0, millis: Long = 0) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(seconds * 1000 + millis))

    private fun setOnline(isOnline: Boolean) {
        val networks = app.getSystemService(ConnectivityManager::class.java)
        val state = ShadowNetworkCapabilities.newInstance()
        if (isOnline) shadowOf(state).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(networks).setNetworkCapabilities(networks.activeNetwork, state)
    }

    private fun useKey(key: String) {
        MainActivity.outside = Outside(
            googleKey = key,
            http = Http { answer() },
            createMap = { provider, context, start, events -> FakeMap(context, provider, start, events).also(maps::add) },
        )
    }

    private fun open() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        letPass(millis = 100)
    }

    /** The phone is this far north of New Delhi. */
    private fun locate(kmAway: Double, accuracyM: Float = 15f) {
        letPass(seconds = 17) // There is no Google Play services here, so the app falls back to the GPS.
        shadowOf(locations).simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = newDelhi.lat + kmAway / 111.195
                longitude = newDelhi.lon
                accuracy = accuracyM
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        letPass(millis = 50)
    }

    private fun view(id: Int): View = screen.findViewById(id)
    private fun text(id: Int): String = (view(id) as TextView).text.toString()
    private fun tap(id: Int) {
        assertTrue("can be tapped", view(id).isShown)
        view(id).performClick()
        letPass(millis = 50)
    }

    private fun type(id: Int, text: String) {
        (view(id) as EditText).setText(text)
        letPass(millis = 500)
    }

    private fun results() = (view(R.id.results) as ViewGroup).children.toList()
    private fun names() = results().map { it.findViewById<TextView>(R.id.name).text.toString() }

    private fun chooseNewDelhi() {
        tap(R.id.destination)
        type(R.id.text, "new delhi")
        assertEquals(listOf("New Delhi"), names())
        results().first().performClick()
        letPass(millis = 50)
    }

    private fun nextService(): String? = shadowOf(app).nextStartedService?.action
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog?
    private fun press(button: Int) {
        dialog()!!.getButton(button).performClick()
        letPass(millis = 50)
    }

    private val trip = Trip("New Delhi", newDelhi.lat, newDelhi.lon, 3000.0, DistanceUnit.KM)

    private fun beginTrip(kmAway: Double = 14.0, secondsAgo: Long = 0) = store.begin(
        trip,
        Fix(newDelhi.lat + kmAway / 111.195, newDelhi.lon, 15.0, SystemClock.elapsedRealtime() - secondsAgo * 1000),
    )

    // Planning a trip

    @Test
    fun `from opening the app to a running trip`() {
        open()
        assertEquals("Finding your location…", text(R.id.here))
        locate(kmAway = 14.0)
        assertEquals("Your location", text(R.id.here))
        assertEquals("the map goes to the user", 28.769, map.camera!!.center.lat, 0.001)

        assertEquals("Choose destination", text(R.id.start))
        tap(R.id.start)
        assertTrue(view(R.id.search).isVisible)
        type(R.id.text, "new delhi")
        assertEquals("14.0 km", results().single().findViewById<TextView>(R.id.distance).text)
        results().single().performClick()
        letPass(millis = 50)
        assertFalse(view(R.id.search).isVisible)
        assertEquals("New Delhi", text(R.id.destination))
        assertEquals(Target(newDelhi, 2000.0), map.target)
        assertTrue(map.fits > 0)

        type(R.id.distance, "3")
        assertEquals(Target(newDelhi, 3000.0), map.target)
        tap(R.id.start)
        assertNull("warns first", store.trip)
        press(AlertDialog.BUTTON_NEGATIVE) // Start anyway
        assertEquals(trip, store.trip)
        assertEquals("start", nextService())

        assertFalse(view(R.id.plan).isVisible)
        assertEquals("14.0 km", text(R.id.remaining))
        assertEquals("to New Delhi", text(R.id.to))
        assertEquals("Rings within 3.0 km", text(R.id.rings_within))
        assertEquals("3", settings.distance)
        assertEquals(listOf("New Delhi"), settings.recent.map { it.name })

        store.end() // As the service does on arrival.
        letPass(millis = 50)
        assertEquals("Choose destination", text(R.id.start))
    }

    @Test
    fun `the unit changes the circle`() {
        open()
        chooseNewDelhi()
        tap(R.id.unit_miles)
        assertEquals(3218.7, map.target!!.radiusM, 0.1)
        type(R.id.distance, "800")
        tap(R.id.unit_m)
        assertEquals(800.0, map.target!!.radiusM, 0.0)
        assertEquals(DistanceUnit.METRE, settings.unit)
        type(R.id.distance, "1,5")
        tap(R.id.unit_km)
        assertEquals("a comma works too", 1500.0, map.target!!.radiusM, 0.0)
    }

    @Test
    fun `it does not start without everything it needs`() {
        fun problem(): String {
            tap(R.id.start)
            assertNull(store.trip)
            return if (view(R.id.problem).isVisible) text(R.id.problem) else ""
        }
        open()
        chooseNewDelhi()
        assertEquals("Your location is not known yet. Try again in a few seconds.", problem())
        locate(kmAway = 14.0, accuracyM = 5000f)
        assertEquals("too inexact", "Your location is not known yet. Try again in a few seconds.", problem())
        locate(kmAway = 1.4)
        assertEquals("You are already 1.4 km from New Delhi. Enter a shorter distance.", problem())
        for (wrong in listOf("", ".", "0", "0.05", "1001")) {
            type(R.id.distance, wrong)
            assertFalse("the old message is gone", view(R.id.problem).isVisible)
            assertEquals("Enter a distance from 100 m to 1000 km.", problem())
            assertEquals("no circle", 0.0, map.target!!.radiusM, 0.0)
        }
        type(R.id.distance, "1")
        letPass(seconds = 40)
        assertEquals("the location is too old", "Your location is not known yet. Try again in a few seconds.", problem())

        shadowOf(locations).setLocationEnabled(false)
        letPass(seconds = 1)
        assertEquals("Location is off. Tap to turn it on.", text(R.id.here))
        assertEquals("", problem())
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun `without permission the first row asks for it`() {
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        open()
        assertNull("only the first start asks by itself", shadowOf(screen).lastRequestedPermission)
        assertEquals("Tap to allow location", text(R.id.here))
        tap(R.id.here)
        val asked = shadowOf(screen).lastRequestedPermission.requestedPermissions.toList()
        assertEquals(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), asked)
    }

    @Test
    fun `the first start asks for location and notifications`() {
        settings.isFirstStart = true
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        open()
        assertEquals(3, shadowOf(screen).lastRequestedPermission.requestedPermissions.size)
        assertFalse(settings.isFirstStart)
    }

    @Test
    fun `a long press puts a pin`() {
        open()
        locate(kmAway = 14.0)
        map.events.onLongPress(LatLon(28.5, 77.1))
        assertEquals("Your pin", text(R.id.destination))
        assertEquals(LatLon(28.5, 77.1), map.target!!.center)
        beginTrip()
        map.events.onLongPress(LatLon(20.0, 70.0))
        assertEquals("not during a trip", newDelhi, map.target!!.center)
        store.end()
        letPass(millis = 50)
        assertEquals("the pin from before is still there", LatLon(28.5, 77.1), map.target!!.center)
    }

    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        view(R.id.map).dispatchTouchEvent(event)
        event.recycle()
    }

    /** Puts the finger on the head of the pin of New Delhi, and waits until it can be moved. */
    private fun holdPin() {
        touch(MotionEvent.ACTION_DOWN, 360f, 530f)
        letPass(millis = 250)
    }

    private fun assertPin(message: String, x: Float, y: Float) {
        val pin = map.toScreen(map.target!!.center)
        assertEquals("$message, x", x, pin.x, 1f)
        assertEquals("$message, y", y, pin.y, 1f)
    }

    @Test
    fun `the pin can be dragged to another place`() {
        open()
        locate(kmAway = 14.0)
        chooseNewDelhi()
        val fits = map.fits
        assertPin("at New Delhi", 360f, 570f)
        holdPin()
        assertPin("lifted above the finger", 360f, 450f)
        assertEquals("the map forgets the touch", MotionEvent.ACTION_CANCEL, map.touches.last())
        val touches = map.touches.size
        touch(MotionEvent.ACTION_MOVE, 500f, 700f)
        assertPin("follows the finger", 500f, 620f)
        assertEquals("the circle keeps its size", 2000.0, map.target!!.radiusM, 0.0)
        letPass(seconds = 3)
        assertPin("stays with a finger that rests", 500f, 620f)
        assertEquals("New Delhi", text(R.id.destination))
        touch(MotionEvent.ACTION_UP, 520f, 720f)
        letPass(seconds = 2)
        assertPin("stays where it was let go", 520f, 640f)
        assertEquals("Your pin", text(R.id.destination))
        assertEquals("the map did not get the touches", touches, map.touches.size)
        assertEquals("the map did not move", fits, map.fits)

        tap(R.id.start)
        press(AlertDialog.BUTTON_NEGATIVE) // Start anyway
        assertEquals("the trip goes to the new place", 28.6360, store.trip!!.lat, 0.0001)
    }

    @Test
    fun `without holding, a finger on the pin moves the map`() {
        open()
        chooseNewDelhi()
        touch(MotionEvent.ACTION_DOWN, 360f, 530f)
        touch(MotionEvent.ACTION_MOVE, 460f, 600f)
        letPass(seconds = 1)
        touch(MotionEvent.ACTION_MOVE, 500f, 700f)
        touch(MotionEvent.ACTION_UP, 500f, 700f)
        assertPin("the pin", 360f, 570f)
        assertEquals("New Delhi", text(R.id.destination))
        val swipe = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)
        assertEquals("the map gets everything", swipe, map.touches)
        // Next to the pin, holding does nothing either.
        touch(MotionEvent.ACTION_DOWN, 200f, 530f)
        letPass(millis = 250)
        touch(MotionEvent.ACTION_MOVE, 300f, 700f)
        touch(MotionEvent.ACTION_UP, 300f, 700f)
        assertPin("the pin", 360f, 570f)
    }

    @Test
    fun `a pin that was held but not moved goes back`() {
        open()
        chooseNewDelhi()
        holdPin()
        touch(MotionEvent.ACTION_UP, 362f, 531f)
        assertPin("let go", 360f, 570f)
        holdPin()
        touch(MotionEvent.ACTION_MOVE, 500f, 700f)
        touch(MotionEvent.ACTION_CANCEL, 500f, 700f) // Such as when a call comes in.
        assertPin("interrupted", 360f, 570f)
        assertEquals("New Delhi", text(R.id.destination))
    }

    @Test
    fun `the pin cannot be dropped behind the panels`() {
        open()
        chooseNewDelhi()
        holdPin()
        touch(MotionEvent.ACTION_MOVE, 360f, 1590f)
        touch(MotionEvent.ACTION_UP, 360f, 1590f)
        assertPin("at the edge of the panel", 360f, view(R.id.panel).top.toFloat())
        assertTrue("the panel is on the screen", view(R.id.panel).top in 600..1500)
        assertPin("still there a second later", 360f, view(R.id.panel).top.toFloat().also { letPass(seconds = 1) })
        map.events.onLongPress(newDelhi)
        holdPin()
        touch(MotionEvent.ACTION_MOVE, 360f, 10f)
        touch(MotionEvent.ACTION_UP, 360f, 10f)
        assertPin("the whole pin is below the cards", 360f, view(R.id.top).bottom + 96f)
    }

    @Test
    fun `during a trip the pin cannot be moved`() {
        beginTrip()
        open()
        holdPin()
        assertPin("it is not lifted", 360f, 570f)
        touch(MotionEvent.ACTION_MOVE, 500f, 700f)
        touch(MotionEvent.ACTION_UP, 500f, 700f)
        assertPin("the pin", 360f, 570f)
        assertEquals(newDelhi.lat, store.trip!!.lat, 0.0)
        // A trip that begins while the pin is held
        store.end()
        letPass(millis = 50)
        chooseNewDelhi()
        holdPin()
        touch(MotionEvent.ACTION_MOVE, 500f, 700f)
        beginTrip()
        letPass(millis = 50)
        assertPin("it does not jump while it is held", 500f, 620f)
        touch(MotionEvent.ACTION_UP, 500f, 700f)
        assertPin("back at the destination of the trip", 360f, 570f)
        store.end()
        letPass(millis = 50)
        assertEquals("New Delhi", text(R.id.destination))
    }

    @Test
    fun `Choose on map puts the pin in the middle of what can be seen`() {
        open()
        val fits = map.fits
        tap(R.id.destination)
        tap(R.id.choose_on_map)
        assertFalse(view(R.id.search).isVisible)
        assertEquals("Your pin", text(R.id.destination))
        val top = (view(R.id.top)).bottom
        assertPin("the pin", 360f, (top + view(R.id.panel).top) / 2f)
        assertEquals("the map did not move", fits, map.fits)
        assertEquals("Start alarm", text(R.id.start))
    }

    @Test
    fun `after Choose on map, a tap puts the pin there`() {
        fun tapMap(point: LatLon) {
            map.events.onTap(point)
            letPass(millis = 50)
        }
        open()
        locate(kmAway = 14.0)
        tapMap(newDelhi)
        assertEquals("nothing is being chosen", "", text(R.id.destination))
        chooseNewDelhi()
        tapMap(LatLon(28.5, 77.1))
        assertEquals("a touch by accident", newDelhi, map.target!!.center)

        tap(R.id.destination)
        tap(R.id.choose_on_map)
        val fits = map.fits
        map.camera = null
        for (place in listOf(LatLon(28.51, 77.11), LatLon(28.52, 77.12))) {
            tapMap(place)
            assertEquals(place, map.target!!.center)
        }
        assertEquals("Your pin", text(R.id.destination))
        assertEquals("the circle comes along", 2000.0, map.target!!.radiusM, 0.0)
        assertEquals("the map did not move", fits, map.fits)
        assertNull("the map did not move", map.camera)

        chooseNewDelhi()
        tapMap(LatLon(28.5, 77.1))
        assertEquals("chosen in another way since then", newDelhi, map.target!!.center)

        tap(R.id.destination)
        tap(R.id.choose_on_map)
        tapMap(newDelhi)
        tap(R.id.start)
        press(AlertDialog.BUTTON_NEGATIVE) // Start anyway
        tapMap(LatLon(28.5, 77.1))
        assertEquals("not during a trip", newDelhi, map.target!!.center)
        store.end()
        letPass(millis = 100)
        tapMap(LatLon(28.5, 77.1))
        assertNull("not after it", map.target)
    }

    @Test
    fun `the destination survives when the phone closes the screen`() {
        open()
        chooseNewDelhi()
        controller.recreate()
        letPass(seconds = 2) // Longer than the search waits after a change of its text.
        assertEquals("New Delhi", text(R.id.destination))
        assertEquals(newDelhi, map.target!!.center)
        assertFalse("nobody is searching", view(R.id.search).isVisible)
        chooseNewDelhi()
    }

    @Test
    fun `the app opens again after the phone closed it, whatever was typed before`() {
        for (typed in listOf("", "n", "new delhi")) {
            open()
            tap(R.id.destination)
            type(R.id.text, typed)
            controller.recreate() // Also while the user is still searching.
            letPass(seconds = 2)
            chooseNewDelhi()

            tap(R.id.destination)
            type(R.id.text, typed)
            screen.onBackPressedDispatcher.onBackPressed()
            letPass(millis = 50)
            controller.recreate()
            letPass(seconds = 2)
            chooseNewDelhi()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `a sound that the app cannot open is refused`() {
        open()
        assertEquals("Sound: phone's ringtone", text(R.id.sound))
        fun pick(uri: android.net.Uri) {
            tap(R.id.sound)
            val request = shadowOf(screen).nextStartedActivityForResult.intent
            assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, request.action)
            assertFalse("silence cannot be chosen", request.getBooleanExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true))
            shadowOf(screen).receiveResult(
                request, android.app.Activity.RESULT_OK, Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, uri),
            )
        }
        pick(android.net.Uri.parse("content://media/external/audio/media/404"))
        assertNull(store.ringtone)

        val good = android.net.Uri.parse("content://media/internal/audio/media/7")
        shadowOf(app.contentResolver).registerInputStream(good, "sound".byteInputStream())
        val file = java.io.File.createTempFile("tone", ".ogg")
        pick(android.net.Uri.fromFile(file))
        assertEquals(android.net.Uri.fromFile(file), store.ringtone)

        pick(Settings.System.DEFAULT_RINGTONE_URI)
        assertNull(store.ringtone)
        assertEquals("Sound: phone's ringtone", text(R.id.sound))
    }

    // Search

    @Test
    fun `recent destinations show up before typing, and Back closes the search`() {
        repeat(6) { settings.remember(Place("Stop $it", "", LatLon(20.0 + it, 77.0))) }
        settings.remember(Place("Stop 3", "", LatLon(23.0, 77.0)))
        open()
        tap(R.id.destination)
        assertEquals(listOf("Stop 3", "Stop 5", "Stop 4", "Stop 2", "Stop 1"), names())
        type(R.id.text, "ne")
        assertEquals("needs 3 letters", 5, results().size)
        screen.onBackPressedDispatcher.onBackPressed()
        assertFalse(view(R.id.search).isVisible)
        assertFalse(screen.isFinishing)
    }

    @Test
    fun `places from Google are forgotten after 30 days`() {
        settings.remember(Place("From Google", "", newDelhi, id = "abc"))
        settings.remember(Place("From OpenStreetMap", "", newDelhi))
        assertEquals(2, settings.recent.size)
        val saved = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val until = Regex("\"keepUntilMs\":(\\d+)").findAll(saved.getString("recent", "")!!).map { it.groupValues[1].toLong() }.toList()
        assertEquals(30.0, (until[1] - System.currentTimeMillis()) / 86_400_000.0, 0.01)
        saved.edit().putString("recent", saved.getString("recent", "")!!.replace("${until[1]}", "1")).commit()
        assertEquals(listOf("From OpenStreetMap"), settings.recent.map { it.name })
    }

    @Test
    fun `the search says what went wrong, and can be repeated`() {
        open()
        tap(R.id.destination)
        answer = { throw SearchException("No connection") }
        type(R.id.text, "new delhi")
        assertEquals("The search did not answer. Tap to try again.", text(R.id.message))
        setOnline(false)
        tap(R.id.message)
        assertEquals("No internet, so the search does not work. Tap to try again.", text(R.id.message))
        answer = { Response(200, """{"features":[]}""") }
        tap(R.id.message)
        assertTrue(text(R.id.message).startsWith("Nothing found."))
        answer = { photonAnswer }
        tap(R.id.message)
        assertEquals(1, results().size)
    }

    // Google and OpenStreetMap

    @Test
    fun `a Google map that does not load is replaced after 8 seconds with internet`() {
        useKey("wrong key")
        setOnline(false)
        open()
        assertEquals(Provider.GOOGLE, map.provider)
        chooseWithoutSearch()
        letPass(seconds = 60)
        assertEquals("not Google's fault", 1, maps.size)
        assertTrue(view(R.id.offline).isVisible)

        setOnline(true)
        letPass(seconds = 6)
        assertEquals(1, maps.size)
        letPass(seconds = 3)
        assertEquals(Provider.OSM, map.provider)
        assertEquals("keeps the destination", newDelhi, map.target!!.center)
        assertEquals("the old map is gone", 1, (view(R.id.map) as ViewGroup).childCount)
        letPass(seconds = 60)
        assertEquals(2, maps.size)
    }

    private fun chooseWithoutSearch() {
        map.events.onLongPress(newDelhi)
        letPass(millis = 50)
    }

    @Test
    fun `a Google map that has loaded stays`() {
        useKey("good key")
        open()
        map.events.onMapLoaded()
        letPass(seconds = 60)
        assertEquals(listOf(Provider.GOOGLE), maps.map { it.provider })
    }

    @Test
    fun `when the Google search reaches its limit, map and search both switch`() {
        useKey("good key")
        open()
        map.events.onMapLoaded()
        var requests = 0
        answer = { if (requests++ == 0) Response(429, """{"error":{"message":"Quota exceeded"}}""") else photonAnswer }
        chooseNewDelhi()
        assertEquals(Provider.OSM, map.provider)
        assertEquals(Target(newDelhi, 2000.0), map.target)
        assertTrue(settings.googleLimitUntilMs > System.currentTimeMillis())
    }

    @Test
    fun `the map can be chosen by hand`() {
        useKey("good key")
        open()
        map.events.onMapLoaded()
        locate(kmAway = 14.0)
        tap(R.id.layers)
        shadowOf(dialog()!!.listView).performItemClick(Provider.OSM.ordinal)
        letPass(millis = 50)
        assertEquals(Provider.OSM, map.provider)
        assertEquals("the new map goes to the user", 28.769, map.camera!!.center.lat, 0.001)
        assertTrue(settings.prefersOsm)
    }

    // During a trip

    @Test
    fun `the button ends the trip after a question, and keeps the destination`() {
        beginTrip()
        open()
        assertNotNull("the phone had closed it", shadowOf(app).nextStartedService)
        assertTrue(view(R.id.trip).isVisible)
        assertFalse(view(R.id.top).isVisible)
        assertEquals(Target(newDelhi, 3000.0), map.target)
        assertEquals("Last location: 0 s ago", text(R.id.last_location))
        beginTrip(secondsAgo = 100)
        letPass(millis = 50)
        assertEquals("No location for 1 min. Still trying.", text(R.id.last_location))
        shadowOf(locations).setLocationEnabled(false)
        letPass(seconds = 1)
        assertEquals("Location is off. Turn it on.", text(R.id.last_location))
        shadowOf(locations).setLocationEnabled(true)
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        letPass(seconds = 1)
        assertEquals("No location for 1 min. Still trying.", text(R.id.last_location))

        tap(R.id.end)
        press(AlertDialog.BUTTON_NEGATIVE)
        assertNull("No keeps the trip", nextService())
        assertNotNull(store.trip)
        tap(R.id.end)
        press(AlertDialog.BUTTON_POSITIVE)
        assertEquals("end", nextService())
        store.end() // As the service does.
        letPass(millis = 50)
        assertTrue(view(R.id.plan).isVisible)
        assertEquals("New Delhi", text(R.id.destination))
    }

    @Test
    fun `the question goes away when the trip ends meanwhile`() {
        beginTrip()
        open()
        tap(R.id.end)
        assertTrue(dialog()!!.isShowing)
        store.end() // As after an arrival.
        letPass(millis = 50)
        assertFalse(dialog()!!.isShowing)
    }

    @Test
    fun `after arrival the destination is empty again`() {
        beginTrip()
        open()
        store.end()
        letPass(millis = 50)
        assertEquals("Choose destination", text(R.id.start))
        assertNull(map.target)
    }

    @Test
    fun `opening the app while it rings shows the alarm`() {
        beginTrip()
        store.ringing = AlarmReason.ARRIVED
        open()
        assertNotNull("rings again", shadowOf(app).nextStartedService)
        assertEquals(AlarmActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
    }

    @Test
    fun `a test alarm that the phone closed is forgotten`() {
        store.ringing = AlarmReason.TEST
        open()
        assertNull(store.ringing)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    // Phone settings

    // Saved journeys

    private val home = LatLon(newDelhi.lat + 14.0 / 111.195, newDelhi.lon)
    private val journeys = Journeys(app)
    private val homeToOffice = Journey(Stop("Home", home), Stop("Office", newDelhi), "2", DistanceUnit.KM)

    private fun chips() = (view(R.id.journeys) as ViewGroup).children.map { it as Chip }.toList()
    private fun titles() = chips().map { it.text.toString() }
    private fun chosen() = chips().filter { it.isChecked }.map { it.text.toString() }
    private fun chip(title: String) = chips().first { it.text.toString() == title }
    private fun choose(title: String) {
        chip(title).performClick()
        letPass(millis = 50)
    }
    private fun change(title: String) {
        choose(title)
        assertTrue("there is a pencil", chip(title).isCloseIconVisible)
        chip(title).performCloseIconClick()
        letPass(millis = 50)
        assertTrue(view(R.id.journey_form).isShown)
    }
    private fun problemWithJourney(): String {
        tap(R.id.save)
        assertTrue("still open", view(R.id.journey_form).isShown)
        return text(R.id.journey_problem)
    }

    @Test
    fun `a journey and its way back are saved in one go and chosen with one tap`() {
        open()
        locate(kmAway = 14.0)
        assertEquals("one button that says what it is for", listOf("Save a journey"), titles())
        chooseNewDelhi()
        type(R.id.distance, "2")
        tap(R.id.add_journey)
        assertTrue(text(R.id.from_place), text(R.id.from_place).startsWith("Your current location"))
        assertTrue(text(R.id.to_place), text(R.id.to_place).startsWith("New Delhi"))
        assertEquals("a name to begin with", "New Delhi", text(R.id.to_name))
        type(R.id.from_name, "Home")
        type(R.id.to_name, " Office ")
        assertEquals("Office → Home, rings within 2.0 km", text(R.id.way_back_text))
        tap(R.id.save)

        assertFalse(view(R.id.journey_form).isShown)
        assertEquals("the one from here is first", listOf("Home → Office", "Office → Home", "Add"), titles())
        assertEquals("ready to start", listOf("Home → Office"), chosen())
        assertEquals("Office", text(R.id.destination))
        assertEquals(Target(newDelhi, 2000.0), map.target)

        choose("Office → Home")
        assertEquals(listOf("Office → Home"), chosen())
        assertEquals("Home", text(R.id.destination))
        assertEquals(0.0, metresBetween(home, map.target!!.center), 1.0)
        choose("Office → Home")
        assertEquals("a second tap changes nothing", listOf("Office → Home"), chosen())
        type(R.id.distance, "3")
        assertEquals("not the saved journey any more", emptyList<String>(), chosen())

        choose("Home → Office")
        assertEquals("2", text(R.id.distance))
        tap(R.id.start)
        val pauseUnused = app.getString(PhoneSetting.UNUSED_APP.title)
        assertTrue("is to check", PhoneSetting.UNUSED_APP in PhoneSettings(app, settings).toCheck())
        val warning = dialog()!!.findViewById<TextView>(android.R.id.message)!!.text
        assertFalse("but does not hold up this trip", pauseUnused in warning)
        press(AlertDialog.BUTTON_NEGATIVE) // Start anyway
        assertEquals("start", nextService())
        assertEquals(Trip("Office", newDelhi.lat, newDelhi.lon, 2000.0, DistanceUnit.KM), store.trip)
        assertEquals("a journey does not have to be in the list of recent places too", emptyList<Place>(), settings.recent)
    }

    @Test
    fun `the journey that begins nearest is first`() {
        journeys.add(homeToOffice)
        journeys.add(homeToOffice.back())
        open()
        locate(kmAway = 1.0)
        assertEquals(listOf("Office → Home", "Home → Office", "Add"), titles())
        controller.pause().stop().restart().start().resume()
        locate(kmAway = 13.0)
        assertEquals("it does not move under the finger", "Office → Home", titles().first())
        controller.pause().stop().restart().start().resume()
        letPass(millis = 100)
        assertEquals("but it is right after coming back", "Home → Office", titles().first())
    }

    @Test
    fun `a journey can be changed, together with the way back`() {
        val back = homeToOffice.back().copy(distance = "800", unit = DistanceUnit.METRE)
        journeys.add(homeToOffice)
        journeys.add(back)
        open()
        locate(kmAway = 14.0)
        change("Home → Office")
        assertEquals("Change journey", text(R.id.journey_title))
        assertEquals("Home", text(R.id.from_name))
        assertEquals("Change the way back too", text(R.id.way_back))
        type(R.id.journey_distance, "3")
        tap(R.id.to_place)
        type(R.id.text, "new delhi")
        results().first().performClick()
        letPass(millis = 50)
        assertEquals("the user's own name stays", "Office", text(R.id.to_name))
        type(R.id.to_name, "New office")
        assertEquals("the way back keeps its distance", "New office → Home, rings within 800 m", text(R.id.way_back_text))
        tap(R.id.save)
        val office = Stop("New office", newDelhi, "New Delhi\nDelhi")
        assertEquals(
            listOf(homeToOffice.copy(to = office, distance = "3"), back.copy(from = office)),
            journeys.all,
        )
        assertEquals(listOf("Home → New office"), chosen())

        change("New office → Home")
        assertEquals("what the map calls it", "New Delhi\nDelhi", text(R.id.from_place))
        assertEquals("this one was a pin", "Place on the map\n28.76890, 77.21970", text(R.id.to_place))
        view(R.id.way_back).performClick()
        type(R.id.journey_distance, "900")
        tap(R.id.save)
        assertEquals("only this one", listOf("3", "900"), journeys.all.map { it.distance })
    }

    @Test
    fun `a deleted journey can be brought back`() {
        journeys.add(homeToOffice)
        journeys.add(homeToOffice.back())
        open()
        locate(kmAway = 14.0)
        change("Home → Office")
        tap(R.id.delete)
        assertEquals("only this one", listOf("Office → Home", "Add"), titles())
        assertEquals("", text(R.id.destination))
        screen.findViewById<View>(com.google.android.material.R.id.snackbar_action).performClick()
        letPass(millis = 50)
        assertEquals("at its old place", listOf(homeToOffice, homeToOffice.back()), journeys.all)
        assertEquals("Home → Office", titles().first())
    }

    @Test
    fun `a journey is only saved when nothing is missing`() {
        journeys.add(homeToOffice)
        open()
        locate(kmAway = 14.0)
        tap(R.id.add_journey)
        assertTrue("the saved place where the user is", text(R.id.from_place).startsWith("Place on the map"))
        assertEquals("Home", text(R.id.from_name))
        assertEquals("Choose both places.", problemWithJourney())
        tap(R.id.to_place)
        assertEquals("the saved places come first", listOf("Home", "Office"), names())
        results().last().performClick()
        letPass(millis = 50)
        assertEquals("Office", text(R.id.to_name))
        assertEquals("You already have Home → Office.", problemWithJourney())
        type(R.id.to_name, "")
        assertEquals("Give both places a name.", problemWithJourney())
        type(R.id.to_name, "home")
        assertEquals("Give the two places different names.", problemWithJourney())
        type(R.id.to_name, "Gym")
        type(R.id.journey_distance, "")
        assertEquals("Enter a distance from 100 m to 1000 km.", problemWithJourney())
        type(R.id.journey_distance, "20")
        assertEquals("Home and Gym are only 14.0 km apart. Enter a shorter distance.", problemWithJourney())
        type(R.id.journey_distance, "1")
        view(R.id.way_back).performClick()
        tap(R.id.save)
        assertEquals("without the way back", listOf("Home → Office", "Home → Gym"), journeys.all.map { it.title })

        tap(R.id.add_journey)
        type(R.id.from_name, "Office")
        type(R.id.to_name, "Home")
        assertFalse("the way back is saved already", view(R.id.way_back).isShown)
    }

    @Test
    fun `a place for a journey can be picked on the map`() {
        open()
        locate(kmAway = 14.0)
        tap(R.id.add_journey)
        tap(R.id.from_place)
        assertTrue("offers the place where the user is", view(R.id.use_current).isShown)
        tap(R.id.choose_on_map)
        assertFalse(view(R.id.journey_form).isShown)
        assertEquals("Use this place", text(R.id.start))
        map.events.onLongPress(home)
        letPass(millis = 50)
        assertEquals("only the pin, without a circle", Target(home, 0.0), map.target)
        map.events.onTap(newDelhi)
        letPass(millis = 50)
        assertEquals("a tap does the same", Target(newDelhi, 0.0), map.target)
        tap(R.id.start)
        assertEquals("Your pin\n28.64300, 77.21970", text(R.id.from_place))
        assertNull("the trip has no destination because of this", map.target)

        tap(R.id.from_place)
        tap(R.id.choose_on_map)
        assertEquals("begins at the place from before", newDelhi, map.camera!!.center)
        screen.onBackPressedDispatcher.onBackPressed()
        letPass(millis = 50)
        assertTrue("back in the form", view(R.id.journey_form).isShown)
        assertTrue(text(R.id.from_place), text(R.id.from_place).startsWith("Your pin"))
        screen.onBackPressedDispatcher.onBackPressed()
        assertFalse(view(R.id.journey_form).isShown)
        assertEquals("Choose destination", text(R.id.start))
        assertEquals(emptyList<Journey>(), journeys.all)
    }

    @Test
    fun `places from Google are not saved in a journey`() {
        settings.remember(Place("From Google", "", newDelhi, id = "abc"))
        settings.remember(Place("Own pin", "", home))
        open()
        locate(kmAway = 5.0)
        tap(R.id.destination)
        results().last().performClick()
        letPass(millis = 50)
        assertEquals("From Google", text(R.id.destination))
        tap(R.id.add_journey)
        assertEquals("", text(R.id.to_place))
        tap(R.id.to_place)
        assertEquals(listOf("Own pin"), names())
    }

    private fun openSetup(): SetupActivity = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
    private fun SetupActivity.row(setting: PhoneSetting): View =
        findViewById<ViewGroup>(R.id.rows).children.single {
            it.findViewById<TextView>(R.id.title).text == getString(setting.title)
        }

    @Test
    fun `only Xiaomi phones show the settings to tick`() {
        val phone = PhoneSettings(app, settings)
        assertTrue(phone.all().none { it.isManual })
        ShadowBuild.setManufacturer("Xiaomi")
        assertEquals(4, phone.all().count { it.isManual })

        val setup = openSetup()
        val autostart = setup.row(PhoneSetting.AUTOSTART)
        assertTrue(PhoneSetting.AUTOSTART in phone.toCheck())
        autostart.findViewById<CheckBox>(R.id.done).performClick()
        assertFalse(PhoneSetting.AUTOSTART in phone.toCheck())
        assertFalse(setup.row(PhoneSetting.RECENT_APPS).findViewById<View>(R.id.open).isVisible)
    }

    @Test
    fun `Open goes to the setting, or to the app's own page if the phone does not have it`() {
        ShadowBuild.setManufacturer("Xiaomi")
        val setup = openSetup()
        setup.row(PhoneSetting.BATTERY).findViewById<View>(R.id.open).performClick()
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, shadowOf(app).nextStartedActivity.action)
        shadowOf(app).checkActivities(true) // From now on a page that does not exist fails, as on a phone.
        setup.row(PhoneSetting.AUTOSTART).findViewById<View>(R.id.open).performClick()
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `location all the time is asked only after exact location`() {
        shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        val setup = openSetup()
        fun askedAfterOpen(): List<String> {
            setup.row(PhoneSetting.LOCATION_ALWAYS).findViewById<View>(R.id.open).performClick()
            return shadowOf(setup).lastRequestedPermission.requestedPermissions.toList()
        }
        assertEquals(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), askedAfterOpen())
    }

    @Test
    fun `the test alarm is offered only when no trip is running`() {
        openSetup().findViewById<View>(R.id.test).performClick()
        assertEquals("test", nextService())
        beginTrip()
        assertFalse(openSetup().findViewById<View>(R.id.test_card).isVisible)
        assertNull(TripService.running)
    }
}

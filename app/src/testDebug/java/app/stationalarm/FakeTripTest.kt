package app.stationalarm

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.Intent
import android.graphics.PointF
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import app.stationalarm.map.Camera
import app.stationalarm.map.LatLon
import app.stationalarm.map.MapEngine
import app.stationalarm.map.Target
import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import app.stationalarm.trip.distanceM
import app.stationalarm.ui.AppSettings
import app.stationalarm.ui.MainActivity
import app.stationalarm.ui.Outside
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** Makes sure that the simulated trip itself is right, before it is used to test the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FakeTripTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = TripStore(app)

    private fun letPass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private lateinit var service: ServiceController<TripService>
    private fun runService(intent: Intent?) {
        service = Robolectric.buildService(TripService::class.java, intent).create().startCommand(0, 1)
    }

    @After
    fun tearDown() {
        service.destroy()
        MainActivity.outside = Outside()
        FakeTrip.clockMs = System::currentTimeMillis
    }

    private fun beginShortTrip() {
        Robolectric.setupContentProvider(FakeTripSetup::class.java) // A phone does this by itself.
        FakeTrip.clockMs = SystemClock::elapsedRealtime
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        letPass(seconds = 3600)
        val page = Robolectric.buildActivity(FakeTripActivity::class.java).setup().get()
        page.findViewById<View>(R.id.start).performClick()
    }

    @Test
    fun `it rings when the train reaches the circle, and tells how late`() {
        beginShortTrip()
        assertEquals("Nakli station", store.trip!!.name)
        assertEquals("150 s at 100 km/h, and 1 km", 5167.0, store.trip!!.distanceM(store.lastFix!!), 5.0)
        runService(shadowOf(app).nextStartedService)
        letPass(seconds = 149)
        assertNull("not too early", store.ringing)
        letPass(seconds = 6)
        assertEquals(AlarmReason.ARRIVED, store.ringing)

        val page = Robolectric.buildActivity(FakeTripActivity::class.java).setup().get()
        val result = page.findViewById<TextView>(R.id.message).text.toString()
        assertTrue(result, Regex(".*: [0-5] s later, 9\\d\\d m before the station\\.").matches(result))
    }

    /** Remembers what the screen told the map. */
    private class FakeMap(context: Context) : MapEngine {
        override val view = View(context)
        var target: Target? = null
        var me: LatLon? = null
        var fittedWith: LatLon? = null
        override fun showTarget(target: Target?) { this.target = target }
        override fun showMe(location: Location) { me = LatLon(location.latitude, location.longitude) }
        override fun toScreen(point: LatLon): PointF? = null
        override fun toMap(x: Float, y: Float): LatLon? = null
        override fun moveTo(camera: Camera) = Unit
        override fun fit(target: Target, me: LatLon?) { fittedWith = me }
        override fun setPadding(top: Int, bottom: Int) = Unit
        override fun onLowMemory() = Unit

        fun toCircleM(place: LatLon?) = target!!.let {
            distanceM(place!!.lat, place.lon, it.center.lat, it.center.lon) - it.radiusM
        }
    }

    private fun bePlaced(place: LatLon) {
        letPass(seconds = 17) // There is no Google Play services here, so the app falls back to the GPS.
        shadowOf(app.getSystemService(LocationManager::class.java)).simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = place.lat
                longitude = place.lon
                accuracy = 15f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        letPass(seconds = 1)
    }

    @Test
    fun `the blue dot follows the train to the circle, and then goes back to the real place`() {
        lateinit var map: FakeMap
        MainActivity.outside = Outside(createMap = { _, context, _, _ -> FakeMap(context).also { map = it } })
        AppSettings(app).isFirstStart = false
        val home = LatLon(28.6430, 77.2197)

        // The map is open already and shows the real place.
        Robolectric.setupContentProvider(FakeTripSetup::class.java)
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        val gps = shadowOf(app.getSystemService(LocationManager::class.java))
        gps.setLocationEnabled(true)
        gps.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        bePlaced(home)
        assertEquals("without a simulated trip nothing changes", home, map.me)

        screen.pause().stop()
        beginShortTrip()
        runService(shadowOf(app).nextStartedService)
        screen.restart().start().resume()
        letPass(seconds = 1)
        assertEquals("the map shows the train and the circle, not the way from home", 4167.0, map.toCircleM(map.fittedWith), 60.0)
        val before = map.toCircleM(map.me)
        letPass(seconds = 10)
        assertEquals("100 km/h", 278.0, before - map.toCircleM(map.me), 30.0)
        gps.simulateLocation(Location(LocationManager.GPS_PROVIDER).apply { latitude = home.lat; longitude = home.lon })
        letPass(seconds = 2)
        assertTrue("the real place does not get in between", map.toCircleM(map.me) < 5_000)

        letPass(seconds = 134)
        assertNull("not yet", store.ringing)
        assertTrue("still outside", map.toCircleM(map.me) > 0)
        letPass(seconds = 6)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
        assertEquals("rings when the dot touches the circle", 0.0, map.toCircleM(map.me), 150.0)

        TripService.stopRinging(app)
        service.get().onStartCommand(shadowOf(app).nextStartedService, 0, 2)
        assertNull("the trip is over", store.trip)
        bePlaced(home)
        assertEquals("back at the real place", home, map.me)
        screen.pause().stop().destroy()
    }

    @Test
    fun `the train goes on while the app is closed`() {
        beginShortTrip()
        runService(shadowOf(app).nextStartedService)
        letPass(seconds = 60)
        service.destroy()
        letPass(seconds = 60)
        runService(null)
        letPass(seconds = 20)
        assertEquals("140 s on the way", 1278.0, store.trip!!.distanceM(store.lastFix!!), 200.0)
        letPass(seconds = 15)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }
}

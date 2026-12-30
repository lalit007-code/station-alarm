package app.stationalarm

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import app.stationalarm.alarm.AlarmActivity
import app.stationalarm.alarm.Notifications
import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.DistanceUnit
import app.stationalarm.trip.Fix
import app.stationalarm.trip.Trip
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import app.stationalarm.trip.WatchdogReceiver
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
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** Runs the real service, alarm and alarm screen on a simulated phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TripServiceTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = TripStore(app)
    private val locations = app.getSystemService(LocationManager::class.java)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val trip = Trip("New Delhi", 28.6430, 77.2197, radiusM = 2000.0, unit = DistanceUnit.KM)

    private var service: ServiceController<TripService>? = null

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        shadowOf(locations).setLocationEnabled(true)
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 3, 0)
        letPass(minutes = 60) // As if the phone was started an hour ago.
    }

    @After
    fun tearDown() {
        if (TripService.running != null) service?.destroy()
    }

    // Helpers

    private fun letPass(seconds: Long = 0, minutes: Long = 0) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(minutes * 60 + seconds))

    /** Hands the app's own start commands to the service, as Android does. */
    private fun deliverCommands() {
        while (true) {
            val command = shadowOf(app).nextStartedService ?: break
            val controller = service ?: Robolectric.buildService(TripService::class.java).create().also { service = it }
            controller.get().onStartCommand(command, 0, 1)
            if (shadowOf(controller.get()).isStoppedBySelf) {
                controller.destroy()
                service = null
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The phone closes the app without warning. Only what is saved survives. */
    private fun killApp() {
        val field = TripService::class.java.getDeclaredField("running").apply { isAccessible = true }
        service!!.get().let {
            val handler = TripService::class.java.getDeclaredField("handler").apply { isAccessible = true }
            (handler.get(it) as android.os.Handler).removeCallbacksAndMessages(null)
        }
        field.set(null, null)
        service = null
    }

    /** The computer's clock stands still in [letPass], so the saved time has to be moved by hand. */
    private fun passWhileClosed(minutes: Long) {
        letPass(minutes = minutes)
        val saved = app.createDeviceProtectedStorageContext().getSharedPreferences("trip", Context.MODE_PRIVATE)
        saved.edit().putLong("fixClockMs", saved.getLong("fixClockMs", 0) - minutes * 60_000).commit()
    }

    private fun fixAt(kmNorth: Double) = Fix(
        trip.lat + kmNorth / 111.195, trip.lon, accuracyM = 15.0, timeMs = SystemClock.elapsedRealtime(),
    )

    private fun startTrip(kmAway: Double) {
        TripService.start(app, trip, fixAt(kmAway))
        deliverCommands()
        useOwnGps()
    }

    /** There is no Google Play services here, so the app has to fall back to the phone's own GPS. */
    private fun useOwnGps() = letPass(seconds = 95)

    private fun gps(kmNorth: Double, accuracyM: Float = 15f) {
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = trip.lat + kmNorth / 111.195
            longitude = trip.lon
            accuracy = accuracyM
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        shadowOf(locations).simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun alarmNotification(): Notification? = shadowOf(notifications).getNotification(Notifications.ALARM_ID)
    private fun locationOffNotification(): Notification? =
        shadowOf(notifications).getNotification(Notifications.LOCATION_OFF_ID)
    private fun tripNotification() = shadowOf(notifications).getNotification(Notifications.TRIP_ID)
    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private fun alarmVolume() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    private fun minutesToWatchdog() =
        shadowOf(alarms).scheduledAlarms.singleOrNull()?.let { (it.triggerAtMs - SystemClock.elapsedRealtime()) / 60_000.0 }

    private fun switchLocation(isOn: Boolean) {
        shadowOf(locations).setLocationEnabled(isOn)
        if (isOn) shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        app.sendBroadcast(Intent(LocationManager.MODE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun stopButton() {
        TripService.stopRinging(app)
        deliverCommands()
    }

    // The trip

    @Test
    fun `rings on arrival, and STOP ends the trip`() {
        startTrip(kmAway = 53.0)
        for (km in 50 downTo 4 step 2) { // 120 km/h
            gps(kmNorth = km.toDouble())
            assertNull("at $km km", store.ringing)
            val shown = tripNotification()
            assertEquals("$km.0 km to New Delhi", shown.title())
            assertEquals("Rings within 2.0 km", shown.text())
            letPass(minutes = 1)
        }
        gps(kmNorth = 1.9)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), alarmVolume())
        val alarm = alarmNotification()!!
        assertEquals("You are near New Delhi", alarm.title())
        assertEquals("1.9 km away", alarm.text())
        assertNotNull("opens over the lock screen", alarm.fullScreenIntent)

        stopButton()
        assertNull(store.ringing)
        assertNull(store.trip)
        assertEquals("the user's volume is back", 3, alarmVolume())
        assertNull(alarmNotification())
        assertNull("no more checks", minutesToWatchdog())
        assertNull(TripService.running)
    }

    @Test
    fun `location turned off shows a normal notification and no alarm`() {
        startTrip(kmAway = 14.0)
        gps(kmNorth = 11.0)
        assertNull(locationOffNotification())
        switchLocation(isOn = false)

        val shown = locationOffNotification()!!
        assertEquals("Location is turned off", shown.title())
        assertEquals("Turn it on, or the alarm for New Delhi cannot work.", shown.text())
        assertNull("does not open over the lock screen", shown.fullScreenIntent)
        assertEquals("does not repeat its sound", 0, shown.flags and Notification.FLAG_INSISTENT)
        val sound = notifications.getNotificationChannel(shown.channelId)
        assertEquals("sounds like a message", Settings.System.DEFAULT_NOTIFICATION_URI, sound.sound)
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(shown.contentIntent).savedIntent.action)
        assertEquals("Location is off. Turn it on.", tripNotification().text())

        notifications.cancel(Notifications.LOCATION_OFF_ID) // The user swipes it away.
        letPass(minutes = 60)
        assertNull("says it only once", locationOffNotification())
        assertNull("no alarm", store.ringing)
        assertNull(alarmNotification())
        assertEquals("the volume is left alone", 3, alarmVolume())

        switchLocation(isOn = true)
        switchLocation(isOn = false)
        assertNotNull("says it again the next time", locationOffNotification())
        switchLocation(isOn = true)
        assertNull("goes away by itself", locationOffNotification())
        letPass(minutes = 1)
        gps(kmNorth = 1.0)
        assertEquals("still rings on arrival", AlarmReason.ARRIVED, store.ringing)
    }

    @Test
    fun `the location notification goes away with the trip`() {
        startTrip(kmAway = 14.0)
        switchLocation(isOn = false)
        assertNotNull(locationOffNotification())
        TripService.end(app)
        deliverCommands()
        assertNull(locationOffNotification())
    }

    @Test
    fun `the location notification goes away if location was turned on while the app was closed`() {
        startTrip(kmAway = 28.0)
        switchLocation(isOn = false)
        killApp()
        shadowOf(locations).setLocationEnabled(true)
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        WatchdogReceiver().onReceive(app, Intent())
        deliverCommands()
        letPass(seconds = 5)
        assertNotNull(store.trip)
        assertNull(locationOffNotification())
    }

    @Test
    fun `no location in a metro station says nothing, and it rings when the location is back`() {
        startTrip(kmAway = 30.0)
        gps(kmNorth = 2.2)
        letPass(minutes = 60)
        assertNull("no alarm", store.ringing)
        assertEquals("only the one that is always there", 1, shadowOf(notifications).size())
        assertEquals("No location for 60 min. Still trying.", tripNotification().text())
        gps(kmNorth = 1.5)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }

    @Test
    fun `a weak location that is not followed by another rings after 20 seconds`() {
        startTrip(kmAway = 30.0)
        gps(kmNorth = 5.0)
        letPass(seconds = 60)
        gps(kmNorth = 1.5, accuracyM = 900f)
        assertNull(store.ringing)
        letPass(seconds = 25)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }

    // The phone closes the app

    @Test
    fun `the 10-minute check starts tracking again, and it still rings`() {
        startTrip(kmAway = 28.0)
        gps(kmNorth = 25.0)
        assertEquals(10.0, minutesToWatchdog()!!, 2.0)
        killApp()
        passWhileClosed(minutes = 9)

        WatchdogReceiver().onReceive(app, Intent())
        deliverCommands()
        assertNotNull(TripService.running)
        assertEquals("the next check is set", 10.0, minutesToWatchdog()!!, 0.1)
        letPass(seconds = 20)
        gps(kmNorth = 1.9)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }

    @Test
    fun `closed by the phone near the station, it waits quietly for a location`() {
        startTrip(kmAway = 13.0)
        gps(kmNorth = 3.0)
        killApp()
        passWhileClosed(minutes = 9)

        WatchdogReceiver().onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        deliverCommands()
        letPass(minutes = 5)
        assertNull(store.ringing)
        gps(kmNorth = 1.5)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }

    @Test
    fun `rings again if the phone closed the app while it was ringing`() {
        startTrip(kmAway = 4.0)
        gps(kmNorth = 1.5)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
        killApp()

        WatchdogReceiver().onReceive(app, Intent())
        deliverCommands()
        assertEquals(AlarmReason.ARRIVED, store.ringing)
        assertNotNull(alarmNotification())
        stopButton()
        assertEquals("not the maximum that the alarm had set", 3, alarmVolume())
        assertNull(store.trip)
    }

    @Test
    fun `the check does nothing without a trip`() {
        WatchdogReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedService)
        assertNull(minutesToWatchdog())
    }

    @Test
    fun `if the phone does not let the service start, the phone plays the ringtone`() {
        store.begin(trip, fixAt(50.0))
        val strictPhone = object : ContextWrapper(app) {
            override fun startForegroundService(service: Intent?): ComponentName? = throw IllegalStateException("not allowed")
        }
        WatchdogReceiver().onReceive(strictPhone, Intent())
        assertRingsWithoutService()
    }

    @Test
    fun `without the location permission it warns, and STOP is respected`() {
        store.begin(trip, fixAt(50.0))
        TripService.resume(app)
        val controller = Robolectric.buildService(TripService::class.java).create().also { service = it }
        shadowOf(controller.get()).setThrowInStartForeground(SecurityException("no permission"))
        deliverCommands()
        assertRingsWithoutService()
        assertEquals("tries again later, not at once", 10.0, minutesToWatchdog()!!, 0.1)
    }

    @Test
    fun `after STOP on the warning that tracking stopped, the trip goes on`() {
        store.begin(trip, fixAt(4.0))
        store.ringing = AlarmReason.TRACKING_STOPPED
        stopButton()
        assertNull(store.ringing)
        assertNotNull(store.trip)
        useOwnGps()
        gps(kmNorth = 1.0)
        assertEquals(AlarmReason.ARRIVED, store.ringing)
    }

    private fun assertRingsWithoutService() {
        assertEquals(AlarmReason.TRACKING_STOPPED, store.ringing)
        val alarm = alarmNotification()!!
        assertTrue("repeats the sound", alarm.flags and Notification.FLAG_INSISTENT != 0)
        assertNotNull(notifications.getNotificationChannel(alarm.channelId).sound)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), alarmVolume())
        assertNull(TripService.running)
        assertNotNull("the trip is kept", store.trip)
    }

    @Test
    fun `swiping the app away sets a check a few seconds later`() {
        startTrip(kmAway = 60.0)
        service!!.get().onTaskRemoved(null)
        assertEquals(5.0, minutesToWatchdog()!! * 60, 0.5)
    }

    // Test alarm

    @Test
    fun `the test alarm rings after 10 seconds and STOP ends it`() {
        TripService.test(app)
        deliverCommands()
        letPass(seconds = 9)
        assertNull(store.ringing)
        letPass(seconds = 2)
        assertEquals(AlarmReason.TEST, store.ringing)
        stopButton()
        assertNull(store.ringing)
        assertNull(TripService.running)
        assertEquals(3, alarmVolume())
    }

    @Test
    fun `a trip started right after a test alarm is not ended by it`() {
        TripService.test(app)
        deliverCommands()
        letPass(seconds = 5)
        startTrip(kmAway = 60.0)
        assertNull(store.ringing)
        assertNotNull(store.trip)
    }

    // The store

    @Test
    fun `the saved location keeps its age`() {
        val now = SystemClock.elapsedRealtime()
        store.begin(trip, fixAt(50.0).copy(timeMs = now - 3 * 60_000))
        assertEquals(trip, store.trip)
        assertEquals(3.0, (now - store.lastFix!!.timeMs) / 60_000.0, 0.01)
        passWhileClosed(minutes = 7)
        assertEquals(10.0, (SystemClock.elapsedRealtime() - store.lastFix!!.timeMs) / 60_000.0, 0.01)
    }

    @Test
    fun `an alarm of an older version that does not exist any more is ignored`() {
        app.createDeviceProtectedStorageContext().getSharedPreferences("trip", Context.MODE_PRIVATE)
            .edit().putString("ringing", "LOCATION_LOST").commit()
        assertNull(store.ringing)
    }

    // The alarm screen

    @Test
    fun `one tap on STOP stops the alarm and closes the screen`() {
        startTrip(kmAway = 4.0)
        gps(kmNorth = 1.5)
        val screen = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        val activity = screen.get()
        assertEquals("You are near New Delhi", activity.findViewById<TextView>(R.id.title).text)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.note).visibility)

        val stop = activity.findViewById<View>(R.id.stop)
        touch(stop, MotionEvent.ACTION_DOWN)
        touch(stop, MotionEvent.ACTION_UP)
        letPass(seconds = 1)
        deliverCommands()
        assertNull(store.ringing)
        assertTrue("the screen closes", activity.isFinishing)
    }

    @Test
    fun `a warning says that the alarm stays on`() {
        store.begin(trip, fixAt(30.0))
        store.ringing = AlarmReason.TRACKING_STOPPED
        val activity = Robolectric.buildActivity(AlarmActivity::class.java).setup().get()
        assertEquals("Tracking has stopped", activity.findViewById<TextView>(R.id.title).text)
        val note = activity.findViewById<TextView>(R.id.note)
        assertEquals(View.VISIBLE, note.visibility)
        assertEquals("The alarm for New Delhi stays on after you stop this sound.", note.text)
    }

    @Test
    fun `the alarm screen closes when nothing is ringing`() {
        val activity = Robolectric.buildActivity(AlarmActivity::class.java).setup().get()
        assertTrue(activity.isFinishing)
        assertFalse(activity.isChangingConfigurations)
    }

    private fun touch(view: View, action: Int) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, 5f, 5f, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }
}

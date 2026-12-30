package app.stationalarm.trip

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.stationalarm.R
import app.stationalarm.alarm.AlarmActivity
import app.stationalarm.alarm.AlarmPlayer
import app.stationalarm.alarm.AlarmVolume
import app.stationalarm.alarm.Notifications

const val TAG = "StationAlarm"

/**
 * Follows the phone during a trip and rings the alarm. It is a foreground service, so it keeps running
 * with the screen off. The trip itself is in [TripStore], so the service can stop and start at any time.
 */
class TripService : Service() {
    private lateinit var store: TripStore
    private lateinit var player: AlarmPlayer
    private lateinit var feed: LocationFeed
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var notifications: NotificationManager
    private val handler = Handler(Looper.getMainLooper())

    /** Null when no trip is being followed, such as during a test alarm. */
    private var logic: TripLogic? = null

    /** What the phone lets this service run as. Null until it runs in the foreground. */
    private var foregroundType: Int? = null
    private var shownText: Pair<String, String>? = null
    private var recoveredAtMs = 0L
    private var watchdogSetAtMs = 0L

    /** Whether the location button of the phone was on at the last look. Null before the first one. */
    private var locationWasOn: Boolean? = null

    /** Set when tracking is not possible, so that onDestroy does not start it again at once. */
    private var gaveUp = false

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val ringTest = Runnable { ring(AlarmReason.TEST) }

    private val onLocationSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = check()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // A trip has no fixed length. onDestroy releases it.
    override fun onCreate() {
        super.onCreate()
        running = this
        store = TripStore(this)
        player = AlarmPlayer(this, store)
        feed = createFeed(this, ::onLocation)
        notifications = getSystemService(NotificationManager::class.java)
        Notifications.createChannels(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:trip")
        wakeLock.acquire()
        registerReceiver(onLocationSwitched, IntentFilter(LocationManager.MODE_CHANGED_ACTION))
        // Not at once: what the service was started for comes first, see onStartCommand.
        handler.postDelayed(tick, TICK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> {
                logic = null
                silence()
                track()
            }
            STOP_RINGING -> stopRinging()
            END -> end()
            TEST -> test()
            // No intent: the phone had closed the service, and now starts it again by itself.
            else -> track(byPhone = intent == null)
        }
        return if (store.trip != null) START_STICKY else START_NOT_STICKY
    }

    /** Follows the trip in the store. Does no harm if that is already happening. */
    private fun track(byPhone: Boolean = false) {
        val trip = store.trip
        val last = store.lastFix
        if (trip != null) setWatchdog()
        if (!goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)) {
            trackingFailed(byPhone)
            return
        }
        if (trip == null || last == null) {
            end()
            return
        }
        if (logic == null) {
            Log.i(TAG, "Following the trip, ${trip.unit.format(trip.distanceM(last))} away at the last location")
            logic = TripLogic(trip, last).also { feed.setInterval(it.intervalMs(now())) }
        }
        // Still set if the phone closed the app while the alarm was ringing.
        store.ringing?.let(::ring)
    }

    /**
     * Follows the trip if nobody told this service to. When the user swipes the app away, the phone may close
     * it before onTaskRemoved is finished. Android then starts the service again and repeats onTaskRemoved,
     * but leaves out onStartCommand. The service is alive then, without following the trip.
     */
    private fun trackIfForgotten() {
        if (foregroundType == null && store.trip != null) {
            Log.w(TAG, "Started again without a command")
            track(byPhone = true)
        }
    }

    private fun trackingFailed(byPhone: Boolean) {
        when {
            goForegroundWithoutLocation() -> ring(AlarmReason.TRACKING_STOPPED)
            byPhone -> {
                // The phone may only object to a start from the background. An exact alarm may do that.
                setWatchdog(Watchdog.SOON_MS)
                stopSelf()
            }
            else -> {
                gaveUp = true
                setWatchdog(Watchdog.LATER_MS)
                Notifications.ringWithoutService(this)
                stopSelf()
            }
        }
    }

    private fun onLocation(location: Location) {
        val logic = logic ?: return
        if (store.ringing != null) return
        val decision = logic.onFix(location.toFix())
        store.saveProgress(logic.last)
        Log.i(TAG, "Location from ${location.provider}, accuracy ${location.accuracy.toInt()} m: $decision")
        act(logic, decision)
    }

    /** Runs every 5 seconds. The watchdog calls it too, in case the phone slept in between. */
    fun check() {
        trackIfForgotten()
        val logic = logic ?: return
        if (now() - watchdogSetAtMs >= MOVE_WATCHDOG_MS) setWatchdog()
        if (store.ringing != null) return
        lookAtLocationButton()
        act(logic, logic.onTick(now()))
        if (logic.isOverdue(now()) && now() - recoveredAtMs > RECOVER_EVERY_MS) {
            recoveredAtMs = now()
            feed.recover()
        }
    }

    /**
     * Tells the user once when the location of the phone is turned off, and takes it back when it is on again.
     * No location although it is on means a tunnel or a metro station. That is normal, so nothing is said.
     */
    private fun lookAtLocationButton() {
        val isOn = feed.locationIsOn
        if (isOn == locationWasOn) return
        locationWasOn = isOn
        Log.i(TAG, "The location of the phone is ${if (isOn) "on" else "off"}")
        if (isOn) {
            notifications.cancel(Notifications.LOCATION_OFF_ID)
        } else {
            notifications.notify(Notifications.LOCATION_OFF_ID, Notifications.locationOff(this, store.trip?.name.orEmpty()))
        }
    }

    private fun act(logic: TripLogic, decision: Decision) {
        when (decision) {
            Decision.KeepGoing -> Unit
            Decision.CheckAgain -> feed.askNow()
            is Decision.Ring -> {
                ring(decision.reason)
                return
            }
        }
        feed.setInterval(logic.intervalMs(now()))
        val text = notificationText()
        if (text != shownText) {
            shownText = text
            notifications.notify(Notifications.TRIP_ID, Notifications.trip(this, text.first, text.second))
        }
    }

    private fun ring(reason: AlarmReason) {
        Log.w(TAG, "Ringing: $reason")
        store.ringing = reason
        if (reason == AlarmReason.ARRIVED) feed.stop()
        player.start()
        notifications.notify(Notifications.ALARM_ID, Notifications.alarm(this, reason))
        // Works only while the app is open. Otherwise the notification opens this screen.
        startActivity(AlarmActivity.intent(this))
    }

    private fun stopRinging() {
        val tripGoesOn = store.trip != null && store.ringing?.isWarning == true
        silence()
        store.ringing = null
        when {
            !tripGoesOn -> end()
            // The alarm screen is open now, so tracking may start again if the phone had stopped it.
            goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) -> track()
            else -> {
                // Still not possible. The watchdog tries again in 10 minutes, and rings if it fails.
                gaveUp = true
                setWatchdog(Watchdog.LATER_MS)
                stopSelf()
            }
        }
    }

    private fun silence() {
        handler.removeCallbacks(ringTest)
        player.stop()
        // Also when it was the phone that played the sound, see Notifications.ringWithoutService().
        notifications.cancel(Notifications.ALARM_ID)
        AlarmVolume(this, store).restore()
    }

    private fun test() {
        if (store.trip != null) return
        if (goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) || goForegroundWithoutLocation()) {
            handler.removeCallbacks(ringTest)
            handler.postDelayed(ringTest, TEST_DELAY_MS)
        }
    }

    /** Ends the trip or the test. */
    private fun end() {
        Log.i(TAG, "Ended")
        store.end()
        logic = null
        Watchdog.cancel(this)
        handler.removeCallbacksAndMessages(null)
        silence()
        notifications.cancel(Notifications.LOCATION_OFF_ID)
        feed.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundType = null
        stopSelf()
    }

    /** The app was swiped away. Some phones close the service too, so check on it soon. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        trackIfForgotten()
        if (store.trip != null) setWatchdog(Watchdog.SOON_MS)
    }

    private fun setWatchdog(delayMs: Long = Watchdog.AHEAD_MS) {
        watchdogSetAtMs = now()
        Watchdog.arm(this, delayMs)
    }

    override fun onDestroy() {
        running = null
        handler.removeCallbacksAndMessages(null)
        player.stop()
        feed.stop()
        unregisterReceiver(onLocationSwitched)
        wakeLock.release()
        // The trip is still there, so it was the phone that stopped the service and not the user.
        if (store.trip != null && !gaveUp) setWatchdog(Watchdog.SOON_MS)
        super.onDestroy()
    }

    /** Returns false if the phone does not allow it, such as without the location permission. */
    private fun goForeground(type: Int): Boolean {
        // Only once: asking again from the background could take away the access to the location.
        if (foregroundType == type) return true
        return try {
            val (title, text) = notificationText()
            val notification = Notifications.trip(this, title, text)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(Notifications.TRIP_ID, notification, type)
            } else {
                startForeground(Notifications.TRIP_ID, notification)
            }
            foregroundType = type
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Not allowed to run as type $type", e)
            false
        }
    }

    /** Enough to ring. Android 14 and newer allow this type to apps with exact alarms. */
    private fun goForegroundWithoutLocation(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            goForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)

    /** Title and text of the notification that stays on. */
    private fun notificationText(): Pair<String, String> {
        val trip = store.trip
        val last = logic?.last ?: store.lastFix
        if (trip == null || last == null) {
            return getString(R.string.test_wait_title) to getString(R.string.test_wait_text)
        }
        val title = getString(R.string.trip_title, trip.unit.format(trip.distanceM(last)), trip.name)
        val text = when {
            !feed.locationIsOn -> getString(R.string.trip_location_off)
            logic?.isOverdue(now()) == true -> getString(R.string.trip_no_location, (now() - last.timeMs) / 60_000)
            else -> getString(R.string.trip_text, trip.unit.format(trip.radiusM))
        }
        return title to text
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        private const val START = "start"
        private const val STOP_RINGING = "stopRinging"
        private const val END = "end"
        private const val TEST = "test"

        private const val TICK_MS = 5_000L
        private const val RECOVER_EVERY_MS = 60_000L
        private const val MOVE_WATCHDOG_MS = 30_000L
        private const val TEST_DELAY_MS = 10_000L

        /** The service, while it runs. */
        @SuppressLint("StaticFieldLeak") // Cleared in onDestroy.
        var running: TripService? = null
            private set

        /** Where the service and the map get their locations. The test build can put a simulated trip in its place. */
        var createFeed: (Context, (Location) -> Unit) -> LocationFeed = ::LocationFeed

        /** Starts a new trip. [from] is the current location. It has to be outside the circle. */
        fun start(context: Context, trip: Trip, from: Fix) {
            TripStore(context).begin(trip, from)
            context.startForegroundService(intent(context, START))
        }

        /** Carries on with the trip in the store. */
        fun resume(context: Context) {
            context.startForegroundService(intent(context, null))
        }

        /** Stops the sound. After a warning the trip goes on, otherwise it ends. */
        fun stopRinging(context: Context) {
            context.startService(intent(context, STOP_RINGING))
        }

        fun end(context: Context) {
            context.startService(intent(context, END))
        }

        /** Rings after 10 seconds, so the phone can be locked first. Does nothing during a trip. */
        fun test(context: Context) {
            context.startForegroundService(intent(context, TEST))
        }

        private fun intent(context: Context, action: String?) =
            Intent(context, TripService::class.java).setAction(action)
    }
}

fun Location.toFix() = Fix(
    lat = latitude,
    lon = longitude,
    accuracyM = if (hasAccuracy()) accuracy.toDouble() else Double.MAX_VALUE,
    timeMs = elapsedRealtimeNanos / 1_000_000,
    speedMps = if (hasSpeed()) speed.toDouble() else null,
)

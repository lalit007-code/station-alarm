package app.stationalarm

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.Cursor
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.DistanceUnit
import app.stationalarm.trip.LocationFeed
import app.stationalarm.trip.TAG
import app.stationalarm.trip.Trip
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import app.stationalarm.trip.toFix
import app.stationalarm.ui.MainActivity
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A simulated train to a made-up station, only in the test build. It comes from the north at 100 km/h, does
 * not stop at the station and goes on to the south. Everything except the source of the locations is real:
 * the service, the rules, the sound and the alarm screen.
 */
class FakeTrip(private val context: Context) {
    // The phone can read this storage right after a restart, like the one of the trip itself.
    private val memory: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences("faketrip", Context.MODE_PRIVATE)

    /** By the clock and not by the time since the phone started, so that the train goes on during a restart. */
    private val startedAtMs get() = memory.getLong(STARTED_AT, 0)
    private val reachesCircleAtMs get() = memory.getLong(REACHES_AT, 0)

    val isRunning: Boolean
        get() = TripStore(context).trip?.name == STATION.name

    val result: String?
        get() = memory.getString(RESULT, null)

    /** Starts the train so far away that it reaches the circle after [minutes]. */
    fun begin(minutes: Double) {
        val now = clockMs()
        val reachesAt = now + (minutes * 60_000).toLong()
        memory.edit(commit = true) {
            putLong(STARTED_AT, now)
            putLong(REACHES_AT, reachesAt)
            remove(RESULT)
        }
        Log.i(TAG, "Simulated trip: reaches the circle at ${clock(reachesAt)}")
        TripService.start(context, STATION, location().toFix())
    }

    /** Where the train is now. */
    fun location(): Location {
        val metresToCircle = (reachesCircleAtMs - clockMs()) / 1000.0 * SPEED_MPS
        return Location("simulation").apply {
            latitude = STATION.lat + (STATION.radiusM + metresToCircle) / METRES_PER_DEGREE
            longitude = STATION.lon
            accuracy = 10f
            speed = SPEED_MPS.toFloat()
            time = clockMs()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
    }

    /** Keeps how late the alarm was, because the phone's log is overwritten after some minutes. */
    fun noteArrival() {
        val now = clockMs()
        val lateS = ((now - reachesCircleAtMs) / 1000.0).roundToInt()
        val metres = abs(STATION.distanceM(location().toFix())).roundToInt()
        val text = "Started ${clock(startedAtMs)}, reached the circle ${clock(reachesCircleAtMs)}, " +
            "rang ${clock(now)}: $lateS s later, $metres m before the station."
        Log.i(TAG, "Simulated trip: $text")
        memory.edit(commit = true) { putString(RESULT, text) }
    }

    private fun clock(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

    companion object {
        /** The tests put their own clock here. */
        var clockMs: () -> Long = System::currentTimeMillis

        private const val STARTED_AT = "startedAt"
        private const val REACHES_AT = "reachesAt"
        private const val RESULT = "result"
        private const val SPEED_MPS = 100 / 3.6
        private const val METRES_PER_DEGREE = 111_195.0
        private val STATION = Trip("Nakli station", 26.4540, 80.3510, 1000.0, DistanceUnit.KM)
    }
}

/** Gives the locations of the simulated train, as often as the service asks for them. */
private class FakeFeed(context: Context, private val onLocation: (Location) -> Unit) : LocationFeed(context, onLocation) {
    private val appContext = context.applicationContext
    private val trip = FakeTrip(appContext)
    private val handler = Handler(Looper.getMainLooper())
    private var everyMs = 0L

    private val next = object : Runnable {
        override fun run() {
            handler.postDelayed(this, everyMs) // First, because the service may stop or change it.
            onLocation(trip.location())
        }
    }

    override fun setInterval(ms: Long) {
        if (ms == everyMs) return
        everyMs = ms
        handler.removeCallbacks(next)
        handler.postDelayed(next, ms) // The real ones often come sooner. This is the worst case.
    }

    override fun recover() = askNow()

    override fun askNow() {
        handler.post { onLocation(trip.location()) }
    }

    override fun stop() {
        everyMs = 0
        handler.removeCallbacksAndMessages(null)
        if (TripStore(appContext).ringing == AlarmReason.ARRIVED && trip.result == null) trip.noteArrival()
    }
}

/**
 * The same for the map: the blue dot follows the simulated train, and goes back to the real place after the
 * trip. The screen can stay open all that time, so this looks again every second.
 */
private class FakeMapFeed(context: Context, private val onLocation: (Location) -> Unit) : LocationFeed(context, onLocation) {
    private val trip = FakeTrip(context.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private var realEveryMs = 0L

    private val next = Runnable { showTrainOrRealPlace() }

    private fun showTrainOrRealPlace() {
        if (trip.isRunning) {
            handler.postDelayed(next, MOVE_EVERY_MS) // First, because the screen may stop it.
            onLocation(trip.location())
        } else {
            super.setInterval(realEveryMs)
        }
    }

    override fun setInterval(ms: Long) {
        realEveryMs = ms
        handler.removeCallbacks(next)
        showTrainOrRealPlace()
    }

    override fun recover() {
        if (!trip.isRunning) super.recover()
    }

    override fun stop() {
        handler.removeCallbacks(next)
        super.stop()
    }

    private companion object {
        const val MOVE_EVERY_MS = 1_000L
    }
}

/** Puts the simulated train in place of the real locations, but only while a simulated trip is running. */
class FakeTripSetup : ContentProvider() {
    override fun onCreate(): Boolean {
        TripService.createFeed = { context, onLocation ->
            when {
                context is MainActivity -> FakeMapFeed(context, onLocation)
                FakeTrip(context).isRunning -> FakeFeed(context, onLocation)
                else -> LocationFeed(context, onLocation)
            }
        }
        return true
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** The page behind the second icon. */
@SuppressLint("SetTextI18n") // Only for testing, so the texts are not translated.
class FakeTripActivity : AppCompatActivity() {
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gap = (20 * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
        }
        page.addView(content)
        content.addView(TextView(this).apply {
            text = "A made-up trip to \"Nakli station\". Press a button and watch your blue location dot move on the " +
                "map, or lock the phone. The alarm should ring when the dot touches the circle, 1 km from the " +
                "station. After the trip, the dot goes back to your real current location."
            textSize = 18f
        })
        content.addView(button("Short trip: rings in about 2½ minutes", 2.5).apply { id = R.id.start })
        content.addView(button("Long trip: rings in about 25 minutes", 25.0))
        result = TextView(this).apply {
            id = R.id.message
            textSize = 18f
            setPadding(0, gap, 0, 0)
        }
        content.addView(result)
        setContentView(page)
    }

    override fun onResume() {
        super.onResume()
        result.text = "Last result: ${FakeTrip(this).result ?: "none yet"}"
    }

    private fun button(label: String, minutes: Double) = MaterialButton(this).apply {
        text = label
        setOnClickListener {
            if (TripService.running != null || TripStore(context).trip != null) {
                Toast.makeText(context, "End the trip or alarm that is running first.", Toast.LENGTH_LONG).show()
            } else {
                FakeTrip(context).begin(minutes)
                startActivity(Intent(context, MainActivity::class.java)) // Shows the trip like a real one.
                finish()
            }
        }
    }
}

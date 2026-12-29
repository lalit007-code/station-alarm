package app.stationalarm.trip

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.stationalarm.alarm.Notifications

/** Makes sure that tracking is alive during a trip: every 10 minutes, and after the phone restarts. */
object Watchdog {
    private const val EVERY_MS = 10 * 60_000L

    /** For when the phone has just closed the app. Android does not allow an exact alarm any sooner. */
    const val SOON_MS = 5_000L

    fun arm(context: Context, delayMs: Long = EVERY_MS) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val atMs = SystemClock.elapsedRealtime() + delayMs
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atMs, intent(context))
        } catch (e: SecurityException) {
            // Only on Android 12, if the user has turned off "Alarms & reminders" for this app.
            Log.w(TAG, "Exact alarms are not allowed", e)
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atMs, intent(context))
        }
    }

    fun cancel(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(intent(context))

    private fun intent(context: Context) = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, WatchdogReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Called by the 10-minute alarm, and by the phone after a restart. */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (TripStore(context).trip == null) return
        Watchdog.arm(context)

        val service = TripService.running
        if (service != null) {
            service.check()
            return
        }
        Log.w(TAG, "Tracking was not running (${intent.action ?: "10-minute check"}). Starting it again")
        try {
            TripService.resume(context)
        } catch (e: IllegalStateException) {
            // The phone does not allow the service to start from the background.
            Log.e(TAG, "Tracking could not start", e)
            Notifications.ringWithoutService(context)
        }
    }
}

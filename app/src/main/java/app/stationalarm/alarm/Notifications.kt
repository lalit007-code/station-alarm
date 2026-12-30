package app.stationalarm.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import app.stationalarm.R
import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.TripStore
import app.stationalarm.ui.MainActivity

object Notifications {
    const val TRIP_ID = 1
    const val ALARM_ID = 2
    const val LOCATION_OFF_ID = 3

    private const val TRIP = "trip"
    private const val ALARM = "alarm"
    private const val BACKUP = "backup"
    private const val LOCATION_OFF = "locationOff"

    fun createChannels(context: Context) {
        val trip = NotificationChannel(TRIP, context.getString(R.string.channel_trip), NotificationManager.IMPORTANCE_LOW)
        // Silent, because the service plays the sound.
        val alarm = NotificationChannel(ALARM, context.getString(R.string.channel_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
        }
        // Not silent. Used when the service cannot run, so the phone has to play the ringtone.
        val backup = NotificationChannel(BACKUP, context.getString(R.string.channel_backup), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                Settings.System.DEFAULT_RINGTONE_URI,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
            )
            enableVibration(true)
        }
        // Sounds like any message, not like an alarm.
        val locationOff = NotificationChannel(
            LOCATION_OFF, context.getString(R.string.channel_location_off), NotificationManager.IMPORTANCE_HIGH,
        )
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(trip, alarm, backup, locationOff))
    }

    /** False if the user turned off the notifications of this app, or made the ones of the alarm less important. */
    fun canShowAlarm(context: Context): Boolean {
        createChannels(context)
        val notifications = context.getSystemService(NotificationManager::class.java)
        return notifications.areNotificationsEnabled() && listOf(ALARM, BACKUP).all {
            notifications.getNotificationChannel(it).importance >= NotificationManager.IMPORTANCE_HIGH
        }
    }

    /** Stays on during a trip. */
    fun trip(context: Context, title: String, text: String): Notification =
        Notification.Builder(context, TRIP)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open(context, Intent(context, MainActivity::class.java)))
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .build()

    /** A normal notification, no alarm. A tap opens the phone's location settings. */
    fun locationOff(context: Context, tripName: String): Notification {
        val text = context.getString(R.string.off_text, tripName)
        return Notification.Builder(context, LOCATION_OFF)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(context.getString(R.string.off_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
    }

    /** Opens the alarm screen by itself when the phone is locked. */
    fun alarm(context: Context, reason: AlarmReason, playedByPhone: Boolean = false): Notification {
        val message = alarmMessage(context, reason)
        val screen = open(context, AlarmActivity.intent(context))
        return Notification.Builder(context, if (playedByPhone) BACKUP else ALARM)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(message.title)
            .setContentText(message.text)
            .setStyle(Notification.BigTextStyle().bigText(message.text))
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .build()
            // Repeats the sound until the notification is opened or removed.
            .apply { if (playedByPhone) flags = flags or Notification.FLAG_INSISTENT }
    }

    /** The last resort when the service cannot start: the phone itself plays the ringtone. */
    fun ringWithoutService(context: Context) {
        createChannels(context)
        val store = TripStore(context)
        store.ringing = AlarmReason.TRACKING_STOPPED
        AlarmVolume(context, store).raise()
        context.getSystemService(NotificationManager::class.java)
            .notify(ALARM_ID, alarm(context, AlarmReason.TRACKING_STOPPED, playedByPhone = true))
    }

    private fun open(context: Context, screen: Intent) = PendingIntent.getActivity(
        context,
        0,
        screen,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class AlarmMessage(val title: String, val text: String)

/** What the alarm screen and the notification say. */
fun alarmMessage(context: Context, reason: AlarmReason): AlarmMessage {
    val store = TripStore(context)
    val trip = store.trip
    val last = store.lastFix
    val name = trip?.name.orEmpty()
    fun message(title: Int, text: Int, vararg values: Any) =
        AlarmMessage(context.getString(title, name), context.getString(text, *values))

    return when (reason) {
        AlarmReason.ARRIVED -> message(
            R.string.arrived_title,
            R.string.arrived_text,
            if (trip != null && last != null) trip.unit.format(trip.distanceM(last)) else "",
        )
        AlarmReason.TRACKING_STOPPED -> message(R.string.stopped_title, R.string.stopped_text, name)
        AlarmReason.TEST -> message(R.string.test_title, R.string.test_text)
    }
}

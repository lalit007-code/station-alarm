package app.stationalarm.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.StringRes
import app.stationalarm.R
import app.stationalarm.alarm.Notifications

/**
 * A setting of the phone that the alarm depends on. The [isManual] ones are only on Xiaomi phones.
 * Those do not tell apps about them, so the user has to tick them. The ones that are not [isForNow] do no
 * harm to the next trip.
 */
enum class PhoneSetting(
    @StringRes val title: Int,
    @StringRes val text: Int,
    val isManual: Boolean = false,
    val isForNow: Boolean = true,
) {
    EXACT_LOCATION(R.string.set_exact, R.string.set_exact_text),
    LOCATION_ALWAYS(R.string.set_always, R.string.set_always_text),
    NOTIFICATIONS(R.string.set_notifications, R.string.set_notifications_text),
    FULL_SCREEN(R.string.set_full_screen, R.string.set_full_screen_text),
    EXACT_ALARMS(R.string.set_exact_alarms, R.string.set_exact_alarms_text),
    BATTERY(R.string.set_battery, R.string.set_battery_text),
    UNUSED_APP(R.string.set_unused, R.string.set_unused_text, isForNow = false),
    DO_NOT_DISTURB(R.string.set_dnd, R.string.set_dnd_text),
    BATTERY_SAVER(R.string.set_saver, R.string.set_saver_text),
    AUTOSTART(R.string.set_autostart, R.string.set_autostart_text, isManual = true),
    NO_RESTRICTIONS(R.string.set_no_restrictions, R.string.set_no_restrictions_text, isManual = true),
    POP_UPS(R.string.set_pop_ups, R.string.set_pop_ups_text, isManual = true),
    RECENT_APPS(R.string.set_recents, R.string.set_recents_text, isManual = true),
}

/** Knows which phone settings can keep the alarm from ringing, and where to change them. */
@SuppressLint("NewApi", "InlinedApi") // applies() leaves out what this Android version does not have.
class PhoneSettings(private val context: Context, private val settings: AppSettings) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    /** The ones that matter on this phone. */
    fun all(): List<PhoneSetting> = PhoneSetting.entries.filter(::applies)

    fun toCheck(): List<PhoneSetting> = all().filterNot(::isOk)

    private fun applies(setting: PhoneSetting): Boolean = when (setting) {
        PhoneSetting.LOCATION_ALWAYS -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        PhoneSetting.FULL_SCREEN -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        PhoneSetting.EXACT_ALARMS -> Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2
        PhoneSetting.UNUSED_APP -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        // These two change all the time, so they only show up while they are in the way.
        PhoneSetting.DO_NOT_DISTURB, PhoneSetting.BATTERY_SAVER -> !isOk(setting)
        else -> !setting.isManual || Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
    }

    fun isOk(setting: PhoneSetting): Boolean = when (setting) {
        PhoneSetting.EXACT_LOCATION -> isAllowed(ACCESS_FINE_LOCATION)
        PhoneSetting.LOCATION_ALWAYS -> isAllowed(ACCESS_BACKGROUND_LOCATION)
        PhoneSetting.NOTIFICATIONS -> Notifications.canShowAlarm(context)
        PhoneSetting.FULL_SCREEN -> notifications.canUseFullScreenIntent()
        PhoneSetting.EXACT_ALARMS -> context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        PhoneSetting.BATTERY -> power.isIgnoringBatteryOptimizations(context.packageName)
        PhoneSetting.UNUSED_APP -> context.packageManager.isAutoRevokeWhitelisted
        PhoneSetting.DO_NOT_DISTURB -> !doNotDisturbMutesAlarms()
        PhoneSetting.BATTERY_SAVER -> !batterySaverStopsLocation()
        else -> settings.isTicked(setting)
    }

    private fun isAllowed(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun doNotDisturbMutesAlarms(): Boolean = when (notifications.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_NONE -> true
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> {
            val alarms = NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS
            // Android 10 and older do not tell.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                notifications.consolidatedNotificationPolicy.priorityCategories and alarms == 0
        }
        else -> false
    }

    private fun batterySaverStopsLocation(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return power.isPowerSaveMode
        // Its other modes do not touch an app that is following a trip.
        return when (power.locationPowerSaveMode) {
            PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF,
            PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF,
            PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> true
            else -> false
        }
    }

    /** The pages where the user can change it. The first one that this phone has is the best one. */
    @SuppressLint("BatteryLife") // Only the Play Store does not want apps to ask for this.
    fun pages(setting: PhoneSetting): List<Intent> {
        val name = context.packageName
        val app = Uri.fromParts("package", name, null)
        return when (setting) {
            PhoneSetting.NOTIFICATIONS -> listOf(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, name),
            )
            PhoneSetting.FULL_SCREEN -> listOf(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
            PhoneSetting.EXACT_ALARMS -> listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            PhoneSetting.BATTERY -> listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
            // From Android 12 on, the switch is on the page about the app.
            PhoneSetting.UNUSED_APP -> listOfNotNull(
                Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS, app).takeIf { Build.VERSION.SDK_INT == Build.VERSION_CODES.R },
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app),
            )
            PhoneSetting.DO_NOT_DISTURB -> listOf(
                Intent("android.settings.ZEN_MODE_SETTINGS"),
                Intent(Settings.ACTION_SOUND_SETTINGS),
            )
            PhoneSetting.BATTERY_SAVER -> listOf(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            PhoneSetting.AUTOSTART -> listOf(
                Intent().setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                ),
            )
            PhoneSetting.NO_RESTRICTIONS -> listOf(
                Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                    .putExtra("package_name", name)
                    .putExtra("package_label", context.getString(R.string.app_name)),
            )
            PhoneSetting.POP_UPS -> listOf(
                Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", name),
            )
            else -> emptyList()
        }
    }
}

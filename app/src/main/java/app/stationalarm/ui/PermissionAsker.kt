package app.stationalarm.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import app.stationalarm.trip.TAG

/** Asks for permissions. A screen has to create it as one of its fields. */
class PermissionAsker(private val activity: ComponentActivity, private val onAnswer: () -> Unit) {
    private var askedAtMs = 0L

    private val launcher = activity.registerForActivityResult(RequestMultiplePermissions()) { answers ->
        // After two refusals the phone answers "no" at once, without a question. Then only its settings help.
        val wasShown = SystemClock.elapsedRealtime() - askedAtMs > 500
        if (answers.containsValue(false) && !wasShown) activity.openSettings()
        onAnswer()
    }

    fun ask(vararg permissions: String) {
        askedAtMs = SystemClock.elapsedRealtime()
        launcher.launch(arrayOf(*permissions))
    }

    fun askLocation() = ask(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
}

/** Opens the first of the [pages] that this phone has, or else the app's own page in the settings. */
fun Activity.openSettings(pages: List<Intent> = emptyList()) {
    val ownPage = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    for (page in pages + ownPage) {
        try {
            startActivity(page)
            return
        } catch (e: RuntimeException) {
            // The page does not exist on this phone, or other apps may not open it.
            Log.w(TAG, "Could not open $page", e)
        }
    }
}

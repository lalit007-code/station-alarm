package app.stationalarm.alarm

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import app.stationalarm.R
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore

/** The alarm screen, shown over the lock screen. The sound does not depend on it. */
class AlarmActivity : Activity() {
    private lateinit var store: TripStore

    // A field, because the store does not keep a listener that nothing else refers to.
    private val onStoreChange = OnSharedPreferenceChangeListener { _, _ -> show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        setContentView(R.layout.activity_alarm)
        findViewById<View>(R.id.stop).setOnClickListener { TripService.stopRinging(this) }
        store = TripStore(this)
    }

    override fun onStart() {
        super.onStart()
        store.observe(onStoreChange)
        show()
    }

    override fun onStop() {
        store.stopObserving(onStoreChange)
        super.onStop()
    }

    private fun show() {
        val reason = store.ringing
        if (reason == null) {
            finishAndRemoveTask()
            return
        }
        val message = alarmMessage(this, reason)
        findViewById<TextView>(R.id.title).text = message.title
        findViewById<TextView>(R.id.text).text = message.text
        findViewById<TextView>(R.id.note).apply {
            text = getString(R.string.warning_note, store.trip?.name)
            visibility = if (reason.isWarning) View.VISIBLE else View.GONE
        }
        val color = if (reason.isWarning) R.color.orange else R.color.green
        window.setBackgroundDrawable(getColor(color).toDrawable())
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

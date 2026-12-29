package app.stationalarm.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import app.stationalarm.R
import app.stationalarm.databinding.ActivitySetupBinding
import app.stationalarm.databinding.RowSettingBinding
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import com.google.android.material.snackbar.Snackbar

/** The phone settings that the alarm depends on, each with a button that opens it, and a test alarm. */
class SetupActivity : AppCompatActivity() {
    private lateinit var views: ActivitySetupBinding
    private lateinit var settings: AppSettings
    private lateinit var phone: PhoneSettings
    private val permissions = PermissionAsker(this, ::show)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        views = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(views.root)
        settings = AppSettings(this)
        phone = PhoneSettings(this, settings)
        views.toolbar.setNavigationOnClickListener { finish() }
        views.test.setOnClickListener {
            TripService.test(this)
            Snackbar.make(views.root, R.string.test_started, Snackbar.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        views.rows.removeAllViews()
        phone.all().forEach(::addRow)
        views.testCard.isVisible = TripStore(this).trip == null
    }

    private fun addRow(setting: PhoneSetting) {
        val isOk = phone.isOk(setting)
        val row = RowSettingBinding.inflate(layoutInflater, views.rows, true)
        showState(row, isOk)
        row.title.setText(setting.title)
        row.text.setText(setting.text)
        row.text.isVisible = !isOk || setting.isManual
        row.done.isVisible = setting.isManual
        row.done.isChecked = isOk
        row.done.setOnCheckedChangeListener { _, isChecked ->
            settings.setTicked(setting, isChecked)
            showState(row, isChecked)
        }
        // There is no settings page for the list of recent apps.
        row.open.isVisible = (!isOk || setting.isManual) && setting != PhoneSetting.RECENT_APPS
        row.open.setOnClickListener { open(setting) }
    }

    private fun showState(row: RowSettingBinding, isOk: Boolean) {
        row.icon.setImageResource(if (isOk) R.drawable.ic_check_circle else R.drawable.ic_warning)
        row.icon.imageTintList = ColorStateList.valueOf(getColor(if (isOk) R.color.green else R.color.orange))
        row.icon.contentDescription = getString(if (isOk) R.string.setup_ok else R.string.setup_not_ok)
    }

    @SuppressLint("InlinedApi") // LOCATION_ALWAYS is only in the list if the phone knows this permission.
    private fun open(setting: PhoneSetting) = when {
        setting == PhoneSetting.LOCATION_ALWAYS && phone.isOk(PhoneSetting.EXACT_LOCATION) ->
            permissions.ask(ACCESS_BACKGROUND_LOCATION)
        // "All the time" can only be asked after this one.
        setting == PhoneSetting.EXACT_LOCATION || setting == PhoneSetting.LOCATION_ALWAYS -> permissions.askLocation()
        else -> openSettings(phone.pages(setting))
    }
}

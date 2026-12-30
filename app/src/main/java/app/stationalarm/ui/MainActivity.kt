package app.stationalarm.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.HapticFeedbackConstants
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type.displayCutout
import androidx.core.view.WindowInsetsCompat.Type.ime
import androidx.core.view.WindowInsetsCompat.Type.systemBars
import androidx.core.view.doOnNextLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import app.stationalarm.BuildConfig
import app.stationalarm.R
import app.stationalarm.alarm.AlarmActivity
import app.stationalarm.alarm.AlarmVolume
import app.stationalarm.databinding.ActivityMainBinding
import app.stationalarm.map.Camera
import app.stationalarm.map.LatLon
import app.stationalarm.map.MapEngine
import app.stationalarm.map.MapEvents
import app.stationalarm.map.Provider
import app.stationalarm.map.ProviderSwitch
import app.stationalarm.map.Target
import app.stationalarm.map.createMap
import app.stationalarm.search.GooglePlaceSearch
import app.stationalarm.search.Http
import app.stationalarm.search.PhotonSearch
import app.stationalarm.search.Place
import app.stationalarm.search.SwitchingSearch
import app.stationalarm.search.Web
import app.stationalarm.trip.Fix
import app.stationalarm.trip.LocationFeed
import app.stationalarm.trip.TAG
import app.stationalarm.trip.Trip
import app.stationalarm.trip.TripService
import app.stationalarm.trip.TripStore
import app.stationalarm.trip.toFix
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the main screen gets from the internet. The tests put their own in its place. */
class Outside(
    val googleKey: String = BuildConfig.MAPS_API_KEY,
    val http: Http = Web,
    val createMap: (Provider, Context, Camera, MapEvents) -> MapEngine = ::createMap,
)

/** The map, and below it the plan for a trip or the trip that is running. */
class MainActivity : AppCompatActivity() {
    private lateinit var views: ActivityMainBinding
    private lateinit var settings: AppSettings
    private lateinit var store: TripStore
    private lateinit var phone: PhoneSettings
    private lateinit var feed: LocationFeed
    private lateinit var provider: ProviderSwitch
    private lateinit var map: MapPane
    private lateinit var search: SearchPanel
    private lateinit var journeys: Journeys
    private lateinit var journeyBar: JourneyBar
    private lateinit var journeyForm: JourneyForm
    private lateinit var forDestination: PlaceRequest

    private var destination: Place? = null
    private var journey: Journey? = null

    /** After "Choose on map", until there is a destination from somewhere else. A tap on the map then moves the pin. */
    private var isChoosingOnMap = false
    private var pick: Pick? = null
    private var me: Location? = null
    private var settingsToCheck = 0
    private var keyboardIsOpen = false
    private var everySecond: Job? = null
    private var endQuestion: AlertDialog? = null

    /** When a location last came, or was last asked for. */
    private var askedAtMs = 0L

    /** The user is choosing a place for a journey on the map. */
    private class Pick(var point: LatLon, val onChosen: (Place) -> Unit)

    private val onBackFromPick = object : OnBackPressedCallback(enabled = false) {
        override fun handleOnBackPressed() = endPick(chosen = null)
    }

    // A field, because the store does not keep a listener that nothing else refers to.
    private val onTripChange = OnSharedPreferenceChangeListener { _, _ -> show() }

    private val permissions = PermissionAsker(this) {
        startLocations()
        show()
    }

    private val soundPicker = registerForActivityResult(StartActivityForResult()) { answer ->
        val sound = answer.data?.let {
            IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        }
        if (answer.resultCode == RESULT_OK && sound != null) chooseSound(sound)
    }

    // Opening and closing

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)

        settings = AppSettings(this)
        store = TripStore(this)
        phone = PhoneSettings(this, settings)
        feed = TripService.createFeed(this, ::onLocation)
        provider = ProviderSwitch(outside.googleKey.isNotEmpty(), settings)
        map = createMapPane()
        search = SearchPanel(views.search, window, lifecycleScope, settings, ::isOnline, here = { me?.latLon() })
        journeys = Journeys(this)
        journeyBar = JourneyBar(views.plan.journeys, ::choose, onChange = { journeyForm.openToChange(it) }, ::addJourney)
        journeyForm = createJourneyForm()
        forDestination = requestForDestination()
        // The last one that is open goes back first.
        onBackPressedDispatcher.addCallback(this, journeyForm.onBack)
        onBackPressedDispatcher.addCallback(this, onBackFromPick)
        onBackPressedDispatcher.addCallback(this, search.onBack)
        destination = savedInstanceState?.getBundle(DESTINATION)?.toPlace()

        setUpPlan()
        setUpButtons()
        keepClearOfSystemBars()
        if (settings.isFirstStart) {
            settings.isFirstStart = false
            askForFirstStart()
        }
        // The map takes a while to create, so the rest of the screen comes first.
        views.root.doOnPreDraw { views.root.post(map::update) }
    }

    private fun createMapPane() = MapPane(
        activity = this,
        container = views.map,
        provider = provider,
        createMap = outside.createMap,
        start = settings.lastSeen?.let { Camera(it, zoom = 12.0) } ?: INDIA,
        onTap = ::onTap,
        onLongPress = ::onLongPress,
        mayMovePin = { store.trip == null },
        onPinMoved = ::putPin,
        onGoogleStuck = { onGoogleFailed(limitReached = false) },
    )

    private fun requestForDestination() = PlaceRequest(
        search = SwitchingSearch(
            provider = provider,
            google = GooglePlaceSearch(outside.googleKey, GooglePlaceSearch.identityOf(this), outside.http),
            osm = PhotonSearch(outside.http),
            isOnline = ::isOnline,
            onGoogleFailed = ::onGoogleFailed,
        ),
        provider = { provider.current },
        known = { settings.recent },
        knownTitle = R.string.search_recent,
        onChooseOnMap = ::chooseOnMap,
        onChosen = ::choose,
    )

    /** Always from OpenStreetMap, because Google does not allow its places to be kept. */
    private fun requestForJourney(before: LatLon?, onChosen: (Place) -> Unit) = PlaceRequest(
        search = PhotonSearch(outside.http),
        provider = { Provider.OSM },
        known = {
            val stops = journeys.stops.map { Place(it.name, it.label.replace("\n", ", "), it.point) }
            (stops + settings.recent.filterNot { it.isFromGoogle }).distinctBy { it.point }
        },
        knownTitle = R.string.search_saved,
        current = ::currentPlace,
        onChooseOnMap = { startPick(before, onChosen) },
        onChosen = onChosen,
    )

    private fun createJourneyForm() = JourneyForm(
        views = views.journeyForm,
        window = window,
        journeys = journeys,
        here = ::currentPlace,
        findPlace = { before, onChosen -> search.open(requestForJourney(before, onChosen)) },
        onSaved = {
            showJourneys()
            choose(it)
            say(getString(R.string.journey_saved, it.title))
        },
        onDelete = ::delete,
    )

    override fun onStart() {
        super.onStart()
        store.observe(onTripChange)
        startLocations()
        if (TripService.running == null) {
            if (store.trip != null) {
                TripService.resume(this) // The phone had closed it.
            } else if (store.ringing != null) {
                store.ringing = null // A test alarm that the phone closed.
                AlarmVolume(this, store).restore()
            }
        }
        if (store.ringing != null) startActivity(AlarmActivity.intent(this))
        showJourneys()
        show()
    }

    override fun onResume() {
        super.onResume()
        settingsToCheck = phone.toCheck().size
        everySecond = lifecycleScope.launch {
            while (true) {
                onSecond()
                delay(1_000)
            }
        }
    }

    override fun onPause() {
        everySecond?.cancel()
        super.onPause()
    }

    override fun onStop() {
        store.stopObserving(onTripChange)
        feed.stop()
        me?.let { settings.lastSeen = LatLon(it.latitude, it.longitude) }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(DESTINATION, destination?.toBundle())
    }

    @Deprecated("Newer Android versions do not call it")
    override fun onLowMemory() {
        @Suppress("DEPRECATION")
        super.onLowMemory()
        map.onLowMemory()
    }

    // What changes by itself

    private fun onSecond() {
        val isOnline = isOnline()
        views.offline.isVisible = !isOnline
        map.onSecond(isOnline)
        val now = SystemClock.elapsedRealtime()
        if (mayLocate() && feed.locationIsOn && now - askedAtMs > NO_LOCATION_MS) {
            askedAtMs = now
            feed.recover()
        }
        show()
    }

    private fun startLocations() {
        if (!mayLocate()) return
        askedAtMs = SystemClock.elapsedRealtime()
        feed.setInterval(LOCATION_EVERY_MS)
    }

    private fun onLocation(location: Location) {
        val isFirst = me == null
        me = location
        askedAtMs = SystemClock.elapsedRealtime()
        map.me = location
        if (isFirst) {
            showJourneys() // Now it is known which one is nearest.
            if (map.target == null) map.moveToMe() else map.fit()
        }
        show()
    }

    private fun onGoogleFailed(limitReached: Boolean) {
        Log.w(TAG, "Google does not work. Limit reached: $limitReached")
        provider.onGoogleFailed(limitReached)
        map.update()
        say(if (limitReached) R.string.google_limit else R.string.google_failed)
    }

    /** Brings everything on the screen up to date. */
    private fun show() {
        val trip = store.trip
        if (views.trip.root.isVisible != (trip != null)) {
            views.controls.doOnNextLayout { map.fit() } // The panel changes its size.
        }
        val isPlanning = trip == null && pick == null
        views.top.isVisible = isPlanning && !keyboardIsOpen
        views.buttons.isInvisible = keyboardIsOpen
        views.plan.root.isVisible = isPlanning
        views.plan.journeysRow.isVisible = !keyboardIsOpen
        views.pickText.isVisible = pick != null
        views.start.isVisible = trip == null
        views.trip.root.isVisible = trip != null
        views.end.isVisible = trip != null
        views.toCheck.isVisible = settingsToCheck > 0 && pick == null
        views.toCheck.show(resources.getQuantityString(R.plurals.settings_to_check, settingsToCheck, settingsToCheck))
        if (trip == null) {
            endQuestion?.dismiss() // The trip ended while the question was open.
            pick?.let(::showPick) ?: showPlan()
        } else {
            views.problem.isVisible = false
            showTrip(trip)
        }
    }

    private fun showPlan() {
        val here = when {
            !mayLocate() -> R.string.here_not_allowed
            !feed.locationIsOn -> R.string.here_off
            me == null -> R.string.here_finding
            else -> R.string.here
        }
        views.here.show(getString(here))
        views.destination.show(destination?.name.orEmpty().replaceFirstChar(Char::uppercase))
        views.plan.sound.show(getString(R.string.sound, soundName()))
        views.start.show(getString(if (destination == null) R.string.choose_destination else R.string.start))
        map.target = destination?.point?.let { Target(it, radiusM() ?: 0.0) }
        journeyBar.chosen = chosenJourney()
    }

    private fun showPick(pick: Pick) {
        views.start.show(getString(R.string.use_place))
        map.target = Target(pick.point, 0.0)
    }

    private fun showTrip(trip: Trip) {
        val last = store.lastFix ?: return
        val ageS = (SystemClock.elapsedRealtime() - last.timeMs) / 1000
        views.trip.remaining.show(trip.unit.format(trip.distanceM(last)))
        views.trip.to.show(getString(R.string.to, trip.name))
        views.trip.ringsWithin.show(getString(R.string.trip_text, trip.unit.format(trip.radiusM)))
        views.trip.lastLocation.show(
            when {
                !feed.locationIsOn -> getString(R.string.trip_location_off)
                ageS < 90 -> getString(R.string.last_location, ageS)
                else -> getString(R.string.trip_no_location, ageS / 60)
            },
        )
        map.target = Target(LatLon(trip.lat, trip.lon), trip.radiusM)
    }

    /** Only when it is different, because this runs every second. */
    private fun TextView.show(newText: String) {
        if (text.toString() != newText) text = newText
    }

    private fun say(@StringRes text: Int) = say(getString(text))

    private fun say(text: String) = message(text).show()

    private fun message(text: String) =
        Snackbar.make(views.root, text, Snackbar.LENGTH_LONG).setAnchorView(views.panel)

    /** Room for the status bar, the navigation bar and the keyboard. */
    private fun keepClearOfSystemBars() {
        ViewCompat.setOnApplyWindowInsetsListener(views.root) { _, insets ->
            val bars = insets.getInsets(systemBars() or displayCutout())
            val withKeyboard = maxOf(bars.bottom, insets.getInsets(ime()).bottom)
            val isOpenForDistance = insets.isVisible(ime()) && !search.isOpen && !journeyForm.isOpen
            views.search.root.updatePadding(top = bars.top, bottom = withKeyboard)
            views.journeyForm.root.updatePadding(top = bars.top, bottom = withKeyboard)
            views.controls.updatePadding(top = bars.top)
            views.panel.updatePadding(bottom = if (isOpenForDistance) withKeyboard else bars.bottom)
            if (isOpenForDistance != keyboardIsOpen) {
                keyboardIsOpen = isOpenForDistance
                if (!keyboardIsOpen) views.plan.distance.clearFocus()
                views.controls.doOnNextLayout { map.fit() }
                show()
            }
            insets
        }
        views.controls.addOnLayoutChangeListener { controls, _, _, _, _, _, _, _, _ ->
            val top = if (views.top.isVisible) views.top.bottom else controls.paddingTop
            map.setPadding(top, controls.height - views.panel.top)
        }
    }

    // The plan

    private fun setUpPlan() {
        views.plan.distance.setText(settings.distance)
        views.plan.units.unit = settings.unit
        views.plan.distance.doAfterTextChanged { onDistanceChanged() }
        views.plan.units.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) onDistanceChanged() }
    }

    private fun onDistanceChanged() {
        views.problem.isVisible = false
        if (radiusM() != null) {
            settings.distance = views.plan.distance.text.toString()
            settings.unit = views.plan.units.unit
        }
        show()
        map.fit()
    }

    /** Null if there is no usable distance in the text field. */
    private fun radiusM(): Double? = views.plan.units.unit.parse(views.plan.distance.text.toString())

    private fun choose(place: Place) {
        isChoosingOnMap = false
        setDestination(place)
        map.fit()
    }

    private fun setDestination(place: Place) {
        destination = place
        views.problem.isVisible = false
        show()
    }

    private fun onLongPress(point: LatLon) {
        if (store.trip != null) return
        views.map.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        putPin(point)
        if (pick == null) map.fit()
    }

    /** At other times, a touch by accident must not change the destination. */
    private fun onTap(point: LatLon) {
        when {
            keyboardIsOpen -> WindowCompat.getInsetsController(window, views.root).hide(ime())
            isChoosingOnMap || pick != null -> putPin(point)
        }
    }

    private fun chooseOnMap() {
        isChoosingOnMap = true
        putPin(map.middle)
        say(R.string.drag_pin)
    }

    /** The map stays where it is, so that the user can go on moving the pin. */
    private fun putPin(point: LatLon) {
        if (store.trip != null) return
        val pick = pick
        if (pick == null) {
            setDestination(placeAt(point, R.string.pin))
        } else {
            pick.point = point
            show()
        }
    }

    private fun placeAt(point: LatLon, @StringRes name: Int) =
        Place(getString(name), point.toText(), point)

    // Saved journeys

    private fun showJourneys() = journeyBar.show(journeys.nearestFirst(me?.latLon() ?: settings.lastSeen))

    /** The journey that was chosen, as long as nothing in the plan was changed after that. */
    private fun chosenJourney(): Journey? = journey?.takeIf {
        it.to.point == destination?.point &&
            it.distance == views.plan.distance.text.toString() &&
            it.unit == views.plan.units.unit
    }

    private fun choose(journey: Journey) {
        this.journey = journey
        views.plan.distance.setText(journey.distance)
        views.plan.units.unit = journey.unit
        choose(Place(journey.to.name, "", journey.to.point))
    }

    private fun addJourney() = journeyForm.openNew(
        destination = destination?.takeUnless { it.isFromGoogle || it.point == null },
        distance = views.plan.distance.text.toString(),
        unit = views.plan.units.unit,
    )

    private fun delete(journey: Journey) {
        val index = journeys.all.indexOf(journey)
        if (chosenJourney() == journey) destination = null
        journeys.remove(journey)
        showJourneys()
        show()
        message(getString(R.string.journey_deleted, journey.title))
            .setAction(R.string.undo) {
                journeys.add(journey, index)
                showJourneys()
            }
            .show()
    }

    /** Where the user is, if that is known well enough to be kept. */
    private fun currentPlace(): Place? {
        val here = me ?: return null
        return if (here.toFix().isFreshAndWithin(EXACT_M)) placeAt(here.latLon(), R.string.current_location) else null
    }

    /** The map without the form, until the user has found the place. [before] is the one to begin with. */
    private fun startPick(before: LatLon?, onChosen: (Place) -> Unit) {
        journeyForm.close()
        pick = Pick(before ?: map.middle, onChosen)
        onBackFromPick.isEnabled = true
        show()
        before?.let(map::moveTo)
    }

    private fun endPick(chosen: LatLon?) {
        val pick = pick ?: return
        this.pick = null
        onBackFromPick.isEnabled = false
        journeyForm.reopen()
        if (chosen != null) pick.onChosen(placeAt(chosen, R.string.pin))
        show()
        if (map.target == null) map.moveToMe() else map.fit()
    }

    private fun soundName(): String =
        if (store.ringtone == null) getString(R.string.sound_default) else settings.soundName ?: getString(R.string.sound_unknown)

    private fun pickSound() {
        val phoneRingtone = Settings.System.DEFAULT_RINGTONE_URI
        val picker = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, phoneRingtone)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, store.ringtone ?: phoneRingtone)
        try {
            soundPicker.launch(picker)
        } catch (_: ActivityNotFoundException) {
            say(R.string.sound_no_picker)
        }
    }

    private fun chooseSound(sound: Uri) {
        val isPhoneRingtone = RingtoneManager.isDefault(sound)
        if (!isPhoneRingtone && !canOpen(sound)) {
            say(R.string.sound_cannot_open)
            return
        }
        store.ringtone = if (isPhoneRingtone) null else sound
        settings.soundName = if (isPhoneRingtone) null else RingtoneManager.getRingtone(this, sound)?.getTitle(this)
        show()
    }

    /** The user's own music files can be closed to this app. */
    private fun canOpen(sound: Uri): Boolean = try {
        contentResolver.openAssetFileDescriptor(sound, "r").use { it != null }
    } catch (e: Exception) {
        Log.w(TAG, "Cannot open $sound", e)
        false
    }

    // The buttons

    private fun setUpButtons() {
        views.here.setOnClickListener { goToMe() }
        views.goToMe.setOnClickListener { goToMe() }
        views.destination.setOnClickListener { search.open(forDestination) }
        views.layers.setOnClickListener { chooseMap() }
        views.settings.setOnClickListener { openSetup() }
        views.toCheck.setOnClickListener { openSetup() }
        views.plan.sound.setOnClickListener { pickSound() }
        views.start.setOnClickListener { pick?.let { endPick(it.point) } ?: start() }
        views.end.setOnClickListener { askToEnd() }
    }

    private fun goToMe() {
        when {
            !mayLocate() -> permissions.askLocation()
            !feed.locationIsOn -> openSettings(listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
            else -> map.moveToMe()
        }
    }

    private fun openSetup() = startActivity(Intent(this, SetupActivity::class.java))

    private fun chooseMap() {
        val names = arrayOf(getString(R.string.google), getString(R.string.osm))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.change_map)
            .setSingleChoiceItems(names, provider.current.ordinal) { dialog, index ->
                dialog.dismiss()
                val wanted = Provider.entries[index]
                if (wanted == Provider.GOOGLE && !provider.hasGoogleKey) {
                    say(R.string.google_no_key)
                } else {
                    provider.choose(wanted)
                    map.update()
                }
            }
            .show()
    }

    /** Starts the trip, or shows what is still missing. */
    private fun start(evenIfBlocked: Boolean = false) {
        views.problem.isVisible = false
        val place = destination
        val point = place?.point
        val radiusM = radiusM()
        val here = me?.toFix()
        when {
            place == null || point == null -> search.open(forDestination)
            radiusM == null -> refuse(getString(R.string.problem_distance))
            !isAllowed(ACCESS_FINE_LOCATION) -> permissions.askLocation()
            !feed.locationIsOn -> openSettings(listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
            here == null || !isGoodStart(here, radiusM) -> refuse(getString(R.string.problem_location))
            else -> {
                val trip = Trip(place.name, point.lat, point.lon, radiusM, views.plan.units.unit)
                val toCheck = phone.toCheck().filter { it.isForNow }
                when {
                    trip.isInside(here) ->
                        refuse(getString(R.string.problem_inside, trip.unit.format(trip.distanceM(here)), trip.name))
                    toCheck.isNotEmpty() && !evenIfBlocked -> warn(toCheck)
                    else -> {
                        if (chosenJourney() == null) settings.remember(place)
                        destination = null // From now on it is in the store.
                        isChoosingOnMap = false
                        TripService.start(this, trip, here)
                    }
                }
            }
        }
    }

    private fun isGoodStart(here: Fix, radiusM: Double) = here.isFreshAndWithin(maxOf(USABLE_ACCURACY_M, radiusM))

    private fun Fix.isFreshAndWithin(metres: Double) =
        SystemClock.elapsedRealtime() - timeMs < FRESH_MS && accuracyM <= metres

    private fun refuse(reason: String) {
        views.problem.text = reason
        views.problem.isVisible = true
    }

    private fun warn(toCheck: List<PhoneSetting>) {
        val names = toCheck.joinToString("\n") { "• " + getString(it.title) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.may_not_ring)
            .setMessage(getString(R.string.may_not_ring_text, names))
            .setPositiveButton(R.string.fix_now) { _, _ -> openSetup() }
            .setNegativeButton(R.string.start_anyway) { _, _ -> start(evenIfBlocked = true) }
            .show()
    }

    /** Asks first, because a touch by accident would mean that the alarm never rings. */
    private fun askToEnd() {
        val trip = store.trip ?: return
        endQuestion = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.end_question)
            .setMessage(getString(R.string.end_question_text, trip.name))
            .setPositiveButton(R.string.yes) { _, _ -> end() }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun end() {
        // Keeps the destination, so that it is easy to change the distance and start again.
        destination = store.trip?.let { trip ->
            val point = LatLon(trip.lat, trip.lon)
            settings.recent.find { it.name == trip.name && it.point == point } ?: Place(trip.name, "", point)
        }
        TripService.end(this)
    }

    // The phone

    private fun askForFirstStart() {
        val needed = mutableListOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) needed += POST_NOTIFICATIONS
        permissions.ask(*needed.toTypedArray())
    }

    private fun isAllowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun mayLocate() = isAllowed(ACCESS_FINE_LOCATION) || isAllowed(ACCESS_COARSE_LOCATION)

    private fun isOnline(): Boolean {
        val networks = getSystemService(ConnectivityManager::class.java)
        return networks.getNetworkCapabilities(networks.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun Location.latLon() = LatLon(latitude, longitude)

    private fun Place.toBundle() =
        bundleOf("name" to name, "detail" to detail, "id" to id, "lat" to point?.lat, "lon" to point?.lon)

    private fun Bundle.toPlace() = Place(
        name = getString("name").orEmpty(),
        detail = getString("detail").orEmpty(),
        point = LatLon(getDouble("lat"), getDouble("lon")),
        id = getString("id").orEmpty(),
    )

    companion object {
        var outside = Outside()

        private const val DESTINATION = "destination"
        private const val LOCATION_EVERY_MS = 2_000L
        private const val NO_LOCATION_MS = 15_000L

        /** A trip starts only from a location that is newer and better than this. */
        private const val FRESH_MS = 30_000L
        private const val USABLE_ACCURACY_M = 3_000.0

        /** Good enough to save the place where the user is. */
        private const val EXACT_M = 200.0

        private val INDIA = Camera(LatLon(22.9, 79.5), zoom = 4.3)
    }
}

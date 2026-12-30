package app.stationalarm.ui

import android.view.LayoutInflater
import android.view.Window
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type.ime
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import app.stationalarm.R
import app.stationalarm.databinding.RowPlaceBinding
import app.stationalarm.databinding.SearchPanelBinding
import app.stationalarm.map.LatLon
import app.stationalarm.map.Provider
import app.stationalarm.search.Place
import app.stationalarm.search.PlaceSearch
import app.stationalarm.search.SearchException
import app.stationalarm.trip.distanceM
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a place is looked for, and how. */
class PlaceRequest(
    val search: PlaceSearch,
    val provider: () -> Provider,
    /** What the user sees before typing, and the line above it. */
    val known: () -> List<Place>,
    @StringRes val knownTitle: Int,
    /** The place where the user is now. Null if it is of no use here. */
    val current: () -> Place? = { null },
    val onChooseOnMap: () -> Unit,
    val onChosen: (Place) -> Unit,
)

/** Covers the screen while the user looks for a place. Shows the known ones until something is typed. */
class SearchPanel(
    private val views: SearchPanelBinding,
    window: Window,
    private val scope: CoroutineScope,
    private val settings: AppSettings,
    private val isOnline: () -> Boolean,
    private val here: () -> LatLon?,
) {
    private val insets = WindowCompat.getInsetsController(window, views.text)
    private var job: Job? = null
    private lateinit var request: PlaceRequest

    val isOpen: Boolean
        get() = views.root.isVisible

    val onBack = object : OnBackPressedCallback(enabled = false) {
        override fun handleOnBackPressed() = close()
    }

    init {
        views.back.setOnClickListener { close() }
        views.clear.setOnClickListener { views.text.text = null }
        views.chooseOnMap.setOnClickListener {
            close()
            request.onChooseOnMap()
        }
        views.message.setOnClickListener { update(delayMs = 0) }
        views.text.doAfterTextChanged { update(delayMs = TYPING_MS) }
        views.text.setOnEditorActionListener { _, _, _ ->
            update(delayMs = 0)
            insets.hide(ime())
            true
        }
    }

    fun open(request: PlaceRequest) {
        this.request = request
        val current = request.current()
        views.useCurrent.isVisible = current != null
        views.useCurrent.setOnClickListener { current?.let(::choose) }
        views.root.isVisible = true
        onBack.isEnabled = true
        views.text.text = null // Shows the known places.
        views.text.requestFocus()
        views.text.post { insets.show(ime()) }
    }

    fun close() {
        job?.cancel()
        insets.hide(ime())
        views.text.clearFocus()
        views.root.isVisible = false
        onBack.isEnabled = false
    }

    private fun update(delayMs: Long) {
        // Android puts the old text back when it opens the screen again. Nobody is searching then.
        if (!isOpen) return
        job?.cancel()
        val text = views.text.text.trim().toString()
        views.clear.isInvisible = text.isEmpty()
        if (text.length < MIN_LETTERS) showKnown() else job = scope.launch { find(text, delayMs) }
    }

    private fun showKnown() {
        val known = request.known()
        showRows(known) { R.drawable.ic_history }
        say(if (known.isEmpty()) R.string.search_start else request.knownTitle)
    }

    private suspend fun find(text: String, delayMs: Long) {
        delay(delayMs)
        // The results of the letters before stay until there are new ones.
        if (views.message.isVisible) say(R.string.search_busy)
        try {
            var found = emptyList<Place>()
            request.search.suggest(text, here()).collect { places ->
                found = places
                // The first list can be empty while the next one is not.
                if (places.isNotEmpty()) showResults(places)
            }
            if (found.isEmpty()) showNothing(R.string.search_nothing)
        } catch (_: SearchException) {
            showNothing(if (isOnline()) R.string.search_failed else R.string.search_offline)
        }
    }

    private fun showResults(places: List<Place>) {
        showRows(places) { if (it.isStation) R.drawable.ic_train else R.drawable.ic_place }
        views.message.isVisible = false
    }

    private fun showNothing(@StringRes reason: Int) {
        views.results.removeAllViews()
        say(reason)
    }

    private fun say(@StringRes text: Int) {
        views.message.setText(text)
        views.message.isVisible = true
    }

    private fun showRows(places: List<Place>, icon: (Place) -> Int) {
        val here = here()
        views.results.removeAllViews()
        for (place in places) {
            val row = RowPlaceBinding.inflate(LayoutInflater.from(views.root.context), views.results, true)
            row.icon.setImageResource(icon(place))
            row.name.text = place.name.replaceFirstChar(Char::uppercase) // For "your pin"
            row.detail.text = place.detail
            row.detail.isVisible = place.detail.isNotEmpty()
            if (here != null && place.point != null) {
                val away = distanceM(here.lat, here.lon, place.point.lat, place.point.lon)
                row.distance.text = settings.unit.format(away)
            }
            row.root.setOnClickListener { choose(place) }
        }
        views.credit.setText(if (request.provider() == Provider.GOOGLE) R.string.credit_google else R.string.credit_osm)
    }

    private fun choose(place: Place) {
        if (place.point != null) {
            close()
            request.onChosen(place)
            return
        }
        job?.cancel()
        job = scope.launch {
            try {
                val found = place.copy(point = request.search.locate(place))
                close()
                request.onChosen(found)
            } catch (_: SearchException) {
                update(delayMs = 0) // The user has to choose again, now from OpenStreetMap.
            }
        }
    }

    private companion object {
        /** Wait until the user stops typing, because the free search is only meant for light use. */
        const val TYPING_MS = 400L
        const val MIN_LETTERS = 3
    }
}

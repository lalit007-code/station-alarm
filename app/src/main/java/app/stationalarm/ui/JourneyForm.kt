package app.stationalarm.ui

import android.view.Window
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type.ime
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import app.stationalarm.R
import app.stationalarm.databinding.JourneyFormBinding
import app.stationalarm.map.LatLon
import app.stationalarm.search.Place
import app.stationalarm.trip.DistanceUnit

/** Covers the screen while the user saves a journey or changes one. */
class JourneyForm(
    private val views: JourneyFormBinding,
    window: Window,
    private val journeys: Journeys,
    /** The place where the user is now, or null if it is not known well enough to be saved. */
    private val here: () -> Place?,
    /** Lets the user look for a place. It gets the one before, if there is one. */
    private val findPlace: (LatLon?, (Place) -> Unit) -> Unit,
    private val onSaved: (Journey) -> Unit,
    private val onDelete: (Journey) -> Unit,
) {
    private val context = views.root.context
    private val insets = WindowCompat.getInsetsController(window, views.root)
    private val from = End(views.fromPlace, views.fromName)
    private val to = End(views.toPlace, views.toName)

    /** The journey that is being changed, and the saved one in the other direction. */
    private var old: Journey? = null
    private var oldBack: Journey? = null

    /** False too while the user picks a place on the map. */
    val isOpen: Boolean
        get() = views.root.isVisible

    val onBack = object : OnBackPressedCallback(enabled = false) {
        override fun handleOnBackPressed() = close()
    }

    init {
        views.close.setOnClickListener { close() }
        views.delete.setOnClickListener {
            close()
            old?.let(onDelete)
        }
        views.save.setOnClickListener { save() }
        views.journeyDistance.doAfterTextChanged { showBack() }
        views.journeyUnits.addOnButtonCheckedListener { _, _, _ -> showBack() }
    }

    fun openNew(destination: Place?, distance: String, unit: DistanceUnit) {
        val here = here()
        val nearest = here?.point?.let { point -> journeys.stops.minByOrNull { metresBetween(point, it.point) } }
        val isThere = nearest != null && metresBetween(here.point, nearest.point) < SAME_PLACE_M
        open(null, distance, unit)
        if (isThere) from.start(nearest) else from.start(here)
        to.start(destination)
        tickBack(true)
        showBack()
    }

    fun openToChange(journey: Journey) {
        open(journey, journey.distance, journey.unit)
        from.start(journey.from)
        to.start(journey.to)
        from.keepName()
        to.keepName()
        tickBack(oldBack != null)
        showBack()
    }

    private fun open(journey: Journey?, distance: String, unit: DistanceUnit) {
        old = journey
        oldBack = journey?.let { journeys.find(it.back().title) }
        views.journeyTitle.setText(if (journey == null) R.string.add_first_journey else R.string.journey_change)
        views.delete.isVisible = journey != null
        views.journeyDistance.setText(distance)
        views.journeyUnits.unit = unit
        views.journeyProblem.isVisible = false
        views.scroll.scrollTo(0, 0)
        reopen()
    }

    private fun tickBack(isTicked: Boolean) {
        views.wayBack.isChecked = isTicked
        views.wayBack.jumpDrawablesToCurrentState() // Otherwise the tick is drawn while the user looks.
    }

    fun close() {
        insets.hide(ime())
        views.root.clearFocus()
        views.root.isVisible = false
        onBack.isEnabled = false
    }

    /** After the user was on the map. What was typed is still there. */
    fun reopen() {
        views.root.isVisible = true
        onBack.isEnabled = true
    }

    /** Null as long as something is missing. */
    private fun journey(): Journey? {
        val from = from.stop() ?: return null
        val to = to.stop() ?: return null
        return Journey(from, to, views.journeyDistance.text.toString(), views.journeyUnits.unit)
    }

    /** What the way back will be. A saved one keeps its own distance, unless that is too long by now. */
    private fun backOf(journey: Journey): Journey {
        val back = journey.back()
        val kept = oldBack?.let { back.copy(distance = it.distance, unit = it.unit) } ?: return back
        return if (kept.isTooNear()) back else kept
    }

    private fun Journey.radiusM(): Double? = unit.parse(distance)
    private fun Journey.apartM(): Double = metresBetween(from.point, to.point)
    private fun Journey.isTooNear(): Boolean = apartM() <= (radiusM() ?: 0.0)

    private fun showBack() {
        val isNames = from.name.isNotEmpty() && to.name.isNotEmpty()
        // A new journey leaves a way back alone that is saved already.
        val isThere = old == null && isNames && journeys.find("${to.name} → ${from.name}") != null
        views.wayBack.isVisible = !isThere
        views.wayBack.setText(if (oldBack == null) R.string.journey_save_back else R.string.journey_change_back)
        val back = journey()?.let(::backOf)
        val radiusM = back?.radiusM()
        views.wayBackText.isVisible = !isThere && back != null && radiusM != null
        if (back != null && radiusM != null) {
            views.wayBackText.text = context.getString(R.string.journey_back_text, back.title, back.unit.format(radiusM))
        }
    }

    private fun save() {
        val journey = journey()
        val withBack = views.wayBack.isVisible && views.wayBack.isChecked
        val back = journey?.takeIf { withBack }?.let(::backOf)
        val problem = when {
            from.point == null || to.point == null -> context.getString(R.string.journey_no_place)
            journey == null -> context.getString(R.string.journey_no_name)
            journey.from.name.equals(journey.to.name, ignoreCase = true) -> context.getString(R.string.journey_same_name)
            journey.radiusM() == null -> context.getString(R.string.problem_distance)
            journey.isTooNear() -> context.getString(
                R.string.journey_too_near, journey.from.name, journey.to.name, journey.unit.format(journey.apartM()),
            )
            else -> listOfNotNull(journey, back).firstNotNullOfOrNull { new ->
                val other = journeys.find(new.title)
                val isOther = other != null && other != old && !(withBack && other == oldBack)
                if (isOther) context.getString(R.string.journey_exists, new.title) else null
            }
        }
        views.journeyProblem.text = problem
        views.journeyProblem.isVisible = problem != null
        if (problem != null || journey == null) return
        put(old, journey)
        if (back != null) put(oldBack, back)
        close()
        onSaved(journey)
    }

    private fun put(old: Journey?, new: Journey) = if (old == null) journeys.add(new) else journeys.replace(old, new)

    /** One end of the journey: a place, and the user's name for it. */
    private inner class End(private val row: TextView, private val input: EditText) {
        var point: LatLon? = null
            private set
        private var label = ""

        /** The name that this form put in the text field. The user's own one is not replaced. */
        private var suggested = ""

        val name: String
            get() = input.text.trim().toString()

        init {
            row.setOnClickListener { findPlace(point, ::choose) }
            input.doAfterTextChanged { showBack() }
        }

        fun start(stop: Stop) {
            suggest(stop.name, evenIfTyped = true)
            show(stop)
        }

        /** The name stays when "Home" gets another place. */
        fun keepName() {
            suggested = ""
        }

        fun start(place: Place?) {
            suggest(if (place != null && place.isNamed()) place.name else "", evenIfTyped = true)
            show(place)
        }

        private fun choose(place: Place) {
            val saved = journeys.stops.find { it.name == place.name && it.point == place.point }
            if (saved != null) {
                start(saved)
            } else {
                if (place.isNamed()) suggest(place.name, evenIfTyped = false)
                show(place)
            }
            showBack()
        }

        private fun suggest(name: String, evenIfTyped: Boolean) {
            if (!evenIfTyped && this.name.isNotEmpty() && this.name != suggested) return
            input.setText(name)
            suggested = this.name // The text field may have cut it.
        }

        private fun show(stop: Stop) {
            point = stop.point
            label = stop.label
            row.text = label.ifEmpty { "${context.getString(R.string.place_on_map)}\n${stop.point.toText()}" }
        }

        private fun show(place: Place?) {
            val text = place?.run {
                listOf(name.replaceFirstChar(Char::uppercase), detail).filter { it.isNotEmpty() }.joinToString("\n")
            }
            point = place?.point
            label = if (place != null && place.isNamed()) text.orEmpty() else ""
            row.text = text
        }

        /** A pin and the current location have no name of their own. */
        private fun Place.isNamed() = name !in listOf(R.string.pin, R.string.current_location).map(context::getString)

        fun stop(): Stop? = point?.let { if (name.isEmpty()) null else Stop(name, it, label) }
    }

    private companion object {
        /** From here, a saved place counts as the place where the user is. */
        const val SAME_PLACE_M = 500.0
    }
}

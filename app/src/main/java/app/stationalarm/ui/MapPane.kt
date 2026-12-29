package app.stationalarm.ui

import android.content.Context
import android.graphics.PointF
import android.location.Location
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import app.stationalarm.R
import app.stationalarm.map.Camera
import app.stationalarm.map.LatLon
import app.stationalarm.map.MapEngine
import app.stationalarm.map.MapEvents
import app.stationalarm.map.Provider
import app.stationalarm.map.ProviderSwitch
import app.stationalarm.map.Target

/** The map on the screen. Shows the map of the current provider, and keeps what is on it after a change. */
class MapPane(
    private val activity: ComponentActivity,
    private val container: MapFrame,
    private val provider: ProviderSwitch,
    private val createMap: (Provider, Context, Camera, MapEvents) -> MapEngine,
    private val start: Camera,
    private val onTap: (LatLon) -> Unit,
    private val onLongPress: (LatLon) -> Unit,
    private val mayMovePin: () -> Boolean,
    private val onPinMoved: (LatLon) -> Unit,
    private val onGoogleStuck: () -> Unit,
) {
    private var engine: MapEngine? = null
    private var shown: Provider? = null
    private var isLoaded = false
    private var secondsWaited = 0
    private var wasOnline = true
    private var padding = 0 to 0
    private var pinIsHeld = false

    var target: Target? = null
        set(value) {
            if (value == field) return
            field = value
            if (!pinIsHeld) engine?.showTarget(value)
        }

    var me: Location? = null
        set(value) {
            field = value
            if (value != null) engine?.showMe(value)
        }

    private val here: LatLon?
        get() = me?.let { LatLon(it.latitude, it.longitude) }

    /** The place in the middle of the part of the map that is not covered. */
    val middle: LatLon
        get() {
            val (top, bottom) = padding
            return placeAt(container.width / 2f, (top + container.height - bottom) / 2f) ?: here ?: start.center
        }

    init {
        container.pin = Pin()
    }

    /** Puts the map of the current provider on the screen. Does nothing if it is already there. */
    fun update() {
        val wanted = provider.current
        if (wanted == shown) return
        engine?.let(::remove)
        shown = wanted
        isLoaded = false
        secondsWaited = 0
        val camera = here?.let { Camera(it, ZOOM_ME) } ?: start
        engine = createMap(wanted, activity, camera, Events(wanted)).also {
            container.addView(it.view)
            activity.lifecycle.addObserver(it)
            it.setPadding(padding.first, padding.second)
            it.showTarget(target)
            me?.let(it::showMe)
        }
        if (target == null) moveToMe() else fit() // The start did not know what is covered.
    }

    private fun remove(old: MapEngine) {
        activity.lifecycle.removeObserver(old)
        val state = activity.lifecycle.currentState
        if (state.isAtLeast(Lifecycle.State.RESUMED)) old.onPause(activity)
        if (state.isAtLeast(Lifecycle.State.STARTED)) old.onStop(activity)
        old.onDestroy(activity)
        container.removeView(old.view)
    }

    /** To be called every second while the screen is in use. */
    fun onSecond(isOnline: Boolean) {
        if (isOnline && !wasOnline) engine?.retry()
        wasOnline = isOnline
        if (shown != Provider.GOOGLE || isLoaded || !isOnline) return
        // Google does not tell when a key is wrong. The map just stays empty.
        secondsWaited++
        if (secondsWaited >= GOOGLE_TIMEOUT_S) onGoogleStuck()
    }

    fun setPadding(top: Int, bottom: Int) {
        if (padding == top to bottom) return
        padding = top to bottom
        engine?.setPadding(top, bottom)
    }

    /** Shows the whole circle, and the user. */
    fun fit() {
        target?.let { engine?.fit(it, here) }
    }

    fun moveToMe() {
        here?.let { engine?.moveTo(Camera(it, ZOOM_ME)) }
    }

    fun moveTo(point: LatLon) {
        engine?.moveTo(Camera(point, ZOOM_ME))
    }

    /** The place at a point of the screen. Points on the panels count as the edge of the map next to them. */
    private fun placeAt(x: Float, y: Float): LatLon? {
        val highest = padding.first + container.resources.getDimension(R.dimen.map_margin) // Room for the pin
        val lowest = maxOf(highest, (container.height - padding.second).toFloat())
        return engine?.toMap(x.coerceIn(0f, container.width.toFloat()), y.coerceIn(highest, lowest))
    }

    fun onLowMemory() {
        engine?.onLowMemory()
    }

    private inner class Events(private val from: Provider) : MapEvents {
        override fun onMapLoaded() {
            if (from == shown) isLoaded = true
        }

        override fun onTap(point: LatLon) = this@MapPane.onTap(point)
        override fun onLongPress(point: LatLon) = this@MapPane.onLongPress(point)
    }

    /** While the user drags the pin, only the map shows it at the new place. The screen gets to know the last one. */
    private inner class Pin : MapFrame.Pin {
        override fun position(): PointF? =
            target?.takeIf { mayMovePin() }?.let { engine?.toScreen(it.center) }

        override fun onDrag(x: Float, y: Float) {
            pinIsHeld = true
            placeAt(x, y)?.let { engine?.showTarget(target?.copy(center = it)) }
        }

        override fun onDrop(x: Float, y: Float) {
            pinIsHeld = false
            placeAt(x, y)?.let(onPinMoved)
            engine?.showTarget(target) // The pin goes back if the screen did not take the new place.
        }

        override fun onPutBack() {
            pinIsHeld = false
            engine?.showTarget(target)
        }
    }

    private companion object {
        const val GOOGLE_TIMEOUT_S = 8
        const val ZOOM_ME = 14.0
    }
}

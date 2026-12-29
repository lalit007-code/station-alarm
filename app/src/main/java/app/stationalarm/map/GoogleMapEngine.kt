package app.stationalarm.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Point
import android.graphics.PointF
import android.location.Location
import android.util.Log
import android.view.View
import androidx.core.view.doOnLayout
import androidx.lifecycle.LifecycleOwner
import app.stationalarm.R
import app.stationalarm.trip.TAG
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.LocationSource
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Circle
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import kotlin.math.roundToInt

/** Google Maps. It has no map ID, because loads without one are free and unlimited. */
class GoogleMapEngine(private val context: Context, start: Camera, private val events: MapEvents) :
    MapEngine, LocationSource {
    private val mapView = MapView(context, GoogleMapOptions().camera(start.toGoogle()))
    private var map: GoogleMap? = null
    private var pin: Marker? = null
    private var circle: Circle? = null
    private var me: Location? = null
    private var blueDot: LocationSource.OnLocationChangedListener? = null

    override val view: View get() = mapView

    init {
        mapView.onCreate(null)
        withMap { map ->
            this.map = map
            map.uiSettings.isMapToolbarEnabled = false
            map.uiSettings.isMyLocationButtonEnabled = false // The screen has its own.
            map.setOnMapClickListener { events.onTap(LatLon(it.latitude, it.longitude)) }
            map.setOnMapLongClickListener { events.onLongPress(LatLon(it.latitude, it.longitude)) }
            map.setOnMarkerClickListener { true }
            map.setOnMapLoadedCallback(events::onMapLoaded)
        }
    }

    /** Runs [action] when the map is ready, or at once if it already is. */
    private fun withMap(action: (GoogleMap) -> Unit) = mapView.getMapAsync(action)

    override fun showTarget(target: Target?) = withMap { map ->
        if (target == null) {
            pin?.remove()
            circle?.remove()
            pin = null
            circle = null
        } else {
            // They are moved and not made again, because that would flicker while the user drags the pin.
            val center = target.center.toGoogle()
            pin?.position = center
            circle?.center = center
            circle?.radius = target.radiusM
            if (pin == null) pin = map.addMarker(MarkerOptions().position(center))
            if (circle == null) circle = map.addCircle(circleAround(center, target.radiusM))
        }
    }

    private fun circleAround(center: LatLng, radiusM: Double) = CircleOptions()
        .center(center)
        .radius(radiusM)
        .strokeWidth(2 * context.resources.displayMetrics.density)
        .strokeColor(context.getColor(R.color.circle_line))
        .fillColor(context.getColor(R.color.circle_fill))

    override fun toScreen(point: LatLon): PointF? =
        map?.projection?.toScreenLocation(point.toGoogle())?.let(::PointF)

    override fun toMap(x: Float, y: Float): LatLon? =
        map?.projection?.fromScreenLocation(Point(x.roundToInt(), y.roundToInt()))?.let { LatLon(it.latitude, it.longitude) }

    @SuppressLint("MissingPermission") // There is a location to show, so there is a permission.
    override fun showMe(location: Location) {
        me = location
        blueDot?.onLocationChanged(location) ?: withMap { map ->
            map.setLocationSource(this)
            map.isMyLocationEnabled = true
        }
    }

    override fun activate(listener: LocationSource.OnLocationChangedListener) {
        blueDot = listener
        me?.let(listener::onLocationChanged)
    }

    override fun deactivate() {
        blueDot = null
    }

    override fun moveTo(camera: Camera) = withMap { map ->
        map.animateCamera(CameraUpdateFactory.newCameraPosition(camera.toGoogle()))
    }

    override fun fit(target: Target, me: LatLon?) = withMap { map ->
        val (southWest, northEast) = target.corners(me)
        val area = LatLngBounds(southWest.toGoogle(), northEast.toGoogle())
        val margin = context.resources.getDimensionPixelSize(R.dimen.map_margin_at_buttons) // It is the same on all sides.
        mapView.doOnLayout {
            try {
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(area, margin))
            } catch (e: IllegalStateException) {
                // Too little of the map is visible, such as with the keyboard open.
                Log.w(TAG, "The map could not show the whole area", e)
                map.animateCamera(CameraUpdateFactory.newLatLng(target.center.toGoogle()))
            }
        }
    }

    override fun setPadding(top: Int, bottom: Int) = withMap { it.setPadding(0, top, 0, bottom) }

    override fun onStart(owner: LifecycleOwner) = mapView.onStart()
    override fun onResume(owner: LifecycleOwner) = mapView.onResume()
    override fun onPause(owner: LifecycleOwner) = mapView.onPause()
    override fun onStop(owner: LifecycleOwner) = mapView.onStop()
    override fun onDestroy(owner: LifecycleOwner) = mapView.onDestroy()
    override fun onLowMemory() = mapView.onLowMemory()

    private fun LatLon.toGoogle() = LatLng(lat, lon)
    private fun Camera.toGoogle() = CameraPosition.fromLatLngZoom(center.toGoogle(), zoom.toFloat())
}

package app.stationalarm.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import android.location.Location
import android.util.Log
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.LifecycleOwner
import app.stationalarm.R
import app.stationalarm.trip.TAG
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** OpenStreetMap, drawn by MapLibre with the free map from OpenFreeMap. It needs no key. */
class OsmMapEngine(private val context: Context, start: Camera, private val events: MapEvents) : MapEngine {
    private val mapView: MapView
    private var map: MapLibreMap? = null
    private var couldNotLoad = false

    /** How much is covered at the top and at the bottom, in pixels. */
    private var top = 0
    private var bottom = 0

    override val view: View get() = mapView

    init {
        MapLibre.getInstance(context)
        mapView = MapView(context, MapLibreMapOptions.createFromAttributes(context).camera(start.toMapLibre()))
        mapView.onCreate(null)
        mapView.addOnDidFinishLoadingMapListener { events.onMapLoaded() }
        mapView.addOnDidFailLoadingMapListener { error ->
            Log.w(TAG, "OpenStreetMap could not load: $error")
            couldNotLoad = true
        }
        mapView.getMapAsync { map ->
            this.map = map
            map.addOnMapClickListener {
                events.onTap(LatLon(it.latitude, it.longitude))
                true
            }
            map.addOnMapLongClickListener {
                events.onLongPress(LatLon(it.latitude, it.longitude))
                true
            }
        }
        load()
    }

    private fun load() {
        couldNotLoad = false
        mapView.getMapAsync { map -> map.setStyle(Style.Builder().fromUri(STYLE), ::addOwnLayers) }
    }

    override fun retry() {
        if (couldNotLoad) load()
    }

    private fun addOwnLayers(style: Style) {
        style.addImage(PIN, ContextCompat.getDrawable(context, R.drawable.ic_pin)!!)
        style.addSource(GeoJsonSource(CIRCLE))
        style.addSource(GeoJsonSource(PIN))
        style.addLayer(
            FillLayer("$CIRCLE-fill", CIRCLE).withProperties(fillColor(context.getColor(R.color.circle_fill))),
        )
        style.addLayer(
            LineLayer("$CIRCLE-line", CIRCLE)
                .withProperties(lineColor(context.getColor(R.color.circle_line)), lineWidth(2f)),
        )
        style.addLayer(
            SymbolLayer(PIN, PIN).withProperties(
                iconImage(PIN),
                iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )
    }

    /** Runs [action] when the map is ready, or at once if it already is. */
    private fun withStyle(action: (MapLibreMap, Style) -> Unit) =
        mapView.getMapAsync { map -> map.getStyle { style -> action(map, style) } }

    override fun showTarget(target: Target?) = withStyle { _, style ->
        val circle = target?.edge()?.map { Point.fromLngLat(it.lon, it.lat) }?.let { edge ->
            Feature.fromGeometry(Polygon.fromLngLats(listOf(edge + edge.first())))
        }
        val pin = target?.let { Feature.fromGeometry(Point.fromLngLat(it.center.lon, it.center.lat)) }
        style.getSourceAs<GeoJsonSource>(CIRCLE)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(circle)))
        style.getSourceAs<GeoJsonSource>(PIN)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(pin)))
    }

    override fun toScreen(point: LatLon): PointF? = map?.projection?.toScreenLocation(LatLng(point.lat, point.lon))

    override fun toMap(x: Float, y: Float): LatLon? =
        map?.projection?.fromScreenLocation(PointF(x, y))?.let { LatLon(it.latitude, it.longitude) }

    @SuppressLint("MissingPermission") // There is a location to show, so there is a permission.
    override fun showMe(location: Location) = withStyle { map, style ->
        val blueDot = map.locationComponent
        if (!blueDot.isLocationComponentActivated) {
            blueDot.activateLocationComponent(
                LocationComponentActivationOptions.builder(context, style)
                    .useDefaultLocationEngine(false) // The screen sends the locations.
                    .build(),
            )
            blueDot.isLocationComponentEnabled = true
        }
        blueDot.forceLocationUpdate(location)
    }

    // MapLibre keeps a padding of its own only until the next move, so every move brings one.

    override fun moveTo(camera: Camera) = mapView.getMapAsync { map ->
        map.look(CameraPosition.Builder(camera.toMapLibre()).padding(0.0, top.toDouble(), 0.0, bottom.toDouble()))
    }

    override fun fit(target: Target, me: LatLon?) = mapView.getMapAsync { map ->
        val (southWest, northEast) = target.corners(me)
        val area = LatLngBounds.from(northEast.lat, northEast.lon, southWest.lat, southWest.lon)
        val margin = context.resources.getDimensionPixelSize(R.dimen.map_margin)
        val marginAtButtons = context.resources.getDimensionPixelSize(R.dimen.map_margin_at_buttons)
        mapView.doOnLayout {
            val sides = intArrayOf(margin, top + margin, marginAtButtons, bottom + margin)
            val hasRoom = mapView.width > sides[0] + sides[2] && mapView.height > sides[1] + sides[3]
            val camera = if (hasRoom) map.getCameraForLatLngBounds(area, sides) else null
            if (camera != null) {
                // It has the right zoom, but looks at the middle of the area as if nothing was covered.
                val (left, above, right, below) = sides.map(Int::toDouble)
                map.look(CameraPosition.Builder(camera).padding(left, above, right, below))
            } else {
                // Too little of the map is visible, such as with the keyboard open.
                moveTo(Camera(target.center, map.cameraPosition.zoom + 1))
            }
        }
    }

    private fun MapLibreMap.look(camera: CameraPosition.Builder) =
        animateCamera(CameraUpdateFactory.newCameraPosition(camera.build()))

    override fun setPadding(top: Int, bottom: Int) {
        this.top = top
        this.bottom = bottom
        // The logo, the credits and the compass have to stay visible too.
        val gap = context.resources.getDimensionPixelSize(R.dimen.map_credit_margin)
        mapView.getMapAsync { map ->
            map.uiSettings.apply {
                setLogoMargins(logoMarginLeft, logoMarginTop, logoMarginRight, bottom + gap)
                setAttributionMargins(attributionMarginLeft, attributionMarginTop, attributionMarginRight, bottom + gap)
                setCompassMargins(compassMarginLeft, top + gap, compassMarginRight, compassMarginBottom)
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) = mapView.onStart()
    override fun onResume(owner: LifecycleOwner) = mapView.onResume()
    override fun onPause(owner: LifecycleOwner) = mapView.onPause()
    override fun onStop(owner: LifecycleOwner) = mapView.onStop()
    override fun onDestroy(owner: LifecycleOwner) = mapView.onDestroy()
    override fun onLowMemory() = mapView.onLowMemory()

    /** MapLibre counts from bigger tiles, so its zoom 14 looks like zoom 15 in Google Maps. */
    private fun Camera.toMapLibre() =
        CameraPosition.Builder().target(LatLng(center.lat, center.lon)).zoom(zoom - 1).build()

    private companion object {
        const val STYLE = "https://tiles.openfreemap.org/styles/liberty"
        const val CIRCLE = "station-alarm-circle"
        const val PIN = "station-alarm-pin"
    }
}

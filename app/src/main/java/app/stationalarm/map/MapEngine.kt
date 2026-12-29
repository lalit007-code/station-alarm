package app.stationalarm.map

import android.content.Context
import android.graphics.PointF
import android.location.Location
import android.view.View
import androidx.lifecycle.DefaultLifecycleObserver
import app.stationalarm.trip.EARTH_RADIUS_M
import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class LatLon(val lat: Double, val lon: Double) {
    fun toText(): String = String.format(Locale.US, "%.5f, %.5f", lat, lon)
}

/** The destination and the circle around it. */
data class Target(val center: LatLon, val radiusM: Double)

/** Where the map looks. The [zoom] is the one of Google Maps: 4 shows a country, 15 shows streets. */
data class Camera(val center: LatLon, val zoom: Double)

/**
 * What the screen needs from a map. Google Maps and OpenStreetMap both provide it.
 * It follows the lifecycle of the screen. Everything else may be called before the map has loaded.
 */
interface MapEngine : DefaultLifecycleObserver {
    val view: View

    /** Shows the pin and the circle. Null removes them. */
    fun showTarget(target: Target?)

    /** Where a place is on the screen, in pixels of [view]. Null while there is no map yet. */
    fun toScreen(point: LatLon): PointF?

    /** The place at a point of the screen, the other way round. */
    fun toMap(x: Float, y: Float): LatLon?

    /** Shows the blue dot. */
    fun showMe(location: Location)

    fun moveTo(camera: Camera)

    /** Moves the map until the whole circle is in view, and also [me] if it is known. Nothing is behind the panels or buttons. */
    fun fit(target: Target, me: LatLon?)

    /** How much of the map is covered at the top and at the bottom, in pixels. */
    fun setPadding(top: Int, bottom: Int)

    /** The internet is back. A map that could not load tries again. */
    fun retry() = Unit

    fun onLowMemory()
}

/** What a map tells the screen. */
interface MapEvents {
    fun onMapLoaded()

    /** One short touch. Moving the map or zooming with a double tap does not count. */
    fun onTap(point: LatLon)
    fun onLongPress(point: LatLon)
}

fun createMap(provider: Provider, context: Context, start: Camera, events: MapEvents): MapEngine =
    when (provider) {
        Provider.GOOGLE -> GoogleMapEngine(context, start, events)
        Provider.OSM -> OsmMapEngine(context, start, events)
    }

/** The edge of the circle, as points on the ground that are all [Target.radiusM] away from the center. */
fun Target.edge(count: Int = 90): List<LatLon> {
    val lat = Math.toRadians(center.lat)
    val angle = radiusM / EARTH_RADIUS_M
    return List(count) { i ->
        val direction = 2 * Math.PI * i / count
        val pointLat = asin(sin(lat) * cos(angle) + cos(lat) * sin(angle) * cos(direction))
        val dLon = atan2(sin(direction) * sin(angle) * cos(lat), cos(angle) - sin(lat) * sin(pointLat))
        LatLon(Math.toDegrees(pointLat), center.lon + Math.toDegrees(dLon))
    }
}

/** The south-west and north-east corners of an area with the circle and [me] in it. */
fun Target.corners(me: LatLon?): Pair<LatLon, LatLon> {
    val points = edge(count = 8) + listOfNotNull(me)
    return LatLon(points.minOf { it.lat }, points.minOf { it.lon }) to
        LatLon(points.maxOf { it.lat }, points.maxOf { it.lon })
}

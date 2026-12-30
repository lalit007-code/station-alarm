package app.stationalarm.trip

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Everything that decides when to ring. Plain Kotlin with no Android code, so every rule is unit tested.

/** Distance units the user can choose. */
enum class DistanceUnit(val metres: Double) {
    METRE(1.0),
    KM(1000.0),
    MILE(1609.344);

    /** A distance as short text: "850 m", "12.4 km" or "7.7 miles". */
    fun format(distanceM: Double): String = when {
        this == MILE -> String.format(Locale.US, "%.1f miles", distanceM / metres)
        distanceM < 1000 -> "${distanceM.roundToInt()} m"
        else -> String.format(Locale.US, "%.1f km", distanceM / 1000)
    }

    /** What the user typed, in metres. Null if it is not a distance that the alarm can use. */
    fun parse(text: String): Double? {
        val number = text.replace(',', '.').toDoubleOrNull() ?: return null
        return (number * metres).takeIf { it in MIN_RADIUS_M..MAX_RADIUS_M }
    }

    private companion object {
        const val MIN_RADIUS_M = 100.0
        const val MAX_RADIUS_M = 1_000_000.0
    }
}

/** One location of the phone. [timeMs] counts from phone start, so changing the clock has no effect. */
data class Fix(
    val lat: Double,
    val lon: Double,
    val accuracyM: Double,
    val timeMs: Long,
    val speedMps: Double? = null,
)

/** A destination, and how near to it the alarm rings. */
data class Trip(
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
    val unit: DistanceUnit,
) {
    fun distanceM(fix: Fix): Double = distanceM(fix.lat, fix.lon, lat, lon)

    fun isInside(fix: Fix): Boolean = distanceM(fix) <= radiusM

    /** True when the straight line between two locations touches the circle. */
    fun isCrossed(from: Fix, to: Fix): Boolean {
        // A flat map with the destination at (0, 0). Accurate enough for the few km between two locations.
        val metresPerLat = Math.toRadians(1.0) * EARTH_RADIUS_M
        val metresPerLon = metresPerLat * cos(Math.toRadians(lat))
        val x = (from.lon - lon) * metresPerLon
        val y = (from.lat - lat) * metresPerLat
        val dx = (to.lon - from.lon) * metresPerLon
        val dy = (to.lat - from.lat) * metresPerLat
        val length2 = dx * dx + dy * dy
        // How far along the line the point nearest to the destination is, from 0 to 1.
        val nearest = if (length2 == 0.0) 0.0 else (-(x * dx + y * dy) / length2).coerceIn(0.0, 1.0)
        return hypot(x + nearest * dx, y + nearest * dy) <= radiusM
    }
}

/** Why the alarm rings. */
enum class AlarmReason {
    /** The phone is within the chosen distance. */
    ARRIVED,

    /** The phone closed the app, and tracking could not start again. */
    TRACKING_STOPPED,

    /** The user pressed "Test alarm". */
    TEST;

    /** After a warning the trip goes on, because the phone may not have arrived yet. */
    val isWarning: Boolean
        get() = this == TRACKING_STOPPED
}

/** What to do after a new location, or after some time without one. */
sealed interface Decision {
    data object KeepGoing : Decision

    /** It looks like arrival, but the location is weak. Get another one now. */
    data object CheckAgain : Decision

    data class Ring(val reason: AlarmReason) : Decision
}

/**
 * Follows one trip. It never rings because locations are missing: that is normal in a tunnel or a metro station.
 *
 * @param last the last known location: from START, or the one saved before the app was closed
 */
class TripLogic(private val trip: Trip, last: Fix) {
    /** The newest location that counts. */
    var last: Fix = last
        private set

    /** A weak location that looks like arrival, waiting for a second one. */
    private var doubt: Fix? = null

    fun onFix(fix: Fix): Decision {
        // A second look has to be a new measurement, not the same one from another source.
        val notBeforeMs = doubt?.let { it.timeMs + SECOND_LOOK_MS } ?: (last.timeMs + 1)
        val isUseless = fix.accuracyM > max(USABLE_ACCURACY_M, trip.radiusM)
        if (fix.timeMs < notBeforeMs || isUseless) return Decision.KeepGoing

        val inside = trip.isInside(fix)
        if (inside || trip.isCrossed(last, fix)) {
            val isSure = fix.accuracyM <= SURE_ACCURACY_M &&
                (inside || last.accuracyM <= SURE_ACCURACY_M) &&
                isBelievable(fix)
            if (isSure || doubt != null) return arrive(fix)
            doubt = fix
            return Decision.CheckAgain
        }

        last = fix
        doubt = null
        return Decision.KeepGoing
    }

    /** To be called every few seconds, also when no location arrives. */
    fun onTick(nowMs: Long): Decision {
        doubt?.let { if (nowMs - it.timeMs >= DOUBT_MS) return arrive(it) }
        return Decision.KeepGoing
    }

    /** True when the next location should have come by now. */
    fun isOverdue(nowMs: Long): Boolean = nowMs - last.timeMs > plannedIntervalMs() + OVERDUE_MS

    /** How often to ask for a location: rarely when far away, every 3 seconds when near or in doubt. */
    fun intervalMs(nowMs: Long): Long =
        if (doubt != null || isOverdue(nowMs)) INTERVALS_MS.first() else plannedIntervalMs()

    private fun plannedIntervalMs(): Long {
        val speed = max(INTERVAL_SPEED_MPS, last.speedMps ?: 0.0)
        val quarterOfTheWayMs = toCircleM(last) / speed / 4 * 1000
        return INTERVALS_MS.lastOrNull { it <= quarterOfTheWayMs } ?: INTERVALS_MS.first()
    }

    private fun arrive(fix: Fix): Decision {
        last = fix
        doubt = null
        return Decision.Ring(AlarmReason.ARRIVED)
    }

    /** The shortest distance from [fix] to the circle, if the phone is as near as the accuracy allows. */
    private fun toCircleM(fix: Fix): Double =
        max(0.0, trip.distanceM(fix) - trip.radiusM - fix.accuracyM)

    /** False for a location that jumped further than a train can travel. */
    private fun isBelievable(fix: Fix): Boolean {
        val metres = distanceM(last.lat, last.lon, fix.lat, fix.lon) - last.accuracyM - fix.accuracyM
        return metres <= BELIEVABLE_SPEED_MPS * (fix.timeMs - last.timeMs) / 1000
    }

    private companion object {
        const val KMH = 1 / 3.6

        /** A better location than this is trusted at once. */
        const val SURE_ACCURACY_M = 200.0

        /** A worse location than this counts as no location, unless the circle is bigger. */
        const val USABLE_ACCURACY_M = 3000.0

        /** How long to wait for a second location before ringing anyway. */
        const val DOUBT_MS = 20_000L
        const val SECOND_LOOK_MS = 2_000L

        const val BELIEVABLE_SPEED_MPS = 300 * KMH

        const val INTERVAL_SPEED_MPS = 150 * KMH
        const val OVERDUE_MS = 30_000L
        val INTERVALS_MS = listOf(3_000L, 5_000L, 10_000L, 20_000L, 30_000L, 60_000L)
    }
}

const val EARTH_RADIUS_M = 6_371_008.8

/** Straight-line distance over the ground (haversine formula). */
fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val h = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
}

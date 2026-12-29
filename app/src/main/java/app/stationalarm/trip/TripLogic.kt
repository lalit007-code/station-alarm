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

    /** No location for so long that the phone could be there by now. */
    LOCATION_LOST,

    /** Location is turned off on the phone. */
    LOCATION_OFF,

    /** The phone closed the app, and tracking could not start again. */
    TRACKING_STOPPED,

    /** The user pressed "Test alarm". */
    TEST;

    /** After a warning the trip goes on, because the phone may not have arrived yet. */
    val isWarning: Boolean
        get() = this == LOCATION_LOST || this == LOCATION_OFF || this == TRACKING_STOPPED
}

/** What to do after a new location, or after some time without one. */
sealed interface Decision {
    data object KeepGoing : Decision

    /** It looks like arrival, but the location is weak. Get another one now. */
    data object CheckAgain : Decision

    data class Ring(val reason: AlarmReason) : Decision
}

/**
 * Follows one trip.
 *
 * @param last the last known location: from START, or the one saved before the app was closed
 * @param topSpeedMps the fastest speed seen shortly before [last]
 * @param runningSinceMs when this run of tracking began
 */
class TripLogic(
    private val trip: Trip,
    last: Fix,
    topSpeedMps: Double,
    private val runningSinceMs: Long,
) {
    private class Speed(val timeMs: Long, val mps: Double)

    /** The newest location that counts. */
    var last: Fix = last
        private set

    private val speeds = mutableListOf(Speed(last.timeMs, topSpeedMps))
    private var speedFrom = last

    /** A weak location that looks like arrival, waiting for a second one. */
    private var doubt: Fix? = null

    /** Set after the user stops a warning, until the next location. */
    private var warned = false
    private var quietUntilMs = Long.MIN_VALUE

    /** The fastest speed of the last hour before [last]. */
    val topSpeedMps: Double
        get() = speeds.maxOfOrNull { it.mps } ?: 0.0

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

        // After a long gap the phone may have gone through the circle and out again. This happens when
        // the phone had closed the app. A gap the user was already warned about does not count.
        val gapMs = fix.timeMs - last.timeMs
        val mayHavePassed = !warned && gapMs > LOST_AFTER_MS &&
            couldTravel(toCircleM(last) + toCircleM(fix), gapMs)

        rememberSpeed(fix)
        last = fix
        doubt = null
        warned = false
        quietUntilMs = Long.MIN_VALUE
        return if (mayHavePassed) Decision.Ring(AlarmReason.LOCATION_LOST) else Decision.KeepGoing
    }

    /** To be called every few seconds, also when no location arrives. */
    fun onTick(nowMs: Long, locationIsOn: Boolean): Decision {
        doubt?.let { if (nowMs - it.timeMs >= DOUBT_MS) return arrive(it) }
        if (nowMs < quietUntilMs) return Decision.KeepGoing
        if (!locationIsOn) return Decision.Ring(AlarmReason.LOCATION_OFF)

        val gapMs = nowMs - last.timeMs
        // Right after a restart the first location is still on its way.
        val hasSettled = nowMs - runningSinceMs >= SETTLE_MS
        val isLost = hasSettled && gapMs > LOST_AFTER_MS && couldTravel(toCircleM(last), gapMs)
        return if (isLost) Decision.Ring(AlarmReason.LOCATION_LOST) else Decision.KeepGoing
    }

    /** The user has seen the warning. Without a new location, it rings again after a while. */
    fun onWarningStopped(nowMs: Long) {
        warned = true
        quietUntilMs = nowMs + WARN_AGAIN_MS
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

    private fun couldTravel(metres: Double, timeMs: Long): Boolean {
        val mps = (topSpeedMps * SPEED_MARGIN).coerceIn(LOST_SPEED_MIN_MPS, LOST_SPEED_MAX_MPS)
        return mps * timeMs / 1000 >= metres
    }

    /** False for a location that jumped further than a train can travel. */
    private fun isBelievable(fix: Fix): Boolean {
        val metres = distanceM(last.lat, last.lon, fix.lat, fix.lon) - last.accuracyM - fix.accuracyM
        return metres <= BELIEVABLE_SPEED_MPS * (fix.timeMs - last.timeMs) / 1000
    }

    private fun rememberSpeed(fix: Fix) {
        // Weak locations carry no speed, so it is also measured. Over a minute, because they jump around.
        val spanMs = fix.timeMs - speedFrom.timeMs
        if (spanMs >= SPEED_SPAN_MS) {
            val metres = distanceM(speedFrom.lat, speedFrom.lon, fix.lat, fix.lon)
            speeds += Speed(fix.timeMs, metres / spanMs * 1000)
            speedFrom = fix
        }
        fix.speedMps?.let { speeds += Speed(fix.timeMs, it) }
        speeds.removeAll { it.timeMs < fix.timeMs - SPEED_MEMORY_MS }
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

        const val LOST_AFTER_MS = 90_000L
        const val SETTLE_MS = 30_000L
        const val WARN_AGAIN_MS = 10 * 60_000L

        /** Without a location, the phone is taken to move 1.3 times its top speed, within these limits. */
        const val SPEED_MARGIN = 1.3
        const val LOST_SPEED_MIN_MPS = 60 * KMH
        const val LOST_SPEED_MAX_MPS = 160 * KMH

        /** An hour, so that a long halt does not make the app forget how fast the train is. */
        const val SPEED_MEMORY_MS = 60 * 60_000L
        const val SPEED_SPAN_MS = 60_000L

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

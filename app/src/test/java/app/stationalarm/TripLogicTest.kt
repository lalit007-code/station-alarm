package app.stationalarm

import app.stationalarm.trip.AlarmReason
import app.stationalarm.trip.Decision
import app.stationalarm.trip.DistanceUnit
import app.stationalarm.trip.Fix
import app.stationalarm.trip.Trip
import app.stationalarm.trip.TripLogic
import app.stationalarm.trip.distanceM
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripLogicTest {
    private val trip = Trip("New Delhi", 28.6430, 77.2197, radiusM = 2000.0, unit = DistanceUnit.KM)

    private val arrived = Decision.Ring(AlarmReason.ARRIVED)
    private val lost = Decision.Ring(AlarmReason.LOCATION_LOST)
    private val off = Decision.Ring(AlarmReason.LOCATION_OFF)

    /** A location so many km north and east of the destination. */
    private fun at(
        north: Double,
        east: Double = 0.0,
        second: Number,
        accuracyM: Double = 20.0,
        kmh: Double? = null,
    ) = Fix(
        lat = trip.lat + north / 111.195,
        lon = trip.lon + east / (111.195 * cos(Math.toRadians(trip.lat))),
        accuracyM = accuracyM,
        timeMs = (second.toDouble() * 1000).toLong(),
        speedMps = kmh?.let { it / 3.6 },
    )

    private fun follow(from: Fix, topKmh: Double = 0.0, trip: Trip = this.trip, since: Int = 0) =
        TripLogic(trip, from, topKmh / 3.6, since * 1000L)

    private fun TripLogic.tick(second: Number, locationIsOn: Boolean = true) =
        onTick((second.toDouble() * 1000).toLong(), locationIsOn)

    // Units and distance

    @Test
    fun `units in metres`() {
        assertEquals(1.0, DistanceUnit.METRE.metres, 0.0)
        assertEquals(1000.0, DistanceUnit.KM.metres, 0.0)
        assertEquals(1609.344, DistanceUnit.MILE.metres, 0.0)
    }

    @Test
    fun `distances as text`() {
        assertEquals("850 m", DistanceUnit.METRE.format(850.4))
        assertEquals("12.4 km", DistanceUnit.METRE.format(12_400.0))
        assertEquals("850 m", DistanceUnit.KM.format(850.0))
        assertEquals("1.0 km", DistanceUnit.KM.format(1000.0))
        assertEquals("7.7 miles", DistanceUnit.MILE.format(12_400.0))
    }

    @Test
    fun `distance over the ground`() {
        // One degree is 111.195 km, and half of that from west to east at 60 degrees north.
        assertEquals(111_195.0, distanceM(28.0, 77.0, 29.0, 77.0), 1.0)
        assertEquals(55_597.0, distanceM(60.0, 77.0, 60.0, 78.0), 2.0)
        assertEquals(0.0, distanceM(28.0, 77.0, 28.0, 77.0), 0.0)
    }

    // Arriving

    @Test
    fun `rings inside the circle and not before`() {
        val logic = follow(at(north = 3.0, second = 0))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 2.05, second = 60)))
        assertEquals(arrived, logic.onFix(at(north = 1.99, second = 63)))
    }

    @Test
    fun `rings when the phone went through the whole circle between two locations`() {
        val logic = follow(at(north = 3.0, east = 0.5, second = 0))
        assertEquals(arrived, logic.onFix(at(north = -3.0, east = 0.5, second = 200)))
    }

    @Test
    fun `does not ring when the phone passes beside the circle`() {
        val logic = follow(at(north = 3.0, east = 2.1, second = 0))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = -3.0, east = 2.1, second = 80)))
    }

    @Test
    fun `knows when the phone is already inside at the start`() {
        assertTrue(trip.isInside(at(north = 1.9, second = 0)))
        assertFalse(trip.isInside(at(north = 2.1, second = 0)))
    }

    // Weak and wrong locations

    @Test
    fun `a weak location inside the circle needs a second one`() {
        val logic = follow(at(north = 3.0, second = 0))
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 1.5, second = 60, accuracyM = 800.0)))
        assertEquals(arrived, logic.onFix(at(north = 1.4, second = 63, accuracyM = 800.0)))
    }

    @Test
    fun `a second location outside the circle clears the doubt`() {
        val logic = follow(at(north = 3.0, second = 0))
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 1.5, second = 60, accuracyM = 800.0)))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 2.6, second = 63)))
        assertEquals(Decision.KeepGoing, logic.tick(second = 85))
    }

    @Test
    fun `rings after 20 seconds when no second location comes`() {
        val logic = follow(at(north = 3.0, second = 0))
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 1.5, second = 60, accuracyM = 800.0)))
        assertEquals(Decision.KeepGoing, logic.tick(second = 79))
        assertEquals(arrived, logic.tick(second = 80))
        assertEquals("the alarm screen shows this distance", 1500.0, trip.distanceM(logic.last), 5.0)
    }

    @Test
    fun `one wild jump into the circle does not ring`() {
        val logic = follow(at(north = 300.0, second = 0, kmh = 100.0))
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 0.5, second = 60)))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 298.2, second = 63)))
        assertEquals(Decision.KeepGoing, logic.tick(second = 90))
    }

    @Test
    fun `the same location from another source is not a second one`() {
        val logic = follow(at(north = 300.0, second = 0))
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 0.5, second = 60)))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 0.5, second = 60)))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 0.5, second = 61)))
        assertEquals(arrived, logic.onFix(at(north = 0.5, second = 62)))
    }

    @Test
    fun `a location worse than 3 km counts as none`() {
        val logic = follow(at(north = 3.0, second = 0))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 0.0, second = 60, accuracyM = 3500.0)))
        assertEquals("it must not hide that the location is lost", lost, logic.tick(second = 95))
    }

    @Test
    fun `a location worse than 3 km is fine for a bigger circle`() {
        val big = trip.copy(radiusM = 20_000.0)
        val logic = follow(at(north = 30.0, second = 0), trip = big)
        assertEquals(Decision.CheckAgain, logic.onFix(at(north = 19.0, second = 600, accuracyM = 3500.0)))
    }

    @Test
    fun `an old location is ignored`() {
        val logic = follow(at(north = 3.0, second = 100))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 0.0, second = 99)))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 0.0, second = 100)))
    }

    // How often to ask for a location

    @Test
    fun `asks more often when nearer`() {
        fun seconds(kmToCircle: Double) =
            follow(at(north = 2.0 + kmToCircle, second = 0, accuracyM = 0.0)).intervalMs(0) / 1000
        assertEquals(60, seconds(500.0))
        assertEquals(60, seconds(10.1))
        assertEquals(30, seconds(9.0))
        assertEquals(20, seconds(4.0))
        assertEquals(10, seconds(2.0))
        assertEquals(5, seconds(1.0))
        assertEquals(3, seconds(0.4))
        assertEquals(3, seconds(0.0))
    }

    @Test
    fun `asks every 3 seconds in doubt and when a location is overdue`() {
        val logic = follow(at(north = 100.0, second = 0))
        assertEquals(60_000, logic.intervalMs(90_000))
        assertEquals(3_000, logic.intervalMs(91_000))

        logic.onFix(at(north = 1.0, second = 100)) // A jump.
        assertEquals(3_000, logic.intervalMs(100_000))
    }

    // Location lost

    @Test
    fun `warns when the phone could be there by now`() {
        // 10 km to go at 1.3 x 100 km/h takes 277 seconds.
        val logic = follow(at(north = 12.0, second = 0, accuracyM = 0.0), topKmh = 100.0)
        assertEquals(Decision.KeepGoing, logic.tick(second = 276))
        assertEquals(lost, logic.tick(second = 278))
    }

    @Test
    fun `takes at least 60 and at most 160 kmh`() {
        val slow = follow(at(north = 12.0, second = 0, accuracyM = 0.0), topKmh = 5.0)
        assertEquals(Decision.KeepGoing, slow.tick(second = 599))
        assertEquals(lost, slow.tick(second = 601))

        val wild = follow(at(north = 12.0, second = 0, accuracyM = 0.0), topKmh = 900.0)
        assertEquals(Decision.KeepGoing, wild.tick(second = 224))
        assertEquals(lost, wild.tick(second = 226))
    }

    @Test
    fun `does not warn in the first 90 seconds`() {
        val logic = follow(at(north = 2.1, second = 0))
        assertEquals(Decision.KeepGoing, logic.tick(second = 90))
        assertEquals(lost, logic.tick(second = 91))
    }

    @Test
    fun `remembers the top speed through a halt of 50 minutes`() {
        val logic = follow(at(north = 50.0, second = 0))
        logic.onFix(at(north = 49.9, second = 10, kmh = 100.0))
        for (minute in 1..50) logic.onFix(at(north = 49.9, second = minute * 60, kmh = 0.0))
        assertEquals(100 / 3.6, logic.topSpeedMps, 0.01)

        for (minute in 51..70) logic.onFix(at(north = 49.9, second = minute * 60, kmh = 0.0))
        assertEquals(0.0, logic.topSpeedMps, 0.01)
    }

    @Test
    fun `measures the speed when locations carry none`() {
        val logic = follow(at(north = 50.0, second = 0))
        logic.onFix(at(north = 48.0, second = 60))
        assertEquals(120 / 3.6, logic.topSpeedMps, 0.1)
    }

    @Test
    fun `after a stopped warning it is quiet for 10 minutes and then warns again`() {
        val logic = follow(at(north = 2.1, second = 0))
        assertEquals(lost, logic.tick(second = 100))
        logic.onWarningStopped(100_000)
        assertEquals(Decision.KeepGoing, logic.tick(second = 105))
        assertEquals(Decision.KeepGoing, logic.tick(second = 699))
        assertEquals(lost, logic.tick(second = 700))
    }

    @Test
    fun `a new location ends the quiet time`() {
        val logic = follow(at(north = 2.5, second = 0))
        assertEquals(lost, logic.tick(second = 100))
        logic.onWarningStopped(100_000)
        // The user was already warned about this gap, so it does not ring for it a second time.
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 2.3, second = 200)))
        assertEquals(Decision.KeepGoing, logic.tick(second = 285))
        assertEquals(lost, logic.tick(second = 295))
    }

    @Test
    fun `still rings on arrival after a stopped warning`() {
        val logic = follow(at(north = 2.5, second = 0))
        logic.onWarningStopped(100_000)
        assertEquals(arrived, logic.onFix(at(north = 1.9, second = 130)))
    }

    @Test
    fun `warns at once when location is turned off`() {
        val logic = follow(at(north = 500.0, second = 0))
        assertEquals(off, logic.tick(second = 5, locationIsOn = false))
        logic.onWarningStopped(5_000)
        assertEquals(Decision.KeepGoing, logic.tick(second = 10, locationIsOn = false))
        assertEquals(off, logic.tick(second = 605, locationIsOn = false))
    }

    // The phone closed the app, and it was started again

    @Test
    fun `after a restart it waits 30 seconds for the first location`() {
        val logic = follow(at(north = 5.0, second = 0), topKmh = 100.0, since = 600)
        assertEquals(Decision.KeepGoing, logic.tick(second = 629))
        assertEquals(lost, logic.tick(second = 630))
    }

    @Test
    fun `after a restart it rings if the phone is inside`() {
        val logic = follow(at(north = 30.0, second = 0), topKmh = 100.0, since = 900)
        assertEquals(arrived, logic.onFix(at(north = 1.0, second = 905)))
    }

    @Test
    fun `after a restart it warns if the phone may have passed the circle`() {
        // 5 km before the circle, then 5 km after it on another line. That takes 10 km, and 21 km were possible.
        val logic = follow(at(north = 7.0, second = 0), topKmh = 100.0, since = 600)
        assertEquals(lost, logic.onFix(at(north = 0.0, east = 7.0, second = 605)))
    }

    @Test
    fun `after a restart far away it carries on quietly`() {
        val logic = follow(at(north = 100.0, second = 0), topKmh = 100.0, since = 600)
        assertEquals(Decision.KeepGoing, logic.tick(second = 640))
        assertEquals(Decision.KeepGoing, logic.onFix(at(north = 85.0, second = 645)))
    }

    // Whole journeys

    /**
     * Travels from 60 km away along a line that passes [beside] km from the station, and returns how many km
     * the train is from the station when it rings. [locate] turns the real place into what the phone reports.
     */
    private fun ride(
        kmh: Double,
        trip: Trip,
        beside: Double = 0.1,
        locate: (north: Double, second: Double) -> Fix? = { north, second -> at(north, beside, second) },
    ): Pair<Decision, Double> {
        val start = 60.0
        fun north(second: Double) = start - kmh / 3600 * second
        val logic = follow(at(start, beside, second = 0, kmh = kmh), topKmh = kmh, trip = trip)
        var second = 0.0
        var nextFix = logic.intervalMs(0) / 1000.0
        while (north(second) > -20) {
            second += 1
            var decision: Decision = Decision.KeepGoing
            if (second >= nextFix) {
                locate(north(second), second)?.let { decision = logic.onFix(it) }
                nextFix = second + logic.intervalMs((second * 1000).toLong()) / 1000.0
            }
            if (decision !is Decision.Ring && second % 5 == 0.0) decision = logic.tick(second)
            if (decision is Decision.Ring) return decision to north(second)
        }
        return Decision.KeepGoing to north(second)
    }

    @Test
    fun `rings within 4 seconds of entering the circle at any speed`() {
        for (kmh in listOf(20.0, 45.0, 80.0, 110.0, 130.0, 160.0)) {
            for (radius in listOf(200.0, 500.0, 2000.0, 10_000.0, 40_000.0)) {
                val (decision, north) = ride(kmh, trip.copy(radiusM = radius))
                assertEquals("$kmh km/h, $radius m", arrived, decision)
                val edge = sqrt((radius / 1000).pow(2) - 0.1.pow(2)) // The line passes 100 m beside the station.
                val lateSeconds = (edge - north) / kmh * 3600
                assertTrue("$kmh km/h, $radius m: $lateSeconds s late", lateSeconds in -1.0..4.5)
            }
        }
    }

    @Test
    fun `with weak locations it still rings before the station`() {
        for (seed in 1..300) {
            val random = Random(seed)
            val kmh = random.nextDouble(30.0, 160.0)
            val (decision, north) = ride(kmh, trip) { north, second ->
                // Up to 1 km wrong in each direction, and every fourth one is missing.
                if (random.nextInt(4) == 0) null
                else at(
                    north + random.nextDouble(-1.0, 1.0),
                    0.1 + random.nextDouble(-1.0, 1.0),
                    second,
                    accuracyM = 1400.0,
                )
            }
            assertTrue("seed $seed: $decision", decision is Decision.Ring)
            assertTrue("seed $seed at $kmh km/h: $north km", north in 0.3..5.5)
        }
    }

    @Test
    fun `when the location is lost it warns before the circle or 95 seconds after the last location`() {
        for (seed in 1..300) {
            val random = Random(seed)
            val kmh = random.nextDouble(30.0, 160.0)
            val lostAt = random.nextDouble(2.2, 40.0)
            val (decision, north) = ride(kmh, trip) { north, second ->
                if (north < lostAt) null else at(north, 0.1, second)
            }
            assertEquals("seed $seed", lost, decision)
            val secondsSinceLost = (lostAt - north) / kmh * 3600
            // The app checks every 5 seconds. At 160 km/h that is 220 m.
            assertTrue("seed $seed at $kmh km/h, lost at $lostAt km: $north km", north >= 1.75 || secondsSinceLost <= 95)
            assertTrue("seed $seed: far too early, after $secondsSinceLost s", secondsSinceLost >= 30)
        }
    }

    @Test
    fun `a normal journey never warns on the way`() {
        // The train goes around the station in a wide curve, and never comes nearer than 6 km.
        val logic = follow(at(north = 6.5, east = -40.0, second = 0, kmh = 100.0), topKmh = 100.0)
        var second = 0.0
        while (second < 3000) {
            second += logic.intervalMs((second * 1000).toLong()) / 1000.0
            val east = -40 + 100.0 / 3600 * second
            val fix = at(north = 6.0 + abs(east) / 80, east = east, second = second, kmh = 100.0)
            assertEquals("at $east km", Decision.KeepGoing, logic.onFix(fix))
            assertEquals("at $east km", Decision.KeepGoing, logic.tick(second + 5))
        }
    }
}

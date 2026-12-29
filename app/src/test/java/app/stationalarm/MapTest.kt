package app.stationalarm

import app.stationalarm.map.LatLon
import app.stationalarm.map.Provider
import app.stationalarm.map.ProviderMemory
import app.stationalarm.map.ProviderSwitch
import app.stationalarm.map.Target
import app.stationalarm.map.corners
import app.stationalarm.map.edge
import app.stationalarm.trip.distanceM
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The circle, and when to use which map. */
class MapTest {
    private val newDelhi = LatLon(28.6430, 77.2197)

    @Test
    fun `every point on the edge is as far away as the alarm distance`() {
        for (radiusM in listOf(100.0, 2_000.0, 80_000.0, 1_000_000.0)) {
            for (point in Target(newDelhi, radiusM).edge()) {
                assertEquals(radiusM, distanceM(newDelhi.lat, newDelhi.lon, point.lat, point.lon), radiusM / 1000)
            }
        }
    }

    @Test
    fun `the corners hold the circle and the user`() {
        val me = LatLon(26.4540, 80.3510)
        val (southWest, northEast) = Target(newDelhi, 50_000.0).corners(me)
        assertEquals(me.lat, southWest.lat, 0.0)
        assertEquals(me.lon, northEast.lon, 0.0)
        assertTrue(northEast.lat > newDelhi.lat + 0.44)
        assertTrue(southWest.lon < newDelhi.lon - 0.5)
    }

    private class Memory : ProviderMemory {
        override var prefersOsm = false
        override var googleLimitUntilMs = 0L
    }

    private val memory = Memory()
    private var nowMs = Instant.parse("2026-12-29T10:00:00Z").toEpochMilli() // 15:30 in India

    /** As after opening the app. */
    private fun open(hasKey: Boolean = true) = ProviderSwitch(hasKey, memory) { nowMs }

    @Test
    fun `Google comes first, but not without a key`() {
        assertEquals(Provider.GOOGLE, open().current)
        assertEquals(Provider.OSM, open(hasKey = false).current)
    }

    @Test
    fun `after an error Google is tried again the next time the app opens`() {
        val switch = open()
        switch.onGoogleFailed(limitReached = false)
        assertEquals(Provider.OSM, switch.current)
        assertEquals(Provider.GOOGLE, open().current)
    }

    @Test
    fun `after the daily limit Google waits until midnight in California`() {
        open().onGoogleFailed(limitReached = true)
        nowMs = Instant.parse("2026-12-30T07:59:00Z").toEpochMilli() // 13:29 in India
        assertEquals(Provider.OSM, open().current)
        nowMs = Instant.parse("2026-12-30T08:00:00Z").toEpochMilli()
        assertEquals(Provider.GOOGLE, open().current)
    }

    @Test
    fun `the user's own choice is remembered`() {
        open().choose(Provider.OSM)
        assertEquals(Provider.OSM, open().current)
        open().choose(Provider.GOOGLE)
        assertEquals(Provider.GOOGLE, open().current)
    }

    @Test
    fun `choosing Google tries it again after it failed`() {
        val switch = open()
        switch.onGoogleFailed(limitReached = false)
        switch.onGoogleFailed(limitReached = true)
        switch.choose(Provider.GOOGLE)
        assertEquals(Provider.GOOGLE, switch.current)
    }
}

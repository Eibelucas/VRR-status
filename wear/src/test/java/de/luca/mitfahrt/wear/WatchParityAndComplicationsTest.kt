package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchPositionEstimate
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Roadmap 3 parity on the watch: tile, watch face and complications must show the same
 * time, estimate basis and data state as the phone — and stale/paused/cancelled rides
 * must never be presented as live ("jetzt" / "in X Min").
 */
class WatchParityAndComplicationsTest {
    private val now = Instant.parse("2026-11-07T08:00:00Z") // 09:00 Europe/Berlin

    private fun liveRide() = WatchRide(
        sentAt = now, active = true, running = true, fetchedAt = now,
        line = "006", destination = "Ziel", nextStop = "Halt 2",
        boardingAt = now.plusSeconds(420), plannedBoardingAt = now.plusSeconds(300),
        sourceId = TransitSources.VRR_EFA_ID, timeState = ResolvedTimeState.LIVE.name, dataAgeSeconds = 5L
    )

    @Test fun `fresh live ride counts down with a bounded validity on the watch face`() {
        val copy = WatchFaceTransitFormat.format(null, liveRide(), now)
        assertTrue(copy.active)
        assertEquals(now.plusSeconds(420), copy.liveTargetAt)
        assertNotNull(copy.validUntil)
        assertTrue(copy.validUntil!!.isAfter(now.plusSeconds(60)))
        val face = ComplicationFace.of(liveRide(), null, now)
        assertEquals(now.plusSeconds(420), face.countdownTo)
    }

    @Test fun `cancelled ride never shows a live countdown anywhere`() {
        val ride = liveRide().copy(cancelled = true)
        val copy = WatchFaceTransitFormat.format(null, ride, now)
        assertFalse(copy.primaryText.contains("jetzt"))
        assertFalse(copy.primaryText.contains("in "))
        assertEquals("Ausfall", copy.shortText)
        assertNull(copy.liveTargetAt)
        assertEquals("Ausfall", ComplicationFace.of(ride, null, now).value)
        assertEquals("Fällt aus", rideTimeDisplay(ride, now).value)
    }

    @Test fun `paused ride falls back to the planned clock time, never a countdown`() {
        val ride = liveRide().copy(running = false)
        val copy = WatchFaceTransitFormat.format(null, ride, now)
        assertFalse(copy.primaryText.contains("jetzt"))
        assertFalse(copy.primaryText.contains("in "))
        assertTrue(copy.primaryText.contains("Plan") || copy.primaryText.contains("pausiert"))
        assertNull(copy.liveTargetAt)
        assertEquals("09:05", rideTimeDisplay(ride, now).value)
        assertEquals("Plan · Fahrt pausiert", rideTimeDisplay(ride, now).detail)
    }

    @Test fun `stale ride shows planned time as veraltet and expires cleanly`() {
        val ride = liveRide()
        val offlineAt = now.plusSeconds(180)
        assertEquals(WatchDataState.OFFLINE, WatchFreshness.state(ride, offlineAt))
        val copy = WatchFaceTransitFormat.format(null, ride, offlineAt)
        assertFalse(copy.primaryText.contains("jetzt"))
        assertFalse(copy.primaryText.contains("in "))
        assertTrue(copy.primaryText.contains("09:05"))
        assertTrue(copy.primaryText.contains("Stand veraltet"))
        assertNull(copy.liveTargetAt)
        assertEquals(RideTimeDisplay("09:05", "Plan · Stand veraltet"), rideTimeDisplay(ride, offlineAt))
        assertNull(ComplicationFace.of(ride, null, offlineAt).countdownTo)

        val expiredAt = now.plusSeconds(31 * 60)
        assertEquals(WatchDataState.EXPIRED, WatchFreshness.state(ride, expiredAt))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(ride, expiredAt))
        val expiredCopy = WatchFaceTransitFormat.format(null, ride, expiredAt)
        assertFalse(expiredCopy.primaryText.contains("in "))
        assertNull(expiredCopy.validUntil)
    }

    @Test fun `selected bus estimate is labelled the same on tile and watch face`() {
        val ride = liveRide().copy(
            boardingAt = null, timeState = ResolvedTimeState.SCHEDULE_ONLY.name,
            positionEstimate = WatchPositionEstimate(65, "bus", now)
        )
        assertEquals(RideTimeDisplay("2 Min", "Geschätzt · Busposition"), rideTimeDisplay(ride, now))
        val copy = WatchFaceTransitFormat.format(null, ride, now)
        assertTrue(copy.primaryText.contains("in 2 Min"))
        assertTrue(copy.description.contains("Busposition"))
        // No self-decrement: without a new bus position the estimate stays put, then expires.
        assertEquals(2L, ride.usablePositionEstimate(now.plusSeconds(30))!!.minutes)
        assertNull(ride.usablePositionEstimate(now.plusSeconds(91)))
        assertEquals("09:05", rideTimeDisplay(ride, now.plusSeconds(91)).value)
    }

    @Test fun `offline planned window keeps the tile on the schedule instead of collapsing`() {
        val ride = liveRide().copy(sentAt = now, fetchedAt = now)
        val offlineAt = now.plusSeconds(180)
        val windows = rideTileWindows(ride, offlineAt)
        assertTrue(windows.isNotEmpty())
        val expectedEnd = minOf(
            ride.sentAt.plusSeconds(WatchFreshness.USABLE_MINUTES * 60),
            ride.plannedTargetAt()!!.plusSeconds(15 * 60)
        )
        assertEquals(expectedEnd.toEpochMilli(), windows.last().endMillis)
        assertEquals("09:05", rideTimeDisplay(ride, offlineAt).value)
    }

    @Test fun `start acknowledgement waits for the journey instead of failing prematurely`() {
        assertEquals(WatchStartFlow.Result.WAITING,
            WatchStartFlow.resolve("old", "old", true, "Fahrt wird verfolgt"))
        assertEquals(WatchStartFlow.Result.DONE,
            WatchStartFlow.resolve("old", "new", true, "Fahrt wird verfolgt"))
        assertEquals(WatchStartFlow.Result.FAILED,
            WatchStartFlow.resolve("old", "old", true, "Abfahrt nicht mehr verfügbar"))
        // The original three-argument behaviour is unchanged for other callers.
        assertEquals(WatchStartFlow.Result.FAILED, WatchStartFlow.resolve("old", "old", true))
        assertEquals(WatchStartFlow.Result.WAITING, WatchStartFlow.resolve("old", "old", false))
    }

    @Test fun `VRR disabled on the watch blocks direct checks entirely`() {
        val settings = mapOf(TransitSources.SETTING_VRR_ENABLED to "false")
        assertFalse(DirectVrr.isAllowed(settings))
        assertTrue(DirectVrr.isAllowed(emptyMap()))
    }
}

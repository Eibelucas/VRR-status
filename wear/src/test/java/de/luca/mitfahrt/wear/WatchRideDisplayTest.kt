package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WatchRideDisplayTest {
    private val now = Instant.parse("2026-11-07T08:00:00Z")
    private fun waiting() = WatchRide(now, active = true, running = true, fetchedAt = now)

    @Test fun `waiting without live arrival says no live time instead of expected now`() {
        val display = rideTimeDisplay(waiting(), now)
        assertEquals("–", display.value)
        assertEquals("Keine Live-Zeit", display.detail)
        assertEquals(display, rideTimeDisplay(waiting(), now, minutesOnly = true))
    }

    @Test fun `fresh live waiting time has seconds in app and rounded minutes in tile`() {
        val ride = waiting().copy(boardingAt = now.plusSeconds(121), boardingIsArrival = true)
        assertEquals(RideTimeDisplay("2:01", "bis dein Bus kommt"), rideTimeDisplay(ride, now))
        assertEquals(RideTimeDisplay("3 Min", "bis dein Bus kommt"), rideTimeDisplay(ride, now, minutesOnly = true))
    }

    @Test fun `only a known passed live target may say expected`() {
        assertEquals("Erwartet", rideTimeDisplay(waiting().copy(boardingAt = now.minusSeconds(1)), now).value)
        assertNotEquals("Erwartet", rideTimeDisplay(waiting(), now).value)
    }

    @Test fun `cancelled status takes priority over stale and missing time`() {
        val cancelled = waiting().copy(cancelled = true, fetchedAt = now.minusSeconds(200))
        assertEquals(RideTimeDisplay("Fällt aus", "Andere Fahrt wählen"), rideTimeDisplay(cancelled, now))
    }

    @Test fun `stale paused and expired snapshots never retain a live countdown`() {
        val ride = waiting().copy(boardingAt = now.plusSeconds(90))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(ride.copy(fetchedAt = now.minusSeconds(121)), now))
        assertEquals(RideTimeDisplay("–", "Fahrt pausiert"), rideTimeDisplay(ride.copy(running = false), now))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(ride, now, expired = true))
    }

    @Test fun `boarded missing destination time remains distinct from missing boarding time`() {
        assertEquals(RideTimeDisplay("–", "Ankunft unbekannt"), rideTimeDisplay(waiting().copy(boarded = true), now))
        assertEquals(RideTimeDisplay("2 Min", "bis zum Ziel"),
            rideTimeDisplay(waiting().copy(boarded = true, terminalAt = now.plusSeconds(90)), now))
    }

    @Test fun `v2 schedule-only ride shows exact planned clock time without claiming live`() {
        val planned = now.plusSeconds(300) // 09:05 Europe/Berlin (UTC+1 in Nov)
        val scheduleRide = waiting().copy(
            plannedBoardingAt = planned,
            sourceId = TransitSources.LOCAL_OFFLINE_TIMETABLE_ID,
            timeState = ResolvedTimeState.SCHEDULE_ONLY.name,
            source = "Keine Live-Zeit"
        )
        val display = rideTimeDisplay(scheduleRide, now)
        assertEquals("09:05", display.value)
        assertEquals("Plan · keine Live-Zeit", display.detail)
        assertEquals(display, rideTimeDisplay(scheduleRide, now, minutesOnly = true))
    }

    @Test fun `old watch message drops live countdown and shows planned clock time as stale until expired`() {
        val planned = now.plusSeconds(300) // 09:05 Europe/Berlin
        val live = now.plusSeconds(420)
        val v2Live = waiting().copy(
            boardingAt = live,
            plannedBoardingAt = planned,
            sourceId = TransitSources.VRR_EFA_ID,
            timeState = ResolvedTimeState.LIVE.name,
            dataAgeSeconds = 5L
        )
        assertEquals(RideTimeDisplay("7:00", "bis zur Abfahrt"), rideTimeDisplay(v2Live, now))

        // After 180s without phone refresh: snapshot is stale (OFFLINE), so live countdown must stop and fall back to planned clock.
        val afterDisconnect = now.plusSeconds(180)
        assertEquals(WatchDataState.OFFLINE, WatchFreshness.state(v2Live, afterDisconnect))
        assertEquals(RideTimeDisplay("09:05", "Plan · Stand veraltet"), rideTimeDisplay(v2Live, afterDisconnect))

        // After >30 minutes: expired completely.
        val afterExpiry = now.plusSeconds(31 * 60)
        assertEquals(WatchDataState.EXPIRED, WatchFreshness.state(v2Live, afterExpiry))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(v2Live, afterExpiry))
    }
}

package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.WatchCompanion
import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.WatchPositionEstimate
import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "de")
class WatchRideDisplayTest {
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val now = Instant.parse("2026-11-07T08:00:00Z")
    private fun waiting() = WatchRide(now, active = true, running = true, fetchedAt = now)

    @Test fun `waiting without live arrival says no live time instead of expected now`() {
        val display = rideTimeDisplay(res, waiting(), now)
        assertEquals("–", display.value)
        assertEquals("Keine Live-Zeit", display.detail)
        assertEquals(display, rideTimeDisplay(res, waiting(), now, minutesOnly = true))
    }

    @Test fun `fresh live waiting time has seconds in app and rounded minutes in tile`() {
        val ride = waiting().copy(boardingAt = now.plusSeconds(121), boardingIsArrival = true)
        assertEquals(RideTimeDisplay("2:01", "bis dein Bus kommt"), rideTimeDisplay(res, ride, now))
        assertEquals(RideTimeDisplay("3 Min", "bis dein Bus kommt"), rideTimeDisplay(res, ride, now, minutesOnly = true))
    }

    @Test fun `only a known passed live target may say expected`() {
        assertEquals("Erwartet", rideTimeDisplay(res, waiting().copy(boardingAt = now.minusSeconds(1)), now).value)
        assertNotEquals("Erwartet", rideTimeDisplay(res, waiting(), now).value)
    }

    @Test fun `cancelled status takes priority over stale and missing time`() {
        val cancelled = waiting().copy(cancelled = true, fetchedAt = now.minusSeconds(200))
        assertEquals(RideTimeDisplay("Fällt aus", "Andere Fahrt wählen"), rideTimeDisplay(res, cancelled, now))
    }

    @Test fun `stale paused and expired snapshots never retain a live countdown`() {
        val ride = waiting().copy(boardingAt = now.plusSeconds(90))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(res, ride.copy(fetchedAt = now.minusSeconds(121)), now))
        assertEquals(RideTimeDisplay("–", "Fahrt pausiert"), rideTimeDisplay(res, ride.copy(running = false), now))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(res, ride, now, expired = true))
    }

    @Test fun `boarded missing destination time remains distinct from missing boarding time`() {
        assertEquals(RideTimeDisplay("–", "Ankunft unbekannt"), rideTimeDisplay(res, waiting().copy(boarded = true), now))
        assertEquals(RideTimeDisplay("2 Min", "bis zum Ziel"),
            rideTimeDisplay(res, waiting().copy(boarded = true, terminalAt = now.plusSeconds(90)), now))
    }

    @Test fun `v2 schedule-only ride shows exact planned clock time without claiming live`() {
        val planned = now.plusSeconds(300) // 09:05 Europe/Berlin (UTC+1 in Nov)
        val scheduleRide = waiting().copy(
            plannedBoardingAt = planned,
            sourceId = TransitSources.LOCAL_OFFLINE_TIMETABLE_ID,
            timeState = ResolvedTimeState.SCHEDULE_ONLY.name,
            source = "Keine Live-Zeit"
        )
        val display = rideTimeDisplay(res, scheduleRide, now)
        assertEquals("09:05", display.value)
        assertEquals("Plan · keine Live-Zeit", display.detail)
        assertEquals(display, rideTimeDisplay(res, scheduleRide, now, minutesOnly = true))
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
        assertEquals(RideTimeDisplay("7:00", "bis zur Abfahrt"), rideTimeDisplay(res, v2Live, now))

        // After 180s without phone refresh: snapshot is stale (OFFLINE), so live countdown must stop and fall back to planned clock.
        val afterDisconnect = now.plusSeconds(180)
        assertEquals(WatchDataState.OFFLINE, WatchFreshness.state(v2Live, afterDisconnect))
        assertEquals(RideTimeDisplay("09:05", "Plan · Stand veraltet"), rideTimeDisplay(res, v2Live, afterDisconnect))

        // After >30 minutes: expired completely.
        val afterExpiry = now.plusSeconds(31 * 60)
        assertEquals(WatchDataState.EXPIRED, WatchFreshness.state(v2Live, afterExpiry))
        assertEquals(RideTimeDisplay("–", "Daten veraltet"), rideTimeDisplay(res, v2Live, afterExpiry))
    }
    @Test fun `selected bus estimate survives the watch transfer without a fake countdown`() {
        val direct = waiting().copy(
            plannedBoardingAt = now.plusSeconds(300),
            timeState = ResolvedTimeState.SCHEDULE_ONLY.name
        )
        val withEstimate = direct.copy(positionEstimate = WatchPositionEstimate(65, "bus", now.minusSeconds(15)))
        val library = WatchCompanion.decode(WatchCompanion.encode(WatchLibrary(now, ride = withEstimate)))
        val v2 = WatchProtocol.decode(WatchProtocol.encodeV2(direct))
        val snapshot = selectActiveWatchRide(v2, library)!!
        assertEquals(direct.plannedBoardingAt, snapshot.plannedBoardingAt)
        assertEquals(RideTimeDisplay("2 Min", "Geschätzt · Busposition"), rideTimeDisplay(res, snapshot, now))
        assertEquals("2 Min", rideTimeDisplay(res, snapshot, now.plusSeconds(70)).value)
        val expiry = now.plusSeconds(75)
        assertEquals(expiry.toEpochMilli(), rideTileWindows(snapshot, now).first().endMillis)
        assertEquals(expiry.toEpochMilli(), rideTileWindows(snapshot, now)[1].startMillis)
        assertEquals("09:05", rideTimeDisplay(res, snapshot, expiry).value)
        assertEquals("09:05", rideTimeDisplay(res, selectActiveWatchRide(null, library)!!, expiry).value)
        assertEquals(null, WatchProtocol.decode(WatchProtocol.encodeV1(withEstimate)).positionEstimate)
    }

    @Test fun `reconnected watch does not reuse an older estimate with a new ride update`() {
        val prior = waiting().copy(positionEstimate = WatchPositionEstimate(65, "bus", now))
        val library = WatchCompanion.decode(WatchCompanion.encode(WatchLibrary(now, ride = prior)))
        val newer = waiting().copy(sentAt = now.plusSeconds(20), line = "99")
        val chosen = selectActiveWatchRide(newer, library)!!
        assertEquals("99", chosen.line)
        assertNull(chosen.usablePositionEstimate(now.plusSeconds(20)))
        assertNull(prior.copy(running = false).usablePositionEstimate(now))
        assertNull(prior.copy(cancelled = true).usablePositionEstimate(now))
    }

}

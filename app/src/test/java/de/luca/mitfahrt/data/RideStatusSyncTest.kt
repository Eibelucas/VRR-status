package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.watch.watchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Verifies phone and watch share identical resolved planned/live times, sources, and ages. */
class RideStatusSyncTest {

    private val now: Instant = Instant.parse("2026-12-09T08:00:00Z")

    private fun fictionalRide(
        plannedBoarding: Instant = now.plusSeconds(300),
        estimatedBoarding: Instant? = null,
        observedAt: Instant? = null,
        fetchedAt: Instant = now.minusSeconds(10),
        boarded: Boolean = false
    ): Ride {
        val dep = Departure(
            lineId = "muster:M12",
            line = "M12",
            destination = "Musterstadt Lindenplatz",
            stopId = "muster:stop:nord",
            stopName = "Musterstadt Nord",
            tripCode = "1001",
            planned = plannedBoarding,
            estimated = estimatedBoarding,
            platform = "B",
            observedAt = observedAt,
            operator = "MUSTERBUS"
        )
        val stops = listOf(
            RideStop(
                id = "muster:stop:nord",
                name = "Musterstadt Nord",
                point = GeoPoint(51.001, 6.002),
                arrival = null,
                departure = plannedBoarding,
                estimatedArrival = null,
                estimatedDeparture = null
            ),
            RideStop(
                id = "muster:stop:linden",
                name = "Musterstadt Lindenplatz",
                point = GeoPoint(51.011, 6.012),
                arrival = plannedBoarding.plusSeconds(600),
                departure = null
            )
        )
        return Ride(
            departure = dep,
            stops = stops,
            boardingIndex = 0,
            fetchedAt = fetchedAt,
            boarded = boarded
        )
    }

    @Test
    fun `phone and watch agree on fresh prediction, planned time, source, and data age`() {
        val planned = now.plusSeconds(300)
        val live = now.plusSeconds(480)
        val observed = now.minusSeconds(25)
        val ride = fictionalRide(plannedBoarding = planned, estimatedBoarding = live, observedAt = observed)
        val state = TrackingState(ride = ride, running = true)

        val phone = state.resolveRideStatus(now)!!
        val watch = WatchProtocol.decode(WatchProtocol.encodeV2(state.watchSnapshot(now)))

        assertEquals(ResolvedTimeState.LIVE, phone.time.state)
        assertEquals(ResolvedTimeState.LIVE, watch.resolvedTimeState())
        assertEquals(phone.time.plannedAt, watch.plannedBoardingAt)
        assertEquals(phone.time.liveAt, watch.boardingAt)
        assertEquals(phone.time.liveProvenance?.source?.id, watch.sourceId)
        assertEquals(phone.time.activeDataAge?.seconds, watch.dataAgeSeconds)
        assertEquals(observed, watch.liveObservedAt)
    }

    @Test
    fun `without fresh prediction phone and watch show same planned time and never mark it live`() {
        val planned = now.plusSeconds(360)
        // Schedule-only ride (no prediction at all)
        val scheduleRide = fictionalRide(plannedBoarding = planned, estimatedBoarding = null, observedAt = null)
        val scheduleState = TrackingState(ride = scheduleRide, running = true)

        val phoneSchedule = scheduleState.resolveRideStatus(now)!!
        val watchSchedule = WatchProtocol.decode(WatchProtocol.encodeV2(scheduleState.watchSnapshot(now)))

        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, phoneSchedule.time.state)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, watchSchedule.resolvedTimeState())
        assertFalse(phoneSchedule.time.countdownAllowed)
        assertNull(phoneSchedule.time.liveAt)
        assertNull(watchSchedule.boardingAt)
        assertEquals(planned, phoneSchedule.time.plannedAt)
        assertEquals(planned, watchSchedule.plannedBoardingAt)
        assertEquals("Keine Live-Zeit", watchSchedule.source)

        // Stale prediction (observedAt 180s ago, fetchedAt 5s ago) must not become live on either device.
        val staleRide = fictionalRide(
            plannedBoarding = planned,
            estimatedBoarding = planned.plusSeconds(120),
            observedAt = now.minusSeconds(180),
            fetchedAt = now.minusSeconds(5)
        )
        val staleState = TrackingState(ride = staleRide, running = true)

        val phoneStale = staleState.resolveRideStatus(now)!!
        val watchStale = WatchProtocol.decode(WatchProtocol.encodeV2(staleState.watchSnapshot(now)))

        assertEquals(ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE, phoneStale.time.state)
        assertEquals(ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE, watchStale.resolvedTimeState())
        assertFalse(phoneStale.time.countdownAllowed)
        assertNull(phoneStale.time.liveAt)
        assertNull(watchStale.boardingAt)
        assertEquals(planned, phoneStale.time.plannedAt)
        assertEquals(planned, watchStale.plannedBoardingAt)
        assertEquals(180L, watchStale.dataAgeSeconds)
    }

    @Test
    fun `disabling VRR mid-ride drops VRR predictions and uses local schedule identically on phone and watch`() {
        val vrrPlanned = now.plusSeconds(300)
        val localPlanned = now.plusSeconds(360)
        val ride = fictionalRide(
            plannedBoarding = vrrPlanned,
            estimatedBoarding = vrrPlanned.plusSeconds(120),
            observedAt = now.minusSeconds(10)
        )
        val state = TrackingState(ride = ride, running = true)
        val localSchedule = ScheduledStopTime(
            arrival = null,
            departure = localPlanned,
            provenance = DataProvenance(
                source = TransitSources.localOfflineTimetable("musterstadt"),
                observedAt = now.minusSeconds(300),
                fetchedAt = now.minusSeconds(300)
            )
        )
        val policy = SourcePolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID))

        val phone = state.resolveRideStatus(now, policy, localSchedule)!!
        val watch = WatchProtocol.decode(WatchProtocol.encodeV2(state.watchSnapshot(now, policy, localSchedule)))

        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, phone.time.state)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, watch.resolvedTimeState())
        assertEquals(localPlanned, phone.time.plannedAt)
        assertEquals(localPlanned, watch.plannedBoardingAt)
        assertNull(phone.time.liveAt)
        assertNull(watch.boardingAt)
        assertEquals(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID, phone.time.plannedProvenance?.source?.id)
        assertEquals(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID, watch.sourceId)
    }
}

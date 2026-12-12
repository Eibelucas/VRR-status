package de.luca.mitfahrt.watch

import de.luca.mitfahrt.data.board
import de.luca.mitfahrt.data.displayTarget
import de.luca.mitfahrt.data.LiveBusState
import de.luca.mitfahrt.data.RouteFixtures
import de.luca.mitfahrt.data.TrackingState
import de.luca.mitfahrt.data.TravelEstimator
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Roadmap 3 parity: the same selected-bus ride must show the same time, estimate basis and
 * data state on the phone and in the watch snapshot — never a rigid timetable where a
 * dynamic bus-position recalculation exists, and never a stale forecast presented as live.
 */
class PhoneWatchLiveParityTest {
    private val t0 = RouteFixtures.T0
    private val waiting = RouteFixtures.ride(boarded = false)
    private val boarded = waiting.board("manual", t0.plusSeconds(120))

    private fun stateAt(ride: de.luca.mitfahrt.data.Ride, live: LiveBusState = LiveBusState()) =
        TrackingState(ride = ride, running = true,
            liveBus = live.copy(journeyKey = ride.departure.key), routeShape = RouteFixtures.shape(ride))

    @Test fun `fresh operator forecast is the time both sides show`() {
        val now = t0.plusSeconds(300)
        val ride = RouteFixtures.ride(boarded = true, delaySeconds = 180, fetchedAt = now)
        val estimate = TravelEstimator.estimate(stateAt(ride), now)
        // Phone: a fresh forecast wins over any position calculation.
        assertNull(TravelEstimator.fallback(ride, now, true, estimate))
        // Watch: same live target, same basis label, same LIVE state.
        val snapshot = stateAt(ride).watchSnapshot(now)
        assertEquals(ResolvedTimeState.LIVE.name, snapshot.timeState)
        assertEquals("VRR live", snapshot.source)
        assertEquals(ride.displayTarget().estimated, snapshot.terminalAt)
        assertNull(snapshot.positionEstimate)
    }

    @Test fun `selected bus recalculates from new position and never self-decrements`() {
        val firstYet = t0.plusSeconds(60)
        val bus1 = RouteFixtures.bus("v7", 250.0, 0.0, firstYet.minusSeconds(4))
        val first = TravelEstimator.estimate(
            stateAt(waiting, LiveBusState(vehicle = bus1, selectedVehicleId = "v7", routeOffset = 250.0)), firstYet)!!
        assertEquals("bus", first.basis)
        assertEquals(60.0, first.seconds.toDouble(), 1.0)

        // Same observation later: the estimate must not count down without a new position.
        val laterSameBus = TravelEstimator.estimate(
            stateAt(waiting, LiveBusState(vehicle = bus1, selectedVehicleId = "v7", routeOffset = 250.0)),
            firstYet.plusSeconds(30))!!
        assertEquals(first.seconds, laterSameBus.seconds)

        // New bus position: the remaining time is recalculated from the bus, not the timetable.
        val secondYet = t0.plusSeconds(120)
        val bus2 = RouteFixtures.bus("v7", 400.0, 0.0, secondYet.minusSeconds(4))
        val second = TravelEstimator.estimate(
            stateAt(waiting, LiveBusState(vehicle = bus2, selectedVehicleId = "v7", routeOffset = 400.0)), secondYet)!!
        assertEquals("bus", second.basis)
        assertTrue(second.seconds < first.seconds)
        // 100 m of the 500 m / 120 s segment remain: 24 s of timetable travel time.
        assertEquals(24.0, second.seconds.toDouble(), 1.0)
        // The watch receives exactly that recalculated estimate.
        val snapshot = stateAt(waiting, LiveBusState(vehicle = bus2, selectedVehicleId = "v7", routeOffset = 400.0))
            .watchSnapshot(secondYet)
        assertEquals(second.seconds.toDouble(), snapshot.positionEstimate!!.seconds.toDouble(), 1.0)
        assertEquals("bus", snapshot.positionEstimate!!.basis)
    }

    @Test fun `stale forecast falls back to planned time on phone and watch`() {
        val ride = waiting.copy(departure = waiting.departure.copy(
            estimated = t0.plusSeconds(50), observedAt = t0.minusSeconds(180)))
        val snapshot = TrackingState(ride, running = true).watchSnapshot(t0)
        assertNull(snapshot.boardingAt)
        assertEquals("Keine Live-Zeit", snapshot.source)
        assertTrue(snapshot.stale(t0))
        // The planned clock time is still transmitted for the clearly labelled fallback.
        assertEquals(waiting.stops[waiting.boardingIndex].planned, snapshot.plannedBoardingAt)
    }

    @Test fun `disconnect expiry and switched bus never revive the old estimate`() {
        val now = t0.plusSeconds(60)
        val bus = RouteFixtures.bus("v7", 250.0, 0.0, now.minusSeconds(4))
        val selected = stateAt(waiting, LiveBusState(vehicle = bus, selectedVehicleId = "v7", routeOffset = 250.0))
        val first = selected.watchSnapshot(now)
        assertEquals("bus", first.positionEstimate?.basis)
        // After disconnect the estimate expires instead of counting down on its own.
        assertNull(first.usablePositionEstimate(now.plusSeconds(91)))
        assertNull(first.usablePositionEstimate(now.plusSeconds(600)))

        // Reconnect with a different bus: only the new observation is used.
        val later = t0.plusSeconds(600)
        val otherBus = RouteFixtures.bus("v9", 100.0, 0.0, later.minusSeconds(4))
        val switched = stateAt(waiting.copy(fetchedAt = later),
            LiveBusState(vehicle = otherBus, selectedVehicleId = "v9", routeOffset = 100.0))
        val reconnected = switched.watchSnapshot(later)
        assertEquals("bus", reconnected.positionEstimate?.basis)
        assertNotEquals(first.positionEstimate!!.seconds, reconnected.positionEstimate!!.seconds)
    }

    @Test fun `VRR disabled mid-ride drops the VRR forecast on both sides`() {
        val now = t0.plusSeconds(60)
        val ride = RouteFixtures.ride(boarded = false, delaySeconds = 120, fetchedAt = now)
        val policy = SourcePolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID))
        val snapshot = TrackingState(ride, running = true).watchSnapshot(now, policy = policy)
        assertNull(snapshot.boardingAt)
        assertNull(snapshot.positionEstimate)
        assertNotEquals(ResolvedTimeState.LIVE.name, snapshot.timeState)
        assertTrue(snapshot.sourceId != TransitSources.VRR_EFA_ID)
    }

    @Test fun `paused ride has no live time on the phone or the watch`() {
        val now = t0.plusSeconds(60)
        val ride = RouteFixtures.ride(boarded = false, delaySeconds = 120, fetchedAt = now)
        val snapshot = TrackingState(ride, running = false).watchSnapshot(now)
        assertNull(snapshot.boardingAt)
        assertTrue(snapshot.stale(now))
    }

    @Test fun disabledVrrCannotLeaveTheOldBoardingTimeInABoardedSnapshot() {
        val policy = SourcePolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID))
        val snapshot = stateAt(boarded).watchSnapshot(t0, policy)
        assertTrue(snapshot.active && snapshot.boarded)
        assertNull(snapshot.boardingAt)
        assertNull(snapshot.plannedBoardingAt)
        assertNull(snapshot.plannedTerminalAt)
        assertNull(snapshot.terminalAt)
        assertNull(snapshot.fetchedAt)
        assertNull(snapshot.liveObservedAt)
    }

    @Test fun localGtfsKeepsItsScheduleAndCannotBeTreatedAsALiveSource() {
        val local = waiting.copy(departure = waiting.departure.copy(lineId = "gtfs:F10"))
        for (policy in listOf(SourcePolicy(), SourcePolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID)))) {
            val snapshot = stateAt(local).watchSnapshot(t0, policy)
            assertEquals(TransitSources.LOCAL_GTFS_IMPORT_ID, snapshot.sourceId)
            assertEquals(ResolvedTimeState.SCHEDULE_ONLY.name, snapshot.timeState)
            assertNull(snapshot.boardingAt)
            assertNull(snapshot.liveObservedAt)
            assertEquals(local.stops[local.boardingIndex].planned, snapshot.plannedBoardingAt)
        }
    }
}

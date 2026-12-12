package de.luca.mitfahrt.watch

import de.luca.mitfahrt.data.RouteFixtures
import org.junit.Assert.*
import org.junit.Test

class WatchBoardTest {
    private val now = RouteFixtures.T0
    private val trip = RouteFixtures.ride(boarded = false).departure.copy(planned = now.plusSeconds(600),
        estimated = now.plusSeconds(630), observedAt = now.minusSeconds(115))

    @Test fun heartbeatCannotRenewLiveForecastOrStartPermission() {
        val live = watchBoard(listOf(trip), now.minusSeconds(30), now)
        assertEquals(trip.observedAt, live.choicesAt)
        assertTrue(live.departures.single().live)
        val later = watchBoard(listOf(trip), now.minusSeconds(30), now.plusSeconds(6))
        assertFalse(later.departures.single().live)
        assertEquals(trip.planned, later.departures.single().at)
        assertTrue(watchBoard(listOf(trip), now.minusSeconds(121), now).departures.isEmpty())
        assertTrue(watchBoard(listOf(trip), now.plusSeconds(1), now).departures.isEmpty())
    }

    @Test fun localSchedulesAreViewOnlyAndDepartedChoicesAreDropped() {
        val local = watchBoard(listOf(trip.copy(lineId = "offline:F10")), now, now)
        assertTrue(local.localChoices)
        assertFalse(local.departures.single().live)
        assertEquals(trip.planned, local.departures.single().at)
        assertTrue(watchBoard(listOf(trip.copy(planned = now.minusSeconds(31), estimated = null)), now, now).departures.isEmpty())
    }
}

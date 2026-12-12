package de.luca.mitfahrt.data

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class MissedBusDetectorTest {
    private val now = Instant.parse("2026-12-12T08:00:00Z")
    private val scheduled = now.plusSeconds(180)
    private val dep = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip", scheduled, null, "")
    private val stop = RideStop("a", "Westplatz", null, now.minusSeconds(120), scheduled,
        estimatedArrival = now.minusSeconds(120))
    private fun prompt(boarding: RideStop, departure: Departure = dep, fetched: Instant = now, failed: Boolean = false) =
        MissedBusDetector.shouldPrompt(TrackingState(
            Ride(departure, listOf(boarding), 0, fetched, boarded = false),
            running = true, lastRefreshFailed = failed), now)

    @Test fun arrivalDoesNotMeanTheBusHasAlreadyLeft() {
        assertFalse(prompt(stop))
        assertFalse(prompt(stop.copy(estimatedDeparture = now.minusSeconds(59))))
        assertTrue(prompt(stop.copy(estimatedDeparture = now.minusSeconds(60))))
        assertFalse(prompt(stop.copy(estimatedDeparture = now.minusSeconds(90), cancelled = true)))
    }

    @Test fun oldPredictionsAndFailedRefreshesDoNotTriggerAnEarlyPrompt() {
        val early = dep.copy(estimated = now.minusSeconds(90), observedAt = now)
        assertTrue(prompt(stop, early))
        assertFalse(prompt(stop, early.copy(observedAt = now.minusSeconds(121))))
        assertFalse(prompt(stop, early.copy(observedAt = null)))
        assertFalse(prompt(stop, early, fetched = now.minusSeconds(121)))
        assertFalse(prompt(stop, early, failed = true))
    }
}

package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "de")
class WatchProvenanceTest {
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val planned = Instant.parse("2026-11-10T06:00:00Z")

    @Test fun `live ride reports Live basis and phone arrival`() {
        val ride = WatchRide(
            sentAt = planned.plusSeconds(50), active = true, running = true,
            fetchedAt = planned.plusSeconds(40), line = "017", boardingAt = planned.plusSeconds(180),
            plannedBoardingAt = planned, liveObservedAt = planned.plusSeconds(40),
            source = "NEW", sourceId = "test:1", dataAgeSeconds = 20
        )
        val info = WatchProvenance.from(ride, planned.plusSeconds(60))
        assertEquals(R.string.nav_live, info.badge)
        assertEquals(R.string.source_live, info.basis)
        assertEquals(planned.plusSeconds(50), info.phoneSentAt)
        assertEquals(20L, info.ageSeconds)
        assertEquals("07:00", WatchProvenance.clock(info.phoneSentAt))
    }

    @Test fun `planned only ride is Fahrplan`() {
        val ride = WatchRide(
            sentAt = planned, active = true, running = true, line = "017",
            plannedBoardingAt = planned
        )
        val info = WatchProvenance.from(ride, planned.plusSeconds(60))
        assertEquals(R.string.nav_schedule, info.badge)
        assertEquals(null, info.ageSeconds)
    }

    @Test fun oldObservationCannotBecomeLiveWhenRepublished() {
        val now = planned.minusSeconds(30)
        val ride = WatchRide(sentAt = now, fetchedAt = now, active = true, running = true,
            plannedBoardingAt = planned, boardingAt = planned.plusSeconds(90),
            liveObservedAt = now.minusSeconds(121), dataAgeSeconds = 15)
        val info = WatchProvenance.from(ride, now)
        assertEquals(planned, info.displayedAt)
        assertEquals(R.string.nav_schedule, info.badge)
        assertEquals(121L, info.ageSeconds)
        assertEquals("07:00", rideTimeDisplay(res, ride, now).value)
        assertEquals(null, ComplicationFace.of(res, ride, null, now).countdownTo)
        assertEquals(null, WatchProvenance.from(ride, now.plusSeconds(3600)).displayedAt)
        val fresh = ride.copy(liveObservedAt = now.minusSeconds(100))
        assertEquals(now.plusSeconds(20), ComplicationFace.of(res, fresh, null, now).validUntil)
        assertTrue(rideTileWindows(fresh, now).first().endMillis <= now.plusSeconds(21).toEpochMilli())
    }

    @Test fun `cancelled ride is Ausfall`() {
        val ride = WatchRide(sentAt = planned, active = true, cancelled = true, plannedBoardingAt = planned)
        assertEquals(R.string.status_cancelled, WatchProvenance.from(ride, planned).badge)
    }
}

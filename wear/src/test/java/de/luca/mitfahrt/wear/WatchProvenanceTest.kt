package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WatchProvenanceTest {
    private val planned = Instant.parse("2026-11-10T06:00:00Z")

    @Test fun `live ride reports Live basis and phone arrival`() {
        val ride = WatchRide(
            sentAt = planned.plusSeconds(50), active = true, running = true,
            fetchedAt = planned.plusSeconds(40), line = "017", boardingAt = planned.plusSeconds(180),
            plannedBoardingAt = planned, liveObservedAt = planned.plusSeconds(40),
            source = "NEW", sourceId = "test:1", dataAgeSeconds = 20
        )
        val info = WatchProvenance.from(ride, planned.plusSeconds(60))
        assertEquals("Live", info.badge)
        assertTrue(info.basis.contains("Live"))
        assertEquals(planned.plusSeconds(50), info.phoneSentAt)
        assertEquals("vor 20 s", info.ageLabel)
        assertEquals("07:00", WatchProvenance.clock(info.phoneSentAt))
    }

    @Test fun `planned only ride is Fahrplan`() {
        val ride = WatchRide(
            sentAt = planned, active = true, running = true, line = "017",
            plannedBoardingAt = planned
        )
        val info = WatchProvenance.from(ride, planned.plusSeconds(60))
        assertEquals("Fahrplan", info.badge)
        assertEquals("keine Live-Beobachtung", info.ageLabel)
    }

    @Test fun `cancelled ride is Ausfall`() {
        val ride = WatchRide(sentAt = planned, active = true, cancelled = true, plannedBoardingAt = planned)
        assertEquals("Ausfall", WatchProvenance.from(ride, planned).badge)
    }
}

package de.luca.mitfahrt.shared

import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WatchProtocolTest {
    private val now = Instant.parse("2026-11-06T08:00:00Z")
    private val ride = WatchRide(now, active = true, running = true, fetchedAt = now, line = "006",
        destination = "Rheydt Hbf", nextStop = "Marienplatz", boardingAt = now.plusSeconds(180),
        boardingIsArrival = true, terminalAt = now.plusSeconds(1200), source = "VRR live", delay = "+3 Min")

    @Test fun `phone and watch roundtrip times flags and German labels`() {
        assertEquals(ride, WatchProtocol.decode(WatchProtocol.encode(ride)))
        assertEquals(ride.copy(boarded = true, demo = true, cancelled = true, refreshFailed = true),
            WatchProtocol.decode(WatchProtocol.encode(ride.copy(boarded = true, demo = true, cancelled = true, refreshFailed = true))))
    }
    @Test fun `ended journey replaces active trip with an empty snapshot`() {
        val ended = WatchProtocol.decode(WatchProtocol.encode(WatchRide(now)))
        assertFalse(ended.active)
        assertEquals("", ended.line)
        assertNull(ended.boardingAt)
    }
    @Test fun `cached heartbeat cannot make old forecasts live`() {
        assertFalse(ride.stale(now.plusSeconds(90)))
        assertTrue(ride.copy(sentAt = now.plusSeconds(130)).stale(now.plusSeconds(130)))
        assertTrue(ride.copy(fetchedAt = now.plusSeconds(130)).stale(now.plusSeconds(130)))
        assertTrue(ride.copy(running = false).stale(now))
        assertTrue(ride.copy(refreshFailed = true).stale(now))
        assertTrue(ride.copy(fetchedAt = null).stale(now))
        assertTrue(ride.copy(sentAt = now.plusSeconds(90)).stale(now))
    }
    @Test fun `truncated unsupported oversized and trailing payloads fail closed`() {
        val bytes = WatchProtocol.encode(ride)
        listOf(bytes.copyOf(10), bytes.copyOf().apply { this[3] = 2 }, bytes.copyOf().apply { this[3] = 3 }, ByteArray(9000), bytes + 1.toByte()).forEach {
            assertTrue(runCatching { WatchProtocol.decode(it) }.isFailure)
        }
    }
    @Test fun `unexpectedly long labels cannot exceed the Data Layer payload bound`() {
        val decoded = WatchProtocol.decode(WatchProtocol.encode(ride.copy(destination = "ü".repeat(6000))))
        assertEquals(256, decoded.destination.length)
    }
    @Test fun `v2 roundtrip preserves separated planned and live times, source id, state, and age while v1 stays compatible`() {
        val v2 = ride.copy(
            plannedBoardingAt = now.plusSeconds(60),
            plannedTerminalAt = now.plusSeconds(1020),
            liveObservedAt = now.minusSeconds(15),
            sourceId = TransitSources.VRR_EFA_ID,
            timeState = ResolvedTimeState.LIVE.name,
            dataAgeSeconds = 15L
        )
        val encodedV2 = WatchProtocol.encodeV2(v2)
        assertEquals(v2, WatchProtocol.decode(encodedV2))
        assertEquals(v2, WatchProtocol.decode(WatchProtocol.encode(v2)))

        // Truncated v2 payload and trailing byte fail closed.
        assertTrue(runCatching { WatchProtocol.decode(encodedV2.copyOf(encodedV2.size - 1)) }.isFailure)
        assertTrue(runCatching { WatchProtocol.decode(encodedV2 + 0.toByte()) }.isFailure)

        // v1 encoding remains decodable by v1-compatible decoders with default v2 fields.
        val encodedV1 = WatchProtocol.encodeV1(v2)
        val decodedV1 = WatchProtocol.decode(encodedV1)
        assertFalse(decodedV1.hasV2Metadata())
        assertEquals(ride, decodedV1)
    }
}

package de.luca.mitfahrt.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Oversized saved content must be trimmed to fit instead of failing the whole companion payload. */
class WatchCompanionBoundsTest {
    private val now = Instant.parse("2026-11-07T08:00:00Z")

    @Test fun `encode never throws on oversized libraries and stays within the byte budget`() {
        val huge = (1..500).map { index ->
            WatchEntry("route", "id-$index", "Titel ".repeat(400) + index, "Detail ".repeat(400))
        }
        val targets = (0..400).map { WatchTarget(it, "Haltestelle ".repeat(200) + it) }
        val departures = (0..50).map {
            WatchDeparture("key-$it", "Linie ".repeat(100), "Ziel ".repeat(200), now, true)
        }
        val settings = (0..200).associate { "key_$it" to "value ".repeat(300) }
        val library = WatchLibrary(
            sentAt = now, entries = huge, selected = "route/x".repeat(200),
            departures = departures, targets = targets, settings = settings + (de.luca.mitfahrt.shared.transit.TransitSources.SETTING_VRR_ENABLED to "false"),
            message = "Nachricht ".repeat(1000)
        )
        val encoded = WatchCompanion.encode(library)
        assertTrue(encoded.size <= WatchCompanion.MAX_BYTES)
        val decoded = WatchCompanion.decode(encoded)
        assertEquals("false", decoded.settings[de.luca.mitfahrt.shared.transit.TransitSources.SETTING_VRR_ENABLED])
        assertTrue(decoded.entries.size <= 60)
        assertTrue(decoded.targets.size <= 150)
    }

    @Test fun `normal libraries keep their full content`() {
        val library = WatchLibrary(
            sentAt = now,
            entries = listOf(WatchEntry("route", "r1", "Route", "A → B")),
            targets = listOf(WatchTarget(3, "Haltestelle"))
        )
        val decoded = WatchCompanion.decode(WatchCompanion.encode(library))
        assertEquals(library.entries, decoded.entries)
        assertEquals(library.targets, decoded.targets)
    }
}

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

    @Test fun observationTimeAndSourceSurviveWhenOnlyTheCompanionArrives() {
        val ride = WatchRide(now, active = true, running = true, fetchedAt = now, boardingAt = now.plusSeconds(180),
            liveObservedAt = now.minusSeconds(121), sourceId = "vrr-efa", dataAgeSeconds = 121, timeState = "LIVE")
        val value = WatchLibrary(now, ride = ride, choicesAt = now.minusSeconds(100), localChoices = true)
        val decoded = WatchCompanion.decode(WatchCompanion.encode(value))
        assertEquals(value, decoded)
        assertTrue(decoded.ride!!.stale(now))
        assertEquals(ride.liveObservedAt, decoded.ride!!.freshnessAnchor())
    }

    @Test fun onlyANewBoardCanRenewTheStartWindow() {
        val value = WatchLibrary(now, choicesAt = now.minusSeconds(120))
        assertTrue(value.choicesFresh(now))
        val heartbeat = WatchCompanion.decode(WatchCompanion.encode(value.copy(sentAt = now.plusSeconds(60))))
        assertTrue(!heartbeat.choicesFresh(now.plusMillis(1)))
        assertTrue(!heartbeat.choicesFresh(now.plusSeconds(60)))
        assertTrue(!WatchLibrary(now.plusSeconds(1)).choicesFresh(now))
        assertTrue(!WatchLibrary(Instant.EPOCH).choicesFresh(Instant.EPOCH))
        assertTrue(WatchLibrary(now).choicesFresh(now.plusSeconds(30)))
    }

    @Test fun largeListsCannotDropSourcePolicyOrRefreshTheLiveObservation() {
        val ride = WatchRide(now, active = true, running = true, fetchedAt = now, liveObservedAt = now.minusSeconds(250),
            sourceId = "vrr-efa", dataAgeSeconds = 250, timeState = "LIVE",
            plannedBoardingAt = now, plannedTerminalAt = now.plusSeconds(240),
            positionEstimate = WatchPositionEstimate(100, "bus", now))
        val value = WatchLibrary(now, entries = List(80) { WatchEntry("route", "x", "字".repeat(900)) },
            settings = mapOf("source_vrr_enabled" to "false") + (0..100).associate { it.toString() to "字".repeat(900) },
            ride = ride, choicesAt = now.minusSeconds(300), localChoices = true)
        val decoded = WatchCompanion.decode(WatchCompanion.encode(value))
        assertEquals("false", decoded.settings["source_vrr_enabled"])
        assertEquals(ride, decoded.ride)
        assertTrue(decoded.localChoices)
        assertTrue(!decoded.choicesFresh(now))
    }
}

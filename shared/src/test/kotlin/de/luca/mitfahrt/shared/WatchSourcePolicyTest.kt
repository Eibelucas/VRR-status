package de.luca.mitfahrt.shared

import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WatchSourcePolicyTest {
    private val now = Instant.parse("2026-12-11T08:30:00Z")
    private val live = WatchRide(now, true, true, now, "F10", "Musterstadt Nord", "Musterstadt West",
        boardingAt = now, terminalAt = now, delay = "+1", source = "VRR live", cancelled = true,
        plannedBoardingAt = now, plannedTerminalAt = now, liveObservedAt = now, sourceId = TransitSources.VRR_EFA_ID,
        timeState = "LIVE", dataAgeSeconds = 12)
    private val off = mapOf(TransitSources.SETTING_VRR_ENABLED to "false", "journey_key" to "selected",
        "app_language" to "en", "ride_stop_id" to "s", "handoff_line" to "x", "hub_platform" to "x",
        "leave_label" to "x", "alt_bus_dest" to "x", "quick_route_id" to "x")
    private val remote = WatchDeparture("remote", "F10", "Musterstadt Nord", now, true)
    private val pair = WatchLibrary(now, entries = listOf(WatchEntry("stop", "station", "Musterstadt")),
        settings = off, ride = live, tile = WatchTile("stop", "s", "Musterstadt", "F10", "Musterstadt Nord", now, true, now),
        departures = listOf(remote), choicesAt = now)

    @Test fun disableCleansEveryRemoteFieldEvenOnLegacyPayloads() {
        for (ride in listOf(live, WatchProtocol.decode(WatchProtocol.encodeV1(live)))) {
            val safe = pair.copy(ride = ride).restrictSources()
            assertEquals(WatchRide(now, true, true, line = live.line, destination = live.destination,
                nextStop = live.nextStop, timeState = "NO_LIVE_TIME"), safe.ride)
            assertEquals(setOf("app_language", "journey_key", "source_vrr_enabled"), safe.settings.keys)
            assertEquals(pair.entries, safe.entries)
            assertNull(safe.tile)
            assertTrue(safe.departures.isEmpty())
            assertNull(safe.choicesAt)
            assertEquals(safe, WatchCompanion.decode(WatchCompanion.encode(safe)).restrictSources())
        }
    }

    @Test fun optOutPreservesOnlyExplicitlyLocalScheduleChoicesAndTheSelectedRoute() {
        val local = remote.copy(id = "gtfs:local", live = false)
        val safe = pair.copy(ride = live.copy(sourceId = TransitSources.LOCAL_GTFS_IMPORT_ID, source = "GTFS"),
            departures = listOf(local, remote, remote.copy(live = false), local.copy(live = true))).restrictSources()
        assertTrue(safe.localChoices)
        assertEquals(listOf(local), safe.departures)
        assertEquals(now, safe.ride!!.plannedBoardingAt)
        assertNull(safe.ride!!.boardingAt)
        assertFalse(safe.ride!!.cancelled)
        assertTrue(safe.settings.containsKey("hub_platform"))
        assertNull(safe.ride!!.liveObservedAt)
    }

    @Test fun missingLegacySettingIsSupportedButMalformedExplicitSettingCannotEnableRequests() {
        assertTrue(watchVrrAllowed(emptyMap()))
        assertFalse(watchVrrAllowed(off))
        assertFalse(watchVrrAllowed(mapOf(TransitSources.SETTING_VRR_ENABLED to "0")))
        val enabled = pair.copy(settings = off + (TransitSources.SETTING_VRR_ENABLED to "true"))
        assertSame(enabled, enabled.restrictSources())
    }
}

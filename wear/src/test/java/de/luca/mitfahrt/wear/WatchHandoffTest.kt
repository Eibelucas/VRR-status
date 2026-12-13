package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchCompanion
import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WatchHandoffTest {
    private val now = Instant.parse("2026-12-12T08:00:00Z")
    private val token = now.plusSeconds(240).toEpochMilli().toString()
    private val settings = mapOf("handoff_line" to "F10", "handoff_until" to token,
        "handoff_platform" to "Gleis 7", "handoff_plan_platform" to "Gleis 2",
        "handoff_observed" to now.minusSeconds(60).toEpochMilli().toString())
    private val library = WatchLibrary(now, settings = settings)

    @Test fun disconnectedWatchExpiresThePlatformAndThenTheAction() {
        val synced = WatchCompanion.decode(WatchCompanion.encode(library))
        assertEquals(token, synced.currentHandoff(now)!!.contextId)
        assertEquals("Gleis 7", synced.currentHandoff(now.plusSeconds(60))!!.platform)
        assertEquals("Gleis 2", synced.currentHandoff(now.plusSeconds(61))!!.platform)
        assertNull(synced.currentHandoff(now.plusSeconds(240)))
    }

    @Test fun disabledInvalidAndLegacyHandoffsAreBounded() {
        fun changed(key: String, value: String) = library.copy(settings = settings + (key to value))
        assertNull(changed(TransitSources.SETTING_VRR_ENABLED, "false").currentHandoff(now))
        assertNull(changed("handoff_until", "invalid").currentHandoff(now))
        assertNull(changed("handoff_until", Long.MAX_VALUE.toString()).currentHandoff(now))
        assertNull(library.currentHandoff(now.minusSeconds(31)))
        val old = library.copy(settings = mapOf("handoff_line" to "F11"))
        assertEquals("F11", old.currentHandoff(now)!!.line)
        assertNull(old.currentHandoff(now.plusSeconds(120)))
    }
}

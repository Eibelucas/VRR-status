package de.luca.mitfahrt.shared.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Validation of the declarative, code-free profile format (synthetic test data only). */
class DeclarativeSourceProfileTest {

    @Test fun `compact server profile shape becomes a single-source region profile`() {
        val profile = DeclarativeSourceProfile.fromMap(
            mapOf(
                "id" to "test-region",
                "displayName" to "Testregion",
                "cityLabel" to "Teststadt",
                "capabilities" to listOf("STOPS_AND_SCHEDULE"),
                "attribution" to "Testlizenz"
            )
        )
        val region = profile.toRegionProfile()
        assertEquals("test-region", region.id)
        assertEquals("test-region", region.sources.single().descriptor.id)
        assertEquals(SourceKind.LOCAL_SCHEDULE, region.sources.single().descriptor.kind)
        assertEquals(ProfileConnectionMode.LOCAL_SCHEDULE_ONLY, region.sources.single().connectionMode)
        assertEquals(listOf("test-region"), region.schedulePriority)
    }

    @Test fun `explicit sources keep kinds capabilities and priorities`() {
        val profile = DeclarativeSourceProfile.fromMap(
            mapOf(
                "id" to "multi",
                "displayName" to "Multi",
                "sources" to listOf(
                    mapOf(
                        "id" to "live-src",
                        "kind" to "FEDERATION_REALTIME",
                        "capabilities" to listOf("STOPS_AND_SCHEDULE", "PREDICTIONS"),
                        "connectionMode" to "LIVE_ADAPTER",
                        "enabledByDefault" to false
                    )
                ),
                "predictionPriority" to listOf("live-src")
            )
        )
        val region = profile.toRegionProfile()
        val entry = region.entryFor("live-src")!!
        assertEquals(SourceKind.FEDERATION_REALTIME, entry.descriptor.kind)
        assertEquals(ProfileConnectionMode.LIVE_ADAPTER, entry.connectionMode)
        assertEquals(false, entry.enabledByDefault)
        assertEquals(setOf("live-src"), region.toPolicy().disabledSources)
    }

    @Test fun `unknown capability kind and schema version are rejected`() {
        try {
            DeclarativeSourceProfile.fromMap(mapOf("id" to "x", "capabilities" to listOf("RUN_CODE")))
            fail("expected unknown capability rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            DeclarativeSourceProfile.fromMap(
                mapOf(
                    "id" to "x",
                    "sources" to listOf(mapOf("id" to "s", "kind" to "MAGIC"))
                )
            )
            fail("expected unknown kind rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            DeclarativeSourceProfile.fromMap(mapOf("id" to "x", "schemaVersion" to 99))
            fail("expected schema version rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertNull(DeclarativeSourceProfile.fromMap(mapOf("id" to "x")).predictionPriority.takeIf { it.isNotEmpty() })
        assertTrue(DeclarativeSourceProfile.fromMap(mapOf("id" to "x")).sources.isNotEmpty())
    }

    @Test fun `duplicate source ids are rejected by the data class`() {
        try {
            DeclarativeSourceProfile(
                id = "dup",
                displayName = "Dup",
                cityLabel = "Dup",
                sources = listOf(
                    DeclarativeSourceEntry(id = "s", displayName = "S"),
                    DeclarativeSourceEntry(id = "s", displayName = "S again")
                )
            )
            fail("expected duplicate rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

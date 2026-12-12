package de.luca.mitfahrt.analytics

import de.luca.mitfahrt.data.AppSettings
import org.junit.Assert.*
import org.junit.Test

/** Proves the privacy guarantees of the opt-in analytics core. No real data anywhere. */
class OptInAnalyticsTest {
    private class CountingTransport {
        var calls = 0
        var lastUrl: String? = null
        var lastCounters: Map<String, Int>? = null
        val send: (String, Map<String, Int>) -> Unit = { url, counters ->
            calls++; lastUrl = url; lastCounters = counters
        }
    }

    @Test fun revokeDuringConsentCheckCannotRepopulateQueue() {
        lateinit var analytics: OptInAnalytics
        analytics = OptInAnalytics(enabled = { analytics.revoke(); true })
        assertFalse(analytics.recordParityMatch(true))
        assertEquals(0, analytics.pendingCount())
    }

    @Test fun `before opt-in zero events zero writes zero network calls`() {
        val transport = CountingTransport()
        val analytics = OptInAnalytics(enabled = { false }, endpoint = { "https://example.invalid/collect" }, transport = transport.send)
        assertFalse(analytics.record(OptInAnalytics.COUNTER_SOURCE_ERROR, "timeout"))
        assertFalse(analytics.recordParityMatch(true))
        assertEquals(0, analytics.pendingCount())
        assertEquals(0, analytics.flush())
        assertEquals(0, transport.calls)
    }

    @Test fun `opted in aggregates locally and flushes once through the transport`() {
        val transport = CountingTransport()
        val analytics = OptInAnalytics(enabled = { true }, endpoint = { "https://example.invalid/collect" }, transport = transport.send)
        assertTrue(analytics.record(OptInAnalytics.COUNTER_SOURCE_ERROR, "timeout"))
        assertTrue(analytics.record(OptInAnalytics.COUNTER_SOURCE_ERROR, "timeout"))
        assertTrue(analytics.record(OptInAnalytics.COUNTER_LATENCY, "1to3s"))
        assertTrue(analytics.recordParityMatch(true))
        assertEquals(4, analytics.pendingCount())
        assertEquals(0, transport.calls) // nothing leaves the device before flush
        assertEquals(4, analytics.flush())
        assertEquals(1, transport.calls)
        assertEquals("https://example.invalid/collect", transport.lastUrl)
        assertEquals(2, transport.lastCounters!!["sourceFetchErrorCategory=timeout"])
        assertEquals(0, analytics.pendingCount())
        assertEquals(0, analytics.flush())
        assertEquals(1, transport.calls)
    }

    @Test fun `revocation wipes the queue and guarantees zero future network calls`() {
        val transport = CountingTransport()
        var optedIn = true
        val analytics = OptInAnalytics(enabled = { optedIn }, endpoint = { "https://example.invalid/collect" }, transport = transport.send)
        assertTrue(analytics.record(OptInAnalytics.COUNTER_LATENCY, "lt1s"))
        analytics.revoke()
        assertEquals(0, analytics.pendingCount())
        // Even if the toggle is (re-)enabled afterwards, this revoked instance stays silent.
        assertFalse(analytics.record(OptInAnalytics.COUNTER_LATENCY, "lt1s"))
        assertEquals(0, analytics.flush())
        assertEquals(0, transport.calls)
        optedIn = true
        assertEquals(0, analytics.flush())
        assertEquals(0, transport.calls)
    }

    @Test fun `allowlist rejects coordinates stops routes queries ids and free text`() {
        val transport = CountingTransport()
        val analytics = OptInAnalytics(enabled = { true }, endpoint = { "https://example.invalid/c" }, transport = transport.send)
        val rejected = listOf(
            "latitude" to "51.12345",
            "coordinates" to "51.12345,6.12345",
            "stop" to "Musterstadt Nordbahnhof",
            "route" to "Musterstadt Nordbahnhof",
            "searchQuery" to "F10 Musterstadt",
            "deviceId" to "0123456789abcdef",
            "credentials" to "user:pass",
            OptInAnalytics.COUNTER_APP_VERSION to "51.123456",
            OptInAnalytics.COUNTER_APP_VERSION to "not-a-version",
            OptInAnalytics.COUNTER_SOURCE_ERROR to "Musterstadt Nordbahnhof",
            OptInAnalytics.COUNTER_LATENCY to "1200ms",
            OptInAnalytics.COUNTER_PARITY to "yes"
        )
        rejected.forEach { (counter, value) ->
            assertFalse("$counter=$value must be rejected", analytics.record(counter, value))
        }
        assertEquals(0, analytics.pendingCount())
        assertEquals(0, analytics.flush())
        assertEquals(0, transport.calls)
    }

    @Test fun `flush without a valid endpoint stays local and never calls the transport`() {
        val transport = CountingTransport()
        val analytics = OptInAnalytics(enabled = { true }, endpoint = { "http://203.0.113.10/collect" }, transport = transport.send)
        assertTrue(analytics.record(OptInAnalytics.COUNTER_LATENCY, "gt10s"))
        assertEquals(0, analytics.flush())
        assertEquals(0, transport.calls)
        assertEquals(1, analytics.pendingCount()) // still local, not lost, not sent
    }

    @Test fun `endpoint validation allows https and local http only`() {
        assertTrue(OptInAnalytics.isValidEndpoint("https://example.invalid/collect"))
        assertTrue(OptInAnalytics.isValidEndpoint("http://localhost:8088/collect"))
        assertTrue(OptInAnalytics.isValidEndpoint("http://192.168.1.10/collect"))
        assertTrue(OptInAnalytics.isValidEndpoint("http://10.0.0.5/collect"))
        assertFalse(OptInAnalytics.isValidEndpoint("http://203.0.113.10/collect"))
        assertFalse(OptInAnalytics.isValidEndpoint("https://user:secret@example.invalid/collect"))
        assertFalse(OptInAnalytics.isValidEndpoint("ftp://example.invalid/collect"))
        assertFalse(OptInAnalytics.isValidEndpoint(""))
        assertFalse(OptInAnalytics.isValidEndpoint("https://example.invalid/col lect"))
    }

    @Test fun `settings wiring defaults to opted out`() {
        val transport = CountingTransport()
        val off = OptInAnalytics(AppSettings(values = mapOf("analytics_endpoint" to "https://example.invalid/c")), transport.send)
        assertFalse(off.record(OptInAnalytics.COUNTER_LATENCY, "lt1s"))
        assertEquals(0, off.flush())
        val on = OptInAnalytics(AppSettings(values = mapOf(
            "analytics_opt_in" to "true",
            "analytics_endpoint" to "https://example.invalid/c"
        )), transport.send)
        assertTrue(on.record(OptInAnalytics.COUNTER_LATENCY, "lt1s"))
        assertEquals(1, on.flush())
        assertEquals(1, transport.calls)
    }

    @Test fun failedTransportKeepsCountersLocallyUnlessRevoked() {
        var fail = true
        val stats = OptInAnalytics({ true }, { "https://home.invalid/stats" }) { _, _ ->
            if (fail) throw java.io.IOException()
        }
        assertTrue(stats.record(OptInAnalytics.COUNTER_LATENCY, "lt1s"))
        assertTrue(runCatching { stats.flush() }.isFailure)
        assertEquals(1, stats.pendingCount())
        fail = false
        assertEquals(1, stats.flush())
        assertEquals(0, stats.pendingCount())
    }

    @Test fun changingDestinationWhileCheckingConsentCannotSendAnOldSnapshot() {
        var checks = 0
        val analytics = OptInAnalytics({ true }, { if (checks++ == 0) "https://first.invalid" else "https://second.invalid" }) { _, _ ->
            fail("target changed before flush")
        }
        analytics.recordParityMatch(false)
        assertEquals(0, analytics.flush())
        assertEquals(1, analytics.pendingCount())
        analytics.revoke()
        assertEquals(0, analytics.pendingCount())
    }
}

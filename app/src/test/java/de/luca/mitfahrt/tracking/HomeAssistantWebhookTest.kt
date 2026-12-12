package de.luca.mitfahrt.tracking

import de.luca.mitfahrt.data.AppSettings
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** Proves opt-in filtering, URL validation and the zero-PII payload of the HA webhook. */
class HomeAssistantWebhookTest {
    private class CapturingTransport {
        var calls = 0
        var lastUrl: String? = null
        var lastBody: String? = null
        val send: (String, ByteArray) -> Unit = { url, body ->
            calls++; lastUrl = url; lastBody = String(body, Charsets.UTF_8)
        }
    }

    private fun webhook(
        transport: CapturingTransport,
        enabled: Boolean = true,
        url: String = "https://home.invalid/api/webhook/mitfahrt",
        events: String = "ride_started,exit_approaching,ride_ended"
    ) = HomeAssistantWebhook(
        enabled = { enabled }, url = { url }, events = { events },
        transport = transport.send, clock = { Instant.parse("2026-03-02T07:05:00Z") }
    )

    @Test fun `disabled webhook sends nothing`() {
        val transport = CapturingTransport()
        val hook = webhook(transport, enabled = false)
        assertFalse(hook.send(HomeAssistantWebhook.EVENT_RIDE_STARTED, "F10"))
        assertEquals(0, transport.calls)
    }

    @Test fun `only configured events are sent`() {
        val transport = CapturingTransport()
        val hook = webhook(transport, events = "ride_started")
        assertTrue(hook.send(HomeAssistantWebhook.EVENT_RIDE_STARTED, "F10"))
        assertFalse(hook.send(HomeAssistantWebhook.EVENT_EXIT_APPROACHING, "F10"))
        assertFalse(hook.send(HomeAssistantWebhook.EVENT_RIDE_ENDED, "F10"))
        assertFalse(hook.send("some_other_event", "F10"))
        assertEquals(1, transport.calls)
        assertEquals("https://home.invalid/api/webhook/mitfahrt", transport.lastUrl)
    }

    @Test fun `payload contains exactly event line timestamp and schemaVersion`() {
        val body = HomeAssistantWebhook.buildPayload("ride_started", "F10", Instant.parse("2026-03-02T07:05:00Z"))
        assertEquals(
            """{"event":"ride_started","line":"F10","timestamp":"2026-03-02T07:05:00Z","schemaVersion":1}""",
            body
        )
        // No coordinate/stop/route/free-text fields can appear: exactly four keys.
        val keys = Regex("\"(\\w+)\":").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(listOf("event", "line", "timestamp", "schemaVersion"), keys)
        assertFalse(body.contains("51."))
        assertFalse(body.contains("Nordbahnhof"))
    }

    @Test fun `local and https urls accepted public http and malformed urls rejected`() {
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("https://home.invalid/hook"))
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("http://localhost:8123/api/webhook/x"))
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("http://192.168.1.20/api/webhook/x"))
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("http://home.local/api/webhook/x"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("http://203.0.113.10/hook"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("http://example.com/hook"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("ftp://localhost/hook"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("https://user:secret@home.invalid/hook"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("https://home.invalid/hook with space"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("https://home.invalid/hook"))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl(""))
        assertFalse(HomeAssistantWebhook.isValidWebhookUrl("not a url"))
    }

    @Test fun `invalid url means zero transport calls`() {
        val transport = CapturingTransport()
        val hook = webhook(transport, url = "http://203.0.113.10/hook")
        assertFalse(hook.send(HomeAssistantWebhook.EVENT_RIDE_STARTED, "F10"))
        assertEquals(0, transport.calls)
    }

    @Test fun `settings wiring defaults to disabled with no events`() {
        val transport = CapturingTransport()
        val hook = HomeAssistantWebhook(
            AppSettings(values = mapOf("ha_webhook_url" to "https://home.invalid/hook")),
            transport = transport.send, clock = { Instant.parse("2026-03-02T07:05:00Z") }
        )
        assertFalse(hook.send(HomeAssistantWebhook.EVENT_RIDE_STARTED, "F10"))
        assertEquals(0, transport.calls)
        assertEquals(setOf("ride_started", "ride_ended"), HomeAssistantWebhook.parseEvents("ride_started,bogus, ride_ended"))
        assertEquals(emptySet<String>(), HomeAssistantWebhook.parseEvents(""))
    }

    @Test fun consentDestinationOrEventChangesPreventThePendingPost() {
        for (change in listOf("toggle", "url", "event")) {
            var enabled = true
            var url = "https://home.invalid/events"
            var events = HomeAssistantWebhook.EVENT_RIDE_STARTED
            val transport = CapturingTransport()
            val hook = HomeAssistantWebhook({ enabled }, { url }, { events }, transport.send) {
                when (change) {
                    "toggle" -> enabled = false
                    "url" -> url = "https://second.invalid/events"
                    "event" -> events = ""
                }
                Instant.EPOCH
            }
            assertFalse(hook.send(HomeAssistantWebhook.EVENT_RIDE_STARTED, "F10"))
            assertEquals(0, transport.calls)
        }
    }

    @Test fun optionalDestinationsCannotPointBackToDisabledProvidersOrInvalidAddressForms() {
        for (url in listOf("https://vrr.de", "https://openservice.vrr.de./", "https://vrs.de", "https://vrsinfo.de",
            "http://[2001:db8::1]/", "https://home.invalid:0", "https://home.invalid:65536", "https://home.invalid/#fragment")) {
            assertFalse(url, HomeAssistantWebhook.isValidWebhookUrl(url))
            assertFalse(url, de.luca.mitfahrt.analytics.OptInAnalytics.isValidEndpoint(url))
        }
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("http://[::1]:8123/"))
        assertTrue(HomeAssistantWebhook.isValidWebhookUrl("https://home.invalid/path"))
    }
}

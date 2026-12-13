package de.luca.mitfahrt.tracking

import de.luca.mitfahrt.data.AppSettings
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import de.luca.mitfahrt.data.IntegrationEndpoint
import java.net.URL
import java.time.Instant

/**
 * Opt-in local Home Assistant webhook (Roadmap 5).
 *
 * Sends exactly `{event, line, timestamp, schemaVersion: 1}` to the user-configured webhook
 * URL — no GPS coordinates, no stop names, no routes, no personal data, and no background
 * location tracking is added for this feature. Disabled by default (`ha_webhook_enabled`),
 * only the events listed in `ha_webhook_events` are sent, and the URL must be HTTPS or a
 * local/LAN address. The URL is never exported by
 * [de.luca.mitfahrt.data.AppSettingsStore.exportSettings] with personal data excluded.
 */
class HomeAssistantWebhook(
    private val enabled: () -> Boolean,
    private val url: () -> String,
    private val events: () -> String,
    private val transport: (url: String, body: ByteArray) -> Unit = { target, body -> postJson(target, body) },
    private val clock: () -> Instant = Instant::now
) {
    fun enabledEvents(): Set<String> = parseEvents(events())

    /** Returns true when a payload was handed to the transport. Never throws. */
    fun send(event: String, line: String): Boolean {
        if (!enabled()) return false
        if (event !in ALLOWED_EVENTS) return false
        if (event !in enabledEvents()) return false
        val target = url().trim()
        if (!isValidWebhookUrl(target)) return false
        val body = buildPayload(event, line, clock()).toByteArray(Charsets.UTF_8)
        // The user may change the URL, event selection or consent while preparing the payload.
        if (target != url().trim() || event !in enabledEvents() || !enabled()) return false
        return runCatching { transport(target, body) }.isSuccess
    }

    companion object {
        const val EVENT_RIDE_STARTED = "ride_started"
        const val EVENT_EXIT_APPROACHING = "exit_approaching"
        const val EVENT_RIDE_ENDED = "ride_ended"
        const val SCHEMA_VERSION = 1

        val ALLOWED_EVENTS: Set<String> = setOf(EVENT_RIDE_STARTED, EVENT_EXIT_APPROACHING, EVENT_RIDE_ENDED)

        fun parseEvents(raw: String): Set<String> = raw.split(',')
            .map { it.trim().lowercase() }
            .filter { it in ALLOWED_EVENTS }
            .toSet()

        /** HTTPS anywhere, or plain HTTP only to localhost/LAN/private addresses. Rejects control chars, spaces and embedded credentials. */
        fun isValidWebhookUrl(raw: String): Boolean = IntegrationEndpoint.valid(raw)

        fun isLocalOrPrivateHost(host: String): Boolean = IntegrationEndpoint.localHost(host)

        /** Builds the exact wire payload. The line label is sanitized (no controls, capped length). */
        fun buildPayload(event: String, line: String, at: Instant): String {
            val cleanLine = line.filter { !it.isISOControl() }.trim().take(64)
            return buildString {
                append('{')
                append("\"event\":").append(jsonString(event)).append(',')
                append("\"line\":").append(jsonString(cleanLine)).append(',')
                append("\"timestamp\":").append(jsonString(at.toString())).append(',')
                append("\"schemaVersion\":").append(SCHEMA_VERSION)
                append('}')
            }
        }

        private fun jsonString(value: String): String = buildString {
            append('"')
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
                }
            }
            append('"')
        }

        private fun postJson(target: String, body: ByteArray) {
            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 5_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(String(body, Charsets.UTF_8)) }
                check(connection.responseCode in 200..299)
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Wires the webhook to the persisted settings. */
    constructor(
        settings: AppSettings,
        transport: (url: String, body: ByteArray) -> Unit = { target, body -> postJson(target, body) },
        clock: () -> Instant = Instant::now
    ) : this(
        enabled = { settings.bool("ha_webhook_enabled", false) },
        url = { settings.string("ha_webhook_url") },
        events = { settings.string("ha_webhook_events") },
        transport = transport,
        clock = clock
    )
}

package de.luca.mitfahrt.analytics

import de.luca.mitfahrt.data.AppSettings
import java.net.URI

/**
 * Opt-in, privacy-first usage/error analytics core (Roadmap 4).
 *
 * Hard guarantees:
 * - While `analytics_opt_in` is false: zero events are recorded, zero bytes are written to
 *   disk and zero network connections are made. The queue simply stays empty.
 * - [revoke] immediately wipes every queued counter and permanently blocks recording and
 *   flushing for this instance, even if the setting is flipped back in the same process.
 * - Strict schema allowlist: only the coarse, predefined, non-personal counters in
 *   [ALLOWED_COUNTERS] with their predefined value buckets are accepted. Coordinates, stop
 *   names/ids, routes, search queries, device ids, credentials and raw payloads are rejected
 *   by construction (there is no API that accepts free-form fields).
 * - Aggregation is purely local; the only network path is the pluggable [transport], which
 *   is invoked exclusively from [flush] when opted in, not revoked, and a valid endpoint
 *   (user-configured self-hosted HTTPS/local address, never a hardcoded third-party service)
 *   is present. Unit tests inject a counting transport to prove 0 network calls.
 */
class OptInAnalytics(
    private val enabled: () -> Boolean,
    private val endpoint: () -> String = { "" },
    private val transport: (url: String, counters: Map<String, Int>) -> Unit = { _, _ -> }
) {
    private val lock = Any()
    private val queue = linkedMapOf<String, Int>()

    @Volatile
    var revoked: Boolean = false
        private set

    fun isOptedIn(): Boolean = !revoked && enabled() && !revoked

    /** Records one coarse counter increment. Returns false (and stores nothing) when rejected. */
    fun record(counter: String, value: String): Boolean {
        if (!isOptedIn()) return false
        if (!isAllowed(counter, value)) return false
        val key = "$counter=$value"
        synchronized(lock) {
            if (revoked) return false
            queue[key] = (queue[key] ?: 0) + 1
        }
        return true
    }

    /** Convenience for the parity counter with a boolean outcome. */
    fun recordParityMatch(match: Boolean): Boolean = record(COUNTER_PARITY, if (match) "match" else "mismatch")

    fun pendingCount(): Int = synchronized(lock) { queue.values.sum() }

    fun pendingSnapshot(): Map<String, Int> = synchronized(lock) { queue.toMap() }

    /**
     * Flushes the locally aggregated counters through [transport].
     * Returns the number of counter increments sent; 0 when opted out, revoked, when there is
     * nothing queued, or when no valid endpoint is configured (counters stay local then).
     */
    fun flush(): Int {
        if (!isOptedIn()) return 0
        val url = endpoint().trim()
        if (!isValidEndpoint(url)) return 0
        return synchronized(lock) {
            if (!isOptedIn() || queue.isEmpty()) return 0
            val snapshot = queue.toMap()
            queue.clear()
            transport(url, snapshot)
            snapshot.values.sum()
        }
    }

    /** Immediately wipes all queued counters and guarantees zero future network connections. */
    fun revoke() {
        synchronized(lock) {
            revoked = true
            queue.clear()
        }
    }

    companion object {
        const val COUNTER_APP_VERSION = "appVersion"
        const val COUNTER_SOURCE_ERROR = "sourceFetchErrorCategory"
        const val COUNTER_LATENCY = "latencyBucket"
        const val COUNTER_PARITY = "phoneWatchParityMatch"

        val ALLOWED_COUNTERS: Set<String> = setOf(
            COUNTER_APP_VERSION, COUNTER_SOURCE_ERROR, COUNTER_LATENCY, COUNTER_PARITY
        )

        /** Predefined coarse buckets per counter. Anything else is rejected. */
        val ALLOWED_VALUES: Map<String, Set<String>> = mapOf(
            COUNTER_SOURCE_ERROR to setOf("timeout", "network", "parse", "http_4xx", "http_5xx", "other"),
            COUNTER_LATENCY to setOf("lt1s", "1to3s", "3to10s", "gt10s"),
            COUNTER_PARITY to setOf("match", "mismatch", "unknown")
        )

        private val VERSION_VALUE = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")

        fun isAllowed(counter: String, value: String): Boolean {
            if (counter !in ALLOWED_COUNTERS) return false
            // Defence in depth: coordinate-like or free-form payloads are never coarse buckets.
            if (value.any { it.isISOControl() } || value.contains('/') || value.contains('@')) return false
            return if (counter == COUNTER_APP_VERSION) VERSION_VALUE.matches(value)
            else value in (ALLOWED_VALUES[counter].orEmpty())
        }

        /** HTTPS anywhere, or plain HTTP only to localhost/LAN/private addresses. No credentials in the URL. */
        fun isValidEndpoint(url: String): Boolean {
            if (url.isBlank() || url.any { it.isISOControl() || it == ' ' }) return false
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (uri.userInfo != null || host.isBlank()) return false
            return when (uri.scheme?.lowercase()) {
                "https" -> true
                "http" -> isLocalOrPrivateHost(host)
                else -> false
            }
        }

        fun isLocalOrPrivateHost(host: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            if (h == "localhost" || h.endsWith(".local")) return true
            val parts = h.split('.')
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                val a = parts[0].toInt(); val b = parts[1].toInt()
                return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
            }
            // A bare intranet hostname (single label) is treated as local; public names need HTTPS.
            return parts.size == 1
        }
    }

    /** Wires the analytics core to the persisted settings. Transport defaults to no network call. */
    constructor(
        settings: AppSettings,
        transport: (url: String, counters: Map<String, Int>) -> Unit = { _, _ -> }
    ) : this(
        enabled = { settings.bool("analytics_opt_in", false) },
        endpoint = { settings.string("analytics_endpoint") },
        transport = transport
    )
}

package de.luca.mitfahrt.shared

import java.time.Instant

/**
 * Remaining travel time calculated on the phone, not an operator forecast and not a countdown.
 * The watch receives no coordinates or vehicle identifier.
 */
data class WatchPositionEstimate(val seconds: Long, val basis: String, val measuredAt: Instant) {
    init {
        require(seconds in 0..10_800)
        require(basis == "bus" || basis == "gps")
    }

    val minutes: Long get() = (seconds + 59) / 60
    val expiresAt: Instant get() = measuredAt.plusSeconds(if (basis == "bus") 90 else 45)

    internal fun encode(): String = "$seconds,$basis,${measuredAt.toEpochMilli()}"

    companion object {
        internal fun decode(raw: String?): WatchPositionEstimate? {
            val parts = raw?.split(',')?.takeIf { it.size == 3 } ?: return null
            val seconds = parts[0].toLongOrNull() ?: return null
            val time = parts[2].toLongOrNull() ?: return null
            return runCatching { WatchPositionEstimate(seconds, parts[1], Instant.ofEpochMilli(time)) }.getOrNull()
        }
    }
}

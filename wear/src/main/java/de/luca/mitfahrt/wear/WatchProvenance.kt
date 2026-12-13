package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * "Woher kommt diese Zeit?" for Wear OS: the same breakdown as on the phone, plus when the
 * last snapshot arrived from the phone (`Vom Handy: HH:mm`).
 */
data class WatchProvenance(
    val plannedAt: Instant?,
    val displayedAt: Instant?,
    val basis: Int,
    val sourceLabel: String,
    val ageSeconds: Long?,
    val badge: Int,
    val phoneSentAt: Instant
) {
    companion object {
        fun from(ride: WatchRide, now: Instant): WatchProvenance {
            val planned = ride.plannedTargetAt()
            val estimate = ride.usablePositionEstimate(now)
            val state = WatchFreshness.state(ride, now)
            val resolved = ride.resolvedTimeState()
            val live = ride.liveTargetAt()?.takeIf {
                state == WatchDataState.LIVE && (resolved == null || resolved == ResolvedTimeState.LIVE ||
                    resolved == ResolvedTimeState.DEMO)
            }
            val displayed = when {
                ride.cancelled -> null
                estimate != null -> now.plusSeconds(estimate.seconds)
                live != null -> live
                state == WatchDataState.EXPIRED -> null
                else -> planned
            }
            val observed = estimate?.measuredAt ?: ride.liveObservedAt ?: ride.fetchedAt
            val age = observed?.let { (now.epochSecond - it.epochSecond).coerceAtLeast(0) }
                ?: ride.dataAgeSeconds.takeIf { it >= 0L }?.let {
                    it + (now.epochSecond - ride.sentAt.epochSecond).coerceAtLeast(0)
                }
            val (basis, badge) = when {
                state == WatchDataState.EXPIRED -> R.string.source_expired to R.string.status_stale
                ride.cancelled -> R.string.source_cancel to R.string.status_cancelled
                displayed == null -> R.string.source_expired to R.string.status_stale
                ride.demo -> R.string.source_demo to R.string.source_demo
                estimate != null -> (if (estimate.basis == "bus") R.string.source_bus else R.string.source_gps) to R.string.source_estimate
                live != null -> R.string.source_live to R.string.nav_live
                ride.liveTargetAt() != null || resolved == ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE ->
                    R.string.source_fallback to R.string.nav_schedule
                else -> R.string.nav_schedule to R.string.nav_schedule
            }
            val source = listOf(ride.source, ride.sourceId).filter(String::isNotBlank).distinct().joinToString(" · ")
            return WatchProvenance(planned.takeUnless { state == WatchDataState.EXPIRED }, displayed, basis, source, age, badge, ride.sentAt)
        }

        fun clock(at: Instant?): String =
            at?.atZone(ZoneId.of("Europe/Berlin"))?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "–"
    }
}

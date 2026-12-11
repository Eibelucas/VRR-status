package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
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
    val basis: String,
    val sourceLabel: String,
    val ageLabel: String,
    val badge: String,
    val phoneSentAt: Instant
) {
    companion object {
        fun from(ride: WatchRide, now: Instant): WatchProvenance {
            val planned = ride.plannedTargetAt()
            val displayed = ride.liveTargetAt() ?: ride.usablePositionEstimate(now)?.let {
                now.plusSeconds(it.seconds)
            } ?: planned
            val observed = ride.liveObservedAt ?: ride.fetchedAt
            val ageSeconds = ride.dataAgeSeconds.takeIf { it >= 0L }
                ?: observed?.let { (now.epochSecond - it.epochSecond).coerceAtLeast(0) }
            val liveFresh = ride.liveTargetAt() != null && observed != null &&
                now.epochSecond - observed.epochSecond in -30..120
            val basis = when {
                ride.demo -> "Beispieldaten"
                ride.cancelled -> "Ausfall von der Quelle gemeldet"
                ride.usablePositionEstimate(now) != null && ride.liveTargetAt() == null -> "Aus der Busposition berechnet"
                liveFresh -> "Betreiberprognose (Live)"
                ride.liveTargetAt() != null -> "Prognose, aber nicht mehr frisch"
                else -> "Fahrplan"
            }
            val badge = when {
                ride.cancelled -> "Ausfall"
                liveFresh -> "Live"
                ride.liveTargetAt() != null && !liveFresh && displayed != planned -> "Veraltet"
                displayed != null && planned != null && displayed != planned -> "Geschätzt"
                else -> "Fahrplan"
            }
            val sourceBits = listOfNotNull(
                ride.source.takeIf { it.isNotBlank() },
                ride.sourceId.takeIf { it.isNotBlank() }
            ).distinct()
            return WatchProvenance(
                plannedAt = planned,
                displayedAt = displayed,
                basis = basis,
                sourceLabel = sourceBits.joinToString(" · ").ifBlank { "Datenquelle" },
                ageLabel = when {
                    ageSeconds == null -> "keine Live-Beobachtung"
                    ageSeconds < 5 -> "gerade eben"
                    ageSeconds < 60 -> "vor $ageSeconds s"
                    else -> "vor ${ageSeconds / 60} Min"
                },
                badge = badge,
                phoneSentAt = ride.sentAt
            )
        }

        fun clock(at: Instant?): String =
            at?.atZone(ZoneId.of("Europe/Berlin"))?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "–"
    }
}

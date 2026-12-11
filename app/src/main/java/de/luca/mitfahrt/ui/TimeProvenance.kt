package de.luca.mitfahrt.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.luca.mitfahrt.data.Departure
import de.luca.mitfahrt.data.boardingTime
import de.luca.mitfahrt.data.liveBoardingTime
import de.luca.mitfahrt.data.liveEstimate
import de.luca.mitfahrt.data.Ride
import de.luca.mitfahrt.data.clockTime
import de.luca.mitfahrt.data.shortName
import java.time.Instant

/**
 * "Woher kommt diese Zeit?" — a plain breakdown of one displayed time:
 * planned time, what is actually shown, on which basis, from which source,
 * how old that observation is, and whether it is still valid.
 */
data class TimeProvenance(
    val planned: Instant?,
    val displayed: Instant?,
    /** Human basis, e.g. "Betreiberprognose (Live)", "Fahrplan", "Aus der Busposition berechnet". */
    val basis: String,
    val sourceName: String,
    val sourceId: String,
    val observedAt: Instant?,
    val cancelled: Boolean = false,
    /** Optional phone-arrival stamp for Wear OS ("Vom Handy: HH:mm"). */
    val phoneArrivedAt: Instant? = null
) {
    /** Short badge shown next to the time: Live / Geschätzt / Fahrplan / Veraltet / Ausfall. */
    fun badge(now: Instant): String = when {
        cancelled -> "Ausfall"
        isLive(now) -> "Live"
        observedAt != null && displayed != null && planned != null && displayed != planned && !isFresh(now) -> "Veraltet"
        displayed != null && planned != null && displayed != planned -> "Geschätzt"
        else -> "Fahrplan"
    }

    fun isLive(now: Instant): Boolean =
        !cancelled && observedAt != null && displayed != null &&
            now.epochSecond - observedAt.epochSecond in -30..120

    fun isFresh(now: Instant): Boolean = isLive(now)

    fun ageSeconds(now: Instant): Long? =
        observedAt?.let { (now.epochSecond - it.epochSecond).coerceAtLeast(0) }

    fun validityLabel(now: Instant): String = when {
        cancelled -> "Diese Fahrt fällt laut Quelle aus."
        isLive(now) -> "Gültig: frische Live-Daten (unter 2 Minuten alt)."
        observedAt != null -> "Nicht mehr live: die Beobachtung ist älter als 2 Minuten; angezeigt wird der Fahrplan."
        else -> "Fahrplanzeit — keine Live-Beobachtung vorhanden."
    }

    companion object {
        fun fromDeparture(departure: Departure, now: Instant): TimeProvenance {
            val live = departure.liveEstimate(now)
            val basis = when {
                departure.cancelled -> "Ausfall von der Quelle gemeldet"
                live != null -> "Betreiberprognose (Live)"
                departure.estimated != null -> "Prognose, aber nicht mehr frisch"
                else -> "Fahrplan"
            }
            val sourceName = departure.operator.ifBlank { "Datenquelle" }
            return TimeProvenance(
                planned = departure.planned,
                displayed = live ?: departure.effective,
                basis = basis,
                sourceName = sourceName,
                sourceId = departure.lineId.ifBlank { departure.tripCode },
                observedAt = departure.observedAt,
                cancelled = departure.cancelled
            )
        }

        fun fromRide(ride: Ride, now: Instant, calculatedBasis: String? = null): TimeProvenance {
            val boarding = ride.boardingTime()
            val live = ride.liveBoardingTime(now)
            val basis = calculatedBasis ?: when {
                ride.demo -> "Beispieldaten"
                ride.departure.cancelled -> "Ausfall von der Quelle gemeldet"
                live != null -> "Betreiberprognose (Live)"
                boarding.live -> "Prognose, aber nicht mehr frisch"
                else -> "Fahrplan"
            }
            return TimeProvenance(
                planned = (if (boarding.isArrival) ride.stops.getOrNull(ride.boardingIndex)?.arrival
                    else ride.stops.getOrNull(ride.boardingIndex)?.departure) ?: ride.departure.planned,
                displayed = live?.at ?: boarding.at,
                basis = basis,
                sourceName = ride.departure.operator.ifBlank { "Datenquelle" },
                sourceId = ride.departure.lineId,
                observedAt = boarding.observedAt,
                cancelled = ride.departure.cancelled
            )
        }

        fun ageLabel(ageSeconds: Long?): String = when {
            ageSeconds == null -> "keine Live-Beobachtung"
            ageSeconds < 5 -> "gerade eben"
            ageSeconds < 60 -> "vor $ageSeconds s"
            else -> "vor ${ageSeconds / 60} Min"
        }
    }
}

/** Tappable time/source chip opening the provenance sheet (phone). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProvenanceBadge(provenance: TimeProvenance, now: Instant, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val badge = provenance.badge(now)
    Text(
        badge,
        style = MaterialTheme.typography.labelSmall,
        color = if (badge == "Ausfall" || badge == "Veraltet") Amber else Lime,
        modifier = modifier.heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Woher kommt diese Zeit?") { open = true }
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .semantics {
                contentDescription = "Zeitquelle: $badge. Antippen für Details."
                stateDescription = badge
            }
    )
    if (open) TimeProvenanceSheet(provenance, now) { open = false }
}

/** Bottom sheet (phone) explaining one displayed time in plain words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeProvenanceSheet(provenance: TimeProvenance, now: Instant, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {
        ProvenanceBody(provenance, now, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(16.dp)) { Text("Schließen") }
    }
}

/** Compact dialog variant (also used where a sheet would be too heavy). */
@Composable
internal fun TimeProvenanceDialog(provenance: TimeProvenance, now: Instant, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Woher kommt diese Zeit?") },
        text = { ProvenanceBody(provenance, now, Modifier.verticalScroll(rememberScrollState()), showHeading = false) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } }
    )
}

@Composable
private fun ProvenanceBody(provenance: TimeProvenance, now: Instant, modifier: Modifier = Modifier, showHeading: Boolean = true) {
    val age = provenance.ageSeconds(now)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showHeading) Text("Woher kommt diese Zeit?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        ProvenanceRow("Geplante Zeit (Fahrplan)", clockTime(provenance.planned))
        ProvenanceRow("Angezeigte Zeit", clockTime(provenance.displayed))
        ProvenanceRow("Basis", provenance.basis)
        ProvenanceRow("Datenquelle", listOf(provenance.sourceName, provenance.sourceId).filter { it.isNotBlank() }.distinct().joinToString(" · "))
        ProvenanceRow(
            "Datenalter",
            provenance.observedAt?.let { "${clockTime(it)} Uhr · ${TimeProvenance.ageLabel(age)}" } ?: "Keine Live-Beobachtung"
        )
        ProvenanceRow("Gültigkeit", provenance.validityLabel(now))
        if (provenance.badge(now) == "Ausfall") {
            Text("Ausfall — bitte eine andere Fahrt wählen.", color = Amber, fontWeight = FontWeight.SemiBold)
        }
        provenance.phoneArrivedAt?.let { arrived ->
            ProvenanceRow("Zuletzt vom Handy erhalten", "Vom Handy: ${clockTime(arrived)} Uhr")
        }
    }
}

@Composable
private fun ProvenanceRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, color = Soft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Convenience for departure rows: builds provenance from a [Departure] without a badge composable. */
@Composable
internal fun rememberDepartureProvenance(departure: Departure, now: Instant): TimeProvenance =
    remember(departure.key, departure.observedAt, departure.estimated) {
        TimeProvenance.fromDeparture(departure, now)
    }

/** Short stop/direction context used in provenance tests and previews (no personal data). */
internal fun provenanceSummary(provenance: TimeProvenance): String =
    "${provenance.basis} · ${provenance.sourceName}"

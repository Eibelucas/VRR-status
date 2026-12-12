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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import de.luca.mitfahrt.R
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
    val phoneArrivedAt: Instant? = null,
    val estimated: Boolean = false,
    val stale: Boolean = false
) {
    /** Short badge shown next to the time: Live / Geschätzt / Fahrplan / Veraltet / Ausfall. */
    fun badge(now: Instant): String = when {
        cancelled -> "Ausfall"
        estimated -> "Geschätzt"
        stale -> "Veraltet"
        isLive(now) -> "Live"
        observedAt != null && displayed != null && planned != null && displayed != planned && !isFresh(now) -> "Veraltet"
        displayed != null && planned != null && displayed != planned -> "Geschätzt"
        else -> "Fahrplan"
    }

    fun isLive(now: Instant): Boolean =
        !estimated && !stale && !cancelled && observedAt != null && displayed != null &&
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
                displayed = live ?: departure.planned,
                basis = basis,
                sourceName = sourceName,
                sourceId = departure.lineId.ifBlank { departure.tripCode },
                observedAt = departure.observedAt.takeIf { departure.estimated != null },
                stale = departure.estimated != null && live == null,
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
    val status = provenance.badge(now)
    val badge = when (status) {
        "Ausfall" -> stringResource(R.string.status_cancelled)
        "Veraltet" -> stringResource(R.string.status_stale)
        "Geschätzt" -> stringResource(R.string.time_estimated)
        "Live" -> stringResource(R.string.nav_live)
        else -> stringResource(R.string.nav_schedule)
    }
    val description = stringResource(R.string.time_source_hint, badge)
    Text(
        badge,
        style = MaterialTheme.typography.labelSmall,
        color = if (status == "Ausfall" || status == "Veraltet") Amber else Lime,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.time_source_title)) { open = true }
            .wrapContentHeight().padding(horizontal = 4.dp, vertical = 6.dp)
            .semantics {
                contentDescription = description
                stateDescription = badge
            }
    )
    if (open && reduceMotion) TimeProvenanceDialog(provenance, now) { open = false }
    else if (open) TimeProvenanceSheet(provenance, now) { open = false }
}

/** Bottom sheet (phone) explaining one displayed time in plain words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeProvenanceSheet(provenance: TimeProvenance, now: Instant, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {
        ProvenanceBody(provenance, now, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(16.dp)) { Text(stringResource(R.string.mitfahrt_close_sheet)) }
    }
}

/** Compact dialog variant (also used where a sheet would be too heavy). */
@Composable
internal fun TimeProvenanceDialog(provenance: TimeProvenance, now: Instant, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.time_source_title), modifier = Modifier.semantics { heading() }) },
        text = { ProvenanceBody(provenance, now, Modifier.verticalScroll(rememberScrollState()), showHeading = false) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.mitfahrt_close_sheet)) } }
    )
}

@Composable
private fun ProvenanceBody(provenance: TimeProvenance, now: Instant, modifier: Modifier = Modifier, showHeading: Boolean = true) {
    val age = provenance.ageSeconds(now)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showHeading) Text(stringResource(R.string.time_source_title), modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        ProvenanceRow(stringResource(R.string.time_planned), clockTime(provenance.planned))
        ProvenanceRow(stringResource(R.string.time_displayed), clockTime(provenance.displayed))
        val basis = when {
            provenance.cancelled -> stringResource(R.string.status_cancelled)
            provenance.estimated -> stringResource(R.string.time_position)
            provenance.stale -> stringResource(R.string.time_old)
            provenance.isLive(now) -> stringResource(R.string.time_live)
            provenance.basis == "Fahrplan" -> stringResource(R.string.nav_schedule)
            else -> provenance.basis
        }
        ProvenanceRow(stringResource(R.string.time_basis), basis)
        val provider = listOf(provenance.sourceName, provenance.sourceId).filter { it.isNotBlank() }.distinct()
        ProvenanceRow(stringResource(R.string.time_provider), provider.joinToString(" · ").ifEmpty { "–" })
        val ageText = when {
            age == null -> stringResource(R.string.time_none)
            age < 5 -> stringResource(R.string.time_recent)
            age < 60 -> stringResource(R.string.time_seconds, age)
            else -> stringResource(R.string.time_minutes, age / 60)
        }
        ProvenanceRow(stringResource(R.string.time_age), listOfNotNull(provenance.observedAt?.let { clockTime(it) }, ageText).joinToString(" · "))
        ProvenanceRow(stringResource(R.string.time_valid), stringResource(when {
            provenance.cancelled -> R.string.time_cancel
            provenance.estimated -> R.string.time_estimated
            provenance.isLive(now) -> R.string.time_fresh
            provenance.stale || provenance.observedAt != null -> R.string.time_fallback
            else -> R.string.time_static
        }))
        if (provenance.cancelled) Text(stringResource(R.string.time_another), color = Amber, fontWeight = FontWeight.SemiBold)
        provenance.phoneArrivedAt?.let { arrived ->
            ProvenanceRow(stringResource(R.string.time_phone), stringResource(R.string.time_phone_value, clockTime(arrived)))
        }
    }
}

@Composable
private fun ProvenanceRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, color = Soft, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Convenience for departure rows: builds provenance from a [Departure] without a badge composable. */
@Composable
internal fun rememberDepartureProvenance(departure: Departure, now: Instant): TimeProvenance =
    remember(departure, departure.liveEstimate(now)) {
        TimeProvenance.fromDeparture(departure, now)
    }

/** Short stop/direction context used in provenance tests and previews (no personal data). */
internal fun provenanceSummary(provenance: TimeProvenance): String =
    "${provenance.basis} · ${provenance.sourceName}"

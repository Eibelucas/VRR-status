package de.luca.mitfahrt.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.luca.mitfahrt.RideViewModel
import de.luca.mitfahrt.data.gtfs.GtfsModeStatus
import de.luca.mitfahrt.data.regionProfile
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import java.time.Instant
import java.time.format.DateTimeFormatter

private val gtfsScreenDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** Operator-independent local GTFS timetable import via Android's document picker (no uploads). */
@Composable
internal fun LocalGtfsScreen(vm: RideViewModel) {
    val metadata by vm.localGtfs.collectAsStateWithLifecycle()
    val busy by vm.gtfsImportBusy.collectAsStateWithLifecycle()
    val message by vm.gtfsImportMessage.collectAsStateWithLifecycle()
    val preview by vm.gtfsImportPreview.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val activeProfile = settings.regionProfile()
    val localMode = activeProfile.id == BuiltInRegionProfiles.LOCAL_ONLY.id
    val now = Instant.now()
    val modeStatus = GtfsModeStatus.resolve(localMode, metadata, now)
    var showRemoveConfirm by remember { mutableStateOf(false) }

    val openGtfsZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importGtfs)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Eigene Fahrpläne im GTFS-Format (ZIP) direkt vom Gerät einlesen. Es findet kein Upload und kein automatisches Nachladen statt.",
            fontSize = 15.sp,
            lineHeight = 21.sp
        )

        Button(
            onClick = {
                openGtfsZip.launch(
                    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
            },
            enabled = !busy,
            shape = ControlShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) {
            Text("GTFS-ZIP auswählen")
        }

        AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Aktiver Modus: ${activeProfile.displayName}", fontWeight = FontWeight.SemiBold)
                val statusText = when (modeStatus) {
                    GtfsModeStatus.ONLINE_WITHOUT_IMPORT -> "Noch kein eigener Fahrplan importiert."
                    GtfsModeStatus.STORED_IN_OTHER_MODE -> "Datei gespeichert, aber in diesem Modus nicht als Abfahrtsquelle aktiv."
                    GtfsModeStatus.LOCAL_WITHOUT_IMPORT -> "Lokaler Modus aktiv. Importiere eine Datei, um eigene Planzeiten zu nutzen."
                    GtfsModeStatus.LOCAL_UPCOMING -> "Lokaler Modus aktiv. Die importierte Datei gilt noch nicht."
                    GtfsModeStatus.LOCAL_EXPIRED -> "Lokaler Modus aktiv. Die importierte Datei ist abgelaufen."
                    GtfsModeStatus.LOCAL_CURRENT -> "Importierter Fahrplan aktiv. Die Abfahrtsliste zeigt Planzeiten ohne Live-Daten."
                }
                val inactiveFeed = modeStatus in setOf(
                    GtfsModeStatus.LOCAL_UPCOMING, GtfsModeStatus.LOCAL_EXPIRED
                )
                Text(statusText, color = if (inactiveFeed) Amber else Soft, fontSize = 13.sp, lineHeight = 18.sp)
                if (!localMode) {
                    OutlinedButton(
                        onClick = vm::switchToLocalMode,
                        enabled = !busy,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("In „Nur lokaler Fahrplan“ wechseln")
                    }
                }
            }
        }

        if (busy) {
            AppLinearProgressIndicator(Modifier.fillMaxWidth())
        }

        message?.let { text ->
            Text(text, fontSize = 14.sp, lineHeight = 20.sp)
        }

        preview?.let { candidate ->
            val feed = candidate.metadata
            val replacesUsableSchedule = candidate.wouldReplaceUsableSchedule(metadata, now)
            val dateRange = "${gtfsScreenDateFormatter.format(feed.validFrom)} – ${gtfsScreenDateFormatter.format(feed.validTo)}"
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Vorschau", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text("Datei: ${feed.fileName}", color = Soft, fontSize = 13.sp)
                    Text("Betreiber: ${feed.agencyName.ifBlank { "Nicht angegeben" }}", fontSize = 14.sp)
                    if (feed.publisherName.isNotBlank() && feed.publisherName != feed.agencyName) {
                        Text("Quelle: ${feed.publisherName}", color = Soft, fontSize = 13.sp)
                    }
                    val expired = feed.isExpired(now)
                    val future = feed.isNotYetValid(now)
                    Text("Gültig: $dateRange", color = if (expired || future) Amber else Lime, fontSize = 13.sp)
                    if (expired || future) {
                        Text(
                            if (expired) "Abgelaufen. Zeigt aktuell keine Abfahrten."
                            else "Zeigt erst ab ${gtfsScreenDateFormatter.format(feed.validFrom)} Abfahrten.",
                            color = Amber,
                            fontSize = 13.sp
                        )
                    }
                    Text("${feed.routeCount} Linien · ${feed.stopCount} Haltestellen · ${feed.tripCount} Fahrten", fontSize = 13.sp)
                    Text(
                        "${feed.onDemandCount} Abfahrten mit Anmeldung / Rufbus · ${feed.noPickupCount} ohne Einstieg",
                        color = if (feed.onDemandCount > 0) Amber else Soft, fontSize = 13.sp
                    )
                    if (candidate.routeExamples.isNotEmpty()) {
                        Text("Linienbeispiele: ${candidate.routeExamples.joinToString(", ")}", color = Soft, fontSize = 13.sp)
                    }
                    if (candidate.stopExamples.isNotEmpty()) {
                        Text("Haltestellenbeispiele: ${candidate.stopExamples.joinToString(", ")}", color = Soft, fontSize = 13.sp)
                    }
                    if (feed.licenseInfo.isNotBlank()) Text("Lizenz / Hinweis: ${feed.licenseInfo}", color = Soft, fontSize = 12.sp)
                    Text(if (metadata != null) "Der bisherige Fahrplan bleibt bis zur Bestätigung aktiv." else "Noch nicht übernommen.",
                        color = Soft, fontSize = 13.sp)
                    if (replacesUsableSchedule) {
                        Text(
                            "Wenn du jetzt ersetzt, sind die bisherigen Abfahrten im lokalen Fahrplan nicht mehr verfügbar.",
                            color = Amber,
                            fontSize = 13.sp
                        )
                    }
                    Button(onClick = vm::confirmGtfsImport, enabled = !busy, shape = ControlShape, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when {
                                replacesUsableSchedule -> "Trotzdem ersetzen"
                                metadata != null -> "Fahrplan ersetzen"
                                else -> "Fahrplan übernehmen"
                            }
                        )
                    }
                    OutlinedButton(onClick = vm::discardGtfsPreview, enabled = !busy, shape = ControlShape, modifier = Modifier.fillMaxWidth()) {
                        Text("Abbrechen")
                    }
                }
            }
        }

        metadata?.let { feed ->
            val expired = feed.isExpired(now)
            val notYetValid = feed.isNotYetValid(now)
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(feed.sourceDisplayName, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("Datei: ${feed.fileName}", color = Soft, fontSize = 13.sp)
                    if (feed.feedVersion.isNotBlank()) {
                        Text("Version: ${feed.feedVersion}", color = Soft, fontSize = 13.sp)
                    }
                    Text(
                        "Gültigkeit: ${gtfsScreenDateFormatter.format(feed.validFrom)} – ${gtfsScreenDateFormatter.format(feed.validTo)}",
                        color = if (expired || notYetValid) Amber else Lime,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (expired) {
                        Text(
                            "Dieser Fahrplan ist abgelaufen und liefert keine aktuellen Abfahrten mehr.",
                            color = Amber,
                            fontSize = 13.sp
                        )
                    } else if (notYetValid) {
                        Text(
                            "Dieser Fahrplan ist erst ab ${gtfsScreenDateFormatter.format(feed.validFrom)} gültig.",
                            color = Amber,
                            fontSize = 13.sp
                        )
                    }
                    Text(
                        "${feed.stopCount} Haltestellen · ${feed.routeCount} Linien · ${feed.tripCount} Fahrten",
                        color = Soft,
                        fontSize = 13.sp
                    )
                    Text(
                        "${feed.onDemandCount} Abfahrten mit Anmeldung / Rufbus · ${feed.noPickupCount} ohne Einstieg",
                        color = if (feed.onDemandCount > 0) Amber else Soft,
                        fontSize = 13.sp
                    )
                    if (feed.licenseInfo.isNotBlank()) {
                        Text("Lizenz / Hinweis: ${feed.licenseInfo}", color = Soft, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showRemoveConfirm = true },
                        enabled = !busy,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Importierten Fahrplan entfernen")
                    }
                }
            }
        }

        Text(
            "Begrenzt auf 50 MB ZIP / 200 MB entpackt. Ein vorhandener Fahrplan wird erst ersetzt, wenn du den geprüften Fahrplan in der Vorschau bestätigst. Im Modus „Nur lokaler Fahrplan“ fragt die App für die Abfahrtsliste keine Live-Daten ab.",
            color = Soft,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text("Importierten Fahrplan entfernen?") },
            text = {
                Text("Der lokal importierte Fahrplan wird gelöscht. Abfahrten im lokalen Modus sind danach nicht mehr verfügbar, bis ein neuer Fahrplan importiert wird.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveConfirm = false
                        vm.clearLocalGtfs()
                    },
                    enabled = !busy
                ) { Text("Entfernen") }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) { Text("Abbrechen") }
            }
        )
    }
}

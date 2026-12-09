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
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.luca.mitfahrt.RideViewModel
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
    val settings by vm.settings.collectAsStateWithLifecycle()
    val activeRegionId = settings.regionProfile().id
    val now = Instant.now()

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
            Text("GTFS-ZIP auswählen & importieren")
        }

        if (activeRegionId != BuiltInRegionProfiles.LOCAL_ONLY.id) {
            OutlinedButton(
                onClick = vm::switchToLocalMode,
                enabled = !busy,
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("In „Nur lokaler Fahrplan“ wechseln")
            }
        }

        if (busy) {
            AppLinearProgressIndicator(Modifier.fillMaxWidth())
        }

        message?.let { text ->
            Text(text, fontSize = 14.sp, lineHeight = 20.sp)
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
                    if (feed.licenseInfo.isNotBlank()) {
                        Text("Lizenz / Hinweis: ${feed.licenseInfo}", color = Soft, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = vm::clearLocalGtfs,
                        enabled = !busy,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                    ) {
                        Text("Importierten Fahrplan entfernen")
                    }
                }
            }
        }

        Text(
            "Begrenzt auf 50 MB ZIP / 200 MB entpackt. Vorhandene Fahrpläne werden erst ersetzt, wenn die neue GTFS-ZIP vollständig geprüft und indiziert wurde. Im Modus „Nur lokaler Fahrplan“ erfolgen keinerlei Netzabfragen.",
            color = Soft,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }
}

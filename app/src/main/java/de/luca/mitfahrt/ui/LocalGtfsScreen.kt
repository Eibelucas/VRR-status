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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import de.luca.mitfahrt.data.gtfs.GtfsImportMessage
import de.luca.mitfahrt.data.gtfs.GtfsIssue
import de.luca.mitfahrt.data.gtfs.localizedName
import androidx.compose.ui.res.pluralStringResource
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.gtfs.GtfsImportPreview
import de.luca.mitfahrt.data.gtfs.GtfsFeedMetadata
import de.luca.mitfahrt.RideViewModel
import de.luca.mitfahrt.data.gtfs.GtfsModeStatus
import de.luca.mitfahrt.data.regionProfile
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.RegionProfile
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
            stringResource(R.string.gtfs_intro),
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
            Text(stringResource(R.string.gtfs_select))
        }

        AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gtfs_mode, activeProfile.uiName()), fontWeight = FontWeight.SemiBold)
                val statusText = when (modeStatus) {
                    GtfsModeStatus.ONLINE_WITHOUT_IMPORT -> stringResource(R.string.gtfs_no_import)
                    GtfsModeStatus.STORED_IN_OTHER_MODE -> stringResource(R.string.gtfs_inactive)
                    GtfsModeStatus.LOCAL_WITHOUT_IMPORT -> stringResource(R.string.gtfs_import_please)
                    GtfsModeStatus.LOCAL_UPCOMING -> stringResource(R.string.gtfs_future)
                    GtfsModeStatus.LOCAL_EXPIRED -> stringResource(R.string.gtfs_old)
                    GtfsModeStatus.LOCAL_CURRENT -> stringResource(R.string.gtfs_active)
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
                        Text(stringResource(R.string.gtfs_local))
                    }
                }
            }
        }

        if (busy) {
            AppLinearProgressIndicator(Modifier.fillMaxWidth())
        }

        message?.let {
            Text(it.uiText(now), fontSize = 14.sp, lineHeight = 20.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }

        preview?.let { candidate ->
            GtfsPreviewCard(candidate, metadata, now, busy, vm::confirmGtfsImport, vm::discardGtfsPreview)
        }

        metadata?.let { feed ->
            val expired = feed.isExpired(now)
            val notYetValid = feed.isNotYetValid(now)
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(feed.uiName(), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(stringResource(R.string.gtfs_file, feed.fileName), color = Soft, fontSize = 13.sp)
                    if (feed.feedVersion.isNotBlank()) {
                        Text(stringResource(R.string.gtfs_version, feed.feedVersion), color = Soft, fontSize = 13.sp)
                    }
                    Text(
                        stringResource(R.string.gtfs_valid, gtfsScreenDateFormatter.format(feed.validFrom) + " – " + gtfsScreenDateFormatter.format(feed.validTo)),
                        color = if (expired || notYetValid) Amber else Lime,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (expired) {
                        Text(
                            stringResource(R.string.gtfs_expired),
                            color = Amber,
                            fontSize = 13.sp
                        )
                    } else if (notYetValid) {
                        Text(
                            stringResource(R.string.gtfs_future_date, gtfsScreenDateFormatter.format(feed.validFrom)),
                            color = Amber,
                            fontSize = 13.sp
                        )
                    }
                    Text(
                        stringResource(R.string.gtfs_count, feed.routeCount, feed.stopCount, feed.tripCount),
                        color = Soft,
                        fontSize = 13.sp
                    )
                    Text(
                        stringResource(R.string.gtfs_pickup, feed.onDemandCount, feed.noPickupCount),
                        color = if (feed.onDemandCount > 0) Amber else Soft,
                        fontSize = 13.sp
                    )
                    if (feed.licenseInfo.isNotBlank()) {
                        Text(stringResource(R.string.gtfs_license, feed.licenseInfo), color = Soft, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showRemoveConfirm = true },
                        enabled = !busy,
                        shape = ControlShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.gtfs_uninstall))
                    }
                }
            }
        }

        Text(
            stringResource(R.string.gtfs_limits),
            color = Soft,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text(stringResource(R.string.gtfs_remove)) },
            text = {
                Text(stringResource(R.string.gtfs_remove_hint))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveConfirm = false
                        vm.clearLocalGtfs()
                    },
                    enabled = !busy
                ) { Text(stringResource(R.string.gtfs_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) { Text(stringResource(R.string.gtfs_cancel)) }
            }
        )
    }
}

@Composable
internal fun GtfsPreviewCard(
    candidate: GtfsImportPreview,
    metadata: GtfsFeedMetadata?,
    now: Instant,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val feed = candidate.metadata
    val replacesUsableSchedule = candidate.wouldReplaceUsableSchedule(metadata, now)
    val dateRange = "${gtfsScreenDateFormatter.format(feed.validFrom)} – ${gtfsScreenDateFormatter.format(feed.validTo)}"
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.gtfs_preview), modifier = Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(stringResource(R.string.gtfs_file, feed.fileName), color = Soft, fontSize = 13.sp)
            Text(stringResource(R.string.gtfs_operator, feed.agencyName.ifBlank { stringResource(R.string.gtfs_missing) }), fontSize = 14.sp)
            if (feed.publisherName.isNotBlank() && feed.publisherName != feed.agencyName) {
                Text(stringResource(R.string.gtfs_publisher, feed.publisherName), color = Soft, fontSize = 13.sp)
            }
            val expired = feed.isExpired(now)
            val future = feed.isNotYetValid(now)
            Text(stringResource(R.string.gtfs_valid, dateRange), color = if (expired || future) Amber else Lime, fontSize = 13.sp)
            if (expired || future) {
                Text(
                    if (expired) stringResource(R.string.gtfs_expired)
                    else stringResource(R.string.gtfs_future_date, gtfsScreenDateFormatter.format(feed.validFrom)),
                    color = Amber,
                    fontSize = 13.sp
                )
            }
            Text(stringResource(R.string.gtfs_count, feed.routeCount, feed.stopCount, feed.tripCount), fontSize = 13.sp)
            Text(
                stringResource(R.string.gtfs_pickup, feed.onDemandCount, feed.noPickupCount),
                color = if (feed.onDemandCount > 0) Amber else Soft, fontSize = 13.sp
            )
            if (candidate.routeExamples.isNotEmpty()) {
                Text(stringResource(R.string.gtfs_lines, candidate.routeExamples.joinToString(", ")), color = Soft, fontSize = 13.sp)
            }
            if (candidate.stopExamples.isNotEmpty()) {
                Text(stringResource(R.string.gtfs_stops, candidate.stopExamples.joinToString(", ")), color = Soft, fontSize = 13.sp)
            }
            if (feed.licenseInfo.isNotBlank()) Text(stringResource(R.string.gtfs_license, feed.licenseInfo), color = Soft, fontSize = 12.sp)
            Text(if (metadata != null) stringResource(R.string.gtfs_keep) else stringResource(R.string.gtfs_pending),
                color = Soft, fontSize = 13.sp)
            if (replacesUsableSchedule) {
                Text(
                    stringResource(R.string.gtfs_warn),
                    color = Amber,
                    fontSize = 13.sp
                )
            }
            Button(onClick = onConfirm, enabled = !busy, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(
                    when {
                        replacesUsableSchedule -> stringResource(R.string.gtfs_anyway)
                        metadata != null -> stringResource(R.string.gtfs_replace)
                        else -> stringResource(R.string.gtfs_apply)
                    }
                )
            }
            OutlinedButton(onClick = onCancel, enabled = !busy, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.gtfs_cancel))
            }
        }
    }
}

@Composable
internal fun RegionProfile.uiName(): String = when (id) {
    BuiltInRegionProfiles.LOCAL_ONLY.id -> stringResource(R.string.search_local)
    BuiltInRegionProfiles.KOELN.id -> stringResource(R.string.search_area_offline, cityLabel)
    else -> displayName
}

@Composable
internal fun GtfsFeedMetadata.uiName(): String = localizedName(LocalResources.current)

@Composable
private fun GtfsImportMessage.uiText(now: Instant): String = when (this) {
    is GtfsImportMessage.Imported -> {
        val date = gtfsScreenDateFormatter
        listOfNotNull(
            stringResource(R.string.gtfs_imported, feed.uiName()),
            stringResource(R.string.gtfs_count, feed.routeCount, feed.stopCount, feed.tripCount),
            stringResource(R.string.gtfs_valid, date.format(feed.validFrom) + " – " + date.format(feed.validTo)),
            when {
                feed.isExpired(now) -> stringResource(R.string.gtfs_expired)
                feed.isNotYetValid(now) -> stringResource(R.string.gtfs_future_date, date.format(feed.validFrom))
                else -> null
            }
        ).joinToString("\n")
    }
    GtfsImportMessage.Removed -> stringResource(R.string.gtfs_removed)
    is GtfsImportMessage.Failure -> {
        val args = details.map { arg ->
            if (arg is String) arg.take(160).filterNot { it.isISOControl() } else arg
        }.toTypedArray()
        val reason = if (issue.limitText != 0) {
            val limit = args.single() as Int
            pluralStringResource(issue.limitText, limit, limit)
        } else stringResource(issue.text, *args)
        if (issue == GtfsIssue.CLEAR_FAILED) reason else stringResource(R.string.gtfs_unchanged, reason)
    }
}

@Composable
internal fun LocalTimetableSummary(feed: GtfsFeedMetadata?, now: Instant, onManage: () -> Unit) {
    val expired = feed?.isExpired(now) == true
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(feed?.uiName() ?: stringResource(R.string.search_local), fontWeight = FontWeight.SemiBold)
            val date = gtfsScreenDateFormatter
            Text(when {
                feed == null -> stringResource(R.string.search_missing)
                expired -> stringResource(R.string.search_expired, date.format(feed.validTo))
                feed.isNotYetValid(now) -> stringResource(R.string.gtfs_future_date, date.format(feed.validFrom))
                else -> pluralStringResource(R.plurals.search_feed_stops, feed.stopCount, feed.stopCount,
                    date.format(feed.validFrom), date.format(feed.validTo))
            }, color = if (expired) Amber else Soft, fontSize = 13.sp, lineHeight = 18.sp)
            OutlinedButton(onClick = onManage, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(if (feed == null) R.string.search_import else R.string.search_manage))
            }
        }
    }
}

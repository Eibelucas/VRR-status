package de.luca.mitfahrt.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalResources
import de.luca.mitfahrt.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.luca.mitfahrt.data.*
import java.time.Instant

/**
 * State of an accompanied journey with several legs. The next leg starts only by the explicit
 * button; the transfer is judged only with live data on both sides.
 */
@Composable
fun CompanionCard(companion: JourneyCompanion, phase: CompanionPhase, tracked: Ride?, next: Ride?, now: Instant, busy: Boolean,
    onContinue: () -> Unit, onResume: () -> Unit, onAlternatives: () -> Unit, onEnd: () -> Unit) {
    val res = LocalResources.current
    val enabled = LocalAppSettings.current.vrrEnabled()
    if (!enabled) return
    val nextLeg = companion.nextLeg
    val status = JourneyCompanions.nextStatus(companion, next, now, enabled)
    val transfer = JourneyCompanions.transfer(companion, tracked, next, now)
    val nextCancelled = status?.cancelled == true
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Route, null, tint = Lime, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(when (phase) {
                    CompanionPhase.TRACKING -> res.getString(R.string.leg_step, companion.position, companion.count)
                    CompanionPhase.TRANSFER -> res.getString(R.string.leg_transfer)
                    CompanionPhase.FINISHED -> res.getString(R.string.leg_done)
                    CompanionPhase.DETACHED -> res.getString(R.string.leg_pause)
                }, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f).semantics { heading() })
            }
            Text(res.getString(R.string.leg_destination, shortName(companion.destinationName)), color = Soft, fontSize = 13.sp)
            when (phase) {
                CompanionPhase.TRACKING -> {
                    Text(listOfNotNull(res.getString(R.string.leg_exit, shortName(companion.leg.destination.name)),
                        PlatformHubHelper.formatPlatform(companion.leg.destination.platform)?.let(res::platformText)
                    ).joinToString(" · "), fontSize = 15.sp)
                    if (nextLeg == null && companion.finalWalkSeconds >= 60)
                        Text(res.getString(R.string.leg_walk, res.walkDuration(companion.finalWalkSeconds)), color = Soft, fontSize = 13.sp)
                }
                CompanionPhase.DETACHED -> Text(if (companion.trackedKey == null || tracked == null)
                    res.getString(R.string.leg_detached, companion.leg.line, shortName(companion.leg.origin.name))
                    else res.getString(R.string.leg_other), color = Soft, fontSize = 14.sp)
                CompanionPhase.FINISHED -> Text(res.getString(R.string.leg_finished), color = Soft, fontSize = 14.sp)
                CompanionPhase.TRANSFER -> Unit
            }
            if (nextLeg != null && status != null && phase != CompanionPhase.FINISHED) {
                Text(listOfNotNull(
                    res.getString(if (phase == CompanionPhase.TRANSFER) R.string.leg_continue else R.string.leg_after, status.line),
                    nextLeg.direction.takeIf { it.isNotBlank() }?.let { res.getString(R.string.leg_dir, shortName(it)) },
                    res.getString(R.string.leg_from, shortName(nextLeg.origin.name))
                ).joinToString(" "), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(listOfNotNull(
                    status.forecast?.let { res.getString(R.string.leg_live, clockTime(it)) }
                        ?: status.planned?.let { res.getString(R.string.leg_plan, clockTime(it)) },
                    PlatformHubHelper.formatPlatform(status.platform)?.let(res::platformText),
                    companion.transferWalkSeconds.takeIf { it >= 60 }?.let { res.getString(R.string.leg_walk_transfer, res.walkDuration(it)) }
                ).joinToString(" · "), color = if (status.forecast != null) Lime else Soft, fontSize = 13.sp)
                val buffer = transfer?.takeUnless { it.outgoingCancelled }?.let {
                    res.getString(R.string.departure_minutes, it.slackSeconds / 60)
                }
                when {
                    nextCancelled -> Warning(res.getString(R.string.leg_cancel))
                    transfer?.risk == TransferRisk.MISSED -> Warning(res.getString(R.string.leg_missed))
                    transfer?.risk == TransferRisk.TIGHT -> Warning(res.getString(R.string.leg_tight, buffer))
                    transfer?.risk == TransferRisk.OK -> Text(res.getString(R.string.leg_buffer, buffer), color = Soft, fontSize = 12.sp)
                }
            }
            when (phase) {
                CompanionPhase.TRACKING, CompanionPhase.TRANSFER -> if (nextLeg != null) {
                    if (phase == CompanionPhase.TRANSFER) Button(shape = ControlShape, onClick = onContinue, enabled = !busy && !nextCancelled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(res.getString(R.string.leg_follow)) }
                    else OutlinedButton(shape = ControlShape, onClick = onContinue, enabled = !busy && !nextCancelled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(res.getString(R.string.leg_board, nextLeg.line.ifBlank { res.getString(R.string.leg_next) })) }
                    if (nextCancelled || transfer?.risk == TransferRisk.MISSED || transfer?.risk == TransferRisk.TIGHT)
                        OutlinedButton(shape = ControlShape, onClick = onAlternatives, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(res.getString(R.string.leg_alternatives)) }
                }
                CompanionPhase.DETACHED -> Button(shape = ControlShape, onClick = onResume, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(res.getString(R.string.leg_resume, companion.position))
                }
                CompanionPhase.FINISHED -> Unit
            }
            TextButton(onClick = onEnd, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(res.getString(if (phase == CompanionPhase.FINISHED) R.string.mitfahrt_close_sheet else R.string.leg_end))
            }
        }
    }
}

@Composable
private fun Warning(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.WarningAmber, null, tint = Amber, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

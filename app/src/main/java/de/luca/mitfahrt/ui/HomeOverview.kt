package de.luca.mitfahrt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeOverview(home: HomeState, routes: List<FrequentRoute>, now: Instant, choosing: Boolean, choosingKey: String?,
    onSearch: () -> Unit, onLocation: () -> Unit, onRefresh: () -> Unit, onStop: (Stop) -> Unit,
    onAllStops: () -> Unit, onRoute: (FrequentRoute) -> Unit, onDeparture: (Departure) -> Unit, onClearHistory: () -> Unit,
    onRemoveRoute: (FrequentRoute) -> Unit, showNearby: Boolean = true, showRoutes: Boolean = true,
    showSearch: Boolean = true) {
    val settings by rememberAppSettingsStore().state.collectAsState()
    var allRoutes by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val speed = TripSettings.walkingSpeed(settings)
    val nearbyAllowed = settings.vrrEnabled() && settings.string("location_mode") != "off"
    val matches = if (nearbyAllowed && home.status == NearbyStatus.READY) RouteHistory.suggestions(routes, home.stops, home.departures, now) else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showSearch) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).clickable(onClick = onSearch).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, tint = Lime)
            Spacer(Modifier.width(12.dp)); Text(stringResource(R.string.home_search), color = Soft)
        }
        if (showRoutes && routes.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_suggestions), fontSize = 21.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
                TextButton(onClick = { allRoutes = true }) { Text(stringResource(R.string.home_all)) }
            }
            if (nearbyAllowed && home.status == NearbyStatus.READY) {
                if (home.departuresLoading && matches.isEmpty()) AppLinearProgressIndicator(Modifier.fillMaxWidth())
                matches.take(3).forEach { match -> key(match.route.key) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        DepartureRow(match.departure, now, choosingKey == match.departure.key, !choosing,
                            showStop = true, distance = match.stop.distance) { onDeparture(match.departure) }
                        JourneyOptions.walking(match.stop, speed)?.let { walk ->
                            Text("${walk.displayText()} · ${JourneyOptions.reachability(match.stop, match.departure, now, speed).displayText()}",
                                color = Soft, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                } }
                if (matches.isEmpty() && !home.departuresLoading && !home.loading)
                    Text(if (home.error != null) stringResource(R.string.home_failed)
                        else stringResource(R.string.home_empty), color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
            } else routes.take(2).forEach { route -> HistoryRow(route, onRemove = { onRemoveRoute(route) }) { onRoute(route) } }
        }
        if (showNearby && nearbyAllowed) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_nearby), fontSize = 21.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh, enabled = !home.loading) { Icon(Icons.Outlined.Refresh, stringResource(R.string.home_refresh), tint = Lime) }
        }
        if (home.status != NearbyStatus.READY) {
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when (home.status) {
                        NearbyStatus.NO_PERMISSION -> stringResource(R.string.home_find)
                        NearbyStatus.LOCATION_OFF -> stringResource(R.string.nearby_enable)
                        NearbyStatus.UNAVAILABLE -> stringResource(R.string.nearby_unavailable)
                        else -> stringResource(R.string.nearby_searching)
                    }, fontWeight = FontWeight.SemiBold)
                    if (home.status == NearbyStatus.LOCATING) AppLinearProgressIndicator(Modifier.fillMaxWidth())
                    else Button(shape = ControlShape, onClick = onLocation) { Text(when (home.status) {
                        NearbyStatus.NO_PERMISSION -> stringResource(R.string.nearby_allow)
                        NearbyStatus.LOCATION_OFF -> stringResource(R.string.home_open)
                        else -> stringResource(R.string.action_retry)
                    }) }
                }
            }
        }
        if (home.approximate) Text(stringResource(R.string.home_approx), color = Soft, fontSize = 12.sp)
        if (home.loading) AppLinearProgressIndicator(Modifier.fillMaxWidth())
        home.error?.let { Text(it, color = Amber, fontSize = 13.sp) }
        home.stops.take(3).forEach { stop -> key(stop.id) {
            StopRow(stop) { onStop(stop) }
            home.departures.filter { stopKey(it.stopId) == stopKey(stop.id) }
                .take(settings.int("departure_count", 5).coerceIn(1, 15)).forEach { departure -> key(departure.key) {
                    DepartureRow(departure, now, choosingKey == departure.key, !choosing) { onDeparture(departure) }
                } }
        } }
        if (home.status == NearbyStatus.READY && home.stops.isEmpty() && !home.loading && home.error == null)
            Text(stringResource(R.string.nearby_empty), color = Soft, fontSize = 14.sp)
        if (home.stops.size > 3) TextButton(onClick = onAllStops, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_stops))
        }
        }
    }
    if (allRoutes) ModalBottomSheet(onDismissRequest = { allRoutes = false }, containerColor = Ink) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.home_suggestions), fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(routes, key = { it.key }) { route ->
                    HistoryRow(route, onRemove = { allRoutes = false; onRemoveRoute(route) }) {
                        allRoutes = false; onRoute(route)
                    }
                }
            }
            TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.home_clear), color = Soft) }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text(stringResource(R.string.home_clear_title)) },
        text = { Text(stringResource(R.string.home_keep)) },
        confirmButton = { TextButton(onClick = { onClearHistory(); confirmClear = false; allRoutes = false }) { Text(stringResource(R.string.source_custom_remove)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.gtfs_cancel)) } })
}

@Composable
private fun HistoryRow(route: FrequentRoute, onRemove: () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(route.visit.line, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Lime).padding(horizontal = 10.dp, vertical = 8.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(shortName(route.visit.destination), fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.home_from, shortName(route.visit.stop.name)), color = Soft, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = Soft, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Outlined.DeleteOutline,
                stringResource(R.string.home_delete, route.visit.line, shortName(route.visit.destination)), tint = Soft)
        }
    }
}

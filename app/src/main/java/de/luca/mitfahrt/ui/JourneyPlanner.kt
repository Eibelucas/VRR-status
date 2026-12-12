package de.luca.mitfahrt.ui

import de.luca.mitfahrt.R
import androidx.compose.ui.res.stringResource
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.luca.mitfahrt.PlaceField
import de.luca.mitfahrt.PlaceSearchState
import de.luca.mitfahrt.PlannerForm
import de.luca.mitfahrt.TripPlannerViewModel
import de.luca.mitfahrt.data.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val zone = ZoneId.of("Europe/Berlin")

/** Destination search at the top of the start page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhereToCard(form: PlannerForm, saved: List<SavedPlace>, onOrigin: () -> Unit, onDestination: () -> Unit,
    onSwap: () -> Unit, onSaved: (TripPlace) -> Unit) {
    AppCard(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaceLine(stringResource(R.string.origin_label), form.origin, stringResource(R.string.select_origin), Icons.Outlined.TripOrigin, onOrigin)
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.choose_dest), onClick = onDestination).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.width(12.dp))
                        Text(form.destination?.let { localizedPlaceTitle(it) } ?: stringResource(R.string.where_to), fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onSwap, enabled = form.origin != null || form.destination != null, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.SwapVert, stringResource(R.string.swap_direction), tint = Paper)
                }
            }
            if (saved.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                saved.take(6).forEach { place ->
                    AssistChip(onClick = { onSaved(place.place) }, label = { Text(place.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Outlined.Star, null, Modifier.size(16.dp), tint = Soft) },
                        modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
}

@Composable
private fun PlaceLine(label: String, place: TripPlace?, empty: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.change_place, label), onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (place?.isMyLocation == true) Icons.Outlined.MyLocation else icon, null, tint = Soft, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        val title = place?.let { localizedPlaceTitle(it) } ?: empty
        val titleColor = if (place == null) Soft else Paper
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(label, color = Soft, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = titleColor)
            }
        } else {
            Text(label, color = Soft, fontSize = 13.sp, modifier = Modifier.widthIn(min = 44.dp).padding(end = 8.dp))
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = titleColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun localizedPlaceTitle(place: TripPlace) = if (place.isMyLocation) stringResource(R.string.my_location) else placeTitle(place)

internal fun placeTitle(place: TripPlace): String = if (place.isMyLocation) "Mein Standort" else shortName(place.name)

/** Full-screen journey search: form, time, options, results; details and place search on top. */
@Composable
fun JourneyPlannerScreen(planner: TripPlannerViewModel, now: Instant, locationUsable: Boolean, positionNote: String?,
    onRequestLocation: () -> Unit, onClose: () -> Unit, onAccompany: (TripJourney) -> Unit,
    onSaveRoute: (RoutePlan) -> Unit, accompanyBusy: Boolean) {
    val form by planner.form.collectAsState()
    val results by planner.results.collectAsState()
    val places by planner.places.collectAsState()
    val placeSearch by planner.placeSearch.collectAsState()
    val selected by planner.selected.collectAsState()
    val waiting by planner.waitingForPosition.collectAsState()
    var showOptions by remember { mutableStateOf(false) }
    val detail = if (selected != null) planner.detailJourney(results) else null
    BackHandler(enabled = placeSearch.field == null && detail == null) { onClose() }
    // Live data is refreshed only while results or details are visible.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val interval = CustomizationPolicy.refreshMillis(LocalAppSettings.current).coerceAtLeast(30_000L)
    LaunchedEffect(results.query, interval, lifecycle) {
        if (results.query != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { delay(interval); planner.refresh() }
        }
    }
    Surface(Modifier.fillMaxSize(), color = Ink) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Zurück") }
                Text("Verbindung", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                val options = planner.options()
                TextButton(onClick = { showOptions = true }, modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = if (options.changedFromDefault) "Suchoptionen, eigene Einstellungen aktiv" else "Suchoptionen" }) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text("Optionen")
                    if (options.changedFromDefault) Box(Modifier.padding(start = 6.dp).size(8.dp).clip(CircleShape).background(Lime))
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { PlannerFormCard(form, onField = planner::openPlaceSearch, onSwap = planner::swap,
                    onRemoveVia = { planner.setPlace(PlaceField.VIA, null) }) }
                item { TimeRow(form, now, planner::setTime) }
                if (!form.complete) {
                    if (form.origin != null && form.destination != null) item {
                        Text("Start und Ziel sind gleich.", color = Amber, fontSize = 14.sp)
                    }
                    return@LazyColumn
                }
                if (waiting) item {
                    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (locationUsable) "Standort wird bestimmt …" else "Standort nicht verfügbar", fontWeight = FontWeight.SemiBold)
                            if (locationUsable) AppLinearProgressIndicator(Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!locationUsable) Button(shape = ControlShape, onClick = onRequestLocation, modifier = Modifier.heightIn(min = 48.dp)) { Text("Standort freigeben") }
                                OutlinedButton(shape = ControlShape, onClick = { planner.openPlaceSearch(if (form.origin?.isMyLocation == true) PlaceField.ORIGIN else PlaceField.DESTINATION) },
                                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Selbst wählen") }
                            }
                        }
                    }
                }
                resultItems(results, now, positionNote.takeIf { form.origin?.isMyLocation == true || form.destination?.isMyLocation == true },
                    onOpen = planner::openDetails, onEarlier = planner::earlier, onLater = planner::later,
                    onRefresh = planner::refresh, onRetry = { planner.search(force = true) })
            }
        }
    }
    if (showOptions) TripOptionsSheet(planner.options(), planner.excludedStops(), planner::findExcludedStops,
        onApply = { options, stops -> planner.setOptions(options, stops); showOptions = false }, onDismiss = { showOptions = false })
    if (detail != null) JourneyDetailsScreen(detail, results, now, onBack = planner::closeDetails, onAccompany = { onAccompany(detail) },
        accompanyBusy = accompanyBusy, routeFor = { name -> planner.routeFrom(detail, name) }, onSaveRoute = onSaveRoute,
        destinationSaved = form.destination?.let { places.isSaved(it) } == true,
        onSaveDestination = form.destination?.takeUnless { it.isMyLocation }?.let { place -> { planner.savePlace(place) } })
    if (placeSearch.field != null) PlacePicker(placeSearch, places, locationUsable, planner.currentPosition, onQuery = planner::placeQuery,
        onPlace = planner::choosePlace, onRecent = planner::chooseRecent, onRemoveRecent = planner::removeRecent,
        onToggleSaved = { place -> if (places.isSaved(place)) planner.unsavePlace(place) else planner.savePlace(place) },
        onClose = planner::closePlaceSearch)
}

@Composable
private fun PlannerFormCard(form: PlannerForm, onField: (PlaceField) -> Unit, onSwap: () -> Unit, onRemoveVia: () -> Unit) {
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PlaceLine(stringResource(R.string.origin_label), form.origin, stringResource(R.string.select_origin), Icons.Outlined.TripOrigin) { onField(PlaceField.ORIGIN) }
                if (form.via != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PlaceLine(stringResource(R.string.via_label), form.via, "", Icons.Outlined.Route) { onField(PlaceField.VIA) } }
                    IconButton(onClick = onRemoveVia, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Close, stringResource(R.string.remove_via), tint = Soft) }
                }
                PlaceLine(stringResource(R.string.destination_label), form.destination, stringResource(R.string.where_to), Icons.Outlined.LocationOn) { onField(PlaceField.DESTINATION) }
                if (form.via == null) TextButton(onClick = { onField(PlaceField.VIA) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.add_via))
                }
            }
            IconButton(onClick = onSwap, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.SwapVert, stringResource(R.string.swap_direction), tint = Paper) }
        }
    }
}

@Composable
private fun TimeRow(form: PlannerForm, now: Instant, onTime: (TripTimeMode, Instant?) -> Unit) {
    val context = LocalContext.current
    fun pick(mode: TripTimeMode) {
        val start = (form.at ?: now).atZone(zone)
        DatePickerDialog(context, { _, year, month, day ->
            TimePickerDialog(context, { _, hour, minute ->
                onTime(mode, LocalDate.of(year, month + 1, day).atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant())
            }, start.hour, start.minute, true).show()
        }, start.year, start.monthValue - 1, start.dayOfMonth).apply { datePicker.minDate = now.minusSeconds(86_400L * 30).toEpochMilli() }.show()
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = form.mode == TripTimeMode.NOW, onClick = { onTime(TripTimeMode.NOW, null) }, label = { Text(stringResource(R.string.time_now)) },
                modifier = Modifier.heightIn(min = 48.dp))
            FilterChip(selected = form.mode == TripTimeMode.DEPART, onClick = { pick(TripTimeMode.DEPART) }, label = { Text(stringResource(R.string.departure_label)) },
                modifier = Modifier.heightIn(min = 48.dp))
            FilterChip(selected = form.mode == TripTimeMode.ARRIVE, onClick = { pick(TripTimeMode.ARRIVE) }, label = { Text(stringResource(R.string.arrival_label)) },
                modifier = Modifier.heightIn(min = 48.dp))
        }
        if (form.mode != TripTimeMode.NOW && form.at != null) TextButton(onClick = { pick(form.mode) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("${if (form.mode == TripTimeMode.ARRIVE) stringResource(R.string.arrive_by) else stringResource(R.string.depart_from)} ${dateTimeLabel(form.at, now)}")
        }
    }
}

internal fun dateTimeLabel(at: Instant, now: Instant): String {
    val local = at.atZone(zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), local.toLocalDate())
    val day = when (days) {
        0L -> "heute"
        1L -> "morgen"
        -1L -> "gestern"
        else -> local.format(DateTimeFormatter.ofPattern("EE dd.MM.", Locale.GERMANY))
    }
    return "$day, ${local.format(DateTimeFormatter.ofPattern("HH:mm"))}"
}

internal fun durationLabel(seconds: Long): String {
    val minutes = (seconds + 59) / 60
    return if (minutes < 60) "$minutes Min" else "${minutes / 60} Std ${minutes % 60} Min"
}

private fun androidx.compose.foundation.lazy.LazyListScope.resultItems(state: TripResultsState, now: Instant, positionNote: String?,
    onOpen: (TripJourney) -> Unit, onEarlier: () -> Unit, onLater: () -> Unit, onRefresh: () -> Unit, onRetry: () -> Unit) {
    if (state.query == null && !state.loading) return
    item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull("VRR", state.fetchedAt?.let { "Stand ${clockTime(it)}" }, positionNote).joinToString(" · "),
                color = Soft, fontSize = 12.sp, modifier = Modifier.weight(1f), lineHeight = 17.sp)
            IconButton(onClick = onRefresh, enabled = !state.loading && !state.refreshing, modifier = Modifier.size(48.dp)) {
                if (state.refreshing) AppCircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.Refresh, "Verbindungen aktualisieren", tint = Lime)
            }
        }
    }
    if (state.loading) { item { AppLinearProgressIndicator(Modifier.fillMaxWidth()) }; return }
    state.error?.let { message ->
        item {
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp)) {
                    Text(message, color = Amber, fontSize = 14.sp, lineHeight = 20.sp)
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Erneut versuchen") }
                }
            }
        }
        return
    }
    if (state.empty) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Der VRR hat keine passende Verbindung geliefert.", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text("Andere Zeit, weniger Einschränkungen oder einen anderen Start probieren.", color = Soft, fontSize = 13.sp)
            }
        }
        return
    }
    item {
        PagingButton(if (state.noEarlier) "Keine früheren Verbindungen geliefert" else "Frühere Verbindungen",
            state.paging == TripPaging.EARLIER, enabled = !state.noEarlier && state.paging == TripPaging.NONE, onEarlier)
    }
    val visible = state.visibleJourneys(now)
    if (visible.isEmpty()) item {
        Text("Keine Verbindung mit diesen Filtern. Andere Uhrzeit oder weniger Einschränkungen wählen.", color = Soft)
    }
    items(visible, key = { it.key }) { journey -> JourneyRow(journey, now) { onOpen(journey) } }
    item {
        PagingButton(if (state.noLater) "Keine späteren Verbindungen geliefert" else "Spätere Verbindungen",
            state.paging == TripPaging.LATER, enabled = !state.noLater && state.paging == TripPaging.NONE, onLater)
    }
    state.pageError?.let { item { Text(it, color = Amber, fontSize = 13.sp) } }
    item {
        Text("Verspätungen sind farbig markiert. Anschlüsse werden nur mit Live-Daten beider Fahrten bewertet.",
            color = Soft, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun PagingButton(label: String, loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        if (loading) { AppCircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
        Text(label)
    }
}

/** One connection: expected times, plan where different, duration, transfers, lines, warnings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JourneyRow(journey: TripJourney, now: Instant, onClick: () -> Unit) {
    val transfers = TripTransfers.assess(journey, now)
    val risk = transfers.minByOrNull { it.slackSeconds }?.risk
    val departure = journey.departure
    val arrival = journey.arrival
    val liveDeparture = now.epochSecond - journey.fetchedAt.epochSecond in -30..120 && journey.transit.firstOrNull()?.origin?.estimatedDeparture != null
    val liveArrival = now.epochSecond - journey.fetchedAt.epochSecond in -30..120 && journey.transit.lastOrNull()?.destination?.estimatedArrival != null
    val summary = buildString {
        append("Ab ${clockTime(departure)} an ${clockTime(arrival)}, ")
        journey.durationSeconds?.let { append("${durationLabel(it)}, ") }
        append(if (journey.interchanges == 0) "direkt" else if (journey.interchanges == 1) "1 Umstieg" else "${journey.interchanges} Umstiege")
        append(". Linien ${journey.transit.joinToString(", ") { it.line.ifBlank { it.lineName } }}.")
        if (journey.cancelled) append(" Fahrt fällt aus.")
        if (risk == TransferRisk.MISSED) append(" Anschluss laut Live-Daten nicht erreichbar.")
        if (risk == TransferRisk.TIGHT) append(" Anschluss knapp.")
    }
    AppCard(onClick = onClick, shape = ControlShape, colors = CardDefaults.cardColors(containerColor = Panel),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = summary }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                TimeText(departure, journey.plannedDeparture, liveDeparture, 22)
                Text("  →  ", color = Soft, fontSize = 18.sp)
                TimeText(arrival, journey.plannedArrival, liveArrival, 22)
                Spacer(Modifier.weight(1f))
                journey.durationSeconds?.let { Text(durationLabel(it), fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                journey.legs.forEach { leg ->
                    when (leg.kind) {
                        LegKind.TRANSIT -> LegBadge(leg)
                        LegKind.WALK -> if (leg.durationSeconds >= 60) Text("${(leg.durationSeconds + 59) / 60}′ zu Fuß", color = Soft, fontSize = 12.sp)
                        LegKind.OTHER -> Unit
                    }
                }
            }
            Text(listOfNotNull(if (journey.interchanges == 0) "Direkt" else "${journey.interchanges} ${if (journey.interchanges == 1) "Umstieg" else "Umstiege"}",
                journey.walkingSeconds.takeIf { it >= 60 }?.let { "${durationLabel(it)} Fußweg" },
                journey.transit.firstOrNull()?.let { "ab ${shortName(it.origin.name)}" }).joinToString(" · "),
                color = Soft, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val warnings = buildList {
                if (journey.cancelled) add("Fahrt fällt aus")
                if (risk == TransferRisk.MISSED) add("Anschluss nicht erreichbar")
                else if (risk == TransferRisk.TIGHT) add("Anschluss knapp")
                journey.transit.mapNotNull { it.delaySeconds }.maxOrNull()?.takeIf { it >= 120 }?.let { add("+${it / 60} Min") }
                if (journey.legs.any { it.notices.isNotEmpty() }) add("Hinweise")
            }
            if (warnings.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, null, tint = Amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(warnings.joinToString(" · "), color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            if (now.epochSecond - journey.fetchedAt.epochSecond !in -30..120)
                Text("Veralteter Datenstand · ${clockTime(journey.fetchedAt)}", color = Soft, fontSize = 11.sp)
        }
    }
}

/** Expected time large; the planned time only next to it when it differs. Live times use the accent colour. */
@Composable
internal fun TimeText(expected: Instant?, planned: Instant?, live: Boolean, size: Int) {
    Row(verticalAlignment = Alignment.Bottom) {
        // Colour marks a deviation only; a live time that is on schedule looks like the timetable.
        val late = live && planned != null && expected != null && expected.epochSecond - planned.epochSecond >= 60
        Text(clockTime(expected), fontSize = size.sp, fontWeight = FontWeight.Bold, color = if (late) Amber else Paper)
        if (planned != null && expected != null && planned.epochSecond / 60 != expected.epochSecond / 60)
            Text(" ${clockTime(planned)}", fontSize = (size * .6).sp, color = Soft, textDecoration = TextDecoration.LineThrough,
                modifier = Modifier.semantics { contentDescription = "geplant ${clockTime(planned)}" })
    }
}

@Composable
internal fun LegBadge(leg: TripLeg) {
    val icon = when (ProductGroup.of(leg.productClass)) {
        ProductGroup.TRAIN -> Icons.Outlined.Train
        ProductGroup.LIGHT_RAIL -> Icons.Outlined.Tram
        else -> Icons.Outlined.DirectionsBus
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Soft, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        LineSign(leg.line.ifBlank { leg.lineName }.ifBlank { leg.productName }, cancelled = leg.cancelled)
    }
}

/** Search for stops, businesses, addresses and places; saved destinations and recent searches first. */
@Composable
private fun PlacePicker(state: PlaceSearchState, places: TripPlacesState, locationUsable: Boolean, ownPosition: GeoPoint?,
    onQuery: (String) -> Unit, onPlace: (TripPlace) -> Unit, onRecent: (RecentTrip) -> Unit, onRemoveRecent: (RecentTrip) -> Unit,
    onToggleSaved: (TripPlace) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var kindFilter by remember(state.field) { mutableStateOf(0) } // 0 = Alle, 1 = Haltestellen, 2 = Adressen & Orte
    BackHandler { keyboard?.hide(); onClose() }
    LaunchedEffect(state.field) { runCatching { focus.requestFocus() } }
    val title = when (state.field) { PlaceField.ORIGIN -> "Start"; PlaceField.VIA -> "Zwischenhalt"; else -> "Ziel" }
    val suggestions = TripPlaces.suggestions(places, state.text)
    val hasStops = state.results.any { it.kind == PlaceKind.STOP }
    val hasOther = state.results.any { it.kind != PlaceKind.STOP }
    val filteredResults = when (kindFilter) {
        1 -> state.results.filter { it.kind == PlaceKind.STOP }
        2 -> state.results.filter { it.kind != PlaceKind.STOP }
        else -> state.results
    }
    Surface(Modifier.fillMaxSize(), color = Ink) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { keyboard?.hide(); onClose() }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Zurück") }
                OutlinedTextField(value = state.text, onValueChange = { kindFilter = 0; onQuery(it) }, singleLine = true, shape = ControlShape,
                    placeholder = { Text("$title: Haltestelle, Geschäft, Hausnummer …") }, modifier = Modifier.weight(1f).focusRequester(focus),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); keyboard?.hide() }),
                    trailingIcon = { if (state.text.isNotEmpty()) IconButton(onClick = { kindFilter = 0; onQuery("") }) { Icon(Icons.Outlined.Close, "Eingabe leeren") } })
            }
            if (hasStops && hasOther) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0 to "Alle", 1 to "Haltestellen", 2 to "Orte & Adressen").forEach { (id, label) ->
                        FilterChip(
                            selected = kindFilter == id,
                            onClick = { kindFilter = id },
                            label = { Text(label) }
                        )
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (state.text.isBlank() && state.field != PlaceField.VIA && locationUsable) item {
                    PlaceRow(TripPlace.MY_LOCATION, saved = null, ownPosition = null, onToggleSaved = {}) { onPlace(TripPlace.MY_LOCATION) }
                }
                if (suggestions.isNotEmpty()) {
                    item { SectionLabel(if (state.text.isBlank()) "Gespeichert & zuletzt" else "Passend aus deinem Verlauf") }
                    items(suggestions, key = { "s/${it.key}" }) { place ->
                        PlaceRow(place, places.isSaved(place), ownPosition, { onToggleSaved(place) }) { onPlace(place) }
                    }
                }
                if (state.text.isBlank() && places.recent.isNotEmpty() && state.field != PlaceField.VIA) {
                    item { SectionLabel("Letzte Suchen") }
                    items(places.recent, key = { "r/${it.key}" }) { trip ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(ControlShape), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).clickable(onClickLabel = "Suche übernehmen") { onRecent(trip) }.padding(vertical = 10.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.History, null, tint = Soft, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("${placeTitle(trip.origin)} → ${placeTitle(trip.destination)}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { onRemoveRecent(trip) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Outlined.Close, "Suche ${placeTitle(trip.origin)} nach ${placeTitle(trip.destination)} löschen", tint = Soft)
                            }
                        }
                    }
                }
                if (state.loading) item { AppLinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
                state.error?.let { item { Text(it, color = Amber, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) } }
                if (filteredResults.isNotEmpty()) {
                    item { SectionLabel("Suchergebnisse") }
                    items(filteredResults, key = { "v/${it.key}" }) { place ->
                        PlaceRow(place, places.isSaved(place), ownPosition, { onToggleSaved(place) }) { onPlace(place) }
                    }
                }
                if (state.searched && state.results.isEmpty() && !state.loading && state.error == null) item {
                    Text("Nichts gefunden. Probiere eine Haltestelle, einen Laden oder eine Hausnummer mit Straße.", color = Soft, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = Soft, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp).semantics { heading() })
}

private fun placeDistanceLabel(ownPosition: GeoPoint?, target: GeoPoint?): String? {
    val from = ownPosition?.takeIf(Geo::valid) ?: return null
    val to = target?.takeIf(Geo::valid) ?: return null
    val meters = from.distanceTo(to)
    return when {
        meters < 1000.0 -> "${(meters / 10).toInt() * 10} m"
        meters < 100_000.0 -> String.format(Locale.GERMANY, "%.1f km", meters / 1000.0)
        else -> null
    }
}

@Composable
private fun PlaceRow(place: TripPlace, saved: Boolean?, ownPosition: GeoPoint?, onToggleSaved: () -> Unit, onClick: () -> Unit) {
    val icon = when (place.kind) {
        PlaceKind.MY_LOCATION -> Icons.Outlined.MyLocation
        PlaceKind.STOP -> Icons.Outlined.DirectionsBus
        PlaceKind.ADDRESS -> Icons.Outlined.Home
        PlaceKind.STREET -> Icons.Outlined.Signpost
        PlaceKind.POI -> when (place.category) {
            "Supermarkt", "Einkaufszentrum", "Drogerie", "Mode", "Elektronik", "Baumarkt", "Möbelhaus", "Geschäft" -> Icons.Outlined.Storefront
            "Restaurant", "Fast Food", "Bäckerei" -> Icons.Outlined.Restaurant
            "Café", "Bar" -> Icons.Outlined.LocalCafe
            "Krankenhaus", "Arztpraxis" -> Icons.Outlined.LocalHospital
            "Apotheke" -> Icons.Outlined.LocalPharmacy
            "Schule", "Hochschule", "Kita" -> Icons.Outlined.School
            "Park", "Sport & Fitness", "Stadion" -> Icons.Outlined.Park
            "Hotel" -> Icons.Outlined.Hotel
            "Parkplatz" -> Icons.Outlined.LocalParking
            "Tankstelle" -> Icons.Outlined.LocalGasStation
            "Bank" -> Icons.Outlined.AccountBalance
            else -> Icons.Outlined.Place
        }
        else -> Icons.Outlined.LocationOn
    }
    val kind = when (place.kind) {
        PlaceKind.MY_LOCATION -> "Aktueller Standort, wird nur für diese Suche gesendet"
        PlaceKind.STOP -> "Haltestelle"
        PlaceKind.ADDRESS -> "Adresse"
        PlaceKind.STREET -> "Straße"
        PlaceKind.POI -> place.category.ifBlank { "Ort" }
        PlaceKind.LOCALITY -> "Ort"
        PlaceKind.OTHER -> "Ort"
    }
    val distance = if (place.isMyLocation) null else placeDistanceLabel(ownPosition, place.point)
    val iconBg = Well
    val iconTint = when {
        place.isMyLocation -> Lime
        place.kind == PlaceKind.STOP -> Lime
        else -> Paper
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(ControlShape), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(placeTitle(place), fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(kind, place.locality.ifBlank { null }, distance).joinToString(" · "),
                    color = Soft, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (saved != null) IconToggleButton(checked = saved, onCheckedChange = { onToggleSaved() }, modifier = Modifier.size(48.dp)) {
            Icon(if (saved) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                if (saved) "${placeTitle(place)} nicht mehr speichern" else "${placeTitle(place)} als Ziel speichern", tint = if (saved) Lime else Soft)
        }
    }
}

/** VRR request options and local filters for returned connections. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TripOptionsSheet(initial: TripOptions, initialStops: Map<String, String>, findStops: suspend (String) -> List<Stop>,
    onApply: (TripOptions, Map<String, String>) -> Unit, onDismiss: () -> Unit) {
    var options by remember { mutableStateOf(initial) }
    var excludedStops by remember { mutableStateOf(initialStops) }
    var preferredLines by remember { mutableStateOf(initial.preferredLines.joinToString(", ")) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().imePadding(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Suchoptionen", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }) }
            item { OptionLabel("Verkehrsmittel") }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProductGroup.entries.forEach { group ->
                        val on = group !in options.excluded
                        FilterChip(selected = on, onClick = {
                            val excluded = if (on) options.excluded + group else options.excluded - group
                            if (excluded.size < ProductGroup.entries.size) options = options.copy(excluded = excluded)
                        }, label = { Text(group.label) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            item { OptionLabel("Bevorzugen") }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoutePreference.entries.forEach { preference ->
                        FilterChip(selected = options.preference == preference, onClick = { options = options.copy(preference = preference) },
                            label = { Text(preference.label) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            item { OptionLabel("Umstiege höchstens") }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = options.maxChanges == null, onClick = { options = options.copy(maxChanges = null) },
                        label = { Text("Beliebig") }, modifier = Modifier.heightIn(min = 48.dp))
                    TripOptions.MAX_CHANGES.forEach { count ->
                        FilterChip(selected = options.maxChanges == count, onClick = { options = options.copy(maxChanges = count) },
                            label = { Text(if (count == 0) "Nur direkt" else "$count") }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            item {
                OptionLabel("Gehgeschwindigkeit")
                Text(String.format(Locale.GERMANY, "%.1f km/h", options.walkingCentimetresPerSecond * .036), color = Soft)
                Slider(value = options.walkingCentimetresPerSecond.toFloat(),
                    onValueChange = { options = options.copy(walkSpeed = WalkSpeed.forPace(it.toInt()), walkingCentimetresPerSecond = it.toInt()) },
                    valueRange = 50f..220f, steps = 16,
                    modifier = Modifier.semantics { contentDescription = "Gehgeschwindigkeit" })
            }
            item {
                OptionLabel("Zusätzliche Zeit zum Umsteigen")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(0, 2, 3, 5, 8, 10) + options.minimumTransferMinutes).distinct().sorted().forEach { minutes ->
                        FilterChip(selected = options.minimumTransferMinutes == minutes,
                            onClick = { options = options.copy(minimumTransferMinutes = minutes) },
                            label = { Text(if (minutes == 0) "Kein Extra" else "$minutes Min") })
                    }
                }
            }
            item {
                OutlinedTextField(preferredLines, { preferredLines = it.take(180) }, label = { Text("Wunschlinien") },
                    placeholder = { Text("Linien durch Kommas trennen") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                ExcludedTripStopsEditor(excludedStops, findStops) { excludedStops = it }
            }
            item { OptionLabel("Fußweg zur Haltestelle höchstens") }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = options.maxWalkMinutes == null, onClick = { options = options.copy(maxWalkMinutes = null) },
                        label = { Text("Wie VRR") }, modifier = Modifier.heightIn(min = 48.dp))
                    TripOptions.MAX_WALK.forEach { minutes ->
                        FilterChip(selected = options.maxWalkMinutes == minutes, onClick = { options = options.copy(maxWalkMinutes = minutes) },
                            label = { Text("$minutes Min") }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            item { OptionLabel("Barrierearm") }
            item { OptionSwitch("Ohne Treppen", options.noSolidStairs) { options = options.copy(noSolidStairs = it) } }
            item { OptionSwitch("Ohne Rolltreppen", options.noEscalators) { options = options.copy(noEscalators = it) } }
            item { OptionSwitch("Niederflurfahrzeuge", options.lowFloor) { options = options.copy(lowFloor = it) } }
            item { OptionSwitch("Für Rollstuhl geeignet", options.wheelchair) { options = options.copy(wheelchair = it) } }
            item {
                Text("Wunschlinien, gemiedene Haltestellen und Extra-Umstiegszeit gelten für die vom VRR gefundenen Ergebnisse.",
                    color = Soft, fontSize = 12.sp, lineHeight = 17.sp)
            }
            item {
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(shape = ControlShape, onClick = { options = TripOptions(); excludedStops = emptyMap(); preferredLines = "" }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Zurücksetzen") }
                    Button(shape = ControlShape, onClick = { onApply(options.copy(preferredLines = TripResultPreferences.lines(preferredLines)), excludedStops) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Übernehmen") }
                }
            }
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
    Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp).semantics { heading() })
}

@Composable
private fun OptionSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Switch) { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

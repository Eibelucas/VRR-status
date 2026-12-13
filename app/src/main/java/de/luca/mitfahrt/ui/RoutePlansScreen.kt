package de.luca.mitfahrt.ui

import de.luca.mitfahrt.R
import androidx.compose.ui.res.stringResource
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.luca.mitfahrt.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutePlansScreen(
    state: RoutePlansState,
    savedStops: SavedStopsState,
    nearby: List<Stop>,
    onBack: () -> Unit,
    onAutomaticLearning: (Boolean) -> Unit,
    onSave: (RoutePlan) -> Boolean,
    onRemove: (RoutePlan) -> Unit,
    searchStops: suspend (String) -> List<Stop>,
    initialPlan: RoutePlan? = null,
    snackbarHostState: SnackbarHostState? = null,
    onOpen: ((RoutePlan) -> Unit)? = null,
    resolveStop: suspend (Stop) -> Stop = { it },
    startNew: Boolean = false,
    onMove: ((String, Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val currentSettings = LocalAppSettings.current
    val canPin = remember(context) { de.luca.mitfahrt.widgets.RouteShortcuts.supported(context) }
    fun newDraft(): RouteDraft = RouteDraft(
        walkingMinutes = currentSettings.int("routes_default_walk_minutes", 5),
        bufferMinutes = currentSettings.int("routes_default_buffer_minutes", 2)
    )
    var draftJson by rememberSaveable { mutableStateOf(initialPlan?.let { RouteDraft.from(it).encode() } ?: if (startNew) newDraft().encode() else null) }
    var tempTargetPlanId by rememberSaveable { mutableStateOf<String?>(null) }
    val localSnackbar = remember { SnackbarHostState() }
    val snackbar = snackbarHostState ?: localSnackbar
    BackHandler(enabled = draftJson == null && tempTargetPlanId == null, onBack = onBack)
    val scope = rememberCoroutineScope()
    Scaffold(containerColor = Ink, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = { Text("Routen") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Zurück") }
        }, actions = {
            IconButton(onClick = { draftJson = newDraft().encode() }, enabled = state.routes.size < RoutePlans.MAX_ROUTES) {
                Icon(Icons.Outlined.Add, "Strecke anlegen")
            }
        }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink))
    }) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(insets), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                RoutePanel {
                    RouteSwitch("Strecken automatisch merken",
                        if (state.automaticLearning) "Häufig gefahrene Strecken zusätzlich vorschlagen." else "Nur eigene Strecken.",
                        state.automaticLearning, onAutomaticLearning)
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Eigene Strecken", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text("${state.routes.size} / ${RoutePlans.MAX_ROUTES}", color = Soft, fontSize = 12.sp)
                }
            }
            if (state.routes.isEmpty()) item {
                RoutePanel {
                    Icon(Icons.Outlined.Route, null, tint = Lime, modifier = Modifier.size(32.dp))
                    Text("Noch keine Strecken", style = MaterialTheme.typography.titleLarge)
                    Text("Start, Ziel und Zeiten festlegen – auch vor deiner ersten Fahrt.", color = Soft)
                    Button(shape = ControlShape, onClick = { draftJson = newDraft().encode() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Strecke anlegen")
                    }
                }
            }
            items(state.routes.sortedBy { it.order }, key = { it.id }) { plan ->
                RoutePlanCard(plan, canAdd = state.routes.size < RoutePlans.MAX_ROUTES,
                    onEdit = { draftJson = RouteDraft.from(plan).encode() }, onEnabled = { enabled ->
                    if (!onSave(plan.copy(enabled = enabled))) scope.launch { snackbar.showSnackbar("Änderung konnte nicht gespeichert werden.") }
                }, onReverse = {
                    draftJson = RouteDraft.from(plan).copy(id = UUID.randomUUID().toString(),
                        name = "${plan.name} zurück".take(RoutePlans.MAX_NAME_LENGTH), origin = plan.destination, destination = plan.origin,
                        temporaryDestination = null).encode()
                }, onRemove = { onRemove(plan) }, onOpen = onOpen?.let { open -> { open(plan) } },
                    onMove = onMove?.let { move -> { delta -> move(plan.id, delta) } },
                    onPin = if (canPin) { {
                        if (!de.luca.mitfahrt.widgets.RouteShortcuts.pin(context, plan))
                            scope.launch { snackbar.showSnackbar("Verknüpfung konnte nicht hinzugefügt werden.") }
                        Unit
                    } } else null,
                    onHideToday = {
                        val date = LocalDate.now(ZoneId.of("Europe/Berlin")).toString()
                        val hidden = date in plan.excludedDates
                        if (!onSave(plan.copy(excludedDates = if (hidden) plan.excludedDates - date else plan.excludedDates + date)))
                            scope.launch { snackbar.showSnackbar("Änderung konnte nicht gespeichert werden.") }
                    },
                    onTemporaryDestination = { tempTargetPlanId = plan.id },
                    onClearTemporaryDestination = {
                        if (!onSave(plan.copy(temporaryDestination = null)))
                            scope.launch { snackbar.showSnackbar("Änderung konnte nicht gespeichert werden.") }
                    })
            }
            if (state.routes.isNotEmpty() && state.routes.size < RoutePlans.MAX_ROUTES) item {
                OutlinedButton(shape = ControlShape, onClick = { draftJson = newDraft().encode() }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                    Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Weitere Strecke")
                }
            }
            if (state.routes.size >= RoutePlans.MAX_ROUTES) item {
                Text("Bis zu ${RoutePlans.MAX_ROUTES} Strecken. Lösche eine, um eine weitere anzulegen.", color = Soft, fontSize = 13.sp)
            }
        }
    }
    draftJson?.let { encoded ->
        val draft = remember(encoded) { RouteDraft.decode(encoded) }
        RoutePlanEditor(draft, editing = state.routes.any { it.id == draft.id }, savedStops, nearby,
            onChange = { draftJson = it.encode() }, onDismiss = { draftJson = null }, onSave = onSave, searchStops = searchStops,
            resolveStop = resolveStop, otherRoutes = state.routes.filterNot { it.id == draft.id })
    }
    tempTargetPlanId?.let { id ->
        val targetPlan = state.routes.firstOrNull { it.id == id }
        if (targetPlan == null) {
            tempTargetPlanId = null
        } else {
            TemporaryDestinationDialog(
                plan = targetPlan,
                savedStops = savedStops,
                nearby = nearby,
                searchStops = searchStops,
                resolveStop = resolveStop,
                onDismiss = { tempTargetPlanId = null },
                onSave = { temp ->
                    if (onSave(targetPlan.copy(temporaryDestination = temp))) tempTargetPlanId = null
                    else scope.launch { snackbar.showSnackbar("Zeitweises Ziel konnte nicht gespeichert werden.") }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutePlanCard(plan: RoutePlan, canAdd: Boolean, onEdit: () -> Unit, onEnabled: (Boolean) -> Unit,
    onReverse: () -> Unit, onRemove: () -> Unit, onOpen: (() -> Unit)?, onMove: ((Int) -> Unit)?, onPin: (() -> Unit)?, onHideToday: () -> Unit,
    onTemporaryDestination: () -> Unit, onClearTemporaryDestination: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val today = remember { LocalDate.now(ZoneId.of("Europe/Berlin")) }
    val activeTemp = plan.activeTemporaryDestination(today)
    AppCard(onClick = onOpen ?: onEdit, shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(routeIcon(plan.icon), null, tint = routeColor(plan.color), modifier = Modifier.padding(end = 12.dp).size(24.dp))
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(plan.name, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                    if (!plan.enabled) Text("Inaktiv", color = Soft, fontSize = 12.sp)
                }
                Switch(checked = plan.enabled, onCheckedChange = onEnabled,
                    modifier = Modifier.semantics { contentDescription = "${plan.name} aktiv" })
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "${plan.name} verwalten", tint = Soft) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Bearbeiten") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text(if (activeTemp != null) "Zeitweises Ziel ändern" else "Zeitweises Ziel festlegen") },
                            leadingIcon = { Icon(Icons.Outlined.EditLocationAlt, null) },
                            onClick = { menu = false; onTemporaryDestination() })
                        if (activeTemp != null) DropdownMenuItem(text = { Text("Wieder normales Ziel") },
                            leadingIcon = { Icon(Icons.Outlined.Restore, null) },
                            onClick = { menu = false; onClearTemporaryDestination() })
                        DropdownMenuItem(text = { Text("Rückweg anlegen") }, leadingIcon = { Icon(Icons.Outlined.SwapVert, null) },
                            onClick = { menu = false; onReverse() }, enabled = canAdd)
                        if (onPin != null) DropdownMenuItem(text = { Text("Zum Startbildschirm") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.AddToHomeScreen, null) }, onClick = { menu = false; onPin() })
                        if (onMove != null) {
                            DropdownMenuItem(text = { Text("Nach oben") }, leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null) },
                                onClick = { menu = false; onMove(-1) })
                            DropdownMenuItem(text = { Text("Nach unten") }, leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null) },
                                onClick = { menu = false; onMove(1) })
                        }
                        DropdownMenuItem(text = { Text(if (today.toString() in plan.excludedDates)
                            "Heute wieder anzeigen" else "Heute ausblenden") }, leadingIcon = { Icon(Icons.Outlined.Today, null) },
                            onClick = { menu = false; onHideToday() })
                        DropdownMenuItem(text = { Text("Löschen") }, leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null) },
                            onClick = { menu = false; onRemove() })
                    }
                }
            }
            RouteStopLine(plan.origin, false)
            RouteStopLine(plan.effectiveDestination(today), true)
            if (activeTemp != null) {
                val labelPart = activeTemp.label.takeIf { it.isNotEmpty() }?.let { "$it · " }.orEmpty()
                val until = if (activeTemp.startDate == activeTemp.endDate) "heute" else "bis ${TempDateFormat.format(activeTemp.endDate)}"
                Text("${labelPart}Zeitweises Ziel $until · sonst ${shortName(plan.destination.name)}",
                    color = Amber, fontSize = 12.sp, lineHeight = 17.sp)
            }
            HorizontalDivider(color = Soft.copy(alpha = .16f))
            Text(plan.effectiveWindows().joinToString("\n") { it.label() },
                color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
            Text(listOf(if (plan.match == RouteMatch.LINE) "Linie ${plan.lineLabel()}" else "Alle passenden Linien",
                if (plan.manualOnly) "Nur manuell" else if (plan.nearbyOnly) "Nur in Startnähe" else "Auch außerhalb der Startnähe",
                if (plan.schoolOnly) "Schulroute" else null).filterNotNull().joinToString(" · "),
                color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
            // FlowRow so both actions stack instead of clipping at large font sizes.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOpen != null) TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Fahrten anzeigen")
                }
                TextButton(onClick = onTemporaryDestination, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (activeTemp != null) "Zeitweises Ziel ändern" else "Zeitweises Ziel festlegen")
                }
            }
        }
    }
}

@Composable
private fun RouteStopLine(stop: Stop, destination: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (destination) Icons.Outlined.LocationOn else Icons.Outlined.TripOrigin, null,
            tint = if (destination) Lime else Soft, modifier = Modifier.size(18.dp))
        Text(shortName(stop.name), fontSize = 14.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RoutePlanEditor(draft: RouteDraft, editing: Boolean, savedStops: SavedStopsState, nearby: List<Stop>,
    onChange: (RouteDraft) -> Unit, onDismiss: () -> Unit, onSave: (RoutePlan) -> Boolean,
    searchStops: suspend (String) -> List<Stop>, resolveStop: suspend (Stop) -> Stop, otherRoutes: List<RoutePlan>) {
    var picker by rememberSaveable(draft.id) { mutableStateOf<String?>(null) }
    var timeField by rememberSaveable(draft.id) { mutableStateOf<String?>(null) }
    var saveError by rememberSaveable(draft.id) { mutableStateOf<String?>(null) }
    var discard by rememberSaveable(draft.id) { mutableStateOf(false) }
    var advanced by rememberSaveable(draft.id) { mutableStateOf(false) }
    val original = rememberSaveable(draft.id) { draft.encode() }
    fun change(value: RouteDraft) { saveError = null; onChange(value) }
    fun requestClose() {
        if (draft.encode() != original) discard = true else onDismiss()
    }
    RouteFullScreenDialog(onDismiss = ::requestClose) {
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        fun close() { keyboard?.hide(); focus.clearFocus(); requestClose() }
        fun timePicker(start: Boolean) {
            keyboard?.hide(); focus.clearFocus()
            timeField = if (start) "start" else "end"
        }
        Scaffold(Modifier.fillMaxSize().imePadding(), containerColor = Ink, topBar = {
            TopAppBar(title = { Text(if (editing) "Strecke bearbeiten" else "Neue Strecke") }, navigationIcon = {
                IconButton(onClick = ::close) { Icon(Icons.Outlined.Close, "Schließen") }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink))
        }, bottomBar = {
            Surface(color = Panel) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val validation = draft.validationError()
                    (saveError ?: validation)?.let { Text(it, color = if (saveError != null) MaterialTheme.colorScheme.error else Soft,
                        fontSize = 12.sp, lineHeight = 17.sp) }
                    Button(enabled = validation == null, onClick = {
                        keyboard?.hide(); focus.clearFocus()
                        val plan = draft.toPlan() ?: return@Button
                        if (onSave(plan)) onDismiss() else saveError = "Speichern nicht möglich. Bitte prüfe die Angaben und die Anzahl deiner Strecken."
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Strecke speichern") }
                }
            }
        }) { insets ->
            LazyColumn(Modifier.fillMaxSize().padding(insets), contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item {
                    OutlinedTextField(value = draft.name, onValueChange = { change(draft.copy(name = it.take(RoutePlans.MAX_NAME_LENGTH))) },
                        label = { Text("Name für diese Richtung") }, placeholder = { Text("Name der Richtung") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); focus.clearFocus() }))
                }
                item {
                    RoutePanel {
                        RouteStopField("Start", draft.origin, onClick = { picker = "origin" })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            IconButton(onClick = { change(draft.copy(origin = draft.destination, destination = draft.origin)) },
                                enabled = draft.origin != null || draft.destination != null) {
                                Icon(Icons.Outlined.SwapVert, "Start und Ziel tauschen", tint = Lime)
                            }
                        }
                        RouteStopField("Ziel", draft.destination, onClick = { picker = "destination" })
                    }
                }
                item {
                    RoutePanel {
                        Text("Passende Busse", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = draft.match == RouteMatch.STOP, onClick = { change(draft.copy(match = RouteMatch.STOP)) }, label = { Text("Haltestelle") })
                            FilterChip(selected = draft.match == RouteMatch.LINE, onClick = { change(draft.copy(match = RouteMatch.LINE)) }, label = { Text("Linie") })
                        }
                        if (draft.match == RouteMatch.LINE) OutlinedTextField(value = draft.line,
                            onValueChange = { change(draft.copy(line = it.take(360))) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.route_lines_label)) }, placeholder = { Text(stringResource(R.string.route_lines_hint)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); focus.clearFocus() }))
                        Text(if (draft.match == RouteMatch.STOP) "Alle passenden Linien ab deinem Start." else "Mehrere Linien mit Komma trennen.", color = Soft, fontSize = 13.sp)
                    }
                }
                item {
                    RoutePanel {
                        Text("Wann?", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = draft.days == (1..5).toSet(), onClick = { change(draft.copy(days = (1..5).toSet())) }, label = { Text("Mo–Fr") })
                            FilterChip(selected = draft.days == (1..7).toSet(), onClick = { change(draft.copy(days = (1..7).toSet())) }, label = { Text("Täglich") })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            routeDayNames.forEachIndexed { index, day ->
                                val number = index + 1
                                FilterChip(selected = number in draft.days, onClick = {
                                    change(draft.copy(days = if (number in draft.days) draft.days - number else draft.days + number))
                                }, label = { Text(day.first) }, modifier = Modifier.semantics { contentDescription = day.second })
                            }
                        }
                        if (draft.days.isEmpty()) Text("Wähle mindestens einen Tag.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        RouteSwitch("Ganztägig", null, draft.allDay) { allDay ->
                            change(draft.copy(allDay = allDay, endMinute = if (!allDay && draft.startMinute == draft.endMinute)
                                (draft.startMinute + 120) % 1440 else draft.endMinute))
                        }
                        if (!draft.allDay) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RouteTimeButton("Von", draft.startMinute, Modifier.weight(1f)) { timePicker(true) }
                                RouteTimeButton("Bis", draft.endMinute, Modifier.weight(1f)) { timePicker(false) }
                            }
                            if (draft.endMinute < draft.startMinute) Text("Bis ${routeClock(draft.endMinute)} am Folgetag. Die Tage gelten für den Start.",
                                color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                }
                items(draft.additionalWindows.indices.toList(), key = { "window-$it" }) { index ->
                    RoutePanel {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Weiteres Zeitfenster ${index + 1}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { change(draft.copy(additionalWindows = draft.additionalWindows.filterIndexed { i, _ -> i != index })) }) {
                                Icon(Icons.Outlined.DeleteOutline, "Zeitfenster entfernen")
                            }
                        }
                        ExtraRouteWindow(draft.additionalWindows[index], onChange = { window ->
                            change(draft.copy(additionalWindows = draft.additionalWindows.mapIndexed { i, old -> if (i == index) window else old }))
                        })
                    }
                }
                if (draft.additionalWindows.size < RoutePlans.MAX_WINDOWS - 1) item {
                    OutlinedButton(shape = ControlShape, onClick = { change(draft.copy(additionalWindows = draft.additionalWindows + RouteWindow((1..5).toSet(), 12 * 60, 15 * 60))) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Zeitfenster hinzufügen")
                    }
                }
                item {
                    TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (advanced) "Weniger Einstellungen" else "Weitere Einstellungen")
                        Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                }
                if (advanced) {
                    item {
                        RoutePanel {
                            Text("Darstellung", style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RoutePlans.COLORS.forEach { color ->
                                    FilterChip(selected = draft.color == color, onClick = { change(draft.copy(color = color)) },
                                        leadingIcon = { Box(Modifier.size(16.dp).background(routeColor(color), RoundedCornerShape(8.dp))) },
                                        label = { Text(routeColorName(color)) })
                                }
                            }
                            OutlinedTextField(value = draft.color.takeIf { it.startsWith("#") }.orEmpty(),
                                onValueChange = { change(draft.copy(color = if (it.isBlank()) "new" else it.take(7))) },
                                label = { Text("Eigene Farbe") }, placeholder = { Text(stringResource(R.string.route_color_hint)) }, singleLine = true,
                                supportingText = { Text("Optionaler Hex-Farbwert.") }, modifier = Modifier.fillMaxWidth())
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RoutePlans.ICONS.forEach { icon ->
                                    FilterChip(selected = draft.icon == icon, onClick = { change(draft.copy(icon = icon)) },
                                        leadingIcon = { Icon(routeIcon(icon), null, Modifier.size(18.dp)) }, label = { Text(routeIconName(icon)) })
                                }
                            }
                        }
                    }
                    item {
                        RoutePanel {
                            Text("Fußweg und Puffer", style = MaterialTheme.typography.titleMedium)
                            Text("Fußweg: ${draft.walkingMinutes} Min", color = Soft)
                            Slider(value = draft.walkingMinutes.toFloat(), onValueChange = { change(draft.copy(walkingMinutes = it.toInt())) }, valueRange = 0f..60f, steps = 59)
                            Text("Zusätzlicher Puffer: ${draft.bufferMinutes} Min", color = Soft)
                            Slider(value = draft.bufferMinutes.toFloat(), onValueChange = { change(draft.copy(bufferMinutes = it.toInt())) }, valueRange = 0f..30f, steps = 29)
                        }
                    }
                    item {
                        RoutePanel {
                            RouteSwitch("Nur manuell öffnen", "Nicht automatisch auf der Startseite vorschlagen.", draft.manualOnly) { change(draft.copy(manualOnly = it)) }
                            RouteSwitch("Schulroute", "Im Ferienmodus und an deinen freien Tagen ausblenden.", draft.schoolOnly) { change(draft.copy(schoolOnly = it)) }
                            RouteSwitch("Morgen-Check", "Vor dem Zeitfenster still prüfen und melden, wann du los musst oder ob der Bus ausfällt.", draft.morningCheck) { change(draft.copy(morningCheck = it)) }
                            OutlinedTextField(value = draft.excludedDates, onValueChange = { change(draft.copy(excludedDates = it.take(4400))) },
                                label = { Text(stringResource(R.string.route_days_off)) }, placeholder = { Text(stringResource(R.string.route_days_hint)) },
                                supportingText = { Text("Datum als JJJJ-MM-TT, mehrere mit Komma trennen.") }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (otherRoutes.isNotEmpty()) item {
                        RoutePanel {
                            Text("Ausweichroute", style = MaterialTheme.typography.titleMedium)
                            Text("Bei Ausfall als Alternative anbieten.", color = Soft, fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = draft.alternateRouteId == null, onClick = { change(draft.copy(alternateRouteId = null)) }, label = { Text("Keine") })
                                otherRoutes.forEach { plan ->
                                    FilterChip(selected = draft.alternateRouteId == plan.id, onClick = { change(draft.copy(alternateRouteId = plan.id)) }, label = { Text(plan.name) })
                                }
                            }
                        }
                    }
                }
                item {
                    RoutePanel {
                        RouteSwitch("Strecke aktiv", "Auf der Startseite vorschlagen.", draft.enabled) { change(draft.copy(enabled = it)) }
                        HorizontalDivider(color = Soft.copy(alpha = .16f))
                        RouteSwitch("Nur in Startnähe", "Nur vorschlagen, wenn dein Start in der Nähe ist.", draft.nearbyOnly) { change(draft.copy(nearbyOnly = it)) }
                    }
                }
            }
        }
        timeField?.let { field ->
            val start = field == "start"
            RouteNativeTimePicker(field, if (start) draft.startMinute else draft.endMinute,
                onTime = { value ->
                    change(if (start) draft.copy(startMinute = value, allDay = value == draft.endMinute)
                        else draft.copy(endMinute = value, allDay = value == draft.startMinute))
                    timeField = null
                }, onDismiss = { timeField = null })
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Änderungen verwerfen?") },
        text = { Text("Dein Entwurf wurde noch nicht gespeichert.") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Verwerfen") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Weiter bearbeiten") } })
    picker?.let { field ->
        RouteStopPicker(if (field == "origin") "Start wählen" else "Ziel wählen", field,
            if (field == "origin") draft.origin else draft.destination, savedStops, nearby,
            searchStops, resolveStop, onDismiss = { picker = null }, onSelect = { stop ->
                change(if (field == "origin") draft.copy(origin = stop) else draft.copy(destination = stop))
                picker = null
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteStopPicker(title: String, field: String, selected: Stop?, savedStops: SavedStopsState, nearby: List<Stop>,
    searchStops: suspend (String) -> List<Stop>, resolveStop: suspend (Stop) -> Stop,
    onDismiss: () -> Unit, onSelect: (Stop) -> Unit) {
    var query by rememberSaveable(field) { mutableStateOf("") }
    var retry by rememberSaveable(field) { mutableIntStateOf(0) }
    var results by remember { mutableStateOf(emptyList<Stop>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var completedQuery by remember { mutableStateOf<String?>(null) }
    val search by rememberUpdatedState(searchStops)
    val resolve by rememberUpdatedState(resolveStop)
    var selecting by remember { mutableStateOf(false) }
    val resolveScope = rememberCoroutineScope()
    val requester = remember { FocusRequester() }
    val trimmed = query.trim()
    LaunchedEffect(trimmed, retry) {
        results = emptyList(); error = null; loading = false; completedQuery = null
        if (trimmed.length < 2) return@LaunchedEffect
        delay(350)
        loading = true
        try {
            val found = search(trimmed)
            coroutineContext.ensureActive()
            results = found
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            coroutineContext.ensureActive()
            error = "Online-Suche nicht erreichbar. Gespeicherte Haltestellen bleiben verfügbar."
        }
        finally { if (coroutineContext.isActive) loading = false }
        completedQuery = trimmed
    }
    val options = (listOfNotNull(selected).filter { trimmed.isBlank() } + SavedStops.suggestions(savedStops, trimmed) +
        nearby.filter { SavedStops.matches(it, trimmed) } + results).distinctBy { stopKey(it.id) }.take(40)
    RouteFullScreenDialog(onDismiss = onDismiss) {
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        fun choose(stop: Stop) {
            if (selecting) return
            keyboard?.hide(); focus.clearFocus(); selecting = true
            resolveScope.launch {
                try {
                    val canonical = resolve(stop)
                    coroutineContext.ensureActive()
                    onSelect(canonical)
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (_: Exception) {
                    coroutineContext.ensureActive()
                    error = "Diese Haltestelle konnte nicht geladen werden. Bitte erneut auswählen."
                } finally { selecting = false }
            }
        }
        fun close() { keyboard?.hide(); focus.clearFocus(); onDismiss() }
        LaunchedEffect(Unit) { requester.requestFocus() }
        Scaffold(Modifier.fillMaxSize().imePadding(), containerColor = Ink, topBar = {
            TopAppBar(title = { Text(title) }, navigationIcon = {
                IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Zurück zur Strecke") }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink))
        }) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth().focusRequester(requester),
                    enabled = !selecting, label = { Text("Haltestelle suchen") }, placeholder = { Text("Name oder Ort") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, trailingIcon = {
                        if (query.isNotBlank()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Suche löschen") }
                    }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide(); focus.clearFocus(); retry++
                    }))
                Spacer(Modifier.height(12.dp))
                if (loading || selecting) AppLinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    error?.let { message -> item {
                        Column(Modifier.padding(vertical = 12.dp)) {
                            Text(message, color = Amber, fontSize = 13.sp)
                            TextButton(onClick = { retry++ }) { Text("Erneut versuchen") }
                        }
                    } }
                    items(options, key = { stopKey(it.id) }) { stop ->
                        val nearbyStop = nearby.firstOrNull { stopKey(it.id) == stopKey(stop.id) }
                        val favorite = savedStops.isFavorite(stop)
                        val recent = savedStops.recent.any { stopKey(it.id) == stopKey(stop.id) }
                        val isSelected = selected?.let { stopKey(it.id) == stopKey(stop.id) } == true
                        Surface(shape = RoundedCornerShape(16.dp), color = Panel) {
                            Row(Modifier.fillMaxWidth().clickable(enabled = !selecting, role = Role.Button) { choose(stop) }.heightIn(min = 68.dp).padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(when { favorite -> Icons.Outlined.StarOutline; nearbyStop != null -> Icons.Outlined.NearMe
                                    recent -> Icons.Outlined.History; else -> Icons.Outlined.LocationOn }, null, tint = Lime)
                                Column(Modifier.weight(1f)) {
                                    Text(shortName(stop.name), fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    Text(when {
                                        isSelected -> "Ausgewählt"
                                        favorite -> "Favorit"
                                        nearbyStop != null -> "In deiner Nähe" + (nearbyStop.distance?.let { " · $it m" } ?: "")
                                        recent -> "Zuletzt gewählt"
                                        else -> "Suchergebnis"
                                    }, color = Soft, fontSize = 12.sp)
                                }
                                if (isSelected) Icon(Icons.Outlined.Check, "Ausgewählt", tint = Lime)
                            }
                        }
                    }
                    if (options.isEmpty() && !loading && error == null) item {
                        Text(if (trimmed.length < 2) "Suche eine Haltestelle mit mindestens zwei Buchstaben."
                            else if (completedQuery == trimmed) "Keine Haltestelle gefunden. Versuche einen anderen Namen." else "Suche wird vorbereitet …",
                            modifier = Modifier.padding(vertical = 20.dp), color = Soft, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteFullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Ink, content = content)
    }
}

@Composable
private fun RoutePanel(content: @Composable ColumnScope.() -> Unit) {
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun RouteSwitch(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            description?.let { Text(it, color = Soft, fontSize = 12.sp, lineHeight = 18.sp) }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RouteStopField(label: String, stop: Stop?, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Icon(if (label == "Start") Icons.Outlined.TripOrigin else Icons.Outlined.LocationOn, null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, color = Soft)
            Text(stop?.let { shortName(it.name) } ?: "Haltestelle wählen", fontWeight = FontWeight.Medium)
        }
        Icon(Icons.Outlined.Search, null, tint = Soft)
    }
}

@Composable
private fun RouteTimeButton(label: String, minute: Int, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 68.dp), shape = RoundedCornerShape(16.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Soft, fontSize = 12.sp)
            Text(routeClock(minute), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun RouteNativeTimePicker(field: String, minute: Int, onTime: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val currentOnTime by rememberUpdatedState(onTime)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(context, field) {
        val dialog = TimePickerDialog(context, { _, hour, min -> currentOnTime(hour * 60 + min) }, minute / 60, minute % 60, true)
        dialog.setTitle(if (field == "start") "Beginn" else "Ende")
        dialog.setOnDismissListener { currentOnDismiss() }
        dialog.show()
        onDispose { dialog.setOnDismissListener(null); dialog.dismiss() }
    }
}

private val routeDayNames = listOf("Mo" to "Montag", "Di" to "Dienstag", "Mi" to "Mittwoch", "Do" to "Donnerstag",
    "Fr" to "Freitag", "Sa" to "Samstag", "So" to "Sonntag")
private fun routeClock(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)
private fun routeDaysLabel(days: Set<Int>): String = when (days) {
    (1..7).toSet() -> "Täglich"
    (1..5).toSet() -> "Mo–Fr"
    setOf(6, 7) -> "Sa–So"
    else -> days.sorted().mapNotNull { routeDayNames.getOrNull(it - 1)?.first }.joinToString(", ")
}
private fun routeTimeLabel(start: Int, end: Int): String = if (start == end) "Ganztägig"
    else "${routeClock(start)}–${routeClock(end)}" + if (end < start) " (+1 Tag)" else ""

@Composable
internal fun routeColor(value: String): Color = when (value) {
    // Darkened pastels: on the light page background these keep >= 3:1 for icons/graphics (WCAG non-text).
    "blue" -> Color(0xFF1F6FBE); "violet" -> Color(0xFF6C4BD8); "orange" -> Color(0xFFB45F00)
    "pink" -> Color(0xFFC2187A); "teal" -> Color(0xFF00796B); "red" -> Color(0xFFC62828)
    "yellow" -> Color(0xFF8A6D00); else -> if (value.startsWith("#")) {
        val parsed = runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Lime)
        // A very light custom pastel is darkened so it stays readable as an icon on the light theme.
        if (parsed.luminance() > 0.72f) parsed.copy(
            red = parsed.red * 0.55f, green = parsed.green * 0.55f, blue = parsed.blue * 0.55f) else parsed
    } else Lime
}
private fun routeColorName(value: String): String = when (value) {
    "blue" -> "Blau"; "violet" -> "Violett"; "orange" -> "Orange"; "pink" -> "Pink"
    "teal" -> "Türkis"; "red" -> "Rot"; "yellow" -> "Gelb"; else -> "NEW"
}
internal fun routeIcon(value: String) = when (value) {
    "school" -> Icons.Outlined.School; "home" -> Icons.Outlined.Home; "work" -> Icons.Outlined.WorkOutline
    "sport" -> Icons.Outlined.FitnessCenter; "star" -> Icons.Outlined.StarOutline; else -> Icons.Outlined.DirectionsBus
}
private fun routeIconName(value: String): String = when (value) {
    "school" -> "Schule"; "home" -> "Zuhause"; "work" -> "Arbeit"; "sport" -> "Sport"; "star" -> "Stern"; else -> "Bus"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtraRouteWindow(window: RouteWindow, onChange: (RouteWindow) -> Unit) {
    var timeField by rememberSaveable { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        routeDayNames.forEachIndexed { index, day ->
            val number = index + 1
            FilterChip(selected = number in window.days, onClick = {
                onChange(window.copy(days = if (number in window.days) window.days - number else window.days + number))
            }, label = { Text(day.first) }, modifier = Modifier.semantics { contentDescription = day.second })
        }
    }
    if (window.days.isEmpty()) Text("Wähle mindestens einen Tag.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
    RouteSwitch("Ganztägig", null, window.startMinute == window.endMinute) { allDay ->
        onChange(window.copy(endMinute = if (allDay) window.startMinute else (window.startMinute + 120) % 1440))
    }
    if (window.startMinute != window.endMinute) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RouteTimeButton("Von", window.startMinute, Modifier.weight(1f)) { timeField = "start" }
        RouteTimeButton("Bis", window.endMinute, Modifier.weight(1f)) { timeField = "end" }
    }
    if (window.endMinute < window.startMinute) Text("Ende am Folgetag; die Wochentage gelten für den Start.", color = Soft, fontSize = 12.sp)
    timeField?.let { field ->
        RouteNativeTimePicker(field, if (field == "start") window.startMinute else window.endMinute,
            onTime = { minute -> onChange(if (field == "start") window.copy(startMinute = minute) else window.copy(endMinute = minute)); timeField = null },
            onDismiss = { timeField = null })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TemporaryDestinationDialog(
    plan: RoutePlan,
    savedStops: SavedStopsState,
    nearby: List<Stop>,
    searchStops: suspend (String) -> List<Stop>,
    resolveStop: suspend (Stop) -> Stop,
    onDismiss: () -> Unit,
    onSave: (TemporaryDestination?) -> Unit
) {
    val today = remember { LocalDate.now(ZoneId.of("Europe/Berlin")) }
    val existing = plan.activeTemporaryDestination(today)
    // Persist stop as primitive JSON (Stop itself is not saveable); rotation keeps the choice.
    var stopJson by rememberSaveable(plan.id) { mutableStateOf(existing?.stop?.let { org.json.JSONObject().put("id", it.id).put("name", it.name) }?.toString()) }
    var stop by remember(plan.id, stopJson) { mutableStateOf(runCatching { stopJson?.let { val o = org.json.JSONObject(it); Stop(o.getString("id"), o.getString("name")) } }.getOrNull() ?: existing?.stop) }
    var preset by rememberSaveable(plan.id) {
        mutableStateOf(
            when {
                existing == null -> "week"
                existing.startDate == existing.endDate -> "today"
                existing.endDate.isAfter(today.plusDays(7)) -> "two_weeks"
                else -> "week"
            }
        )
    }
    var label by rememberSaveable(plan.id) { mutableStateOf(existing?.label.orEmpty()) }
    var pickingStop by rememberSaveable(plan.id) { mutableStateOf(false) }

    val selectedRange = remember(preset, today, existing) {
        when (preset) {
            "today" -> today to today
            "two_weeks" -> today to today.plusDays(13)
            // Preserve an existing end date instead of silently resetting it to this week's end.
            else -> today to (existing?.takeIf { it.startDate == today || !it.startDate.isAfter(today) }?.endDate
                ?: TemporaryDestinationPresets.thisWeek(plan.destination, today).endDate)
        }
    }
    val validation = when {
        stop == null -> "Wähle eine Haltestelle als zeitweises Ziel."
        stopKey(stop!!.id) == stopKey(plan.origin.id) -> "Das zeitweise Ziel muss sich vom Start unterscheiden."
        stopKey(stop!!.id) == stopKey(plan.destination.id) -> "Das entspricht bereits deinem normalen Ziel."
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zeitweises Ziel") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Für \u201e${plan.name}\u201c steigst du eine Zeit lang woanders aus. Danach gilt wieder ${shortName(plan.destination.name)}.",
                    color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
                RouteStopField("Zeitweises Ziel", stop, onClick = { pickingStop = true })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = preset == "today", onClick = { preset = "today" }, label = { Text("Nur heute") })
                    FilterChip(selected = preset == "week", onClick = { preset = "week" }, label = { Text("Diese Woche") })
                    FilterChip(selected = preset == "two_weeks", onClick = { preset = "two_weeks" }, label = { Text("2 Wochen") })
                }
                Text(if (selectedRange.first == selectedRange.second) "Gilt nur heute, ${TempDateFormat.format(selectedRange.first)}"
                    else "Gilt vom ${TempDateFormat.format(selectedRange.first)} bis ${TempDateFormat.format(selectedRange.second)}",
                    color = Soft, fontSize = 13.sp)
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(40) },
                    label = { Text("Hinweis (optional)") },
                    placeholder = { Text(stringResource(R.string.route_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                validation?.let { Text(it, color = Soft, fontSize = 13.sp) }
                // Outside the button row so three actions never squeeze side by side at large font sizes.
                if (existing != null) TextButton(onClick = { onSave(null) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Wieder normales Ziel")
                }
            }
        },
        confirmButton = {
            Button(
                enabled = validation == null,
                onClick = {
                    val chosen = stop ?: return@Button
                    onSave(TemporaryDestination(chosen, selectedRange.first, selectedRange.second, label.trim()))
                },
                shape = ControlShape,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("Speichern") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
        }
    )

    if (pickingStop) {
        RouteStopPicker(
            title = "Zeitweises Ziel wählen",
            field = "temp-destination-${plan.id}",
            selected = stop,
            savedStops = savedStops,
            nearby = nearby,
            searchStops = searchStops,
            resolveStop = resolveStop,
            onDismiss = { pickingStop = false },
            onSelect = { chosen ->
                stop = chosen
                stopJson = org.json.JSONObject().put("id", chosen.id).put("name", chosen.name).toString()
                pickingStop = false
            }
        )
    }
}

/** Save primitive JSON rather than placing non-Parcelable Stop objects in the instance state. */
private data class RouteDraft(
    val id: String = UUID.randomUUID().toString(), val name: String = "", val origin: Stop? = null, val destination: Stop? = null,
    val match: RouteMatch = RouteMatch.STOP, val line: String = "", val days: Set<Int> = (1..5).toSet(),
    val startMinute: Int = 6 * 60, val endMinute: Int = 9 * 60, val allDay: Boolean = false,
    val enabled: Boolean = true, val nearbyOnly: Boolean = true,
    val additionalWindows: List<RouteWindow> = emptyList(), val color: String = "new", val icon: String = "bus",
    val walkingMinutes: Int = 5, val bufferMinutes: Int = 2, val schoolOnly: Boolean = false, val manualOnly: Boolean = false,
    val excludedDates: String = "", val alternateRouteId: String? = null, val order: Int = 0,
    val temporaryDestination: TemporaryDestination? = null, val morningCheck: Boolean = false
) {
    private fun lines(): Set<String> = line.split(Regex("[,;/\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    private fun dates(): Set<String> = excludedDates.split(Regex("[,;\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    fun validationError(): String? = when {
        name.isBlank() -> "Gib dieser Richtung einen Namen."
        origin == null || destination == null -> "Wähle Start und Ziel aus den Haltestellen."
        stopKey(origin.id) == stopKey(destination.id) -> "Start und Ziel müssen verschieden sein."
        days.isEmpty() -> "Wähle mindestens einen Wochentag."
        additionalWindows.any { !it.valid() } -> "Prüfe die Tage und Zeiten deiner weiteren Zeitfenster."
        !RoutePlans.validColor(color) -> "Eigene Farbe bitte als #RRGGBB angeben."
        match == RouteMatch.LINE && lines().isEmpty() -> "Gib eine Linie ein."
        lines().size > RoutePlans.MAX_LINES || lines().any { it.length > RoutePlans.MAX_LINE_LENGTH } -> "Bis zu ${RoutePlans.MAX_LINES} Linien, jeweils höchstens ${RoutePlans.MAX_LINE_LENGTH} Zeichen."
        dates().size > 365 || dates().any { runCatching { LocalDate.parse(it).toString() != it }.getOrDefault(true) } -> "Freie Tage bitte als JJJJ-MM-TT angeben."
        else -> null
    }
    fun toPlan(): RoutePlan? = if (validationError() != null) null else RoutePlan(id = id, name = name.trim(),
        origin = origin!!, destination = destination!!, match = match, line = lines().firstOrNull().orEmpty(),
        window = RouteWindow(days = days, startMinute = startMinute, endMinute = if (allDay) startMinute else endMinute),
        enabled = enabled, nearbyOnly = nearbyOnly,
        windows = if (additionalWindows.isEmpty()) emptyList() else listOf(RouteWindow(days, startMinute, if (allDay) startMinute else endMinute)) + additionalWindows,
        allowedLines = lines().takeIf { it.size > 1 }.orEmpty(), color = color, icon = icon,
        walkingMinutes = walkingMinutes, bufferMinutes = bufferMinutes, schoolOnly = schoolOnly, manualOnly = manualOnly,
        excludedDates = dates(), alternateRouteId = alternateRouteId, order = order,
        temporaryDestination = temporaryDestination, morningCheck = morningCheck)
    fun encode(): String = JSONObject().apply {
        put("id", id); put("name", name); put("origin", origin?.toDraftJson()); put("destination", destination?.toDraftJson())
        put("match", match.name); put("line", line); put("days", JSONArray(days.sorted()))
        put("start", startMinute); put("end", endMinute); put("allDay", allDay); put("enabled", enabled); put("nearbyOnly", nearbyOnly)
        put("additionalWindows", JSONArray(additionalWindows.map { window -> JSONObject().apply {
            put("days", JSONArray(window.days.sorted())); put("start", window.startMinute); put("end", window.endMinute)
        } }))
        put("color", color); put("icon", icon); put("walkingMinutes", walkingMinutes); put("bufferMinutes", bufferMinutes)
        put("schoolOnly", schoolOnly); put("manualOnly", manualOnly); put("excludedDates", excludedDates)
        put("alternateRouteId", alternateRouteId); put("order", order); put("morningCheck", morningCheck)
        temporaryDestination?.let { temp ->
            put("temporaryDestination", JSONObject().apply {
                put("stop", temp.stop.toDraftJson())
                put("startDate", temp.startDate.toString())
                put("endDate", temp.endDate.toString())
                put("label", temp.label)
            })
        }
    }.toString()
    companion object {
        fun from(plan: RoutePlan): RouteDraft {
            val first = plan.effectiveWindows().first()
            return RouteDraft(plan.id, plan.name, plan.origin, plan.destination,
                plan.match, plan.lineLabel(), first.days, first.startMinute, first.endMinute,
                first.startMinute == first.endMinute, plan.enabled, plan.nearbyOnly,
                plan.effectiveWindows().drop(1), plan.color, plan.icon, plan.walkingMinutes, plan.bufferMinutes, plan.schoolOnly,
                plan.manualOnly, plan.excludedDates.sorted().joinToString(", "), plan.alternateRouteId, plan.order,
                plan.temporaryDestination, plan.morningCheck)
        }
        fun decode(value: String): RouteDraft = runCatching {
            val obj = JSONObject(value)
            val days = obj.getJSONArray("days").let { a -> (0 until a.length()).map { a.getInt(it) }.filter { it in 1..7 }.toSet() }
            val temp = obj.optJSONObject("temporaryDestination")?.let { t ->
                runCatching {
                    TemporaryDestination(
                        stop = t.getJSONObject("stop").toDraftStop(),
                        startDate = LocalDate.parse(t.getString("startDate")),
                        endDate = LocalDate.parse(t.getString("endDate")),
                        label = t.optString("label")
                    )
                }.getOrNull()
            }
            RouteDraft(obj.getString("id"), obj.optString("name"), obj.optJSONObject("origin")?.toDraftStop(),
                obj.optJSONObject("destination")?.toDraftStop(), RouteMatch.valueOf(obj.getString("match")), obj.optString("line"),
                days, obj.getInt("start").coerceIn(0, 1439), obj.getInt("end").coerceIn(0, 1439),
                obj.optBoolean("allDay"), obj.optBoolean("enabled", true), obj.optBoolean("nearbyOnly", true),
                obj.optJSONArray("additionalWindows")?.let { array -> (0 until array.length()).map { i ->
                    val window = array.getJSONObject(i)
                    val selected = window.getJSONArray("days").let { d -> (0 until d.length()).map { d.getInt(it) }.toSet() }
                    RouteWindow(selected, window.getInt("start"), window.getInt("end"))
                } }.orEmpty(), obj.optString("color", "new"), obj.optString("icon", "bus"),
                obj.optInt("walkingMinutes", 5), obj.optInt("bufferMinutes", 2), obj.optBoolean("schoolOnly"), obj.optBoolean("manualOnly"),
                obj.optString("excludedDates"), obj.optString("alternateRouteId").takeIf { it.isNotBlank() && it != "null" }, obj.optInt("order", 0),
                temp, obj.optBoolean("morningCheck"))
        }.getOrElse { RouteDraft() }
    }
}

private fun Stop.toDraftJson(): JSONObject = JSONObject().apply {
    put("id", id); put("name", name)
    point?.let { put("lat", it.lat); put("lon", it.lon) }
}
private fun JSONObject.toDraftStop(): Stop = Stop(getString("id"), getString("name"),
    if (has("lat") && has("lon")) GeoPoint(getDouble("lat"), getDouble("lon")) else null)

package de.luca.mitfahrt.wear

import androidx.compose.runtime.rememberCoroutineScope

import kotlinx.coroutines.launch

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.wear.compose.foundation.LocalReduceMotion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.*
import de.luca.mitfahrt.shared.WatchFaceMapSnapshot
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.independentSchedule
import de.luca.mitfahrt.shared.WatchCommand
import de.luca.mitfahrt.shared.WatchDeparture
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.Clock
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val Lime = Color(0xFFFF9BC7)
internal val Ink = Color(0xFF21132A)
internal val Panel = Color(0xFF281E48)
internal val Soft = Color(0xFFCAC0D0)
internal val Amber = Color(0xFFFFCB83)
internal val WatchBerry = Color(0xFFB40055)

internal object WatchStillMotion : MotionScheme {
    override fun <T> defaultSpatialSpec() = androidx.compose.animation.core.snap<T>()
    override fun <T> fastSpatialSpec() = androidx.compose.animation.core.snap<T>()
    override fun <T> slowSpatialSpec() = androidx.compose.animation.core.snap<T>()
    override fun <T> defaultEffectsSpec() = androidx.compose.animation.core.snap<T>()
    override fun <T> fastEffectsSpec() = androidx.compose.animation.core.snap<T>()
    override fun <T> slowEffectsSpec() = androidx.compose.animation.core.snap<T>()
}

@Composable
internal fun WatchTheme(reduceMotion: Boolean, content: @Composable () -> Unit) {
    val reduce = reduceMotion || LocalReduceMotion.current || !android.animation.ValueAnimator.areAnimatorsEnabled()
    val scheme = remember(reduce) { if (reduce) WatchStillMotion else MotionScheme.expressive() }
    CompositionLocalProvider(LocalReduceMotion provides reduce) {
        MaterialTheme(motionScheme = scheme, colorScheme = ColorScheme(primary = Lime, onPrimary = Ink, primaryContainer = Panel,
            onPrimaryContainer = Color.White, background = Color.Black, onBackground = Color.White,
            surfaceContainer = Panel, onSurface = Color.White, onSurfaceVariant = Soft), content = content)
    }
}

@Composable
fun WatchScreen(
    store: WatchStore,
    onRefresh: () -> Unit,
    onCommand: (WatchCommand) -> Unit = {},
    requestedView: String? = null,
    requestedViewToken: Int = 0,
    clock: Clock = Clock.systemUTC()
) {
    val ride by store.ride.collectAsStateWithLifecycle()
    val watchFaceMap by store.watchFaceMap.collectAsStateWithLifecycle()
    val syncMessage by store.syncMessage.collectAsStateWithLifecycle()
    val refreshing by store.refreshing.collectAsStateWithLifecycle()
    val library by store.library.collectAsStateWithLifecycle()
    val commandBusy by store.commandBusy.collectAsStateWithLifecycle()
    val commandFeedback by store.commandFeedback.collectAsStateWithLifecycle()
    var view by remember { mutableStateOf(requestedView ?: WatchActivity.VIEW_ACTIVE) }
    val journey = library.settings["journey_key"].orEmpty()
    val vrrEnabled = DirectVrr.isAllowed(library.settings)
    val identity = DepartureIdentity.from(library.settings)
    val revision = store.sourceRevision
    var confirmation by remember(journey, library.selected, library.departures, vrrEnabled) {
        mutableStateOf<WatchDeparture?>(null)
    }
    var confirmStop by remember(journey) { mutableStateOf(false) }
    var showProvenance by remember(journey) { mutableStateOf(false) }
    // A delayed reply belongs to the identity and permission revision at the time of the request.
    var pendingStart by remember(vrrEnabled) { mutableStateOf<String?>(null) }
    var direct by remember(revision, identity) { mutableStateOf<DirectDeparture?>(null) }
    var directBusy by remember(revision, identity) { mutableStateOf(false) }
    var directMessage by remember(revision, identity) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(requestedViewToken) {
        if (requestedViewToken > 0 && !requestedView.isNullOrBlank()) {
            view = requestedView
        }
    }
    LaunchedEffect(journey, commandFeedback, commandBusy) {
        val sent = pendingStart ?: return@LaunchedEffect
        when (WatchStartFlow.resolve(sent, journey, commandFeedback != null && !commandBusy, commandFeedback)) {
            WatchStartFlow.Result.DONE -> { pendingStart = null; view = "active" }
            WatchStartFlow.Result.FAILED -> pendingStart = null
            WatchStartFlow.Result.WAITING -> Unit
        }
    }
    LaunchedEffect(library.settings["watch_start"]) {
        if (requestedViewToken == 0) view = library.settings["watch_start"] ?: "active"
    }
    val allowedActions = library.settings["watch_actions"].orEmpty().ifEmpty { "board,arrival,stop" }.split(',').toSet()

    var now by remember(clock) { mutableStateOf(clock.instant()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, clock) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { now = clock.instant(); delay(1000) }
        }
    }
    val state = key(view, journey) { rememberTransformingLazyColumnState() }
    // Select the newest ride snapshot and keep richer v2 metadata over v1 library duplicates.
    val activeRide = selectActiveWatchRide(ride, library)
    val context = androidx.compose.ui.platform.LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val language = library.settings["app_language"]
    val resources = remember(context, language, configuration) { context.watchResources(library) }
    val boardFresh = library.choicesFresh(now)
    fun startIfCurrent(departure: WatchDeparture) {
        val latest = store.library.value
        if (!latest.canStart(departure, journey, library.selected, clock.instant()) ||
            store.commandBusy.value || pendingStart != null) return
        store.commandFeedback.value = null
        pendingStart = journey
        onCommand(WatchCommand("start", departure.id, journey, latest.selected))
        confirmation = null
    }
    LaunchedEffect(pendingStart) {
        if (pendingStart != null) {
            delay(25_000)
            pendingStart = null
            store.commandFeedback.value = resources.getString(R.string.watch_start_timeout)
        }
    }
    WatchTheme(library.settings["reduce_motion"] == "true") {
        if (view == WatchActivity.VIEW_MAP) {
            val mapMode = library.settings["watch_map_mode"] ?: "focus"
            WatchLiveMapView(
                resources = resources,
                map = watchFaceMap?.forRide(activeRide),
                ride = activeRide,
                now = now,
                mapMode = mapMode,
                refreshing = refreshing,
                commandBusy = commandBusy,
                canBoard = activeRide?.active == true && activeRide.boarded == false && "board" in allowedActions,
                onBoard = { onCommand(WatchCommand("board", journey = journey)) },
                onToggleMapMode = { onCommand(WatchCommand("map_mode", journey = journey)) },
                onRefresh = onRefresh,
                onBackToRide = { view = WatchActivity.VIEW_ACTIVE }
            )
            return@WatchTheme
        }
        AppScaffold {
            ScreenScaffold(scrollState = state, edgeButton = {
                EdgeButton(onClick = onRefresh, enabled = !refreshing) {
                    Text(if (refreshing) resources.getString(R.string.connecting) else resources.getString(R.string.refresh), maxLines = 1)
                }
            }) { padding ->
                TransformingLazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val current = activeRide
                    val leaveLabel = resources.leaveGuidance(library, now)
                    val hubPlatform = resources.platformLabel(library.settings["hub_platform"].orEmpty())
                    val missedPrompt = library.settings["missed_prompt"] == "true"
                    val handoff = library.currentHandoff(now)
                    val handoffLine = handoff?.line.orEmpty()
                    val altBusLine = library.settings["alt_bus_line"].orEmpty()
                    val altBusDest = library.settings["alt_bus_dest"].orEmpty()
                    val altBusTarget = library.settings["alt_bus_target"].orEmpty()
                    val quickRouteId = library.settings["quick_route_id"].orEmpty()
                    val quickRouteName = library.settings["quick_route_name"].orEmpty()

                    // With a running ride or transfer handoff the glance starts with the ride itself; switching views comes after it.
                    val rideFirst = view == "active" && (current?.active == true || handoffLine.isNotBlank())
                    val navigation: androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope.() -> Unit = {
                        if (view != "active") item { FilledTonalButton(onClick = { view = "active" }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.back_to_trip)) } }
                        if (view != "routes") item { FilledTonalButton(onClick = { view = "routes" }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.routes)) } }
                        if (view != "favorites") item { FilledTonalButton(onClick = { view = "favorites" }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.stops)) } }
                    }
                    if (!rideFirst) navigation()
                    if (!vrrEnabled) item { StatusText(resources.getString(R.string.vrr_off), Soft) }
                    if (view == "targets") {
                        item { StatusText(resources.getString(R.string.exit_target), Lime) }
                        library.targets.forEach { target -> item {
                            FilledTonalButton(onClick = { onCommand(WatchCommand("target", target.index.toString(), journey,
                                library.settings["stops_revision"].orEmpty())); view = "active" },
                                enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) { Text(target.name, maxLines = 2) }
                        } }
                    } else if (view != "active") {
                        val kind = if (view == "routes") "route" else "stop"
                        val entries = library.entries.filter { it.kind == kind }
                        if (entries.isEmpty()) item { StatusText(resources.getString(if (kind == "route") R.string.no_routes else R.string.no_stops), Soft) }
                        entries.forEach { entry -> item {
                            FilledTonalButton(onClick = { confirmation = null; onCommand(WatchCommand("browse", "${entry.kind}/${entry.id}")) },
                                enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) {
                                Column {
                                    Text(entry.title, maxLines = 2)
                                    Text(if (entry.kind == "stop") resources.getString(R.string.trip_track_stop) else entry.detail, fontSize = 12.sp, color = Soft, maxLines = 2)
                                }
                            }
                        } }
                        if (library.selected.startsWith("$kind/")) {
                            item { StatusText(resources.getString(R.string.accessibility_departures), Lime) }
                            val old = !boardFresh
                            if (old && library.departures.isNotEmpty()) item { StatusText(resources.getString(R.string.stale_refresh), Amber) }
                            if (library.localChoices) item { StatusText(resources.getString(R.string.local_preview), Soft) }
                            library.departures.forEach { departure -> item {
                                FilledTonalButton(onClick = { confirmation = departure },
                                    enabled = !commandBusy && pendingStart == null && library.canStart(departure, journey, library.selected, now),
                                    modifier = Modifier.fillMaxWidth()) {
                                    Column {
                                        Text("${departure.line} → ${departure.destination}", maxLines = 2)
                                        Text(listOfNotNull(departure.at?.takeUnless { departure.live && old }?.atZone(ZoneId.of("Europe/Berlin"))?.format(DateTimeFormatter.ofPattern("HH:mm")),
                                            resources.getString(when {
                                                departure.cancelled -> R.string.status_cancelled
                                                departure.live && old -> R.string.status_stale
                                                departure.live -> R.string.nav_live
                                                else -> R.string.nav_schedule
                                            })).joinToString(" · "), fontSize = 12.sp, color = Soft)
                                    }
                                }
                            } }
                            if (library.departures.isEmpty()) item { StatusText(library.message.ifEmpty { resources.getString(R.string.empty_board) }, Soft) }
                        }
                    } else if (current?.active != true) {
                        if (handoff != null) {
                            item {
                                WatchPanel {
                                    Text(resources.getString(R.string.next_leg), color = Lime, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(4.dp))
                                    Text("$handoffLine → ${handoff.destination}", style = MaterialTheme.typography.titleMedium, maxLines = 2)
                                    val detail = listOfNotNull(
                                        handoff.stop.takeIf { it.isNotBlank() }?.let { resources.getString(R.string.transfer_from, it) },
                                        handoff.platform.takeIf { it.isNotBlank() }?.let { resources.platformLabel(it) }
                                    ).joinToString(" · ")
                                    if (detail.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(detail, color = Soft, fontSize = 12.sp, maxLines = 2)
                                    }
                                }
                            }
                            item {
                                Button(
                                    onClick = { onCommand(WatchCommand("next_leg", journey = journey, contextId = handoff.contextId)) },
                                    enabled = !commandBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(resources.getString(R.string.transfer_continue, handoffLine), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            }
                        } else if (quickRouteId.isNotBlank() && quickRouteName.isNotBlank()) {
                            val quickDeps = if (boardFresh && vrrEnabled && !library.localChoices && library.selected == "route/$quickRouteId") library.departures.filter { !it.cancelled }.take(2) else emptyList()
                            item {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(quickRouteName, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = Lime, maxLines = 2)
                                    if (quickDeps.isEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(resources.getString(R.string.quick_start), textAlign = TextAlign.Center, color = Soft, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if (quickDeps.isNotEmpty()) {
                                quickDeps.forEachIndexed { idx, dep ->
                                    item {
                                        val timeLabel = dep.at?.atZone(ZoneId.of("Europe/Berlin"))?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty()
                                        val onStart = { startIfCurrent(dep) }
                                        if (idx == 0) {
                                            Button(onClick = onStart, enabled = !commandBusy && pendingStart == null, modifier = Modifier.fillMaxWidth()) {
                                                Text(resources.getString(R.string.start_trip, dep.line, timeLabel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        } else {
                                            FilledTonalButton(onClick = onStart, enabled = !commandBusy && pendingStart == null, modifier = Modifier.fillMaxWidth()) {
                                                Text("${dep.line} · $timeLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            } else {
                                item {
                                    Button(
                                        onClick = { onCommand(WatchCommand("browse", "route/$quickRouteId")); view = "routes" },
                                        enabled = !commandBusy,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(resources.getString(R.string.load_board)) }
                                }
                            }
                        } else {
                            item {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(resources.getString(R.string.no_trip), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = Lime)
                                    Spacer(Modifier.height(12.dp))
                                    Text(resources.getString(R.string.select_phone), textAlign = TextAlign.Center, color = Soft, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    } else {
                        if (current.demo) item { StatusText(resources.getString(R.string.source_demo), Lime) }
                        val dataState = WatchFreshness.state(current, now)
                        val noSource = !vrrEnabled && !current.independentSchedule
                        if (!noSource && dataState != WatchDataState.LIVE) item {
                            val clock = WatchFreshness.clock(current.fetchedAt ?: current.sentAt)
                            StatusText(when {
                                dataState == WatchDataState.EXPIRED -> resources.getString(R.string.source_expired)
                                !current.running -> resources.getString(R.string.watch_paused, clock)
                                else -> resources.getString(R.string.watch_offline, clock)
                            }, Amber)
                        }
                        if (noSource || dataState != WatchDataState.EXPIRED || current.usablePositionEstimate(now) != null) item {
                            RideHero(
                                resources = resources, ride = current,
                                now = now,
                                noSource = noSource,
                                large = library.settings["watch_detail"] != "detail",
                                leaveLabel = leaveLabel.takeIf { !current.boarded },
                                hubPlatform = hubPlatform.takeIf { !current.boarded }
                            )
                        }
                        // Include the time at which the phone sent this snapshot.
                        item {
                            val detailState = resources.getString(if (showProvenance) R.string.time_source_expanded else R.string.time_source_collapsed)
                            FilledTonalButton(onClick = { showProvenance = !showProvenance },
                                modifier = Modifier.fillMaxWidth().semantics { stateDescription = detailState }) {
                                Text(resources.getString(R.string.time_source_title), textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(), maxLines = 4)
                            }
                        }
                        if (showProvenance) {
                            val provenance = WatchProvenance.from(current, now)
                            val age = when (val seconds = provenance.ageSeconds) {
                                null -> resources.getString(R.string.source_missing)
                                in 0L..4L -> resources.getString(R.string.source_now)
                                in 5L..59L -> resources.getString(R.string.source_seconds, seconds)
                                else -> resources.counted(R.plurals.source_minutes, seconds / 60)
                            }
                            item { StatusText(resources.getString(R.string.source_schedule, WatchProvenance.clock(provenance.plannedAt)), Soft) }
                            item { StatusText(resources.getString(R.string.source_time, WatchProvenance.clock(provenance.displayedAt), resources.getString(provenance.badge)), Lime) }
                            item { StatusText(resources.getString(provenance.basis), Soft) }
                            item { StatusText(resources.getString(R.string.source_name, resources.watchSource(current, now).ifBlank { resources.getString(R.string.source_generic) }), Soft) }
                            item { StatusText(resources.getString(R.string.source_age, age), Soft) }
                            item { StatusText(resources.getString(R.string.source_phone, WatchProvenance.clock(provenance.phoneSentAt)), Lime) }
                        }
                        // Alternate bus suggestion right on the wrist.
                        if (altBusLine.isNotBlank()) {
                            item {
                                WatchPanel {
                                    Text(resources.getString(R.string.trip_alt_bus, altBusLine), color = Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    if (altBusDest.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(resources.getString(R.string.trip_alt_towards, altBusDest), color = Color.White, fontSize = 12.sp, maxLines = 2)
                                    }
                                    if (altBusTarget.isNotBlank()) {
                                        Text(resources.getString(R.string.trip_alt_target, altBusTarget), color = Soft, fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            }
                            item {
                                Button(onClick = { onCommand(WatchCommand("switch_alternate", journey = journey)) }, enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text(resources.getString(R.string.trip_alt_switch, altBusLine))
                                }
                            }
                            item {
                                FilledTonalButton(onClick = { onCommand(WatchCommand("dismiss_alternate", journey = journey)) }, enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text(resources.getString(R.string.trip_alt_keep))
                                }
                            }
                        }
                        // Phase-aware primary one-button action directly below the hero.
                        if (!current.boarded && missedPrompt && !current.demo) {
                            item {
                                Button(onClick = { onCommand(WatchCommand("missed_passed", journey = journey)) }, enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text(resources.getString(R.string.trip_missed), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            item {
                                FilledTonalButton(onClick = { onCommand(WatchCommand("missed_full", journey = journey)) }, enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text(resources.getString(R.string.trip_full), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else if (!current.boarded && "board" in allowedActions) {
                            item {
                                Button(onClick = { onCommand(WatchCommand("board", journey = journey)) }, enabled = !commandBusy,
                                    modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.on_bus)) }
                            }
                        } else if (current.boarded && current.nextStop.isBlank() && "target" in allowedActions) {
                            item {
                                Button(onClick = { view = "targets" }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.choose_exit)) }
                            }
                        }
                        item {
                            FilledTonalButton(
                                onClick = { view = WatchActivity.VIEW_MAP },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(resources.getString(R.string.full_map)) }
                        }
                        // Without the phone, the watch may ask VRR itself, but only if VRR is enabled and only for this exact departure.
                        if (vrrEnabled && dataState != WatchDataState.LIVE && !current.boarded && identity != null &&
                            current.sentAt <= library.sentAt) {
                            direct?.takeIf { now.epochSecond - it.fetchedAt.epochSecond in -1..120 }?.let { result -> item {
                                val label = if (result.cancelled) resources.getString(R.string.direct_cancelled)
                                    else resources.getString(if (result.live) R.string.direct_live else R.string.nav_schedule) +
                                        " " + WatchFreshness.clock(result.at)
                                StatusText(label + " · " + resources.getString(R.string.direct_updated, WatchFreshness.clock(result.fetchedAt)),
                                    if (result.cancelled) Amber else Lime)
                            } }
                            directMessage?.let { item { StatusText(resources.getString(it), Soft) } }
                            item {
                                FilledTonalButton(onClick = {
                                    val allowed = { store.isCurrentRequest(identity, revision) }
                                    if (allowed()) {
                                        directBusy = true
                                        directMessage = null
                                        scope.launch {
                                            try {
                                                val response = DirectVrr.fetch(identity, isEnabled = allowed)
                                                if (allowed()) {
                                                    direct = response
                                                    if (response == null) directMessage = R.string.direct_unclear
                                                }
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                if (allowed()) {
                                                    direct = null
                                                    directMessage = R.string.direct_offline
                                                }
                                            } finally { directBusy = false }
                                        }
                                    }
                                }, enabled = !directBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text(resources.getString(if (directBusy) R.string.querying_source else R.string.query_source))
                                }
                            }
                        }
                        if (current.boarded) item {
                            WatchPanel {
                                Text(resources.getString(R.string.next_stop), color = Soft, fontSize = 12.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(current.nextStop, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        if (!current.boarded && missedPrompt && "board" in allowedActions) item {
                            FilledTonalButton(onClick = { onCommand(WatchCommand("board", journey = journey)) }, enabled = !commandBusy,
                                modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.on_bus)) }
                        }
                        if ("arrival" in allowedActions) item {
                            FilledTonalButton(onClick = { onCommand(WatchCommand("arrival", journey = journey)) }, enabled = !commandBusy,
                                modifier = Modifier.fillMaxWidth()) { Text(resources.getString(if (current.boarded) R.string.trip_save_target else R.string.trip_save_start)) }
                        }
                        if ("target" in allowedActions) item { FilledTonalButton(onClick = { view = "targets" }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.exit_target)) } }
                        if ("stop" in allowedActions) item {
                            FilledTonalButton(onClick = { confirmStop = !confirmStop }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.end_trip)) }
                        }
                        if (confirmStop) item {
                            FilledTonalButton(onClick = { onCommand(WatchCommand("stop", journey = journey)); confirmStop = false },
                                enabled = !commandBusy, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.confirm_end)) }
                        }
                        if (!noSource && dataState != WatchDataState.EXPIRED) item {
                            val age = WatchProvenance.from(current, now).ageSeconds?.let { secs ->
                                if (secs < 60L) resources.getString(R.string.source_seconds, secs)
                                else resources.counted(R.plurals.source_minutes, secs / 60)
                            }
                            StatusText(listOfNotNull(resources.watchSource(current, now).takeIf { it.isNotBlank() },
                                current.fetchedAt?.let { resources.getString(R.string.data_stamp, WatchFreshness.clock(it)) },
                                age, current.delay.takeIf { it.isNotBlank() && !current.stale(now) }).joinToString(" · "), Soft)
                        }
                    }
                    confirmation?.takeIf { library.canStart(it, journey, library.selected, now) }?.let { departure ->
                        item { StatusText(if (current?.active == true) resources.getString(R.string.confirm_switch)
                            else resources.getString(R.string.confirm_track, departure.line), Lime) }
                        item { FilledTonalButton(onClick = { startIfCurrent(departure) },
                            enabled = !commandBusy && pendingStart == null, modifier = Modifier.fillMaxWidth()) {
                            Text(resources.getString(if (current?.active == true) R.string.switch_trip else R.string.track_trip))
                        } }
                        item { FilledTonalButton(onClick = { confirmation = null }, modifier = Modifier.fillMaxWidth()) { Text(resources.getString(R.string.cancel)) } }
                    }
                    if (pendingStart != null) item { StatusText(resources.getString(R.string.starting_trip), Soft) }
                    else if (commandBusy) item { StatusText(resources.getString(R.string.running_action), Soft) }
                    commandFeedback?.let { message -> item { StatusText(message, Amber) } }
                    if (library.settings["watch_show_connection"] != "false") syncMessage?.let { message -> item { StatusText(message, Amber) } }
                    if (rideFirst) navigation()
                }
            }
        }
    }
}

@Composable
private fun WatchLiveMapView(
    resources: android.content.res.Resources,
    map: WatchFaceMapSnapshot?,
    ride: WatchRide?,
    now: Instant,
    mapMode: String,
    refreshing: Boolean,
    commandBusy: Boolean,
    canBoard: Boolean = false,
    onBoard: () -> Unit = {},
    onToggleMapMode: () -> Unit,
    onRefresh: () -> Unit,
    onBackToRide: () -> Unit
) {
    val active = (map?.active == true) || (ride?.active == true)
    val copy = WatchFaceTransitFormat.format(resources, map, ride, now)
    val freshness = ride?.let { WatchFreshness.state(it, now) }
    val bitmap = remember(resources, map, ride, freshness, map?.stale(now)) {
        WatchFaceFallbackMapRenderer.rideImage(resources, map, ride, now)
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var showHud by remember { mutableStateOf(true) }
    val isFocusMode = mapMode != "overview"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showHud = !showHud },
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.2f
                        }
                    }
                )
            }
            .pointerInput(scale) {
                if (scale > 1.05f) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val maxShift = (size.width * (scale - 1f) / 2f).coerceAtLeast(0f)
                        offsetX = (offsetX + dragAmount.x).coerceIn(-maxShift, maxShift)
                        offsetY = (offsetY + dragAmount.y).coerceIn(-maxShift, maxShift)
                    }
                }
            }
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = resources.getString(R.string.map_full),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY
                    )
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(resources.getString(R.string.map_no_ride), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(resources.getString(R.string.map_no_ride_detail), color = Soft, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }

        // Minimal edge-to-edge HUD; single tap hides/shows overlays so the street map fills 100% of the dial.
        if (showHud && active) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp, start = 28.dp, end = 28.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC14171D))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(copy.primaryText, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(copy.secondaryTitle, color = Color(0xFFD0D5DF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (showHud) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (canBoard) {
                    CompactButton(onClick = onBoard, enabled = !commandBusy) {
                        Text(resources.getString(R.string.on_bus), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactButton(onClick = onBackToRide) {
                        Text(resources.getString(R.string.map_trip), fontSize = 11.sp)
                    }
                    if (active) {
                        CompactButton(onClick = onToggleMapMode, enabled = !commandBusy) {
                            Text(if (isFocusMode) resources.getString(R.string.map_route) else resources.getString(R.string.map_bus), fontSize = 11.sp)
                        }
                    }
                    CompactButton(onClick = onRefresh, enabled = !refreshing) {
                        Text(if (refreshing) "…" else resources.getString(R.string.map_refresh), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RideHero(
    resources: android.content.res.Resources,
    ride: WatchRide,
    now: Instant,
    noSource: Boolean = false,
    large: Boolean = true,
    leaveLabel: String? = null,
    hubPlatform: String? = null
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(WatchBerry).padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val header = listOfNotNull(
            hubPlatform?.takeIf { it.isNotBlank() },
            "${ride.line} → ${ride.destination}"
        ).joinToString(" · ")
        Text(header, modifier = Modifier.semantics { heading() }, color = Color.White, style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        val display = if (noSource) RideTimeDisplay("–", resources.getString(R.string.trip_missing_time))
            else rideTimeDisplay(resources, ride, now)
        val primaryValue = leaveLabel?.takeIf { it.isNotBlank() } ?: display.value
        val secondaryDetail = if (!leaveLabel.isNullOrBlank()) {
            resources.getString(R.string.trip_departure_detail, display.value, display.detail)
        } else {
            display.detail
        }
        Text(primaryValue, color = Color.White, fontSize = if (!large || primaryValue.length > 7) 24.sp else 36.sp, fontWeight = FontWeight.Bold,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = resources.getString(R.string.time_spoken, primaryValue, secondaryDetail) })
        Spacer(Modifier.height(4.dp))
        Text(secondaryDetail, color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun WatchPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Panel).padding(16.dp), content = content)
}

@Composable
private fun StatusText(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
}

private fun android.content.res.Resources.platformLabel(raw: String): String = when {
    raw == "Steig nicht angegeben" -> getString(R.string.missing_platform)
    raw.startsWith("Gleis ") -> getString(R.string.stop_track) + raw.removePrefix("Gleis")
    raw.startsWith("Steig ") -> getString(R.string.stop_platform) + raw.removePrefix("Steig")
    else -> raw
}

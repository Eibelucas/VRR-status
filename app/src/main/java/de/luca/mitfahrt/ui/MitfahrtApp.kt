package de.luca.mitfahrt.ui

import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import de.luca.mitfahrt.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import android.app.NotificationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.luca.mitfahrt.RideViewModel
import de.luca.mitfahrt.BuildConfig
import de.luca.mitfahrt.updates.UpdateState
import de.luca.mitfahrt.updates.UpdatePhase
import de.luca.mitfahrt.updates.UpdateInfo
import java.io.File
import de.luca.mitfahrt.SearchState
import de.luca.mitfahrt.ReportsState
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.ResolvedStopBoardEntry
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.tracking.RideNotifications
import de.luca.mitfahrt.tracking.NowBarSupport
import de.luca.mitfahrt.reports.displayDelay
import de.luca.mitfahrt.tracking.delayText
import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import de.luca.mitfahrt.data.BoardingPhase
import de.luca.mitfahrt.data.BoardingState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Containers that group content (Material 3 Expressive: 24 dp). */
internal val Shape = RoundedCornerShape(24.dp)
/** Buttons, fields and rows inside a container: 14 dp, clearly less round than the container. */
internal val ControlShape = RoundedCornerShape(14.dp)

/** Page of the active ride; reached from the ride bar above the navigation, not a tab of its own. */
private const val RIDE_PAGE = 4

@Composable
fun MitfahrtApp(
    incomingTracking: TrackingState, search: SearchState, vm: RideViewModel, notice: String?, updates: UpdateState,
    onCheckUpdate: () -> Unit, onDownloadUpdate: () -> Unit, onInstallUpdate: (File) -> Unit,
    onDismissNotice: () -> Unit, onMonitor: () -> Unit, onDemo: () -> Unit,
    onResume: () -> Unit, onStop: () -> Unit, onNearbyLocation: () -> Unit, onIntro: () -> Unit
) {
    val context = LocalContext.current
    val appResources = LocalResources.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    // Settings and ride updates arrive separately. A queued frame must already respect opt-out.
    val tracking = incomingTracking.forVrrSetting(settings.vrrEnabled())
    val dayOverrides by vm.dayOverrides.collectAsStateWithLifecycle()
    val schoolCalendar by vm.schoolCalendar.collectAsStateWithLifecycle()
    val reports by vm.reports.collectAsStateWithLifecycle()
    val lastRide by vm.lastRide.collectAsStateWithLifecycle()
    val arrivals by vm.arrivals.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    val routes by vm.routes.collectAsStateWithLifecycle()
    val routePlans by vm.routePlans.collectAsStateWithLifecycle()
    val dynamicSuggestions by vm.dynamicRouteSuggestions.collectAsStateWithLifecycle()
    val planDepartures by vm.planDepartures.collectAsStateWithLifecycle()
    val schoolTrips by vm.schoolTrips.collectAsStateWithLifecycle()
    val savedStops by vm.savedStops.collectAsStateWithLifecycle()
    val shownSavedStops = if (routePlans.automaticLearning) savedStops else savedStops.copy(recent = emptyList())
    val alertPreferences by vm.alertPreferences.collectAsStateWithLifecycle()
    val alternatives by vm.alternatives.collectAsStateWithLifecycle()
    val hapticTest by vm.hapticTest.collectAsStateWithLifecycle()
    val actionMessage by vm.actionMessage.collectAsStateWithLifecycle()
    val planner: de.luca.mitfahrt.TripPlannerViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val plannerForm by planner.form.collectAsStateWithLifecycle()
    val tripPlaces by planner.places.collectAsStateWithLifecycle()
    val storedCompanion by vm.companion.collectAsStateWithLifecycle()
    // The stored EFA journey remains available when the user enables the source again.
    val companion = storedCompanion.takeIf { settings.vrrEnabled() }
    val companionSeen by vm.companionSeen.collectAsStateWithLifecycle()
    val companionNext by vm.companionNext.collectAsStateWithLifecycle()
    val journeyReports by vm.journeyReports.collectAsStateWithLifecycle()
    var openReportId by rememberSaveable { mutableStateOf<String?>(null) }
    var editLayouts by rememberSaveable { mutableStateOf(false) }
    var savingReportId by rememberSaveable { mutableStateOf<String?>(null) }
    var savingJourneyReport by rememberSaveable { mutableStateOf(false) }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val id = savingReportId; savingReportId = null
        if (uri != null && id != null) { if (savingJourneyReport) vm.exportJourneyReport(id, uri) else vm.saveReport(id, uri) }
    }
    val navigation by vm.navigation.collectAsStateWithLifecycle()
    var arrivalRide by remember { mutableStateOf<Ride?>(null) }
    var page by rememberSaveable { mutableIntStateOf(if (settings.string("start_page") == "nearby") 1 else 0) }
    var showPlanner by rememberSaveable { mutableStateOf(false) }
    var showCustomization by rememberSaveable { mutableStateOf(false) }
    var personalModule by rememberSaveable { mutableStateOf<String?>(null) }
    var showDataManagement by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var departureBoard by rememberSaveable { mutableStateOf<String?>(null) }
    var editHomeLayout by rememberSaveable { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    val liveMapAllowed = settings.liveMapAllowed()
    var showLiveMap by rememberSaveable { mutableStateOf(settings.string("start_page") == "map" && liveMapAllowed) }
    var showRoutePlans by rememberSaveable { mutableStateOf(settings.string("start_page") == "routes") }
    var newRoutePlan by rememberSaveable { mutableStateOf(false) }
    var dismissedReportOffer by rememberSaveable(tracking.ride?.departure?.key) { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var historyUndoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var planUndoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun selectStop(stop: Stop) { keyboard?.hide(); focus.clearFocus(); vm.selectStop(stop); page = 1 }
    fun toggleFavorite(stop: Stop) {
        val previous = savedStops.favorites.indexOfFirst { stopKey(it.id) == stopKey(stop.id) }
        val pinned = vm.toggleFavorite(stop)
        scope.launch {
            if (previous < 0 && !pinned) snackbar.showSnackbar("Du kannst bis zu 12 Haltestellen merken.")
            else {
                val result = snackbar.showSnackbar(if (pinned) "Haltestelle gemerkt" else "Favorit entfernt",
                    actionLabel = if (previous >= 0) "Rückgängig" else null, withDismissAction = previous >= 0,
                    duration = if (previous >= 0) SnackbarDuration.Long else SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) vm.restoreFavorite(stop, previous)
            }
        }
    }
    fun removeRoute(route: FrequentRoute) {
        val removed = vm.removeRoute(route)
        if (removed.isEmpty()) return
        historyUndoJob?.cancel()
        historyUndoJob = scope.launch {
            if (snackbar.showSnackbar("Strecke aus Verlauf entfernt", actionLabel = "Rückgängig", withDismissAction = true,
                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) vm.restoreRoutes(removed)
        }
    }
    fun clearRouteHistory() {
        historyUndoJob?.cancel()
        historyUndoJob = null
        vm.clearRoutes()
    }
    fun forgetLastRide(ride: Ride) {
        val removed = vm.forgetLastRide(ride) ?: return
        scope.launch {
            if (snackbar.showSnackbar("Fahrt aus Verlauf entfernt", actionLabel = "Rückgängig", withDismissAction = true,
                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed &&
                !vm.restoreLastRide(removed)) snackbar.showSnackbar("Die Fahrt konnte nicht wiederhergestellt werden.")
        }
    }
    fun removeRoutePlan(plan: RoutePlan) {
        val removed = vm.removeRoutePlan(plan) ?: return
        planUndoJob?.cancel()
        planUndoJob = scope.launch {
            if (snackbar.showSnackbar("Route entfernt", actionLabel = "Rückgängig", withDismissAction = true,
                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed && !vm.restoreRoutePlan(removed))
                snackbar.showSnackbar("Die Route konnte nicht wiederhergestellt werden.")
        }
    }
    val nearbyForPlans = home.stops.takeIf { home.status == NearbyStatus.READY }.orEmpty()
    val visiblePlans = HomeSections.activePlans(routePlans.routes, now, nearbyForPlans, settings, dayOverrides, schoolCalendar)
    val suggestedRoutes = if (routePlans.automaticLearning && settings.bool("learn_routes", true) && !settings.bool("manual_only", false)) routes.filter { it.count >= settings.int("suggestion_threshold", 3) } else emptyList()
    val cardOrder = settings.csv("home_cards").let { if (settings.bool("map_home", false) && "map" !in it) it + "map" else it }
    val locationOff = settings.string("location_mode", "active") == "off"
    val locationUsable = !locationOff && home.status != NearbyStatus.NO_PERMISSION && home.status != NearbyStatus.LOCATION_OFF
    // The start page asks VRR for nearby stops only when one of its sections needs them.
    val homeNeedsNearby = !settings.bool("manual_only", false) &&
        ("planned" in cardOrder && routePlans.routes.any { it.enabled && it.nearbyOnly } ||
            "suggestions" in cardOrder && suggestedRoutes.isNotEmpty() || "school" in cardOrder && schoolTrips.isNotEmpty())
    val homeSections = HomeSections.visible(cardOrder, settings, visiblePlans, now, schoolCalendar, schoolTrips.size,
        suggestedRoutes.size, lastRide != null)
    val companionPhase = companion?.let { JourneyCompanions.phase(it, tracking.ride?.departure?.key, companionSeen) }
    val gap = when (settings.string("density")) { "compact" -> 12.dp; "comfortable" -> 28.dp; else -> 20.dp }
    BackHandler(enabled = page != 0 && !showLiveMap && !showRoutePlans && !showCustomization && personalModule == null && !showPlanner && departureBoard == null) {
        keyboard?.hide(); focus.clearFocus()
        if (page == 1 && search.selectedStop != null) vm.backToStops() else page = 0
    }
    LaunchedEffect(navigation) {
        when (navigation) {
            "settings" -> page = 3; "map" -> showLiveMap = true; "stops" -> {
                departureBoard = null
                showPlanner = false
                showCustomization = false
                showRoutePlans = false
                showLiveMap = false
                personalModule = null
                page = 1
            }
            "ride" -> { showPlanner = false; page = if (tracking.ride != null) RIDE_PAGE else 0 }
        }
        if (navigation != null) vm.consumeNavigation()
    }
    LaunchedEffect(settings) { vm.applySettings() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(page, search.selectedStop?.id, showRoutePlans, showCustomization, personalModule, homeNeedsNearby, lifecycle) {
        if (!showRoutePlans && !showCustomization && personalModule == null && (page == 0 || page == 1)) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                vm.openHome(lookupNearby = if (page == 1) search.selectedStop == null else homeNeedsNearby)
                try { kotlinx.coroutines.awaitCancellation() } finally { vm.closeHome() }
            }
        }
    }
    // Lightweight 1 s clock: settings are NOT re-parsed every second. Scheduled ("auto")
    // profiles are only re-evaluated on minute boundaries (profile windows are minute-based).
    val manualProfileId = settings.manualProfileId
    LaunchedEffect(lifecycle, manualProfileId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastProfileMinute = -1L
            while (true) {
                now = Instant.now()
                val minute = now.epochSecond / 60
                if (manualProfileId == "auto" && minute != lastProfileMinute) {
                    lastProfileMinute = minute
                    vm.settingsStore.refresh()
                }
                delay(1000)
            }
        }
    }
    LaunchedEffect(tracking.ride?.departure?.key) {
        val key = tracking.ride?.departure?.key
        if (key != null) {
            if (companion?.trackedKey == key) showPlanner = false
            if (!showPlanner) page = RIDE_PAGE
            showAll = false
        } else if (page == RIDE_PAGE) page = 0
    }
    // Position for "Mein Standort": in memory only, from the same location source as "In der Nähe".
    LaunchedEffect(home.point, home.pointAt, locationUsable) {
        planner.updatePosition(home.point?.takeIf { home.pointAt?.let { Instant.now().epochSecond - it.epochSecond in -10..120 } == true },
            unavailable = !locationUsable)
    }
    LaunchedEffect(locationUsable) { planner.applyDefaultOrigin(locationUsable) }
    // Live data of the next leg while a journey is accompanied and the app is visible.
    LaunchedEffect(companion?.journey?.key, companion?.legIndex, lifecycle) {
        if (companion?.nextLeg != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { vm.refreshCompanionNext(); delay(60_000) }
        }
    }
    LaunchedEffect(companionPhase) {
        if (companionPhase == CompanionPhase.FINISHED) {
            vm.endJourney(); snackbar.showSnackbar("Reise beendet")
        }
    }
    LaunchedEffect(actionMessage) {
        actionMessage?.let { snackbar.showSnackbar(it); vm.clearActionMessage() }
    }
    LaunchedEffect(tracking.ride?.departure?.key, tracking.ride?.departure?.cancelled, tracking.ride?.boarded, page, lifecycle) {
        if (page == RIDE_PAGE && tracking.ride?.departure?.cancelled == true && tracking.ride?.boarded == false) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { vm.refreshAlternatives(); delay(30_000) }
            }
        }
    }
    LaunchedEffect(notice, search.error, reports.error, page) {
        (notice ?: search.error?.takeIf { page != 1 } ?: reports.error)?.let { snackbar.showSnackbar(it); onDismissNotice(); if (page != 1) vm.clearError(); vm.clearReportError() }
    }
    LaunchedEffect(reports.share) {
        reports.share?.let { file ->
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.reports", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Verspätungsbericht · Mitfahrt")
                    clipData = ClipData.newRawUri("Verspätungsbericht", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Bericht teilen"))
            }.onFailure { snackbar.showSnackbar("Der Bericht wurde gespeichert. Teilen ist gerade nicht möglich.") }
            vm.consumeShare()
        }
    }
    MitfahrtTheme {
        if (editHomeLayout) HomeLayoutDialog(cardOrder, { selected ->
            vm.settingsStore.set("home_cards", selected.joinToString(","))
            vm.settingsStore.set("map_home", ("map" in selected).toString())
            editHomeLayout = false
        }) { editHomeLayout = false }
        if (personalModule == "templates") TemplateEditorScreen(settings, { key, value -> vm.settingsStore.set(key, value) }) { personalModule = null }
        else if (personalModule == "network") NetworkPlanScreen(onBack = { personalModule = null }, onStop = { stop -> personalModule = null; selectStop(stop) })
        else if (personalModule?.startsWith("platforms:") == true) StationPlatformsScreen(personalModule!!.removePrefix("platforms:")) { personalModule = null }
        else if (personalModule != null) PersonalModuleScreen(personalModule!!, vm, now.atZone(ZoneId.of("Europe/Berlin")).toLocalDate(),
            onReport = { openReportId = vm.archivedReportId(it) }) { personalModule = null }
        else if (showCustomization) CustomizationScreen(vm.settingsStore, onBack = { showCustomization = false },
            onNotice = { message -> scope.launch { snackbar.showSnackbar(message) } }, onOpenModule = { personalModule = it })
        else if (showRoutePlans) RoutePlansScreen(routePlans, shownSavedStops, nearbyForPlans,
            onBack = { showRoutePlans = false }, onAutomaticLearning = vm::setAutomaticLearning,
            onSave = vm::saveRoutePlan, onRemove = ::removeRoutePlan, searchStops = vm::findRouteStops,
            snackbarHostState = snackbar, startNew = newRoutePlan,
            resolveStop = vm::resolveRouteStop, onMove = vm::moveRoutePlan, onOpen = { plan ->
                showRoutePlans = false; vm.selectRoutePlan(plan); page = 1
            })
        else if (departureBoard == "live" && search.selectedStop != null) {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(search.selectedStop.id, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        delay(CustomizationPolicy.refreshMillis(vm.settingsStore.current()))
                        vm.refreshSelectedStop()
                    }
                }
            }
            FullDepartureBoard(search, now, { departureBoard = null }, vm::reloadSelectedStop) {
                departureBoard = null
                vm.choose(it)
            }
        } else if (departureBoard == "offline" && search.selectedStop != null) {
            OfflineDepartureBoard(search.selectedStop, now, vm.offlineBoards, vm::fetchOfflineBoard) { departureBoard = null }
        }
        else Scaffold(
            containerColor = Ink,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    tracking.ride?.takeIf { page != RIDE_PAGE }?.let { ride ->
                        ActiveRideBar(ride, tracking, now, companion?.takeIf { companionPhase == CompanionPhase.TRACKING }, settings.toSourcePolicy()) { page = RIDE_PAGE }
                    }
                // Three places for three questions: what now, what leaves here, what happened. Settings sit behind the gear.
                HorizontalDivider(color = Hairline)
                val largeFont = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
                val selectedLabel = stringResource(R.string.selected_state)
                val unselectedLabel = stringResource(R.string.unselected_state)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp,
                    modifier = Modifier.heightIn(min = if (largeFont) 80.dp else 64.dp)) {
                    val tabs = mapOf("home" to Triple(0, stringResource(R.string.nav_home), Icons.Outlined.Home), "nearby" to Triple(1, stringResource(R.string.accessibility_departures), Icons.Outlined.DepartureBoard),
                        "reports" to Triple(2, stringResource(R.string.nav_trips), Icons.Outlined.History))
                    (settings.csv("nav_order") + tabs.keys).distinct().mapNotNull(tabs::get).forEach { (index, title, icon) ->
                        NavigationBarItem(selected = page == index, onClick = {
                            if (index == 1 && page == 1 && search.selectedStop != null) vm.backToStops()
                            page = index
                        },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { if (!largeFont) Text(title, maxLines = 1) },
                            modifier = Modifier.heightIn(min = 64.dp).semantics {
                                contentDescription = title
                                stateDescription = if (page == index) selectedLabel else unselectedLabel
                            },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedTextColor = Paper, unselectedTextColor = Soft, unselectedIconColor = Soft))
                    }
                }
                }
            }
        ) { insets ->
            CompositionLocalProvider(LocalOpenSettings provides if (page == 3) null else ({ page = 3 })) {
            when (page) {
                RIDE_PAGE -> LazyColumn(Modifier.fillMaxSize().padding(insets), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                    item {
                        if (tracking.ride != null) Header(if (tracking.ride.boarded) stringResource(R.string.active_journey) else stringResource(R.string.your_ride), "", Icons.Outlined.Close, onAction = { confirmStop = true })
                        else Header("Mitfahrt", "", Icons.Outlined.DirectionsBus)
                    }
                    val original = tracking.ride
                    if (original != null) {
                        val liveAllowed = tracking.running && !tracking.lastRefreshFailed && settings.vrrEnabled()
                        val ride = original.forProgressDisplay(now, liveAllowed)
                        val timesAllowed = ride.demo || ride.departure.localSchedule || settings.vrrEnabled()
                        if (ride.demo) item { SmallNotice(stringResource(R.string.active_demo), stringResource(R.string.demo_basis), Icons.Outlined.PlayCircleOutline) }
                        if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) item {
                            NoticeCard(stringResource(R.string.active_lock), stringResource(R.string.active_allow_notifications), stringResource(R.string.source_custom_enable)) {
                                RideNotifications.openSettings(context)
                            }
                        }
                        if (!tracking.running) item { NoticeCard(stringResource(R.string.active_paused), stringResource(R.string.active_paused_hint), stringResource(R.string.active_resume), onResume) }
                        else if (!ride.demo && !ride.departure.localSchedule && settings.vrrEnabled() && !ride.departure.cancelled && (original.isStale(now) || tracking.lastRefreshFailed)) item {
                            SmallNotice(stringResource(R.string.active_offline), stringResource(R.string.active_updated, clockTime(ride.fetchedAt)), Icons.Outlined.CloudOff, Amber)
                        }
                        if (ride.departure.cancelled) item { SmallNotice(stringResource(R.string.widget_trip_cancel), stringResource(R.string.time_another), Icons.Outlined.WarningAmber, Amber) }
                        if (ride.departure.cancelled && !ride.boarded) item {
                            AlternativesCard(ride, alternatives, now, vm::refreshAlternatives, vm::chooseAlternative)
                            val sourcePlan = routePlans.routes.firstOrNull { plan -> stopKey(plan.origin.id) == stopKey(ride.departure.stopId) &&
                                stopKey(plan.destination.id) == stopKey(ride.displayTarget().id) }
                            val alternative = routePlans.routes.firstOrNull { it.id == sourcePlan?.alternateRouteId && it.enabled }
                            if (alternative != null) OutlinedButton(shape = ControlShape, onClick = { vm.selectRoutePlan(alternative, recordVisit = false); page = 1 }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.active_alternative, alternative.name))
                            }
                        }
                        tracking.alternateBus?.takeIf { it.journeyKey == ride.departure.key }?.let { alt ->
                            item {
                                AlternateBusCard(
                                    suggestion = alt,
                                    onSwitch = { de.luca.mitfahrt.tracking.RideService.correct(context, de.luca.mitfahrt.tracking.RideService.SWITCH_ALTERNATE) },
                                    onDismiss = { de.luca.mitfahrt.tracking.RideService.correct(context, de.luca.mitfahrt.tracking.RideService.DISMISS_ALTERNATE) }
                                )
                            }
                        }
                        item { RideHero(original, now, tracking.running && !tracking.lastRefreshFailed,
                            TravelEstimator.estimate(tracking, now, settings.bool("gps_next_stop", true)).takeIf { settings.bool("gps_travel_time", true) },
                            settings.toSourcePolicy()) }
                        companion?.takeIf { companionPhase == CompanionPhase.TRACKING }?.let { current -> item {
                            CompanionCard(current, CompanionPhase.TRACKING, ride, companionNext, now, search.loading,
                                onContinue = vm::continueJourney, onResume = vm::resumeJourney,
                                onAlternatives = { vm.journeyAlternatives()?.let { planner.planQuery(it); showPlanner = true } },
                                onEnd = vm::endJourney)
                        } }
                        val offeredStop = if (liveAllowed) de.luca.mitfahrt.reports.ReportOfferPolicy.candidate(ride, settings, now) else null
                        if (offeredStop != null && !dismissedReportOffer) item {
                            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.active_reported), fontWeight = FontWeight.SemiBold)
                                        TextButton(onClick = { openReportId = vm.currentReportId(); dismissedReportOffer = true }) { Text(stringResource(R.string.active_report_show)) }
                                    }
                                    IconButton(onClick = { dismissedReportOffer = true }) { Icon(Icons.Outlined.Close, stringResource(R.string.active_dismiss)) }
                                }
                            }
                        }
                        // Bus passed or departed while still waiting: one tap logs it and switches to the next bus.
                        if (tracking.missedBusPrompt && !ride.boarded && !ride.demo && !ride.departure.cancelled) item {
                            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.active_missed), fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.active_missed_help),
                                        color = Soft, fontSize = 14.sp, lineHeight = 19.sp)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(onClick = { de.luca.mitfahrt.tracking.RideService.correct(context, de.luca.mitfahrt.tracking.RideService.MISSED_PASSED) },
                                            modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.passed_action)) }
                                        OutlinedButton(onClick = { de.luca.mitfahrt.tracking.RideService.correct(context, de.luca.mitfahrt.tracking.RideService.MISSED_FULL) },
                                            modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.full_action)) }
                                    }
                                }
                            }
                        }
                        tracking.forecastDivergence?.takeIf { it.journeyKey == ride.departure.key }?.let { divergence ->
                            item { Text(divergence.label, color = Amber, fontSize = 13.sp, lineHeight = 18.sp) }
                        }
                        if (!ride.departure.cancelled && !ride.demo) item {
                            BoardingControls(ride, tracking.boarding, settings.bool("boarding_auto", true) && tracking.location != null,
                                onBoard = vm::boardBus, onNotOnBoard = vm::notOnBoard, onStillOnBoard = vm::stillOnBoard, onEnd = { confirmStop = true })
                        }
                        // NEW live positions only for NEW trips; trains and other operators have none.
                        if (liveMapAllowed && !ride.demo && tracking.running && ride.departure.newOperated) item {
                            LiveBusCard(ride, tracking.liveBus, now,
                                onSelect = { vm.selectLiveVehicle(ride.departure.key, it) },
                                onClear = { vm.clearLiveVehicle(ride.departure.key) },
                                onRefresh = { vm.refreshLiveVehicle(ride.departure.key) },
                                shape = tracking.routeShape, progress = tracking.gpsProgress,
                                // Own position is only drawn locally and only while fresh.
                                phone = tracking.location?.takeIf { tracking.locationAt?.let { at -> now.epochSecond - at.epochSecond in -10..60 } == true },
                                onReject = { vm.rejectLiveVehicle(ride.departure.key, it) })
                        }
                        if (tracking.powerSaving) item {
                            Text(if (original.isStale(now) || tracking.lastRefreshFailed) stringResource(R.string.active_power_stale)
                                else stringResource(R.string.active_power),
                                color = if (original.isStale(now) || tracking.lastRefreshFailed) Amber else Soft, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        if (ride.boarded && settings.string("announce_stops", "off") != "off") item {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (tracking.announcementsPaused) stringResource(R.string.active_announce_paused) else stringResource(R.string.active_announce),
                                    color = Soft, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = vm::toggleAnnouncements) { Text(if (tracking.announcementsPaused) stringResource(R.string.active_resume) else stringResource(R.string.active_pause)) }
                            }
                        }
                        if (ride.boarded && timesAllowed) item { NextStopCard(tracking.copy(ride = ride), now, settings.bool("gps_next_stop", true), settings.bool("gps_travel_time", true)) }
                        if (!ride.demo && !ride.departure.cancelled) item { ExitTargetCard(ride, alertPreferences.exitEnabled, vm::setExitTarget, vm::saveSchoolTrip) }
                        if (!ride.demo) item {
                            RideActions { action ->
                                OutlinedButton(onClick = { arrivalRide = ride }, enabled = settings.bool("arrival_store", true), shape = ControlShape, modifier = action.heightIn(min = 52.dp)) {
                                    Icon(Icons.Outlined.LocationOn, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.mark_action))
                                }
                                OutlinedButton(onClick = { openReportId = vm.currentReportId() }, shape = ControlShape,
                                    modifier = action.heightIn(min = 52.dp)) {
                                    Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.active_report))
                                }
                            }
                            ArrivalMark.forRide(arrivals, ride, now).lastOrNull()?.let { mark ->
                                Text(stringResource(R.string.active_my_arrival, shortName(mark.stopName), clockTime(mark.at)), color = Lime, fontSize = 12.sp)
                            }
                        }
                        if (liveMapAllowed && !ride.demo && ride.departure.newOperated) item { TextButton(onClick = { showLiveMap = true }) { Icon(Icons.Outlined.Map, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.active_map)) } }
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.ride_stops), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
                                TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) stringResource(R.string.fewer) else stringResource(R.string.all_stops), color = Lime) }
                            }
                        }
                        val goal = ride.exitTargetIndex() ?: ride.stops.lastIndex
                        val next = if (ride.boarded) ride.nextIndex(now).coerceAtMost(goal) else ride.boardingIndex
                        val indices = if (showAll) (ride.boardingIndex..goal).toList()
                            else (next..minOf(next + 2, goal)).toList().let { list -> if (list.lastOrNull() != goal) list + goal else list }
                        items(indices, key = { it }) { index ->
                            TimelineStop(ride.stops[index], ride, timesAllowed, index == next,
                                ride.boarded && index < ride.nextIndex(now), index == indices.last(),
                                indices.indexOf(index).let { pos -> pos > 0 && index - indices[pos - 1] > 1 })
                        }
                        item {
                            Text(sourceText(original, now, tracking, settings.toSourcePolicy()), color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        item {
                            OutlinedButton(shape = ControlShape, onClick = { confirmStop = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                Text(stringResource(R.string.end_ride), color = Paper)
                            }
                        }
                    } else item { EmptyState(stringResource(R.string.no_ride), stringResource(R.string.choose_ride)) }
                }
                0 -> LazyColumn(Modifier.fillMaxSize().padding(insets), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    item {
                        // The start page answers "what is next today", so it is named after the day, not the app.
                        val today = now.atZone(ZoneId.of("Europe/Berlin"))
                        Header(stringResource(R.string.today), today.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(androidx.compose.ui.platform.LocalResources.current.configuration.locales[0])),
                            Icons.Outlined.DirectionsBus, extra = {
                                IconButton(onClick = { editHomeLayout = true }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Outlined.Tune, stringResource(R.string.customize_home), tint = Paper)
                                }
                            })
                    }
                    companion?.takeIf { companionPhase != null && companionPhase != CompanionPhase.TRACKING }?.let { current -> item {
                        CompanionCard(current, companionPhase!!, tracking.ride, companionNext, now, search.loading,
                            onContinue = vm::continueJourney, onResume = vm::resumeJourney,
                            onAlternatives = { vm.journeyAlternatives()?.let { planner.planQuery(it); showPlanner = true } },
                            onEnd = vm::endJourney)
                    } }
                    item {
                        WhereToCard(plannerForm, tripPlaces.saved,
                            onOrigin = { planner.openPlaceSearch(de.luca.mitfahrt.PlaceField.ORIGIN); showPlanner = true },
                            onDestination = { planner.openPlaceSearch(de.luca.mitfahrt.PlaceField.DESTINATION); showPlanner = true },
                            onSwap = { planner.swap(); if (planner.form.value.complete) showPlanner = true },
                            onSaved = { place -> planner.setPlace(de.luca.mitfahrt.PlaceField.DESTINATION, place); showPlanner = true })
                    }
                    homeSections.forEach { card -> when (card) {
                        // Shown only when at least one saved route is active now: no empty heading or card.
                        "planned" -> {
                            item { PlannedRoutesCard(visiblePlans, routePlans.routes.size, planDepartures.departures,
                                planDepartures.loading, now, search.choosing, onManage = { newRoutePlan = false; showRoutePlans = true },
                                onStart = vm::chooseRoutePlan, onPreview = vm::previewRoutePlan, onOpen = { vm.selectRoutePlan(it); page = 1 },
                                onConnections = { planner.planRoute(it); showPlanner = true },
                                suggestions = dynamicSuggestions,
                                onApplyTemporary = vm::applyTemporaryDestination,
                                onClearTemporary = vm::clearTemporaryDestination,
                                onDismissSuggestion = vm::dismissDestinationSuggestion) }
                            planDepartures.error?.let { message -> item { Text(message, color = Amber, fontSize = 13.sp) } }
                        }
                        "school" -> item { SchoolTripCard(schoolTrips, home, now, search.loading, { vm.selectSchoolTrip(it); page = 1 }, vm::removeSchoolTrip, vm::chooseSchoolDeparture) }
                        // Automatic suggestions stay separate from saved routes.
                        "suggestions" -> item {
                            HomeOverview(home, suggestedRoutes, now, search.loading, search.choosing,
                                onSearch = { page = 1 }, onLocation = onNearbyLocation, onRefresh = vm::retryHome, onStop = ::selectStop,
                                onAllStops = { vm.nearby(); page = 1 }, onRoute = { vm.selectRoute(it); page = 1 },
                                onDeparture = vm::chooseHomeDeparture, onClearHistory = ::clearRouteHistory, onRemoveRoute = ::removeRoute,
                                showNearby = false, showRoutes = true, showSearch = false)
                        }
                        "map" -> if (liveMapAllowed) item { BusMapShortcut { showLiveMap = true } }
                        "last" -> lastRide?.let { previous -> item {
                            AppCard(onClick = { page = 2 }, shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(stringResource(R.string.active_last), style = MaterialTheme.typography.titleMedium)
                                    Text("${previous.departure.line} · ${shortName(previous.departure.destination)}")
                                    Text(stringResource(R.string.active_open_history, clockTime(previous.departure.planned)), color = Soft, fontSize = 12.sp)
                                }
                            }
                        } }
                    } }
                    if (tracking.ride == null) item {
                        RideActions { action ->
                            if (liveMapAllowed) {
                                TextButton(onClick = { showLiveMap = true }, modifier = action.heightIn(min = 48.dp)) {
                                    Icon(Icons.Outlined.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.active_map)) }
                            }
                            TextButton(onClick = { personalModule = "network" }, modifier = action.heightIn(min = 48.dp)) { Text(stringResource(R.string.active_network)) }
                            TextButton(onClick = if (tracking.monitoring) onStop else onMonitor, modifier = action.heightIn(min = 48.dp)) {
                                Icon(Icons.Outlined.Wifi, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (tracking.monitoring) stringResource(R.string.active_stop_search) else stringResource(R.string.active_find)) }
                        }
                    }
                    if (tracking.monitoring) item { DetectionCard(tracking, onMonitor, onStop) }
                    if (tracking.candidates.isNotEmpty()) {
                        item { Text(stringResource(R.string.active_yours), fontSize = 21.sp, fontWeight = FontWeight.SemiBold) }
                        items(tracking.candidates, key = { it.key }) { departure ->
                            DepartureRow(departure, now, search.choosing == departure.key,
                                enabled = !search.loading, showStop = true) { vm.chooseHomeDeparture(departure) }
                        }
                    }
                }
                1 -> StopSearch(search, tracking, arrivals, now, vm, Modifier.padding(insets), home, routes, onNearbyLocation, shownSavedStops, ::toggleFavorite, settings,
                    onOpenBoard = { departureBoard = it }, onOpenModule = { personalModule = it })
                2 -> ReportsPage(reports, journeyReports, lastRide, Modifier.padding(insets), onOpen = { openReportId = it },
                    onCreate = { openReportId = vm.archivedReportId(it) }, onShare = vm::shareReport,
                    onDeleteReport = vm::deleteReport, onDeleteRide = ::forgetLastRide, onOpenModule = { personalModule = it },
                    onSave = { id -> reports.entries.firstOrNull { it.id == id }?.let { evidence ->
                        savingReportId = id; savingJourneyReport = false
                        savePdf.launch(de.luca.mitfahrt.reports.ReportCustomization.from(settings).exportName(evidence))
                    } })
                else -> SettingsPage(Modifier.padding(insets), onDemo, updates, onCheckUpdate, onDownloadUpdate, onInstallUpdate, onIntro, hapticTest, vm::testVibration, alertPreferences, vm::setArrivalAlert, vm::setExitAlert, vm::setAlertLead,
                    routePlans, vm::setAutomaticLearning, { newRoutePlan = false; showRoutePlans = true },
                    onCustomize = { showCustomization = true }, onManageData = { showDataManagement = true }, onOpenModule = { personalModule = it },
                    onBack = { page = 0 })
            }
            }
        }
        search.previewRide?.let { preview -> JourneyPreviewSheet(preview, now, vm::confirmPreview, vm::dismissPreview) }
        if (showLiveMap && liveMapAllowed) BusMapOverview(onBack = { showLiveMap = false })
        if (showPlanner) {
            JourneyPlannerScreen(planner, now, locationUsable,
                positionNote = if (home.approximate) stringResource(R.string.active_location_approx) else stringResource(R.string.active_location),
                onRequestLocation = onNearbyLocation, onClose = { showPlanner = false },
                onAccompany = vm::startJourney, accompanyBusy = search.choosing != null,
                onSaveRoute = { plan -> scope.launch {
                    snackbar.showSnackbar(if (vm.saveRoutePlan(plan)) appResources.getString(R.string.active_route_save, plan.name)
                        else appResources.getString(R.string.active_route_failed))
                } })
            // Messages (e.g. a leg that cannot be accompanied) must stay visible above the planner.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar, Modifier.navigationBarsPadding()) }
        }
        if (showDataManagement) DataManagementDialog(vm, onClose = { showDataManagement = false })
        tracking.pendingArrivalStopId?.let { id ->
            val stop = tracking.ride?.stops?.firstOrNull { stopKey(it.id) == stopKey(id) }
            if (stop != null) AlertDialog(onDismissRequest = vm::dismissDetectedArrival,
                title = { Text(stringResource(R.string.active_arrival)) },
                text = { Text(stringResource(R.string.active_arrival_text, shortName(stop.name), clockTime(tracking.pendingArrivalAt))) },
                confirmButton = { TextButton(onClick = vm::confirmDetectedArrival) { Text(stringResource(R.string.active_confirm)) } },
                dismissButton = { TextButton(onClick = vm::dismissDetectedArrival) { Text(stringResource(R.string.active_discard)) } })
        }
        if (confirmStop) AlertDialog(onDismissRequest = { confirmStop = false }, title = { Text(stringResource(R.string.active_finish)) },
            text = { Text(stringResource(R.string.active_finish_hint)) },
            confirmButton = { TextButton(onClick = { confirmStop = false; onStop() }) { Text(stringResource(R.string.finish_action)) } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.active_keep)) } })
        journeyReports.firstOrNull { it.id == openReportId }?.let { report ->
            val layoutState by vm.reportLayouts.collectAsStateWithLifecycle()
            val layout = layoutState.first.firstOrNull { it.id == layoutState.second }
            JourneyReportScreen(report, de.luca.mitfahrt.reports.ReportLayouts.apply(de.luca.mitfahrt.reports.ReportCustomization.from(settings), layout), now, reports.busy,
                onBack = { openReportId = null }, onShare = { vm.exportJourneyReport(report.id) },
                onSave = { savingReportId = report.id; savingJourneyReport = true; savePdf.launch(vm.exportName(report.id)) },
                onObserve = { vm.addObservation(report.id, it) }, onRemoveObservation = { vm.removeObservation(report.id, it) },
                onShareExport = { vm.shareExport(report.id, it) },
                onDelete = { openReportId = null; vm.deleteJourneyReport(report.id) },
                layouts = layoutState.first, selectedLayout = layoutState.second, onSelectLayout = vm::selectReportLayout,
                onEditLayouts = { editLayouts = true })
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar, Modifier.navigationBarsPadding().padding(bottom = 84.dp)) }
        }
        if (editLayouts) {
            val layoutState by vm.reportLayouts.collectAsStateWithLifecycle()
            ReportLayoutsScreen(layoutState.first, layoutState.second, vm::newReportLayout, vm::saveReportLayout, vm::removeReportLayout,
                vm::selectReportLayout) { editLayouts = false }
        }
        arrivalRide?.let { selected ->
            AlertDialog(onDismissRequest = { arrivalRide = null },
                title = { Text(stringResource(R.string.active_arrived)) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(selected.stops.drop(selected.boardingIndex).distinctBy { stopKey(it.id) }, key = { stopKey(it.id) }) { stop ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                vm.markArrival(Stop(stop.id, stop.name)); arrivalRide = null
                            }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.LocationOn, null, tint = Lime, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp)); Text(shortName(stop.name))
                            }
                        }
                    }
                }, confirmButton = { TextButton(onClick = { arrivalRide = null }) { Text(stringResource(R.string.gtfs_cancel)) } })
        }
    }
}

@Composable
private fun LiveMapCard(onClick: () -> Unit) {
    AppCard(onClick = onClick, shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Outlined.Map, null, tint = Lime)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.active_buses), fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.active_positions), color = Soft, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Soft, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun Header(title: String, subtitle: String, icon: ImageVector, actionLabel: String = stringResource(R.string.end_ride),
    extra: (@Composable RowScope.() -> Unit)? = null, onAction: (() -> Unit)? = null) {
    val openSettings = LocalOpenSettings.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Paper, modifier = Modifier.semantics { heading() })
            if (subtitle.isNotBlank()) Text(subtitle, color = Soft, fontSize = 14.sp)
        }
        extra?.invoke(this)
        if (onAction != null) IconButton(onClick = onAction, modifier = Modifier.size(48.dp)) { Icon(icon, actionLabel, tint = Paper) }
        // Settings left the tab bar; every page header carries the way there instead.
        else if (openSettings != null) IconButton(onClick = openSettings, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Outlined.Settings, stringResource(R.string.nav_settings), tint = Paper)
        }
    }
}

/** Opens the settings page; null on the settings page itself. */
internal val LocalOpenSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
private fun DetectionCard(state: TrackingState, onMonitor: () -> Unit, onStop: () -> Unit) {
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Wifi, null, tint = Lime)
                Column(Modifier.weight(1f)) {
                    Text(when {
                        !state.monitoring -> stringResource(R.string.active_auto)
                        state.wifi == WifiSignal.CONNECTED -> stringResource(R.string.ride_hotspot)
                        state.wifi == WifiSignal.NEARBY -> stringResource(R.string.ride_nearby)
                        else -> stringResource(R.string.active_looking)
                    }, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.height(5.dp))
                    Text(when {
                        !state.monitoring -> stringResource(R.string.active_wifi)
                        state.wifi == WifiSignal.UNAVAILABLE -> stringResource(R.string.active_enable_wifi)
                        state.candidates.isNotEmpty() -> stringResource(R.string.active_choose)
                        else -> stringResource(R.string.active_wait_wifi)
                    }, fontSize = 13.sp, color = Soft, lineHeight = 19.sp)
                }
            }
            if (state.monitoring && state.message != null && state.candidates.isEmpty())
                Text(state.message, color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
            OutlinedButton(shape = ControlShape, onClick = if (state.monitoring) onStop else onMonitor, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (state.monitoring) stringResource(R.string.active_stop_search) else stringResource(R.string.active_start))
            }
        }
    }
}

@Composable
internal fun RideHero(
    ride: Ride,
    now: Instant,
    liveAllowed: Boolean,
    estimate: TravelEstimate? = null,
    policy: SourcePolicy = SourcePolicy()
) {
    val resolved = TrackingState(ride = ride, running = liveAllowed, lastRefreshFailed = !liveAllowed)
        .resolveRideStatus(now, policy)
    val vrrDisabled = !ride.demo && !ride.departure.localSchedule &&
        TransitSources.VRR_EFA_ID in policy.disabledSources
    val positionEstimate = ride.positionEstimateForDisplay(now, liveAllowed, policy, estimate)
    val dataFresh = resolved?.time?.state == ResolvedTimeState.LIVE || ride.demo
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
    val waiting = !ride.boarded
    val boarding = ride.boardingTime()
    val liveAt = resolved?.time?.liveAt
    val plannedAt = resolved?.time?.plannedAt
    val displayAt = resolved?.time?.displayAt
    var showProvenance by remember(ride.departure.key) { mutableStateOf(false) }
    val countdownAvailable = resolved?.time?.countdownAllowed == true
    val cancelled = resolved?.cancellation?.cancelled == true
    val remaining = if (dataFresh || ride.demo) {
        (liveAt ?: displayAt ?: plannedAt)?.let { minutesUntil(it, now) }
    } else {
        plannedAt?.let { minutesUntil(it, now) }
    }
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = BrandBerry, contentColor = Color.White)) {
        Column(Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineBadge(ride.departure.line, dark = true)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.direction_name, shortName(ride.departure.destination)), fontSize = 13.sp,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(28.dp))
            if (waiting) {
                // Without a live time, the chosen bus' position gives a calculated time to the stop.
                val calculated = positionEstimate?.takeIf { !countdownAvailable && !cancelled }
                val targetTime = liveAt ?: if (ride.demo) displayAt else null
                // Whole minutes like the display at the stop; seconds suggested a precision the data does not have.
                val minutes = if (countdownAvailable && targetTime != null && targetTime.isAfter(now)) departureMinutes(targetTime, now) else null
                val soon = minutes != null && targetTime != null && wholeMinutesUntil(targetTime, now) == 0L
                Text(if (calculated != null) stringResource(R.string.bus_due) else if (!countdownAvailable) stringResource(R.string.your_bus)
                    else if (soon) (if (boarding.isArrival) stringResource(R.string.bus_arriving) else stringResource(R.string.departure_label))
                    else if (boarding.isArrival) stringResource(R.string.bus_in) else stringResource(R.string.departure_in), fontSize = 15.sp)
                Spacer(Modifier.height(8.dp))
                Text(if (cancelled) stringResource(R.string.status_cancelled) else if (calculated != null) stringResource(R.string.departure_minutes, calculated.minutes) else if (!countdownAvailable) stringResource(R.string.no_live)
                    else minutes ?: stringResource(R.string.expected),
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = if (calculated != null || minutes != null && !cancelled) (if (largeText) 40.sp else 68.sp) else 30.sp,
                        lineHeight = if (calculated != null || minutes != null && !cancelled) (if (largeText) 46.sp else 72.sp) else 36.sp))
                Spacer(Modifier.height(12.dp))
                Text(shortName(ride.departure.stopName), fontSize = 19.sp, fontWeight = FontWeight.Medium)
                if (calculated != null) Text(stringResource(if (calculated.basis == "bus") R.string.ride_position_note else R.string.ride_gps_note), fontSize = 13.sp)
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text((positionEstimate?.minutes ?: remaining)?.toString() ?: "–", fontSize = if (largeText) 54.sp else 88.sp,
                        fontWeight = FontWeight.Medium, letterSpacing = if (largeText) (-2).sp else (-6).sp, lineHeight = if (largeText) 60.sp else 88.sp)
                    Text(stringResource(R.string.ride_unit), fontSize = 23.sp, modifier = Modifier.padding(start = 5.dp, bottom = 10.dp), fontWeight = FontWeight.Medium)
                }
                Text(stringResource(R.string.ride_until, shortName(ride.displayTarget().name)), fontSize = 19.sp, fontWeight = FontWeight.Medium)
                if (positionEstimate != null) Text(stringResource(if (positionEstimate.basis == "bus") R.string.ride_position_note else R.string.ride_gps_note), fontSize = 13.sp)
            }
            ride.displayDelay(now, liveAllowed && !vrrDisabled && !cancelled)?.let { delay ->
                Spacer(Modifier.height(10.dp))
                Text(LocalResources.current.delayText(delay), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(20.dp))
            if (!waiting && !vrrDisabled) AppLinearProgressIndicator(progress = { ride.forProgressDisplay(now, liveAllowed && !vrrDisabled).progressToTarget(now) }, modifier = Modifier.fillMaxWidth().height(5.dp),
                color = Color.White, trackColor = Color.White.copy(alpha = 0.16f))
            Spacer(Modifier.height(14.dp))
            val calculated = positionEstimate?.takeIf { !cancelled && (!waiting || !countdownAvailable) }
            val bottomAt = calculated?.let { now.plusSeconds(it.seconds) }
                ?: if (dataFresh && !cancelled) liveAt ?: displayAt ?: plannedAt else plannedAt
            val observation = resolved?.time?.liveProvenance?.effectiveTimestamp?.takeIf { dataFresh && !vrrDisabled }
            val source = resolved?.time?.liveProvenance?.source ?: resolved?.time?.plannedProvenance?.source
            val extrapolated = !ride.demo && !waiting && observation != null && ride.displayTarget().estimated == null
            val basis = when {
                calculated != null -> stringResource(if (calculated.basis == "bus") R.string.time_position else R.string.ride_from_gps)
                extrapolated -> stringResource(R.string.ride_from_delay)
                ride.demo -> stringResource(R.string.demo_basis)
                observation != null -> stringResource(R.string.time_live)
                else -> stringResource(R.string.nav_schedule)
            }
            if (showProvenance) {
                val stale = resolved?.time?.stalePrediction?.takeIf { !vrrDisabled && calculated == null && !dataFresh }
                val provider = when (calculated?.basis) {
                    "gps" -> stringResource(R.string.ride_phone_gps)
                    "bus" -> stringResource(R.string.ride_bus_sensor)
                    else -> source?.displayName.orEmpty()
                }
                TimeProvenanceDialog(
                    TimeProvenance(plannedAt, bottomAt, basis, provider,
                        source?.id?.takeIf { calculated == null }.orEmpty(),
                        calculated?.measuredAt ?: observation ?: stale?.let { minOf(it.observedAt, it.fetchedAt) },
                        cancelled, estimated = calculated != null || extrapolated, stale = stale != null),
                    now) { showProvenance = false }
            }
            val timeLabel = stringResource(if (waiting && !boarding.isArrival) R.string.departure_label else R.string.arrival_label)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button,
                    onClickLabel = stringResource(R.string.time_source_title)) { showProvenance = true },
                verticalAlignment = Alignment.CenterVertically) {
                Text(timeLabel + " " + clockTime(bottomAt), fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(when {
                    cancelled -> stringResource(R.string.status_cancelled)
                    calculated != null || extrapolated -> stringResource(R.string.time_estimated)
                    observation != null -> stringResource(R.string.nav_live)
                    else -> basis
                }, modifier = Modifier.weight(1f, fill = false), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun NextStopCard(tracking: TrackingState, now: Instant, gpsEnabled: Boolean, travelTime: Boolean = true) {
    val info = NextStopResolver.resolve(tracking, now, gpsEnabled)
    val calculated = if (travelTime) TravelEstimator.estimate(tracking, now, gpsEnabled)?.takeIf { it.nextStopIndex == info?.index }?.nextStopMinutes else null
    val next = info?.stop
    val uncertain = info?.source == NextStopSource.UNCERTAIN
    Row(Modifier.fillMaxWidth().clip(Shape).background(Panel).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Lime.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.NearMe, null, tint = Lime, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (next != null || uncertain) stringResource(R.string.active_next) else stringResource(R.string.preview_dest_name), color = Soft, fontSize = 13.sp)
            Spacer(Modifier.height(5.dp))
            Text(when {
                uncertain -> stringResource(R.string.active_unclear)
                next != null -> shortName(next.name)
                else -> stringResource(R.string.active_goal)
            }, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            info?.takeIf { it.stop != null || uncertain }?.let {
                val detail = when (it.source) {
                    NextStopSource.GPS -> stringResource(R.string.active_from_gps)
                    NextStopSource.SCHEDULE -> stringResource(R.string.nav_schedule)
                    NextStopSource.LIVE -> stringResource(R.string.nav_live)
                    NextStopSource.UNCERTAIN -> {
                        val gps = tracking.gpsProgress
                        when (gps?.status) {
                            GpsProgressStatus.OFF_ROUTE -> stringResource(R.string.active_off_route)
                            GpsProgressStatus.ON_FOOT -> stringResource(R.string.active_foot)
                            else -> gps?.confirmedAt?.let { at ->
                                val last = tracking.ride?.let { ride ->
                                    if (gps.passedIndex >= ride.boardingIndex) ride.stops.getOrNull(gps.passedIndex) else null
                                }
                                listOfNotNull(stringResource(R.string.active_last_fix, clockTime(at)),
                                    last?.let { stop -> stringResource(R.string.active_after, shortName(stop.name)) }).joinToString(" · ")
                            } ?: stringResource(R.string.active_no_fix)
                        }
                    }
                }
                Text(detail,
                    color = if (uncertain) Amber else Soft, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        when {
            // A live forecast comes first; otherwise the app's own calculation, named as such.
            info?.minutes != null -> Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                Text("${info.minutes}", fontWeight = FontWeight.SemiBold, color = Lime, fontSize = 26.sp)
                Text(stringResource(R.string.ride_unit), fontSize = 12.sp, color = Soft)
            }
            calculated != null && next != null && info?.source != NextStopSource.SCHEDULE ->
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                    Text(stringResource(R.string.active_approx, calculated), fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
                    Text(stringResource(R.string.active_calculated), fontSize = 12.sp, color = Soft)
                }
            info?.source == NextStopSource.SCHEDULE && next?.planned != null ->
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                    Text(clockTime(next.planned), fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                    Text(stringResource(R.string.preview_plan), fontSize = 12.sp, color = Soft)
                }
        }
    }
}

@Composable
internal fun TimelineStop(stop: RideStop, ride: Ride, timesAllowed: Boolean, next: Boolean, passed: Boolean, last: Boolean, skipped: Boolean) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Stop dots carry meaning, so they use the 3:1 outline; the connecting line is decoration.
            Box(Modifier.padding(top = 6.dp).size(if (next) 12.dp else 8.dp).clip(CircleShape)
                .background(if (next) Lime else MaterialTheme.colorScheme.outline))
            if (!last) Box(Modifier.width(2.dp).height(32.dp).background(Hairline))
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            if (skipped) Text(stringResource(R.string.active_more), color = Soft, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
            Text(shortName(stop.name), color = if (passed) Soft else Paper, fontSize = 15.sp,
                fontWeight = if (next) FontWeight.SemiBold else FontWeight.Normal)
            if (stop.cancelled) Text(stringResource(R.string.active_skipped), color = Amber, fontSize = 11.sp)
        }
        if (timesAllowed) Text(clockTime(stop.effective(ride.offsetSeconds)), color = if (next) Lime else Soft, fontSize = 14.sp,
            modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun StopSearch(search: SearchState, tracking: TrackingState, arrivals: List<ArrivalMark>, now: Instant, vm: RideViewModel, modifier: Modifier,
    home: HomeState, routes: List<FrequentRoute>, onNearbyLocation: () -> Unit, savedStops: SavedStopsState, onFavorite: (Stop) -> Unit,
    settings: AppSettings, onOpenBoard: (String) -> Unit, onOpenModule: (String) -> Unit) {
    var waitingNearby by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val activeProfile = settings.regionProfile()
    val isMg = activeProfile.id == BuiltInRegionProfiles.MOENCHENGLADBACH.id
    val localGtfs by vm.localGtfs.collectAsStateWithLifecycle()
    fun select(stop: Stop) { keyboard?.hide(); focus.clearFocus(); vm.selectStop(stop) }
    LaunchedEffect(home.stops, home.loading, home.status) {
        if (waitingNearby && home.status == NearbyStatus.READY && !home.loading && home.stops.isNotEmpty()) { waitingNearby = false; vm.nearby() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(search.selectedStop?.id, search.regionId, lifecycle) {
        if (search.selectedStop != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.refreshSelectedStop()
            while (true) { delay(CustomizationPolicy.refreshMillis(vm.settingsStore.current())); vm.refreshSelectedStop() }
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (search.selectedStop == null) {
            item { Header(stringResource(R.string.accessibility_departures), if (isMg) "" else activeProfile.displayName, Icons.Outlined.NearMe) }
            item {
                OutlinedTextField(value = search.query, onValueChange = { waitingNearby = false; vm.query(it) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(18.dp),
                    placeholder = { Text(stringResource(R.string.stop_name)) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus(); waitingNearby = false; vm.search() }),
                    trailingIcon = { if (search.query.isNotEmpty()) IconButton(onClick = { vm.query("") }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear_search)) } })
            }
            if (search.query.isBlank() && !search.searched) {
                if (isMg && settings.vrrEnabled()) {
                    item {
                        NearbyOverview(home, now, settings, savedStops, search.choosing, search.loading,
                            onLocation = onNearbyLocation, onRefresh = vm::retryHome,
                            onSetting = { key, value -> vm.settingsStore.set(key, value); if (key == "nearby_radius") vm.retryHome() },
                            onStop = ::select, onFavorite = onFavorite, onDeparture = { keyboard?.hide(); vm.chooseHomeDeparture(it) })
                    }
                } else if (activeProfile.id == BuiltInRegionProfiles.KOELN.id) {
                    item {
                        AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(activeProfile.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Aktuell ohne Live-Anbindung. Nutze einen lokal importierten GTFS-Fahrplan im Modus „Nur lokaler Fahrplan“ oder gespeicherte Offline-Fahrpläne. Ohne Fahrzeugpositionen bleibt die Livekarte aus; es erfolgt kein VRR-Rückfall.",
                                    color = Soft,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                                OutlinedButton(
                                    onClick = { onOpenModule("gtfs") },
                                    shape = ControlShape,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                                ) {
                                    Text("Lokalen GTFS-Fahrplan öffnen")
                                }
                            }
                        }
                    }
                } else if (activeProfile.id == BuiltInRegionProfiles.LOCAL_ONLY.id) {
                    item {
                        val dateFmt = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy") }
                        val gtfs = localGtfs
                        val expired = gtfs?.isExpired(now) == true
                        AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(gtfs?.sourceDisplayName ?: "Nur lokaler Fahrplan", fontWeight = FontWeight.SemiBold)
                                Text(
                                    when {
                                        gtfs == null -> "Noch kein GTFS-Fahrplan importiert. Importiere eine lokale GTFS-ZIP-Datei vom Gerät (ohne Netzanfragen)."
                                        expired -> "Abgelaufen (gültig bis ${dateFmt.format(gtfs.validTo)}). Keine Abfahrten bis zum Import eines neuen Fahrplans."
                                        else -> "${gtfs.stopCount} Haltestellen · gültig ${dateFmt.format(gtfs.validFrom)}–${dateFmt.format(gtfs.validTo)} · nur Planzeiten, keine Netzanfragen."
                                    },
                                    color = if (expired) Amber else Soft,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                                OutlinedButton(
                                    onClick = { onOpenModule("gtfs") },
                                    shape = ControlShape,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)
                                ) {
                                    Text(if (gtfs == null) "GTFS-ZIP importieren" else "GTFS-Fahrplan verwalten")
                                }
                            }
                        }
                    }
                } else {
                    item {
                        AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(activeProfile.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (!settings.vrrEnabled()) "VRR ist ausgeschaltet. Suche prüft nur erlaubte lokale Fahrpläne."
                                    else "Umkreissuche ist für dieses Profil aus; bitte Haltestellennamen suchen. Livekarte bleibt ohne Fahrzeugpositionen verborgen.",
                                    color = Soft, fontSize = 13.sp, lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }
            item { SavedStopsSection(savedStops, ::select, onFavorite, vm::removeRecentStop, query = search.query) }
            if (search.stops.isNotEmpty()) item { Text(stringResource(R.string.search_results), color = Soft, fontSize = 13.sp) }
            items(search.stops, key = { "result/${it.id}" }) { stop -> StopRow(stop) { select(stop) } }
            if (search.searched && search.stops.isEmpty() && !search.loading && search.error == null) item {
                EmptyState(stringResource(R.string.no_stop), stringResource(R.string.try_name))
            }
        } else {
            val stop = search.selectedStop
            val resolvedEntries = search.resolvedBoard?.departures.orEmpty()
            val hasDepartures = resolvedEntries.isNotEmpty() || search.departures.isNotEmpty()
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::backToStops) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back_search)) }
                    Column(Modifier.weight(1f)) {
                        Text(shortName(stop.name), fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
                        Text(search.plannedRoute?.let { "${it.name} → ${shortName(it.destination.name)}" }
                            ?: search.routeFilter?.let { "${it.visit.line} → ${shortName(it.visit.destination)}" }
                            ?: if (isMg) "NEW · Abfahrten" else "${activeProfile.displayName} · Abfahrten",
                            color = Soft, fontSize = 13.sp)
                    }
                    IconToggleButton(checked = savedStops.isFavorite(stop), onCheckedChange = { onFavorite(stop) }) {
                        Icon(if (savedStops.isFavorite(stop)) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                            if (savedStops.isFavorite(stop)) stringResource(R.string.remove_fav) else stringResource(R.string.add_fav), tint = Lime)
                    }
                    IconButton(onClick = vm::reloadSelectedStop, enabled = !search.loading) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh_board)) }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { onOpenBoard("live") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.view_full))
                    }
                    if (savedStops.isFavorite(stop)) TextButton(onClick = { onOpenBoard("offline") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.offline_schedule)) }
                }
            }
            if (search.routeFilter != null || search.plannedRoute != null) item { TextButton(onClick = { vm.selectStop(stop, recordVisit = false) }) { Text(stringResource(R.string.all_lines)) } }
            if (settings.vrrEnabled() && activeProfile.entryFor(TransitSources.VRR_EFA_ID) != null &&
                (PlatformHubHelper.isMultiPlatformHub(stop.id, stop.name) ||
                    resolvedEntries.any { it.platformCount > 2 } || search.departures.any { it.platformCount > 2 })) item {
                OutlinedButton(shape = ControlShape, onClick = { onOpenModule("platforms:${stopKey(stop.id)}") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.stop_platform_name, stop.name))
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(JourneyOptions.walking(stop, TripSettings.walkingSpeed(settings))?.label ?: "Gehzeit nicht verfügbar", color = Soft, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    val observed = search.departures.mapNotNull { it.observedAt }.maxOrNull()
                    observed?.let { Text("Stand ${clockTime(it)}", color = Soft, fontSize = 12.sp) }
                }
                if (home.approximate) Text("Ungefährer Standort · Gehzeit ist geschätzt", color = Soft, fontSize = 12.sp)
            }
            search.boardNotice?.let { notice ->
                item {
                    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                        Text(notice, color = Amber, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            item { PersonalArrivalCard(stop, arrivals) { vm.markArrival(stop) } }
            if (resolvedEntries.isNotEmpty()) {
                item(key = "resolved-board/${search.regionId}/${stop.id}") {
                    DepartureBoard(resolvedEntries) { entry ->
                        val matchingDep = search.departures.firstOrNull {
                            it.tripCode == entry.status.tripKey.tripId && it.lineId == entry.status.tripKey.lineId
                        } ?: Departure(
                            lineId = entry.status.tripKey.lineId,
                            line = entry.status.line,
                            destination = entry.status.destination,
                            stopId = entry.status.stopId,
                            stopName = entry.status.stopName,
                            tripCode = entry.status.tripKey.tripId,
                            planned = entry.status.time.plannedAt ?: entry.status.time.displayAt ?: now,
                            estimated = if (entry.isFictionalNotLive) null else entry.status.time.liveAt,
                            platform = entry.platform.orEmpty(),
                            cancelled = entry.status.cancellation.cancelled,
                            observedAt = if (entry.isFictionalNotLive) null else entry.status.time.liveProvenance?.observedAt,
                            operator = entry.status.tripKey.sourceId
                        )
                        ResolvedDepartureRow(
                            entry = entry,
                            now = now,
                            loading = search.choosing == matchingDep.key,
                            enabled = !search.loading
                        ) {
                            keyboard?.hide()
                            vm.choose(matchingDep)
                        }
                    }
                }
            } else if (search.departures.isNotEmpty()) {
                item(key = "board/${stop.id}") {
                    DepartureBoard(search.departures) { departure -> key(departure.key) {
                        DepartureRow(departure, now, search.choosing == departure.key, enabled = !search.loading, onBoard = true) {
                            keyboard?.hide(); vm.choose(departure)
                        }
                        Box(Modifier.padding(horizontal = 16.dp)) { WalkingHint(stop, departure, now) }
                    } }
                }
            }
            if (!hasDepartures && !search.loading && search.error == null) item {
                EmptyState(
                    if (isMg) "Gerade keine NEW-Abfahrten" else "Gerade keine Abfahrten für ${activeProfile.cityLabel}",
                    "Aktualisieren oder eine andere Haltestelle wählen."
                )
            }
        }
        if (search.loading) item { AppLinearProgressIndicator(Modifier.fillMaxWidth()) }
        search.error?.let { message -> item {
            AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(20.dp)) {
                    Text(message, color = Amber, fontSize = 14.sp)
                    TextButton(onClick = { if (search.selectedStop != null) vm.reloadSelectedStop() else vm.search() }) { Text(stringResource(R.string.action_retry)) }
                }
            }
        } }
    }
}

@Composable
internal fun StopRow(stop: Stop, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).clickable(onClick = onClick).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.LocationOn, null, tint = Soft, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(shortName(stop.name), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            stop.distance?.let { Text("$it m entfernt", fontSize = 12.sp, color = Soft) }
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = Soft)
    }
}

@Composable
private fun DepartureLayout(
    modifier: Modifier, line: String, cancelled: Boolean,
    details: @Composable ColumnScope.() -> Unit, timing: @Composable () -> Unit
) {
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                LineBadge(line, cancelled = cancelled)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), content = details)
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { timing() }
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            LineBadge(line, cancelled = cancelled)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), content = details)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.widthIn(max = 125.dp)) { timing() }
        }
    }
}

@Composable
private fun departureMinutes(at: Instant, now: Instant): String {
    val minutes = de.luca.mitfahrt.data.wholeMinutesUntil(at, now)
    return if (minutes < 1) stringResource(R.string.time_now)
        else stringResource(R.string.departure_minutes, minutes)
}

@Composable
internal fun DepartureRow(d: Departure, now: Instant, loading: Boolean, enabled: Boolean, showStop: Boolean = false, distance: Int? = null,
    onBoard: Boolean = false, onClick: () -> Unit) {
    val settings = LocalAppSettings.current
    val live = d.liveEstimate(now)
    val rowPadding = when (settings.string("density")) { "compact" -> 10.dp; "comfortable" -> 18.dp; else -> 14.dp }
    val surface = if (onBoard) Modifier else Modifier.clip(ControlShape).background(Panel)
    DepartureLayout(Modifier.fillMaxWidth().then(surface)
        .clickable(enabled = enabled && !d.cancelled, onClickLabel = stringResource(R.string.departure_open), onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = rowPadding), d.line, d.cancelled, details = {
        Text(shortName(d.destination), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (d.cancelled) Soft else Paper)
        val detail = if (d.cancelled) stringResource(R.string.departure_cancel) else listOfNotNull(
            if (showStop) shortName(d.stopName) + (distance?.let { " · $it m" } ?: "") else null,
            when {
                live == null -> null
                settings.string("delay_display") == "times" && d.delayMinutes != 0 -> stringResource(R.string.widget_plan_time, clockTime(d.planned))
                d.delayMinutes > 0 -> stringResource(R.string.status_delayed_minutes, d.delayMinutes)
                else -> null
            },
            if (settings.string("data_detail") == "full") d.observedAt?.let { clockTime(it) } else null).joinToString(" · ")
        if (detail.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(detail, color = if (d.cancelled || live != null && d.delayMinutes > 0) Amber else Soft, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (!d.cancelled && (d.bookingRequired || d.pickupMode.bookingRequired)) {
            Spacer(Modifier.height(2.dp))
            BookingRequiredBadge()
        }
    }) {
        if (loading) AppCircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        // Time column of the board: whole minutes only with fresh live data, otherwise the clock time and its source.
        else Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 64.dp)) {
            Text(when {
                d.cancelled -> clockTime(d.planned)
                live == null -> clockTime(d.planned)
                settings.string("time_display") == "clock" -> clockTime(live)
                else -> departureMinutes(live, now)
            }, style = BoardTime, color = if (d.cancelled) Soft else Paper,
                textDecoration = if (d.cancelled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
            if (!d.cancelled) DeparturePlatformLabel(d.platform, d.stopId, d.stopName, d.platformCount)
            // The badge and the visible time share the same freshness window.
            ProvenanceBadge(rememberDepartureProvenance(d, now), now)
        }
    }
}

@Composable
private fun ResolvedDepartureRow(
    entry: ResolvedStopBoardEntry,
    now: Instant,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val settings = LocalAppSettings.current
    val status = entry.status
    val cancelled = status.cancellation.cancelled
    val plannedAt = status.time.plannedAt ?: status.time.displayAt
    val liveAt = status.time.liveAt
    val isLive = !cancelled && !entry.isFictionalNotLive && status.time.state == ResolvedTimeState.LIVE && liveAt != null
    val sourceLabel = status.time.liveProvenance?.source?.displayName
        ?: status.time.plannedProvenance?.source?.displayName
        ?: status.tripKey.sourceId
    val delayMinutes = ((status.time.delaySeconds ?: 0L) / 60L).toInt()
    val rowPadding = when (settings.string("density")) { "compact" -> 10.dp; "comfortable" -> 18.dp; else -> 14.dp }

    DepartureLayout(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled && !cancelled, onClickLabel = "Details", onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = rowPadding),
        status.line, cancelled, details = {
        Text(
            shortName(status.destination),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (cancelled) Soft else Paper
        )
        val validUntilText = if (!isLive && !entry.isFictionalNotLive) {
            status.time.plannedProvenance?.validUntil?.let { until ->
                val date = until.atZone(ZoneId.of("Europe/Berlin")).toLocalDate()
                stringResource(R.string.departure_valid, DateTimeFormatter.ofPattern("dd.MM.yyyy").format(date))
            }
        } else {
            null
        }
        val detail = listOfNotNull(
            plannedAt?.let { stringResource(R.string.widget_plan_time, clockTime(it)) },
            when {
                cancelled -> stringResource(R.string.departure_cancel)
                entry.isFictionalNotLive && liveAt != null -> stringResource(R.string.departure_test, clockTime(liveAt))
                isLive && delayMinutes > 0 -> stringResource(R.string.status_delayed_minutes, delayMinutes)
                status.time.state == ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE -> stringResource(R.string.departure_stale)
                else -> null
            },
            stringResource(R.string.departure_from, sourceLabel),
            validUntilText
        ).joinToString(" · ")
        Spacer(Modifier.height(2.dp))
        Text(
            detail,
            color = if (cancelled || (isLive && delayMinutes > 0) || entry.isFictionalNotLive ||
                (!cancelled && entry.bookingRequired)
            ) Amber else Soft,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        if (!cancelled && (entry.bookingRequired || entry.pickupMode.bookingRequired)) {
            BookingRequiredBadge()
        }
    }) {
        if (loading) {
            AppCircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        } else {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 72.dp)) {
                val mainInstant = when {
                    cancelled -> plannedAt
                    isLive -> liveAt
                    else -> plannedAt ?: status.time.displayAt
                }
                val mainText = when {
                    mainInstant == null -> "–"
                    isLive && settings.string("time_display") != "clock" -> departureMinutes(mainInstant, now)
                    else -> clockTime(mainInstant)
                }
                Text(
                    mainText,
                    style = BoardTime,
                    color = if (cancelled) Soft else Paper,
                    textDecoration = if (cancelled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                )
                if (!cancelled) DeparturePlatformLabel(entry.platform, status.stopId, status.stopName, entry.platformCount)
                if (entry.isFictionalNotLive) Text(stringResource(R.string.departure_test_badge), color = Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                else ProvenanceBadge(TimeProvenance(
                    plannedAt, mainInstant, if (isLive) "Betreiberprognose (Live)" else "Fahrplan",
                    sourceLabel, status.tripKey.sourceId, status.time.liveProvenance?.effectiveTimestamp,
                    cancelled, stale = status.time.state == ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE
                ), now)
            }
        }
    }
}

@Composable
internal fun DeparturePlatformLabel(platform: String?, stopId: String, stopName: String, distinctPlatformCount: Int = 0) {
    val raw = PlatformHubHelper.departurePlatformLabel(platform, stopId, stopName, distinctPlatformCount) ?: return
    val label = androidx.compose.ui.platform.LocalResources.current.platformText(raw)
    Text(
        label,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (platform.isNullOrBlank()) Amber else Paper
    )
}

/** Text badge (never color-only) for departures that require booking/call before boarding. */
@Composable
internal fun BookingRequiredBadge() {
    Text(
        stringResource(R.string.status_on_demand),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = Amber
    )
}

/**
 * Tafel: departures of one stop on one surface, separated by hairlines, read like the display at the stop.
 */
@Composable
internal fun <T> DepartureBoard(rows: List<T>, header: (@Composable () -> Unit)? = null, row: @Composable (T) -> Unit) {
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        header?.invoke()
        rows.forEachIndexed { index, item ->
            if (index > 0 || header != null) HorizontalDivider(color = Hairline, modifier = Modifier.padding(start = if (index > 0) 16.dp else 0.dp))
            row(item)
        }
    }
}

@Composable
private fun LineBadge(line: String, dark: Boolean = false, cancelled: Boolean = false) {
    LineSign(line, onBrand = dark, large = true, cancelled = cancelled)
}

@Composable
internal fun SettingsPage(modifier: Modifier, onDemo: () -> Unit, updates: UpdateState,
    onCheckUpdate: () -> Unit, onDownloadUpdate: () -> Unit, onInstallUpdate: (File) -> Unit, onIntro: () -> Unit, hapticTest: de.luca.mitfahrt.alerts.HapticTestState, onHapticTest: () -> Unit,
    alertPreferences: AlertPreferences, onArrival: (Boolean) -> Unit, onExit: (Boolean) -> Unit, onLead: (Int) -> Unit,
    routePlans: RoutePlansState, onAutomaticLearning: (Boolean) -> Unit, onManageRoutes: () -> Unit,
    onCustomize: () -> Unit, onManageData: () -> Unit, onOpenModule: (String) -> Unit,
    onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.prefs_share)
    val shareText = stringResource(R.string.prefs_share_text, UpdateInfo.REPOSITORY + "/releases/latest")
    var nowBarStatus by remember { mutableStateOf(NowBarSupport.status(context)) }
    var samsungCompat by remember { mutableStateOf(NowBarSupport.samsungEnabled(context)) }
    var ownTitle by remember { mutableStateOf(NowBarSupport.ownTitleEnabled(context)) }
    fun refreshNowBar() {
        val state = (context.applicationContext as de.luca.mitfahrt.MitfahrtApplication).store.state.value
        if (state.running && state.ride != null) RideNotifications(context).post(state)
    }
    val settingsLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settingsLifecycle) {
        settingsLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { nowBarStatus = NowBarSupport.status(context); delay(2000) }
        }
    }
    val quickStore = rememberAppSettingsStore()
    val quick by quickStore.state.collectAsStateWithLifecycle()
    val activeRoutes = routePlans.routes.count { it.enabled }
    val updateBadge = when (updates.phase) {
        UpdatePhase.AVAILABLE, UpdatePhase.READY -> stringResource(R.string.prefs_update)
        UpdatePhase.DOWNLOADING -> "${(updates.progress * 100).toInt()} %"
        UpdatePhase.CURRENT -> stringResource(R.string.prefs_up_to_date)
        else -> "v${BuildConfig.VERSION_NAME}"
    }
    val updateHighlight = updates.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.READY)
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.accessibility_navigate_back), tint = Paper)
                    }
                }
                Text(stringResource(R.string.nav_settings), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
                Surface(shape = RoundedCornerShape(10.dp), color = Well) {
                    Text("v${BuildConfig.VERSION_NAME}", color = Soft, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
            }
        }
        item { AppearanceCard() }
        item { PrivacyAnalyticsCard() }
        item { HomeAssistantCard() }
        item { CustomSourcesCard() }
        item { AppLanguageCard() }
        item {
            SettingsGroup(stringResource(R.string.prefs_automation)) {
                SettingsSwitch(
                    icon = Icons.Outlined.DirectionsBus,
                    title = stringResource(R.string.prefs_auto_board),
                    hint = stringResource(R.string.prefs_auto_board_hint),
                    checked = quick.bool("boarding_auto", true)
                ) { quickStore.set("boarding_auto", it.toString()) }
                SettingsDivider()
                SettingsSwitch(
                    icon = Icons.Outlined.MyLocation,
                    title = stringResource(R.string.prefs_auto_match),
                    hint = stringResource(R.string.prefs_auto_match_hint),
                    checked = quick.bool("vehicle_auto", true)
                ) { quickStore.set("vehicle_auto", it.toString()) }
                SettingsDivider()
                SettingsSwitch(
                    icon = Icons.Outlined.Description,
                    title = stringResource(R.string.prefs_auto_report),
                    hint = stringResource(R.string.prefs_auto_report_hint),
                    checked = quick.bool("report_auto", true)
                ) { quickStore.set("report_auto", it.toString()) }
            }
        }
        item { AlertPreferencesCard(alertPreferences, onArrival, onExit, onLead, hapticTest, onHapticTest) }
        item {
            SettingsGroup(stringResource(R.string.prefs_routes)) {
                SettingsLink(
                    icon = Icons.AutoMirrored.Outlined.AltRoute,
                    title = stringResource(R.string.prefs_route_times),
                    hint = stringResource(R.string.prefs_route_times_hint),
                    badge = if (activeRoutes > 0) pluralStringResource(R.plurals.prefs_active_routes, activeRoutes, activeRoutes) else null,
                    onClick = onManageRoutes
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.CalendarMonth,
                    title = stringResource(R.string.prefs_calendar),
                    hint = stringResource(R.string.prefs_calendar_hint),
                    onClick = { onOpenModule("calendar") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.EventBusy,
                    title = stringResource(R.string.prefs_exceptions),
                    hint = stringResource(R.string.prefs_exceptions_hint),
                    onClick = { onOpenModule("exceptions") }
                )
                SettingsDivider()
                SettingsSwitch(
                    icon = Icons.Outlined.AutoAwesome,
                    title = stringResource(R.string.prefs_suggest),
                    hint = stringResource(R.string.prefs_suggest_hint),
                    checked = routePlans.automaticLearning,
                    onChange = onAutomaticLearning
                )
            }
        }
        item {
            SettingsGroup(stringResource(R.string.prefs_integrations)) {
                SettingsExpander(
                    icon = Icons.Outlined.Smartphone,
                    title = stringResource(R.string.prefs_lock),
                    badge = if (Build.VERSION.SDK_INT >= 36) "Android 16+" else null
                ) {
                    Text(if (Build.VERSION.SDK_INT >= 36) stringResource(R.string.prefs_live_lock_help)
                    else stringResource(R.string.prefs_lock_help), color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
                    Surface(shape = ControlShape, color = Well, modifier = Modifier.fillMaxWidth()) {
                        Text(nowBarStatus, color = Paper, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(12.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.prefs_map), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.prefs_map_hint), color = Soft, fontSize = 12.sp)
                        }
                        Switch(
                            checked = quick.bool("notification_map", true),
                            onCheckedChange = { enabled ->
                                quickStore.set("notification_map", enabled.toString())
                                refreshNowBar()
                            }
                        )
                    }
                    if (Build.MANUFACTURER.equals("samsung", true) && Build.VERSION.SDK_INT >= 36) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.prefs_samsung), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.prefs_samsung_hint), color = Soft, fontSize = 12.sp)
                            }
                            Switch(checked = samsungCompat, onCheckedChange = { enabled ->
                                samsungCompat = enabled
                                NowBarSupport.setSamsungEnabled(context, enabled)
                                refreshNowBar()
                            })
                        }
                        if (samsungCompat && Build.VERSION.SDK_INT >= 37) Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.prefs_own_title), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.prefs_own_title_hint), color = Soft, fontSize = 12.sp)
                            }
                            Switch(checked = ownTitle, onCheckedChange = { enabled ->
                                ownTitle = enabled
                                NowBarSupport.setOwnTitleEnabled(context, enabled)
                                refreshNowBar()
                            })
                        }
                    }
                    OutlinedButton(shape = ControlShape, onClick = { RideNotifications.openSettings(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) { Text(stringResource(R.string.prefs_notifications)) }
                }
                SettingsDivider()
                SettingsExpander(
                    icon = Icons.Outlined.Watch,
                    title = stringResource(R.string.prefs_watch),
                    badge = stringResource(R.string.prefs_watch_face)
                ) {
                    Text(stringResource(R.string.prefs_watch_info), color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
                    Text(stringResource(R.string.prefs_tile_info), color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${UpdateInfo.REPOSITORY}/blob/main/WATCH.md"))) }
                    }) { Text(stringResource(R.string.prefs_watch_setup)) }
                    WatchUpdateSettings()
                    Text(stringResource(R.string.prefs_face_info), color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
                }
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.EditNote,
                    title = stringResource(R.string.prefs_templates),
                    hint = stringResource(R.string.prefs_templates_hint),
                    onClick = { onOpenModule("templates") }
                )
                SettingsDivider()
                SettingsExpander(
                    icon = Icons.Outlined.Wifi,
                    title = stringResource(R.string.prefs_wifi)
                ) {
                    Text(stringResource(R.string.prefs_wifi_hint), color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
                    OutlinedButton(shape = ControlShape, onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) { Text(stringResource(R.string.prefs_permissions)) }
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.prefs_history)) {
                SettingsLink(
                    icon = Icons.Outlined.History,
                    title = stringResource(R.string.prefs_archive),
                    hint = stringResource(R.string.prefs_archive_hint),
                    onClick = { onOpenModule("archive") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Flag,
                    title = stringResource(R.string.prefs_arrivals),
                    hint = stringResource(R.string.prefs_arrivals_hint),
                    onClick = { onOpenModule("arrivals") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Insights,
                    title = stringResource(R.string.prefs_punctuality),
                    hint = stringResource(R.string.prefs_punctuality_hint),
                    onClick = { onOpenModule("punctuality") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.CloudUpload,
                    title = stringResource(R.string.prefs_backup),
                    hint = stringResource(R.string.prefs_backup_hint),
                    onClick = { onOpenModule("backup") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Storage,
                    title = stringResource(R.string.prefs_stored_data),
                    hint = stringResource(R.string.prefs_stored_data_hint),
                    onClick = onManageData
                )
            }
        }
        item {
            SettingsGroup(stringResource(R.string.settings_advanced)) {
                val gtfsMeta by (context.applicationContext as de.luca.mitfahrt.MitfahrtApplication)
                    .localGtfs.metadata.collectAsStateWithLifecycle()
                val gtfsBadge = when {
                    gtfsMeta == null -> stringResource(R.string.prefs_empty)
                    gtfsMeta!!.isExpired(Instant.now()) -> stringResource(R.string.prefs_expired)
                    else -> stringResource(R.string.prefs_active)
                }
                SettingsLink(
                    icon = Icons.Outlined.FolderOpen,
                    title = stringResource(R.string.settings_gtfs),
                    hint = gtfsMeta?.let { pluralStringResource(R.plurals.prefs_gtfs_stops, it.stopCount, it.sourceDisplayName, it.stopCount) } ?: stringResource(R.string.prefs_gtfs_hint),
                    badge = gtfsBadge,
                    onClick = { onOpenModule("gtfs") }
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Public,
                    title = stringResource(R.string.settings_sources),
                    hint = stringResource(if (quick.vrrEnabled()) R.string.prefs_vrr_on else R.string.prefs_vrr_off, quick.regionProfile().displayName),
                    badge = quick.regionProfile().cityLabel,
                    onClick = onCustomize
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Tune,
                    title = stringResource(R.string.settings_all),
                    hint = stringResource(R.string.prefs_all_hint),
                    badge = stringResource(R.string.prefs_all_badge),
                    onClick = onCustomize
                )
                SettingsDivider()
                SettingsExpander(
                    icon = Icons.Outlined.SystemUpdate,
                    title = stringResource(R.string.prefs_app_update),
                    badge = updateBadge,
                    highlightBadge = updateHighlight,
                    open = updates.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.READY, UpdatePhase.DOWNLOADING, UpdatePhase.ERROR)
                ) {
                    Text(stringResource(R.string.prefs_installed, BuildConfig.VERSION_NAME), color = Soft, fontSize = 13.sp)
                    Text(when (updates.phase) {
                        UpdatePhase.IDLE -> stringResource(R.string.prefs_via_github)
                        UpdatePhase.CHECKING -> stringResource(R.string.prefs_checking)
                        UpdatePhase.CURRENT -> stringResource(R.string.prefs_current)
                        UpdatePhase.EMPTY -> stringResource(R.string.prefs_none)
                        UpdatePhase.AVAILABLE -> stringResource(R.string.prefs_available, updates.info?.versionName.orEmpty())
                        UpdatePhase.DOWNLOADING -> stringResource(R.string.prefs_downloading, (updates.progress * 100).toInt())
                        UpdatePhase.READY -> stringResource(R.string.prefs_ready, updates.info?.versionName.orEmpty())
                        UpdatePhase.ERROR -> updates.message ?: stringResource(R.string.prefs_failed)
                    }, color = if (updates.phase == UpdatePhase.ERROR) Amber else Paper, fontSize = 14.sp, lineHeight = 20.sp)
                    updates.changes?.let { Text(it, fontSize = 13.sp, color = Soft, maxLines = 12, overflow = TextOverflow.Ellipsis) }
                    if (updates.phase == UpdatePhase.DOWNLOADING) AppLinearProgressIndicator(progress = { updates.progress }, modifier = Modifier.fillMaxWidth())
                    when (updates.phase) {
                        UpdatePhase.CHECKING -> AppCircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        UpdatePhase.DOWNLOADING -> Unit
                        UpdatePhase.AVAILABLE -> Button(shape = ControlShape, onClick = onDownloadUpdate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.prefs_download)) }
                        UpdatePhase.READY -> Button(shape = ControlShape, onClick = { updates.file?.let(onInstallUpdate) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.prefs_install)) }
                        else -> OutlinedButton(shape = ControlShape, onClick = onCheckUpdate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.prefs_check)) }
                    }
                    if (updates.phase == UpdatePhase.ERROR && updates.info != null)
                        TextButton(onClick = onDownloadUpdate) { Text(stringResource(R.string.prefs_retry)) }
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateInfo.REPOSITORY))) } }) { Text(stringResource(R.string.prefs_github)) }
                }
                SettingsDivider()
                SettingsLink(
                    icon = Icons.AutoMirrored.Outlined.HelpOutline,
                    title = stringResource(R.string.prefs_intro),
                    hint = null,
                    onClick = onIntro
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.PlayCircleOutline,
                    title = stringResource(R.string.prefs_demo),
                    hint = stringResource(R.string.prefs_demo_hint),
                    onClick = onDemo
                )
                SettingsDivider()
                SettingsLink(
                    icon = Icons.Outlined.Share,
                    title = stringResource(R.string.prefs_share),
                    hint = null
                ) {
                    runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }, shareTitle)) }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.prefs_data),
                    color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
                Text(stringResource(R.string.prefs_local), color = Soft, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.prefs_version, BuildConfig.VERSION_NAME), color = Soft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlternateBusCard(
    suggestion: AlternateBusSuggestion,
    onSwitch: () -> Unit,
    onDismiss: () -> Unit
) {
    AppCard(shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineSign(suggestion.departure.line)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.active_switch_ask, suggestion.departure.line), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.active_switch_dest, shortName(suggestion.departure.destination)),
                        color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            val targetNote = if (suggestion.preservesExitTarget && suggestion.exitTargetName != null)
                stringResource(R.string.active_switch_same, shortName(suggestion.exitTargetName))
            else stringResource(R.string.active_switch_change)
            Text(targetNote, color = if (suggestion.preservesExitTarget) Soft else Amber, fontSize = 12.sp, lineHeight = 17.sp)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = onSwitch, shape = ControlShape, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.active_switch_go, suggestion.departure.line))
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.active_switch_stay))
                }
            }
        }
    }
}

/** Grouped card of settings rows with leading icons and subtle inset hairlines. */
@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Soft,
            letterSpacing = 0.3.sp,
            modifier = Modifier.padding(horizontal = 6.dp).semantics { heading() }
        )
        AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), content = content)
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(start = 66.dp, end = 18.dp))
}

@Composable
private fun SettingsIconBadge(icon: ImageVector, active: Boolean = false) {
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Well),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = if (active) Lime else Paper, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SettingsBadge(text: String, highlight: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (highlight) Lime else Well
    ) {
        Text(
            text,
            color = if (highlight) MaterialTheme.colorScheme.onPrimary else Soft,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun SettingsSwitch(icon: ImageVector, title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp)
            .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsIconBadge(icon, active = checked)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SettingsLink(icon: ImageVector, title: String, hint: String?, badge: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsIconBadge(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (badge != null) SettingsBadge(badge)
        Icon(Icons.Outlined.ChevronRight, null, tint = Soft)
    }
}

/** Rare, longer content stays folded until it is needed. */
@Composable
private fun SettingsExpander(icon: ImageVector, title: String, badge: String? = null, highlightBadge: Boolean = false, open: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(open) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = if (expanded) "Einklappen" else "Ausklappen") { expanded = !expanded }
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsIconBadge(icon, active = expanded || highlightBadge)
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (badge != null) SettingsBadge(badge, highlight = highlightBadge)
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = Soft)
    }
    if (expanded) Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
internal fun ReportsPage(state: ReportsState, journeys: List<de.luca.mitfahrt.reports.JourneyReport>, lastRide: Ride?, modifier: Modifier,
    onOpen: (String) -> Unit, onCreate: (Ride) -> Unit, onShare: (String) -> Unit, onDeleteReport: (String) -> Unit,
    onDeleteRide: (Ride) -> Unit, onSave: (String) -> Unit, onOpenModule: (String) -> Unit) {
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp)) {
        item { Header(stringResource(R.string.nav_trips), "", Icons.Outlined.Description) }
        if (journeys.isEmpty() && state.entries.isEmpty()) item {
            EmptyState("Noch keine Berichte", "Wenn du eine Verbindung begleitest, entsteht hier ihr Bericht.")
        }
        items(journeys, key = { "j" + it.id }) { report ->
            JourneyReportRow(report) { onOpen(report.id) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .3f))
        }
        // Offered only while the last ride has no report yet, e.g. with automatic reports switched off.
        if (lastRide != null && journeys.none { report -> report.legs.any { it.key == lastRide.departure.key } }) item {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Letzte Fahrt: Linie ${lastRide.departure.line}", fontWeight = FontWeight.SemiBold)
                    Text("${shortName(lastRide.departure.destination)} · ${reportDate(lastRide.departure.planned)}", color = Soft, fontSize = 13.sp)
                }
                TextButton(onClick = { onCreate(lastRide) }) { Text("Fahrtbericht") }
                IconButton(onClick = { onDeleteRide(lastRide) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, "Gespeicherte letzte Fahrt löschen", tint = Soft)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onOpenModule("archive") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fahrtenarchiv") }
                TextButton(onClick = { onOpenModule("arrivals") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Eigene Ankünfte") }
            }
        }
        if (state.entries.isNotEmpty()) item {
            Text("Ältere Einzelbelege", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        }
        items(state.entries, key = { it.id }) { report ->
            AppCard(modifier = Modifier.padding(bottom = 10.dp), shape = ControlShape, colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${report.line} · ${shortName(report.stopName)}", fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { confirmDeleteId = report.id }, enabled = !state.busy) {
                            if (state.deletingId == report.id) AppCircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.DeleteOutline, "Bericht für Linie ${report.line} löschen", tint = Soft)
                        }
                    }
                    Text("${reportDate(report.planned)} · ${report.event}", color = Soft, fontSize = 12.sp)
                    Text(report.delayText, color = if (report.delaySeconds > 0) Amber else Paper, fontSize = 14.sp)
                    if (report.personalArrivals.isNotEmpty()) Text("Eigene Ankunft im Bericht enthalten", color = Soft, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Privater VRR-Datenbericht", color = Soft, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onSave(report.id) }, enabled = !state.busy) {
                            Icon(Icons.Outlined.SaveAlt, "PDF speichern")
                        }
                        TextButton(onClick = { onShare(report.id) }, enabled = !state.busy) {
                            Icon(Icons.Outlined.Share, null, Modifier.size(17.dp)); Spacer(Modifier.width(8.dp)); Text("Teilen")
                        }
                    }
                }
            }
        }
    }
    state.entries.firstOrNull { it.id == confirmDeleteId }?.let { report ->
        AlertDialog(onDismissRequest = { confirmDeleteId = null }, title = { Text("Bericht löschen?") },
            text = { Text("${report.line} · ${shortName(report.stopName)}\n${reportDate(report.planned)}\n\nDer PDF-Bericht wird dauerhaft gelöscht.") },
            confirmButton = { TextButton(onClick = { confirmDeleteId = null; onDeleteReport(report.id) }, enabled = !state.busy) {
                Text("Löschen", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { confirmDeleteId = null }) { Text("Abbrechen") } })
    }
}

@Composable
private fun PersonalArrivalCard(stop: Stop, arrivals: List<ArrivalMark>, onRecord: () -> Unit) {
    val last = arrivals.filter { stopKey(it.stopId) == stopKey(stop.id) }.maxByOrNull { it.at }
    AppCard(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Meine Ankunft", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (last != null) Text("Erfasst: ${reportDate(last.at)}", color = Lime, fontSize = 13.sp)
            else Text("Uhrzeit per Tastendruck festhalten", color = Soft, fontSize = 13.sp)
            OutlinedButton(shape = ControlShape, onClick = onRecord, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(if (last == null) Icons.Outlined.LocationOn else Icons.Outlined.Check, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text(if (last == null) "Bin angekommen" else "Erneut festhalten")
            }
        }
    }
}

@Composable
private fun RideActions(content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                content(Modifier.weight(1f))
            }
        }
    }
}

/** Boarding is detected by the app; these controls are the manual correction in both directions. */
@Composable
internal fun BoardingControls(ride: Ride, boarding: BoardingState?, detecting: Boolean,
    onBoard: () -> Unit, onNotOnBoard: () -> Unit, onStillOnBoard: () -> Unit, onEnd: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!ride.boarded) {
            val label = if (ride.departure.newOperated) stringResource(R.string.board_action) else stringResource(R.string.active_boarded)
            if (detecting) OutlinedButton(onClick = onBoard, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
            else Button(onClick = onBoard, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(label) }
            if (detecting) Text(if (boarding?.phase == BoardingPhase.POSSIBLE_BOARDING) stringResource(R.string.active_checking)
                else stringResource(R.string.active_detection), color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
        } else if (boarding?.phase == BoardingPhase.ENDED) {
            Text(stringResource(R.string.active_exit), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(stringResource(R.string.active_exit_note), color = Soft, fontSize = 14.sp)
            RideActions { action ->
                OutlinedButton(onClick = onStillOnBoard, shape = ControlShape, modifier = action.heightIn(min = 52.dp)) { Text(stringResource(R.string.active_still)) }
                Button(onClick = onEnd, shape = ControlShape, modifier = action.heightIn(min = 52.dp)) { Text(stringResource(R.string.end_ride)) }
            }
        } else FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull(stringResource(R.string.active_onboard), ride.boardedAt?.let { stringResource(R.string.active_since, clockTime(it)) },
                stringResource(R.string.active_detected).takeIf { ride.boardedBy == "auto" }).joinToString(" · "), color = Soft, fontSize = 14.sp)
            TextButton(onClick = onNotOnBoard, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.active_correct)) }
        }
    }
}

private fun reportDate(time: Instant): String = time.atZone(ZoneId.of("Europe/Berlin"))
    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm"))

@Composable
private fun SmallNotice(title: String, subtitle: String, icon: ImageVector, color: Color = Lime) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = color, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(subtitle, color = Soft, fontSize = 11.sp)
    }
}

@Composable
private fun NoticeCard(title: String, subtitle: String, button: String, onClick: () -> Unit) {
    AppCard(shape = Shape) {
        Column(Modifier.padding(20.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Soft, fontSize = 13.sp)
            TextButton(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
internal fun EmptyState(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.DirectionsBus, null, tint = Soft, modifier = Modifier.size(32.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Text(text, color = Soft, fontSize = 13.sp, lineHeight = 20.sp)
    }
}

@Composable
internal fun sourceText(
    ride: Ride,
    now: Instant,
    tracking: TrackingState = TrackingState(ride = ride, running = true),
    policy: SourcePolicy = SourcePolicy()
): String {
    val resolved = tracking.resolveRideStatus(now, policy)
    val vrrDisabled = !ride.demo && !ride.departure.localSchedule &&
        TransitSources.VRR_EFA_ID in policy.disabledSources
    return when {
        ride.demo -> stringResource(R.string.active_demo_text)
        vrrDisabled -> stringResource(if (resolved?.time?.plannedAt != null) R.string.widget_disabled_schedule else R.string.active_no_vrr)
        resolved?.time?.state == ResolvedTimeState.CANCELLED -> stringResource(R.string.active_cancelled, clockTime(ride.fetchedAt))
        resolved?.time?.state == ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE -> stringResource(R.string.active_stale, clockTime(ride.fetchedAt))
        resolved?.time?.state == ResolvedTimeState.LIVE && (!ride.boarded || ride.displayTarget().estimated != null) ->
            stringResource(R.string.active_fresh, clockTime(ride.fetchedAt))
        resolved?.time?.state == ResolvedTimeState.LIVE ->
            stringResource(R.string.ride_assumed, clockTime(ride.departure.observedAt))
        else -> stringResource(R.string.active_schedule, clockTime(ride.fetchedAt))
    }
}

/** Compact access to the active ride from every tab, without covering the journey search. */
@Composable
internal fun ActiveRideBar(
    ride: Ride,
    tracking: TrackingState,
    now: Instant,
    companion: JourneyCompanion?,
    policy: SourcePolicy = SourcePolicy(),
    onOpen: () -> Unit
) {
    val resolved = tracking.resolveRideStatus(now, policy)
    val liveAt = resolved?.time?.liveAt?.takeIf { resolved.time.countdownAllowed }
    val status = when {
        resolved?.cancellation?.cancelled == true -> stringResource(R.string.departure_cancel)
        !ride.boarded -> liveAt?.takeIf { it.isAfter(now) }?.let { at ->
            val incoming = ride.boardingTime().isArrival
            if (wholeMinutesUntil(at, now) == 0L)
                stringResource(if (incoming) R.string.active_now_in else R.string.active_now_out)
            else stringResource(if (incoming) R.string.active_in else R.string.active_out, departureMinutes(at, now))
        } ?: resolved?.time?.plannedAt?.let { stringResource(R.string.active_plan_time, clockTime(it)) }
            ?: stringResource(R.string.no_live)
        else -> {
            val destination = stringResource(R.string.ride_until, shortName(ride.displayTarget().name))
            liveAt?.let {
                val time = stringResource(R.string.departure_minutes, minutesUntil(it, now))
                val duration = if (ride.displayTarget().estimated == null && !ride.demo) stringResource(R.string.active_approx, time) else time
                if (shortName(ride.displayTarget().name) == shortName(ride.departure.destination)) duration
                else stringResource(R.string.active_leg_status, destination, duration)
            } ?: if (shortName(ride.displayTarget().name) == shortName(ride.departure.destination)) {
                resolved?.time?.plannedAt?.let { stringResource(R.string.active_plan_time, clockTime(it)) }
                    ?: stringResource(R.string.active_onboard)
            } else destination
        }
    }
    val destination = shortName(ride.departure.destination)
    val title = companion?.let { stringResource(R.string.active_leg_status,
        stringResource(R.string.leg_step, it.position, it.count), destination) } ?: destination
    val description = stringResource(R.string.active_open, ride.departure.line, title, status)
    val lines = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) 2 else 1
    Surface(onClick = onOpen, color = BrandBerry, contentColor = Color.White,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = description }) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LineBadge(ride.departure.line, dark = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    maxLines = lines, overflow = TextOverflow.Ellipsis)
                Text(status, fontSize = 13.sp, maxLines = lines, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ChevronRight, null)
        }
    }
}

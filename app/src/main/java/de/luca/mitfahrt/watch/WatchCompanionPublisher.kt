package de.luca.mitfahrt.watch

import android.Manifest
import android.content.pm.PackageManager
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.shared.*
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.tracking.RideService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.time.Instant

/** Only public saved stations/routes are mirrored. Browsing never creates a tracked ride. */
internal class WatchCompanionPublisher(private val app: MitfahrtApplication) {
    private val settings = app.settingsStore
    private val lock = Mutex()
    private var selected = ""
    private var choices: List<Departure> = emptyList()
    private var choicesAt = Instant.EPOCH
    private var message = ""
    private val planner by lazy { PlannedJourneyLoader(app.vrr::departures, app.vrr::ride) }
    private var tileKey = ""
    private var tileAttempt = Instant.EPOCH
    private var tile: WatchTile? = null
    private var quickRouteAttempt = Instant.EPOCH
    private var lastLibraryKey: String? = null
    private var lastLibrarySentAt: Instant = Instant.EPOCH

    suspend fun publish(tracking: TrackingState, config: AppSettings, snapshot: WatchRide, forceUrgent: Boolean = false) =
        lock.withLock { publishLocked(tracking, config, snapshot, forceUrgent) }

    private suspend fun publishLocked(tracking: TrackingState, config: AppSettings, snapshot: WatchRide, forceUrgent: Boolean = false) {
        val ride = tracking.ride
        val now = snapshot.sentAt
        val allRoutes = app.routePlans.current().routes
        val enabledRoutes = allRoutes.filter { it.enabled }
        val entries = enabledRoutes.map {
            WatchEntry("route", it.id, it.name, "${shortName(it.origin.name)} → ${shortName(it.effectiveDestination().name)}")
        } + app.savedStops.state.value.favorites.map { WatchEntry("stop", it.id, shortName(it.name), "Haltestelle") }

        val vrrAllowed = config.vrrEnabled()
        // Never attach a newly disabled flag to a snapshot computed before the change.
        if (vrrAllowed != settings.current().vrrEnabled()) return
        if (!vrrAllowed) {
            tile = null
            tileKey = ""
            tileAttempt = Instant.EPOCH
            quickRouteAttempt = Instant.EPOCH
            if (choices.any { !it.localSchedule }) {
                choices = emptyList()
                choicesAt = Instant.EPOCH
            }
        }

        // Preload active route departures for 1-tap quick start when idle on the watch.
        val quickRoute = if (vrrAllowed && ride == null) {
            enabledRoutes.firstOrNull { plan ->
                CustomizationPolicy.active(plan, now, emptyList(), config, app.dayOverrides.current(), app.schoolCalendar.state.value)
            } ?: enabledRoutes.firstOrNull()
        } else null
        if (vrrAllowed && ride == null && quickRoute != null && (selected.isBlank() || selected == "route/${quickRoute.id}")) {
            if (now.epochSecond - quickRouteAttempt.epochSecond !in 0..59) {
                quickRouteAttempt = now
                runCatching {
                    val loaded = planner.load(listOf(quickRoute), now).departures[quickRoute.id].orEmpty()
                        .filter { !it.cancelled && it.effective.isAfter(now.minusSeconds(30)) }.take(4)
                    if (settings.current().vrrEnabled()) {
                        selected = "route/${quickRoute.id}"
                        choices = loaded
                        choicesAt = Instant.now()
                    }
                }.onFailure { if (it is CancellationException) throw it }
            }
        }

        val leave = if ((vrrAllowed || snapshot.independentSchedule) && ride != null && !ride.boarded && !ride.departure.cancelled) {
            val matchedRoute = LeaveCountdown.matchingRoute(ride, allRoutes)
            val stopPoint = ride.stops.getOrNull(ride.boardingIndex)?.point
            val boardingAt = ride.liveBoardingTime(now)?.at ?: ride.boardingTime().at
            LeaveCountdown.compute(
                boardingAt = boardingAt,
                cancelled = ride.departure.cancelled,
                now = now,
                plannedWalkMinutes = matchedRoute?.walkingMinutes ?: config.int("routes_default_walk_minutes", 5),
                bufferMinutes = matchedRoute?.bufferMinutes ?: config.int("routes_default_buffer_minutes", 2),
                liveLocation = tracking.location?.takeIf { tracking.locationAt?.let { at -> now.epochSecond - at.epochSecond in -30..120 } == true },
                stopPoint = stopPoint,
                walkSpeedCmPerSec = config.int("walk_speed_cm", 120)
            )
        } else null
        val hubPlatform = if ((vrrAllowed || snapshot.independentSchedule) && ride != null && !ride.boarded && (ride.departure.platformCount > 2 ||
                PlatformHubHelper.isMultiPlatformHub(ride.departure.stopId, ride.departure.stopName))) {
            val dep = ride.departure
            PlatformHubHelper.departurePlatformLabel(dep.platform, dep.stopId, dep.stopName, dep.platformCount).orEmpty()
        } else ""
        val handoff = tracking.transferHandoff?.takeIf { vrrAllowed }?.currentAt(now)
        val altBus = tracking.alternateBus

        val preferenceKeys = listOf("app_language", "reduce_motion", "watch_start", "watch_detail", "watch_show_connection", "watch_actions", "watch_tile", "watch_tile_id",
            "alert_target", "quiet_enabled", "quiet_start", "quiet_end", "quiet_critical", "vibration_arrival", "vibration_exit",
            "vibration_walking", "vibration_delay", "vibration_cancelled", "watch_avoid_duplicates")
        val preferences = preferenceKeys.associateWith { config.string(it) } +
            mapOf(
                "journey_key" to (ride?.departure?.key ?: ""),
                "stops_revision" to (ride?.let(::stopsRevision) ?: ""),
                "watch_map_mode" to WatchFaceMapPublisher.modeName(app),
                "leave_label" to leave?.chipLabel().orEmpty(),
                "leave_at" to leave?.leaveAt?.toEpochMilli()?.toString().orEmpty(),
                "leave_state" to leave?.state?.name.orEmpty(),
                "leave_approx" to (leave?.approximate == true).toString(),
                "hub_platform" to hubPlatform,
                "missed_prompt" to if (tracking.missedBusPrompt) "true" else "",
                "handoff_until" to handoff?.actionId.orEmpty(),
                "handoff_observed" to handoff?.observedAt?.toEpochMilli()?.toString().orEmpty(),
                "handoff_plan_platform" to handoff?.scheduledPlatform?.let(PlatformHubHelper::formatPlatform).orEmpty(),
                "handoff_line" to (handoff?.nextLine ?: ""),
                "handoff_dest" to (handoff?.nextDestination ?: ""),
                "handoff_stop" to (handoff?.nextStopName ?: ""),
                "handoff_platform" to (handoff?.nextPlatform?.let(PlatformHubHelper::formatPlatform) ?: ""),
                "alt_bus_line" to (altBus?.departure?.line ?: ""),
                "alt_bus_dest" to (altBus?.departure?.destination?.let(::shortName) ?: ""),
                "alt_bus_target" to (altBus?.exitTargetName?.let(::shortName) ?: ""),
                "quick_route_id" to (quickRoute?.id ?: ""),
                "quick_route_name" to (quickRoute?.name ?: ""),
                TransitSources.SETTING_VRR_ENABLED to vrrAllowed.toString()
            ) +
            // Identity of the tracked departure, only when VRR is enabled.
            (if (vrrAllowed) ride?.takeUnless { it.demo || it.departure.localSchedule }?.let { active -> mapOf("ride_stop_id" to active.departure.stopId,
                "ride_line_id" to active.departure.lineId, "ride_trip_code" to active.departure.tripCode,
                "ride_planned" to active.departure.planned.toString()) } ?: emptyMap() else emptyMap())
        if (vrrAllowed) refreshTile(config, now)
        if (vrrAllowed != settings.current().vrrEnabled()) return
        if (now < lastLibrarySentAt) return
        val board = watchBoard(choices, choicesAt, Instant.now())
        val library = WatchLibrary(now, entries, selected, board.departures,
            ride?.let { active -> active.stops.mapIndexedNotNull { index, stop ->
                if (index > active.boardingIndex && !stop.cancelled) WatchTarget(index, shortName(stop.name)) else null
            } }.orEmpty(), preferences, message, tile, snapshot, board.choicesAt, board.localChoices).restrictSources()
        val normalizedKey = library.copy(sentAt = Instant.EPOCH, ride = library.ride?.copy(sentAt = Instant.EPOCH)).toString()
        val changed = normalizedKey != lastLibraryKey
        val heartbeatDue = now.epochSecond - lastLibrarySentAt.epochSecond >= 55
        if (changed || heartbeatDue || forceUrgent) {
            val request = PutDataRequest.create(WatchCompanion.LIBRARY).setData(WatchCompanion.encode(library))
            if (forceUrgent || changed) request.setUrgent()
            Wearable.getDataClient(app).putDataItem(request).await()
            lastLibraryKey = normalizedKey
            lastLibrarySentAt = now
        }
    }

    suspend fun command(command: WatchCommand): String = lock.withLock {
        try {
            when (command.action) {
                "browse" -> browse(command.id)
                "start" -> start(command)
                "map_mode" -> {
                    val next = WatchFaceMapPublisher.toggleMode(app)
                    if (next == de.luca.mitfahrt.widgets.MapWidgetMode.BUS_FOCUS) "Bus-Fokus" else "Gesamtstrecke"
                }
                "next_leg" -> {
                    val config = settings.current()
                    val res = AppLocale.resources(app, config.string(AppLocale.SETTING_KEY))
                    val state = app.store.state.value
                    // Older companions sent no context. Bind these to the current open handoff only.
                    val id = command.contextId.ifEmpty { state.transferHandoff?.actionId.orEmpty() }
                    require(state.acceptsHandoff(id, Instant.now(), config.vrrEnabled())) { res.getString(R.string.transfer_invalid) }
                    RideService.correct(app, RideService.START_NEXT_LEG, id)
                    res.getString(R.string.transfer_starting)
                }
                "missed_passed" -> withRide(command) {
                    RideService.correct(app, RideService.MISSED_PASSED)
                    "Durchgefahren gemeldet"
                }
                "missed_full" -> withRide(command) {
                    RideService.correct(app, RideService.MISSED_FULL)
                    "Zu voll gemeldet"
                }
                "switch_alternate" -> withRide(command) {
                    RideService.correct(app, RideService.SWITCH_ALTERNATE)
                    "Wechsle Bus"
                }
                "dismiss_alternate" -> withRide(command) {
                    RideService.correct(app, RideService.DISMISS_ALTERNATE)
                    "Bleibe im aktuellen Bus"
                }
                "board" -> withRide(command) { ride -> app.store.setRide(ride.board("manual", java.time.Instant.now()), preserveStatus = true); "Einstieg bestätigt" }
                "arrival" -> withRide(command) { ride ->
                    require(settings.current().bool("arrival_store", true)) { "Speichern eigener Ankünfte ist ausgeschaltet" }
                    val stop = if (ride.boarded) ride.exitTargetStop()
                        else ride.stops.getOrNull(ride.boardingIndex)
                    requireNotNull(stop) { "Bitte zuerst ein Ausstiegsziel wählen" }
                    app.arrivals.record(Stop(stopKey(stop.id), stop.name, stop.point))
                    "Eigene Ankunft festgehalten"
                }
                "stop" -> withRide(command) { RideService.stop(app); "Fahrt beendet" }
                "target" -> withRide(command) { ride ->
                    require(command.contextId == stopsRevision(ride)) { "Fahrtverlauf geändert. Bitte aktualisieren." }
                    val index = command.id.toIntOrNull() ?: error("Ungültiges Ziel")
                    app.store.setRide(ride.withExitTarget(index), preserveStatus = true); "Ausstiegsziel gespeichert"
                }
                else -> "Aktualisiert"
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { error.message?.take(120) ?: "Am Handy erneut versuchen" }
            .also { message = it }
    }

    private suspend fun browse(id: String): String {
        choices = emptyList(); selected = id; choicesAt = Instant.EPOCH
        val now = Instant.now()
        if (!settings.current().vrrEnabled()) {
            val stop = app.savedStops.state.value.favorites.firstOrNull { "stop/${it.id}" == id }
            if (stop != null) {
                val day = now.atZone(OfflineBoards.zone).toLocalDate()
                choices = app.offlineBoards.get(stop, day)?.asDepartures(stop, now).orEmpty().take(8)
                choicesAt = Instant.now()
                return if (choices.isEmpty()) "VRR deaktiviert · kein lokaler Fahrplan" else "Lokaler Fahrplan"
            }
            return "VRR ist deaktiviert"
        }
        val route = app.routePlans.current().routes.firstOrNull { "route/${it.id}" == id && it.enabled }
        val loadedChoices = if (route != null) planner
            .load(listOf(route), now).departures[route.id].orEmpty()
        else {
            val stop = app.savedStops.state.value.favorites.firstOrNull { "stop/${it.id}" == id }
                ?: error("Auswahl nicht mehr gespeichert")
            app.vrr.departures(stop).filter { !it.cancelled && it.effective >= now }.take(8)
        }
        if (!settings.current().vrrEnabled()) {
            choices = emptyList(); choicesAt = Instant.EPOCH
            return "VRR ist deaktiviert"
        }
        choices = loadedChoices
        choicesAt = Instant.now()
        return if (choices.isEmpty()) "Keine passende Abfahrt gefunden" else "Abfahrt auswählen"
    }

    private suspend fun start(command: WatchCommand): String {
        require(settings.current().vrrEnabled()) { "VRR ist deaktiviert" }
        require(android.os.Build.VERSION.SDK_INT < 33 ||
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) { "Mitfahrt am Handy einrichten" }
        val previous = app.store.state.value.ride?.departure?.key.orEmpty()
        require(previous == command.journey) { "Aktuelle Fahrt hat sich geändert" }
        val now = Instant.now()
        val board = watchBoard(choices, choicesAt, now)
        require(!board.localChoices && WatchCommandPolicy.startAllowed(command, previous, selected,
            board.choicesAt ?: Instant.EPOCH, now, board.departures.filterNot { it.cancelled }.map { it.id }.toSet())) { "Abfahrten bitte erneut auswählen" }
        val departure = choices.firstOrNull { it.key == command.id && !it.cancelled } ?: error("Abfahrt nicht mehr verfügbar")
        val started = Instant.now()
        var ride = app.vrr.ride(departure).copy(boarded = false, trackingStartedAt = started)
        require(settings.current().vrrEnabled()) { "VRR ist deaktiviert" }
        require(!ride.departure.cancelled) { "Fahrt fällt aus" }
        val route = app.routePlans.current().routes.firstOrNull { "route/${it.id}" == selected }
        if (route != null) {
            val index = SchoolTrips.targetIndex(ride, route.effectiveDestination().id) ?: error("Ziel wird nicht bedient")
            ride = ride.withExitTarget(index)
        }
        require(app.store.state.value.ride?.departure?.key.orEmpty() == previous) { "Aktuelle Fahrt hat sich geändert" }
        RideService.start(app, ride)
        return "Fahrt wird verfolgt"
    }

    private fun withRide(command: WatchCommand, block: (Ride) -> String): String {
        val ride = app.store.state.value.ride ?: error("Keine aktive Fahrt")
        require(WatchCommandPolicy.sameJourney(command, ride.departure.key)) { "Fahrt bitte aktualisieren" }
        return block(ride)
    }

    private fun stopsRevision(ride: Ride): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(ride.stops.joinToString("\n") { "${it.id}\t${it.planned}\t${it.cancelled}" }.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    private suspend fun refreshTile(config: AppSettings, now: Instant) {
        if (!config.vrrEnabled()) { tile = null; tileKey = ""; return }
        val kind = config.string("watch_tile", "active")
        if (kind == "active") { tile = null; tileKey = ""; return }
        val id = config.string("watch_tile_id")
        val route = if (kind == "route") app.routePlans.current().routes.firstOrNull { it.enabled && (id.isEmpty() || it.id == id) } else null
        val stop = if (kind == "stop") app.savedStops.state.value.favorites.firstOrNull { id.isEmpty() || it.id == id } else null
        val resolved = route?.id ?: stop?.id ?: run { tile = null; tileKey = ""; return }
        val key = "$kind/$resolved"
        if (tileKey != key) { tile = null; tileKey = key; tileAttempt = Instant.EPOCH }
        if (now.epochSecond - tileAttempt.epochSecond in 0..29) return
        tileAttempt = now
        try {
            val departure = if (route != null) planner.load(listOf(route), now).departures[route.id]?.firstOrNull()
                else app.vrr.departures(stop!!).firstOrNull { !it.cancelled && it.effective >= Instant.now() }
            if (!settings.current().vrrEnabled()) { tile = null; tileKey = ""; return }
            val fetched = Instant.now()
            tile = WatchTile(kind, resolved, route?.name ?: shortName(stop!!.name), departure?.line.orEmpty(),
                departure?.destination?.let(::shortName).orEmpty(), departure?.liveEstimate(fetched) ?: departure?.planned,
                departure?.liveEstimate(fetched) != null,
                minOf(fetched, departure?.observedAt ?: fetched))
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { /* Keep the last source timestamp so failed refreshes visibly expire. */ }
    }
}

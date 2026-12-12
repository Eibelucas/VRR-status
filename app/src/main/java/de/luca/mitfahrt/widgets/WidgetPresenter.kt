package de.luca.mitfahrt.widgets

import de.luca.mitfahrt.data.Departure
import de.luca.mitfahrt.data.LeaveCountdown
import de.luca.mitfahrt.data.PlatformHubHelper
import de.luca.mitfahrt.data.ReachabilityState
import de.luca.mitfahrt.data.Ride
import de.luca.mitfahrt.data.forVrrSetting
import de.luca.mitfahrt.data.RideStop
import de.luca.mitfahrt.data.boardingTime
import de.luca.mitfahrt.data.clockTime
import de.luca.mitfahrt.data.displayTarget
import de.luca.mitfahrt.data.liveBoardingTime
import de.luca.mitfahrt.data.liveEstimate
import de.luca.mitfahrt.data.nextStopToTarget
import de.luca.mitfahrt.data.shortName
import de.luca.mitfahrt.data.stopKey
import java.time.Instant
import de.luca.mitfahrt.R
import android.content.res.Resources
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object WidgetTiming {
    /** Same window as [Departure.liveEstimate] and [Ride.liveBoardingTime]. */
    const val LIVE_SECONDS = 120L
    /** Older real predictions are still shown as a clock time, never as a countdown. */
    const val PROGNOSIS_SECONDS = 15 * 60L
    const val PAST_GRACE_SECONDS = 30L
    const val MIN_RENDER_DELAY_SECONDS = 30L
}

/** The tracked ride as the app currently knows it. */
data class ActiveRideInput(
    val ride: Ride?,
    val tracking: Boolean,
    val refreshFailed: Boolean,
    val vrrEnabled: Boolean = true
)

object WidgetPresenter {
    private val zone = ZoneId.of("Europe/Berlin")

    // Scheduling and pure JVM tests can also compute a model without an Android context.
    private fun Resources?.word(id: Int, fallback: String, vararg args: Any): String =
        this?.getString(id, *args) ?: String.format(java.util.Locale.GERMAN, fallback, *args)

    fun present(
        config: WidgetConfig?, snapshot: WidgetSnapshot, now: Instant,
        loading: Boolean = false, active: ActiveRideInput? = null, resources: Resources? = null
    ): WidgetModel {
        if (config == null || !config.isComplete()) return WidgetModel(
            title = "Mitfahrt", status = WidgetStatus.NOT_CONFIGURED, statusLine = (resources?.getString(R.string.widget_setup) ?: "Nicht eingerichtet"),
            message = (resources?.getString(R.string.widget_tap) ?: "Tippen zum Einrichten"), open = WidgetAction.Configure)
        if (config.needsTarget && snapshot.targetMissing) return WidgetModel(
            title = shortName(config.targetName), status = WidgetStatus.TARGET_MISSING,
            statusLine = if (config.kind == WidgetKind.ROUTE) resources.word(R.string.widget_missing_route, "Route nicht mehr vorhanden") else resources.word(R.string.widget_missing_stop, "Haltestelle nicht gefunden"),
            message = resources.word(R.string.widget_choose_again, "Tippen, um neu zu wählen"), open = WidgetAction.Configure)
        return if (config.kind == WidgetKind.ACTIVE)
            activeRide(config, snapshot, active ?: ActiveRideInput(null, false, false), now, loading, resources)
        else board(config, snapshot, now, loading, resources)
    }

    // --- Stop, route, and smart-route boards -----------------------------------------------

    private fun board(config: WidgetConfig, snapshot: WidgetSnapshot, now: Instant, loading: Boolean, resources: Resources?): WidgetModel {
        val open = if (config.kind == WidgetKind.SMART_ROUTE && !snapshot.resolvedRouteId.isNullOrBlank()) {
            WidgetAction.Open(WidgetKind.ROUTE, snapshot.resolvedRouteId, config.action)
        } else {
            WidgetAction.Open(config.kind, config.targetId, config.action)
        }
        val rowAction = open
        val walkMinutes = snapshot.resolvedWalkMinutes
        val bufferMinutes = snapshot.resolvedBufferMinutes ?: 2
        val sourceDepartures = if (snapshot.failure == FetchFailure.SOURCE_DISABLED && !snapshot.offlineFallback) emptyList() else snapshot.departures
        val rows = sourceDepartures.mapNotNull { departureRow(it, now, config.info, rowAction, walkMinutes, bufferMinutes, resources) }
            .map { it.copy(sourceAt = it.sourceAt ?: snapshot.fetchedAt) }
        val fetchedAt = snapshot.fetchedAt
        val stale = fetchedAt == null || age(fetchedAt, now) !in -30..WidgetTiming.PROGNOSIS_SECONDS
        val status = when {
            loading -> WidgetStatus.LOADING
            snapshot.offlineFallback && rows.isNotEmpty() -> WidgetStatus.OFFLINE
            snapshot.failure == FetchFailure.SOURCE_DISABLED -> WidgetStatus.ERROR
            snapshot.failure == FetchFailure.OFFLINE -> WidgetStatus.OFFLINE
            snapshot.failure == FetchFailure.SOURCE -> WidgetStatus.ERROR
            config.kind == WidgetKind.SMART_ROUTE && snapshot.smartEmptyReason != null && rows.isEmpty() -> WidgetStatus.EMPTY
            stale -> WidgetStatus.STALE
            rows.isEmpty() -> WidgetStatus.EMPTY
            else -> WidgetStatus.READY
        }
        val label = when {
            status == WidgetStatus.LOADING -> (resources?.getString(R.string.widget_loading) ?: "Aktualisiere …")
            snapshot.failure == FetchFailure.SOURCE_DISABLED && snapshot.offlineFallback && rows.isNotEmpty() -> (resources?.getString(R.string.widget_local) ?: "Fahrplan (lokal)")
            snapshot.offlineFallback && rows.isNotEmpty() -> (resources?.getString(R.string.widget_saved) ?: "Fahrplan (offline)")
            snapshot.failure == FetchFailure.SOURCE_DISABLED -> (resources?.getString(R.string.widget_vrr_off) ?: "VRR deaktiviert")
            status == WidgetStatus.OFFLINE -> (resources?.getString(R.string.widget_offline) ?: "Keine Verbindung")
            status == WidgetStatus.ERROR -> (resources?.getString(R.string.widget_vrr_error) ?: "VRR nicht erreichbar")
            status == WidgetStatus.STALE -> if (fetchedAt == null) (resources?.getString(R.string.widget_no_data) ?: "Noch keine Daten") else (resources?.getString(R.string.widget_stale) ?: "Veraltet")
            snapshot.partial -> (resources?.getString(R.string.widget_partial) ?: "Teilweise geprüft")
            else -> null
        }
        val message = if (rows.isNotEmpty()) null else when {
            status == WidgetStatus.LOADING -> (resources?.getString(R.string.widget_wait) ?: "Abfahrten werden geladen")
            snapshot.failure == FetchFailure.SOURCE_DISABLED -> (resources?.getString(R.string.widget_vrr_missing) ?: "VRR ist ausgeschaltet · lokaler Fahrplan nicht vorhanden")
            status == WidgetStatus.OFFLINE -> (resources?.getString(R.string.widget_offline_retry) ?: "Offline – später aktualisieren")
            status == WidgetStatus.ERROR -> (resources?.getString(R.string.widget_error) ?: "Daten gerade nicht verfügbar")
            config.kind == WidgetKind.SMART_ROUTE && snapshot.smartEmptyReason != null -> when (snapshot.smartEmptyReason) {
                "Heute keine geplante Fahrt", "no_plan" -> resources.word(R.string.widget_no_plan, "Heute keine geplante Fahrt")
                else -> snapshot.smartEmptyReason
            }
            status == WidgetStatus.STALE -> (resources?.getString(R.string.widget_refresh) ?: "Zum Laden aktualisieren")
            config.kind == WidgetKind.ROUTE || config.kind == WidgetKind.SMART_ROUTE -> resources.word(R.string.widget_empty_route, "Keine passende Abfahrt in der nächsten Stunde")
            else -> (resources?.getString(R.string.widget_no_deps) ?: "Gerade keine Abfahrten")
        }
        val title = if (config.kind == WidgetKind.SMART_ROUTE) {
            snapshot.resolvedRouteName?.takeIf { it.isNotBlank() }?.let(::shortName) ?: resources.word(R.string.widget_next_route, "Nächste Route")
        } else {
            shortName(config.targetName)
        }
        return WidgetModel(
            title = title, status = status,
            statusLine = joinStatus(label, fetchedAt, now, resources), rows = rows, message = message,
            open = open, nextRenderAt = nextBoardRender(snapshot, now))
    }

    internal fun departureRow(
        departure: Departure,
        now: Instant,
        info: InfoLevel,
        action: WidgetAction,
        walkMinutes: Int? = null,
        bufferMinutes: Int = 2,
        resources: Resources? = null
    ): WidgetRow? {
        val sourceAge = departure.observedAt?.let { age(it, now) }
        val trustedEstimate = departure.estimated?.takeIf {
            !departure.cancelled && sourceAge != null && sourceAge in -30..WidgetTiming.PROGNOSIS_SECONDS
        }
        val reference = if (departure.cancelled) departure.planned else trustedEstimate ?: departure.planned
        if (reference.epochSecond < now.epochSecond - WidgetTiming.PAST_GRACE_SECONDS) return null
        val live = departure.liveEstimate(now)
        val delay = if (departure.estimated != null) departure.delayMinutes else 0
        val delayText = when { delay > 0 -> " +$delay"; delay < 0 -> " $delay"; else -> "" }
        val time: String
        val label: String
        val kind: TimeKind
        when {
            departure.cancelled -> { time = clockTime(departure.planned); label = (resources?.getString(R.string.widget_cancelled) ?: "Ausfall"); kind = TimeKind.CANCELLED }
            live != null -> { time = clockTime(live); label = (resources?.getString(R.string.widget_prediction) ?: "Prognose") + delayText; kind = TimeKind.LIVE }
            trustedEstimate != null -> { time = clockTime(trustedEstimate); label = (resources?.getString(R.string.widget_old_prediction) ?: "Ältere Prognose") + delayText; kind = TimeKind.PROGNOSIS }
            else -> { time = clockTime(departure.planned); label = (resources?.getString(R.string.widget_schedule) ?: "Plan"); kind = TimeKind.SCHEDULE }
        }
        val baseDestination = shortName(departure.destination).ifBlank { resources.word(R.string.widget_unknown_dest, "Ziel unbekannt") }
        val formattedPlatform = PlatformHubHelper.departurePlatformLabel(
            departure.platform, departure.stopId, departure.stopName, departure.platformCount
        )?.let { label ->
            when {
                label == "Steig nicht angegeben" -> resources?.getString(R.string.missing_platform) ?: label
                label.startsWith("Gleis ") -> (resources?.getString(R.string.stop_track) ?: "Gleis") + label.removePrefix("Gleis")
                label.startsWith("Steig ") -> (resources?.getString(R.string.stop_platform) ?: "Steig") + label.removePrefix("Steig")
                else -> label
            }
        }
        val hubProminent = formattedPlatform != null && (departure.platformCount > 2 || PlatformHubHelper.isMultiPlatformHub(departure.stopId, departure.stopName))
        val title = if (hubProminent && info != InfoLevel.DETAILED) "$formattedPlatform · $baseDestination" else baseDestination
        val leaveChip = if (walkMinutes != null && !departure.cancelled) {
            LeaveCountdown.compute(reference, false, now, walkMinutes, bufferMinutes)
                ?.takeIf { it.state != ReachabilityState.DEPARTED }
                ?.let { guidance ->
                    val minutes = kotlin.math.ceil(guidance.secondsUntilLeave / 60.0).toInt()
                    when (guidance.state) {
                        ReachabilityState.TOO_LATE -> resources.word(R.string.widget_late, "Zu spät")
                        ReachabilityState.TIGHT -> resources.word(R.string.widget_tight, "Knapp")
                        ReachabilityState.POSSIBLE -> if (minutes <= 0) resources.word(R.string.widget_go, "Jetzt los")
                            else resources.word(R.string.widget_leave, "Los %d Min", minutes)
                        else -> null
                    }
                }
        } else null
        val detail = if (info != InfoLevel.DETAILED) null else listOfNotNull(
            formattedPlatform,
            leaveChip,
            if (kind == TimeKind.LIVE || kind == TimeKind.PROGNOSIS) resources.word(R.string.widget_plan_time, "Plan %s", clockTime(departure.planned)) else null,
            departure.notices.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString(" · ").ifBlank { null }
        val prefix = resources.word(R.string.widget_line_dir, "Linie %s nach %s", departure.line, baseDestination)
        val spoken = listOfNotNull(prefix, formattedPlatform, spokenTime(resources, kind, time),
            leaveChip, departure.notices.firstOrNull()?.takeIf { info == InfoLevel.DETAILED && it.isNotBlank() })
        return WidgetRow(departure.line.ifBlank { "?" }, title, time, label, kind, detail,
            spoken.joinToString(", "), action, departure.observedAt)
    }

    private fun spokenTime(resources: Resources?, kind: TimeKind, time: String): String = when (kind) {
        TimeKind.CANCELLED -> resources.word(R.string.widget_say_cancel, "fällt aus, geplant %s", time)
        TimeKind.LIVE -> resources.word(R.string.widget_say_forecast, "Prognose %s", time)
        TimeKind.PROGNOSIS -> resources.word(R.string.widget_say_old, "ältere Prognose %s", time)
        TimeKind.SCHEDULE -> resources.word(R.string.widget_say_plan, "laut Fahrplan %s", time)
    }

    private fun nextBoardRender(snapshot: WidgetSnapshot, now: Instant): Instant? {
        val candidates = mutableListOf<Instant>()
        snapshot.fetchedAt?.let { candidates += it.plusSeconds(WidgetTiming.PROGNOSIS_SECONDS + 1) }
        snapshot.departures.forEach { departure ->
            val observed = departure.observedAt
            if (departure.liveEstimate(now) != null && observed != null) {
                candidates += observed.plusSeconds(WidgetTiming.LIVE_SECONDS + 1)
            }
            if (departure.estimated != null && observed != null)
                candidates += observed.plusSeconds(WidgetTiming.PROGNOSIS_SECONDS + 1)
            val reference = if (departure.cancelled) departure.planned else departure.estimated ?: departure.planned
            candidates += reference.plusSeconds(WidgetTiming.PAST_GRACE_SECONDS + 1)
            candidates += departure.planned.plusSeconds(WidgetTiming.PAST_GRACE_SECONDS + 1)
        }
        return earliest(candidates, now)
    }

    // --- Tracked ride ----------------------------------------------------------------------

    private fun activeRide(config: WidgetConfig, snapshot: WidgetSnapshot, input: ActiveRideInput,
                           now: Instant, loading: Boolean, resources: Resources?): WidgetModel {
        val stored = input.ride
        val openRide = WidgetAction.Open(WidgetKind.ACTIVE, null, config.action)
        if (stored == null) {
            return WidgetModel(
                title = resources.word(R.string.widget_active, "Aktuelle Fahrt"), status = if (loading) WidgetStatus.LOADING else WidgetStatus.EMPTY,
                statusLine = resources.word(R.string.widget_idle, "Keine Fahrt aktiv"), message = resources.word(R.string.widget_pick_trip, "Fahrt in der App wählen"), open = openRide)
        }
        // A display refresh is only used for the same trip and only while it is newer and VRR is allowed.
        val ride = if (!input.vrrEnabled) stored.forVrrSetting(false)
        else snapshot.ride?.takeIf { it.fetchedAt.isAfter(stored.fetchedAt) }
            ?.let { mergeDisplayRide(stored, it) } ?: stored
        val vrrAllowed = input.vrrEnabled || ride.demo
        val fresh = vrrAllowed && !input.refreshFailed && age(ride.fetchedAt, now) in -30..WidgetTiming.LIVE_SECONDS
        val recent = vrrAllowed && age(ride.fetchedAt, now) in -30..WidgetTiming.PROGNOSIS_SECONDS
        val rows = mutableListOf<WidgetRow>()
        val badge = ride.departure.line.ifBlank { "?" }
        val cancelled = vrrAllowed && (ride.departure.cancelled || ride.stops.getOrNull(ride.boardingIndex)?.cancelled == true)
        val ended = ride.complete(now)

        if (!ride.boarded) {
            val boardingStop = ride.stops.getOrNull(ride.boardingIndex)
            val planned = boardingStop?.departure ?: boardingStop?.arrival ?: ride.departure.planned
            val boarding = ride.boardingTime()
            val live = if (fresh && !ride.demo && !cancelled) ride.liveBoardingTime(now) else null
            val sourceAt = boarding.observedAt ?: ride.fetchedAt
            val prognosis = if (vrrAllowed) {
                boarding.at.takeIf { boarding.live && boarding.observedAt != null && !cancelled &&
                    age(sourceAt, now) in -30..WidgetTiming.PROGNOSIS_SECONDS }
            } else null
            val name = shortName(boardingStop?.name ?: ride.departure.stopName)
            rows += timedRow(resources, badge, resources.word(R.string.widget_board_here, "Einstieg %s", name), planned, live?.at, prognosis, cancelled, now,
                detail = if (config.info == InfoLevel.DETAILED) resources.word(R.string.direction_name, "Richtung %s", shortName(ride.departure.destination)) else null,
                spokenPrefix = resources.word(R.string.widget_board_line, "Linie %s, Einstieg %s", ride.departure.line, name), action = openRide, sourceAt = sourceAt)
            val target = ride.displayTarget()
            rows += stopRow(resources, null, resources.word(R.string.widget_goal, "Ziel %s", shortName(target.name)), target, fresh && !ride.demo, recent, now, openRide, sourceAt = ride.fetchedAt)
        } else {
            val target = ride.displayTarget()
            rows += stopRow(resources, badge, resources.word(R.string.widget_goal, "Ziel %s", shortName(target.name)), target, fresh && !ride.demo, recent, now, openRide,
                cancelled = cancelled || target.cancelled,
                detail = if (config.info == InfoLevel.DETAILED) resources.word(R.string.direction_name, "Richtung %s", shortName(ride.departure.destination)) else null, sourceAt = ride.fetchedAt)
            ride.nextStopToTarget(now)?.takeIf { stopKey(it.id) != stopKey(target.id) }?.let { next ->
                rows += stopRow(resources, null, resources.word(R.string.widget_next, "Nächster Halt %s", shortName(next.name)), next, fresh && !ride.demo, recent, now, openRide,
                    cancelled = cancelled || next.cancelled, sourceAt = ride.fetchedAt)
            }
        }
        ride.departure.notices.firstOrNull()?.trim()?.takeIf { it.isNotBlank() && config.info == InfoLevel.DETAILED }?.let {
            rows += WidgetRow(null, it, "", "", TimeKind.SCHEDULE, null, it, openRide)
        }

        val status = when {
            loading -> WidgetStatus.LOADING
            ride.demo -> WidgetStatus.READY
            !input.vrrEnabled -> WidgetStatus.ERROR
            input.refreshFailed -> WidgetStatus.ERROR
            snapshot.failure == FetchFailure.OFFLINE && !recent -> WidgetStatus.OFFLINE
            snapshot.failure == FetchFailure.SOURCE && !recent -> WidgetStatus.ERROR
            !recent -> WidgetStatus.STALE
            else -> WidgetStatus.READY
        }
        val label = when {
            ride.demo -> "Demo"
            status == WidgetStatus.LOADING -> resources.word(R.string.widget_loading, "Aktualisiere …")
            !input.vrrEnabled -> resources.word(R.string.widget_disabled_schedule, "VRR deaktiviert · Fahrplan")
            cancelled -> resources.word(R.string.widget_trip_cancel, "Fahrt fällt aus")
            ended -> resources.word(R.string.widget_trip_done, "Fahrt beendet")
            status == WidgetStatus.ERROR -> resources.word(R.string.widget_failed, "Aktualisierung fehlgeschlagen")
            status == WidgetStatus.OFFLINE -> resources.word(R.string.widget_offline, "Keine Verbindung")
            status == WidgetStatus.STALE -> resources.word(R.string.widget_stale, "Veraltet")
            !input.tracking -> resources.word(R.string.widget_paused, "Verfolgung pausiert")
            else -> null
        }
        val candidates = mutableListOf(ride.fetchedAt.plusSeconds(WidgetTiming.PROGNOSIS_SECONDS + 1))
        rows.forEach { row ->
            val at = row.sourceAt ?: return@forEach
            if (row.timeKind == TimeKind.LIVE) {
                candidates += minOf(at, ride.fetchedAt).plusSeconds(WidgetTiming.LIVE_SECONDS + 1)
            }
            if (row.timeKind == TimeKind.LIVE || row.timeKind == TimeKind.PROGNOSIS) {
                candidates += at.plusSeconds(WidgetTiming.PROGNOSIS_SECONDS + 1)
            }
        }
        return WidgetModel(
            title = resources.word(R.string.widget_active, "Aktuelle Fahrt"), status = status, statusLine = joinStatus(label, ride.fetchedAt, now, resources),
            rows = rows, open = openRide,
            mapAction = if (ride.demo || ended) null else WidgetAction.Open(WidgetKind.ACTIVE, null, "map"),
            nextRenderAt = earliest(candidates, now))
    }

    private fun stopRow(resources: Resources?, badge: String?, title: String, stop: RideStop, live: Boolean, recent: Boolean, now: Instant,
                        action: WidgetAction, cancelled: Boolean = stop.cancelled, detail: String? = null, sourceAt: Instant? = null): WidgetRow {
        val estimate = stop.estimated?.takeIf { !cancelled }
        return timedRow(resources, badge, title, stop.planned, estimate?.takeIf { live }, estimate?.takeIf { recent },
            cancelled, now, detail, title, action, sourceAt)
    }

    private fun timedRow(resources: Resources?, badge: String?, title: String, planned: Instant?, live: Instant?, prognosis: Instant?,
                         cancelled: Boolean, now: Instant, detail: String?, spokenPrefix: String,
                         action: WidgetAction, sourceAt: Instant? = null): WidgetRow {
        val time: String
        val label: String
        val kind: TimeKind
        when {
            cancelled -> { time = clockTime(planned); label = resources.word(R.string.widget_cancelled, "Ausfall"); kind = TimeKind.CANCELLED }
            live != null -> { time = clockTime(live); label = resources.word(R.string.widget_prediction, "Prognose"); kind = TimeKind.LIVE }
            prognosis != null -> { time = clockTime(prognosis); label = resources.word(R.string.widget_old_prediction, "Ältere Prognose"); kind = TimeKind.PROGNOSIS }
            else -> { time = clockTime(planned); label = resources.word(R.string.widget_schedule, "Plan"); kind = TimeKind.SCHEDULE }
        }
        val spoken = spokenTime(resources, kind, time)
        return WidgetRow(badge, title, time, label, kind, detail, "$spokenPrefix, $spoken", action, sourceAt)
    }

    // --- Helpers ---------------------------------------------------------------------------

    private fun age(at: Instant, now: Instant): Long = now.epochSecond - at.epochSecond

    internal fun dataStand(fetchedAt: Instant, now: Instant, resources: Resources? = null): String {
        val day = fetchedAt.atZone(zone).toLocalDate()
        val time = if (day == now.atZone(zone).toLocalDate()) clockTime(fetchedAt)
            else fetchedAt.atZone(zone).format(DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
        return resources.word(R.string.widget_last_update, "Stand %s", time)
    }

    private fun joinStatus(label: String?, fetchedAt: Instant?, now: Instant, resources: Resources?): String? =
        listOfNotNull(label, fetchedAt?.let { dataStand(it, now, resources) }).joinToString(" · ").ifBlank { null }

    private fun earliest(candidates: List<Instant>, now: Instant): Instant? =
        candidates.filter { it.isAfter(now) }.minOrNull()
            ?.let { maxOf(it, now.plusSeconds(WidgetTiming.MIN_RENDER_DELAY_SECONDS)) }
}

/** Accepts a fresh trip lookup for display only if it describes the same stop sequence. */
internal fun mergeDisplayRide(tracked: Ride, fetched: Ride): Ride? {
    if (tracked.demo || fetched.departure.key != tracked.departure.key) return null
    if (fetched.stops.map { stopKey(it.id) } != tracked.stops.map { stopKey(it.id) }) return null
    return tracked.copy(departure = fetched.departure, stops = fetched.stops, fetchedAt = fetched.fetchedAt)
}

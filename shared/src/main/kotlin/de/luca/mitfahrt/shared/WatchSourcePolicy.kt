package de.luca.mitfahrt.shared

import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources

/** Missing opt-in information is supported for a legacy phone until an explicit opt-out arrives. */
fun watchVrrAllowed(settings: Map<String, String>): Boolean =
    settings[TransitSources.SETTING_VRR_ENABLED]?.toBooleanStrictOrNull()
        ?: !settings.containsKey(TransitSources.SETTING_VRR_ENABLED)

private val remoteRideFields = setOf("ride_stop_id", "ride_line_id", "ride_trip_code", "ride_planned", "missed_prompt")

private val localSchedules = setOf(
    TransitSources.LOCAL_OFFLINE_TIMETABLE_ID, TransitSources.LOCAL_GTFS_IMPORT_ID,
    TransitSources.LOCAL_GTFS_KOELN_ID, TransitSources.LOCAL_GTFS_DUESSELDORF_ID
)

val WatchRide.independentSchedule: Boolean get() = demo || sourceId in localSchedules

/** Keep the user's selected journey and any independently sourced schedule, never a cached EFA time. */
private fun WatchRide.withoutVrr(): WatchRide {
    if (!active) return WatchRide(sentAt)
    if (demo) return this
    if (sourceId in localSchedules) return copy(
        boardingAt = null, terminalAt = plannedTerminalAt, liveObservedAt = null, delay = "",
        cancelled = false, timeState = ResolvedTimeState.SCHEDULE_ONLY.name
    )
    return WatchRide(sentAt, active, running, line = line, destination = destination, nextStop = nextStop,
        boarded = boarded, timeState = ResolvedTimeState.NO_LIVE_TIME.name)
}

/** The companion is the only channel carrying permission and journey together. Apply at both ends. */
fun WatchLibrary.restrictSources(): WatchLibrary {
    if (watchVrrAllowed(settings)) return this
    val safeRide = ride?.withoutVrr()
    val hasSchedule = safeRide?.independentSchedule == true
    val withoutRemote = settings.filterKeys { key ->
        !key.startsWith("handoff_") && !key.startsWith("alt_bus_") && !key.startsWith("quick_route_") &&
            key !in remoteRideFields &&
            (hasSchedule || !key.startsWith("leave_") && key != "hub_platform")
    }
    val local = departures.filter { !it.live && !it.cancelled &&
        (it.id.startsWith("offline:") || it.id.startsWith("gtfs:")) }
    return copy(settings = withoutRemote, ride = safeRide, tile = null, departures = local,
        localChoices = local.isNotEmpty(), choicesAt = choicesAt.takeIf { local.isNotEmpty() })
}

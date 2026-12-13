package de.luca.mitfahrt.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.*

data class GeoPoint(val lat: Double, val lon: Double) {
    fun distanceTo(other: GeoPoint): Double {
        val dLat = Math.toRadians(other.lat - lat)
        val dLon = Math.toRadians(other.lon - lon)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat)) *
            cos(Math.toRadians(other.lat)) * sin(dLon / 2).pow(2)
        return 6_371_000 * 2 * atan2(sqrt(a), sqrt((1 - a).coerceAtLeast(0.0)))
    }
}

data class Stop(val id: String, val name: String, val point: GeoPoint? = null, val distance: Int? = null)

data class Departure(
    val lineId: String, val line: String, val destination: String,
    val stopId: String, val stopName: String, val tripCode: String,
    val planned: Instant, val estimated: Instant?, val platform: String,
    val cancelled: Boolean = false, val notices: List<String> = emptyList(),
    val observedAt: Instant? = null,
    /** Operator code; empty for departures from the NEW departure board (always NEW). */
    val operator: String = "",
    /** True only when the source explicitly requires booking/call before boarding (Rufbus/AST). */
    val bookingRequired: Boolean = false,
    /** Explicit feed pickup semantics; never inferred from the stop name. */
    val pickupMode: de.luca.mitfahrt.shared.transit.PickupMode =
        de.luca.mitfahrt.shared.transit.PickupMode.REGULAR,
    /** Distinct platforms known for this stop/parent station (0 = unknown). */
    val platformCount: Int = 0
) {
    val key: String get() = "$lineId/$tripCode/$planned"
    /** NEW live positions, vehicle detection and the NEW map only apply to NEW trips. */
    val newOperated: Boolean get() = lineId.startsWith("new:") || operator.isBlank() || operator.equals("NEW", true)
    val effective: Instant get() = estimated ?: planned
    val delayMinutes: Int get() = ((effective.epochSecond - planned.epochSecond) / 60).toInt()
}

/** Only these identifiers describe imported schedules, never an address for an EFA request. */
internal val Departure.localSchedule: Boolean
    get() = lineId.startsWith("offline:") || lineId.startsWith("gtfs:")

/** A scheduled departure or an undated old prediction is not a live countdown. */
fun Departure.liveEstimate(now: Instant): Instant? = estimated?.takeIf {
    !cancelled && observedAt?.let { at -> now.epochSecond - at.epochSecond in -30..120 } == true
}

data class RideStop(
    val id: String, val name: String, val point: GeoPoint?,
    val arrival: Instant?, val departure: Instant?,
    val estimatedArrival: Instant? = null, val estimatedDeparture: Instant? = null,
    val cancelled: Boolean = false
) {
    val planned: Instant? get() = arrival ?: departure
    val estimated: Instant? get() = estimatedArrival ?: estimatedDeparture
    fun effective(offsetSeconds: Long = 0): Instant? = estimated ?: planned?.plusSeconds(offsetSeconds)
}

data class Ride(
    val departure: Departure, val stops: List<RideStop>, val boardingIndex: Int,
    val fetchedAt: Instant, val demo: Boolean = false, val gpsPassedIndex: Int = -1,
    val boarded: Boolean = true, val trackingStartedAt: Instant? = null,
    val targetStopId: String? = null, val targetStopIndex: Int? = null,
    /** When and how boarding was set: "manual" by the user, "auto" by the local detection. */
    val boardedAt: Instant? = null, val boardedBy: String? = null
) {
    val offsetSeconds: Long get() = departure.estimated?.let { it.epochSecond - departure.planned.epochSecond } ?: 0
    // A departure delay is only an extrapolation for later stops, never a live ETA.
    fun nextIndex(now: Instant): Int = stops.indices.firstOrNull {
        it >= boardingIndex && it > gpsPassedIndex && !stops[it].cancelled &&
            (stops[it].effective(offsetSeconds)?.isBefore(now.minusSeconds(15)) != true)
    } ?: stops.size
    fun nextStop(now: Instant): RideStop? = stops.getOrNull(nextIndex(now))
    val terminal: RideStop get() = stops.last()
    fun remainingMinutes(now: Instant): Int? = terminal.effective(offsetSeconds)?.let { minutesUntil(it, now) }
    fun isStale(now: Instant): Boolean {
        if (now.epochSecond - fetchedAt.epochSecond !in -30..120) return true
        if (!boarded) return boardingTime().let { it.live && !it.isFresh(now) }
        if (displayTarget().estimated == null && offsetSeconds != 0L)
            return departure.observedAt?.let { now.epochSecond - it.epochSecond !in -30..120 } != false
        return false
    }
    fun complete(now: Instant): Boolean = terminal.effective(offsetSeconds)?.let { now.isAfter(it.plusSeconds(120)) } ?: false
    fun progress(now: Instant): Float {
        val begin = stops.getOrNull(boardingIndex)?.effective(offsetSeconds) ?: return 0f
        val end = terminal.effective(offsetSeconds) ?: return 0f
        return ((now.epochSecond - begin.epochSecond).toFloat() /
            (end.epochSecond - begin.epochSecond).coerceAtLeast(1)).coerceIn(0f, 1f)
    }
}

/**
 * Only the display copy loses outdated predictions. Keep the original timestamps on
 * the stored ride for reports and for explaining the fallback in the time dialog.
 */
internal fun Ride.forProgressDisplay(now: Instant, liveAllowed: Boolean): Ride {
    if (demo) return this
    val current = liveAllowed && !departure.localSchedule && !departure.cancelled &&
        now.epochSecond - fetchedAt.epochSecond in -30..120
    val monitor = if (current) departure.liveEstimate(now) else null
    val timeline = if (current || stops.none { it.estimated != null }) stops else
        stops.map { it.copy(estimatedArrival = null, estimatedDeparture = null) }
    if (monitor == departure.estimated && timeline === stops) return this
    return copy(departure = departure.copy(estimated = monitor), stops = timeline)
}

/** Marks the ride as boarded once; a later call keeps the first time and origin. */
fun Ride.board(by: String, now: Instant): Ride =
    if (boarded) this else copy(boarded = true, boardedAt = now, boardedBy = by)

/** Manual correction "doch nicht im Bus": back to waiting. */
fun Ride.unboard(): Ride = copy(boarded = false, boardedAt = null, boardedBy = null, gpsPassedIndex = -1)

data class BoardingTime(val at: Instant, val isArrival: Boolean, val live: Boolean, val observedAt: Instant? = null) {
    fun isFresh(now: Instant): Boolean = !live || observedAt?.let { now.epochSecond - it.epochSecond in -30..120 } == true
}

fun Ride.boardingTime(): BoardingTime {
    val stop = stops.getOrNull(boardingIndex)
    return when {
        stop?.estimatedArrival != null -> BoardingTime(stop.estimatedArrival, true, true, fetchedAt)
        stop?.estimatedDeparture != null -> BoardingTime(stop.estimatedDeparture, false, true, fetchedAt)
        departure.estimated != null -> BoardingTime(departure.estimated, false, true, departure.observedAt)
        stop?.arrival != null -> BoardingTime(stop.arrival, true, false)
        else -> BoardingTime(stop?.departure ?: departure.planned, false, false)
    }
}

/** A fetched timetable or a vehicle coordinate is not a live boarding forecast. */
fun Ride.liveBoardingTime(now: Instant): BoardingTime? {
    if (demo || departure.cancelled || now.epochSecond - fetchedAt.epochSecond !in -30..120) return null
    if (stops.getOrNull(boardingIndex)?.cancelled != false) return null
    // Keep the source timestamp selected by boardingTime; a new trip fetch must not
    // turn an old departure-monitor prediction into a fresh live time.
    return boardingTime().takeIf { it.live && it.isFresh(now) }
}

fun countdownUntil(at: Instant, now: Instant): String {
    val seconds = (at.epochSecond - now.epochSecond).coerceAtLeast(0)
    return "%d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)
}

/**
 * Whole minutes as on a stop display: "jetzt" below one minute, otherwise "6 Min". Rounded down,
 * so the app never promises more time than there is.
 */
internal fun wholeMinutesUntil(at: Instant, now: Instant): Long =
    (at.epochSecond - now.epochSecond).coerceAtLeast(0) / 60

fun minutesLabel(at: Instant, now: Instant): String {
    val minutes = wholeMinutesUntil(at, now)
    return if (minutes < 1) "jetzt" else "$minutes Min"
}

enum class WifiSignal { NONE, NEARBY, CONNECTED, UNAVAILABLE }

fun isNewHotspot(ssid: String): Boolean = ssid.trim().trim('"').matches(Regex("NEW[- _]Hotspot", RegexOption.IGNORE_CASE))
fun minutesUntil(instant: Instant, now: Instant = Instant.now()): Int =
    ceil((instant.epochSecond - now.epochSecond) / 60.0).toInt().coerceAtLeast(0)
fun clockTime(instant: Instant?): String = instant?.atZone(ZoneId.of("Europe/Berlin"))
    ?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "–"
fun shortName(name: String): String = name.replace(Regex("^(Mönchengladbach[, ]+|Mönchengl\\.?[, ]+|MG )"), "")

/** Local simulation with relative timing and translated roles, independent of any operator. */
internal fun simulatedRide(labels: android.content.res.Resources, now: Instant = Instant.now()): Ride {
    val intervalMinutes = intArrayOf(-2, 2, 3, 5, 7, 9, 12)
    val stops = intervalMinutes.mapIndexed { index, minutes ->
        val at = now.plusSeconds(minutes * 60L)
        val label = when (index) {
            0 -> labels.getString(de.luca.mitfahrt.R.string.simulation_start)
            intervalMinutes.lastIndex -> labels.getString(de.luca.mitfahrt.R.string.preview_dest_name)
            else -> labels.getString(de.luca.mitfahrt.R.string.simulation_step, index, intervalMinutes.size - 2)
        }
        RideStop("demo:$index", label, null, at, at)
    }
    val start = stops.first()
    val departure = Departure("demo", labels.getString(de.luca.mitfahrt.R.string.simulation_badge),
        stops.last().name, start.id, start.name, "demo", requireNotNull(start.departure), null, "",
        operator = "demo")
    return Ride(departure, stops, boardingIndex = 0, fetchedAt = now, demo = true)
}

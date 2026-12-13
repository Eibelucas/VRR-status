package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.WatchDeparture
import de.luca.mitfahrt.shared.restrictSources
import de.luca.mitfahrt.shared.watchVrrAllowed
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourceDisabledException
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class WatchDataState { LIVE, OFFLINE, EXPIRED }

/** How usable the last phone snapshot still is when the phone does not answer. */
object WatchFreshness {
    /** A stored snapshot is shown for this long, clearly as an old state, then hidden. */
    const val USABLE_MINUTES = 30L

    fun usableUntil(ride: WatchRide): Instant {
        val maxAge = ride.sentAt.plusSeconds(USABLE_MINUTES * 60)
        val target = ride.liveTargetAt() ?: ride.plannedTargetAt()
        return minOf(maxAge, target?.plusSeconds(15 * 60) ?: maxAge)
    }

    fun state(ride: WatchRide, now: Instant): WatchDataState = when {
        now < ride.sentAt.minusSeconds(60) || now >= usableUntil(ride) -> WatchDataState.EXPIRED
        !ride.stale(now) -> WatchDataState.LIVE
        else -> WatchDataState.OFFLINE
    }

    fun label(res: android.content.res.Resources, ride: WatchRide, now: Instant): String = when (state(ride, now)) {
        WatchDataState.LIVE -> ""
        WatchDataState.OFFLINE -> res.getString(R.string.watch_offline, clock(ride.fetchedAt ?: ride.sentAt))
        WatchDataState.EXPIRED -> res.getString(R.string.source_expired)
    }

    fun clock(at: Instant): String = at.atZone(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("HH:mm"))
}

/** The tracked departure's identity, sent by the phone in the companion settings. */
data class DepartureIdentity(val stopId: String, val lineId: String, val tripCode: String, val planned: Instant) {
    companion object {
        fun from(settings: Map<String, String>): DepartureIdentity? {
            if (!watchVrrAllowed(settings)) return null
            val stop = settings["ride_stop_id"].orEmpty(); val line = settings["ride_line_id"].orEmpty()
            val trip = settings["ride_trip_code"].orEmpty()
            val planned = settings["ride_planned"]?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
            if (line.startsWith("gtfs:") || line.startsWith("offline:")) return null
            if (stop.isBlank() || line.isBlank() || trip.isBlank() || stop.length > 64 || line.length > 64 || trip.length > 32) return null
            return DepartureIdentity(stop, line, trip, planned)
        }
    }
}

data class DirectDeparture(val at: Instant, val live: Boolean, val cancelled: Boolean, val fetchedAt: Instant)

/**
 * One explicit VRR request from the watch's own connection for exactly the tracked departure.
 * Only an event with the same line, trip and planned time is used; anything else is no result.
 */
object DirectVrr {
    fun isAllowed(settings: Map<String, String>): Boolean = watchVrrAllowed(settings)

    private fun station(id: String): String =
        if (id.startsWith("de:")) id.split(':').take(3).joinToString(":") else id

    private fun statuses(event: JSONObject): Set<String> {
        val array = event.optJSONArray("realtimeStatus")
        val values = if (array == null) listOf(event.optString("realtimeStatus"))
            else (0 until array.length()).map { array.optString(it) }
        return values.map { it.trim().uppercase(Locale.ROOT) }.toSet()
    }

    private val cancellation = setOf("CANCELLED", "CANCELED", "DELETED", "NOT_SERVICED")
    private val noPickup = setOf("NO_PICKUP", "NO_BOARDING", "DISEMBARK_ONLY", "ALIGHTING_ONLY", "NOT_BOARDABLE")

    private fun pickupForbidden(event: JSONObject, transport: JSONObject): Boolean {
        val location = event.optJSONObject("location")
        return statuses(event).any { it in noPickup } || listOfNotNull(event, event.optJSONObject("properties"),
            location, location?.optJSONObject("properties"), transport, transport.optJSONObject("properties")).any { scope ->
            listOf("noPickup", "isNoPickup", "noBoarding", "disembarkOnly", "alightingOnly", "pickupForbidden").any {
                scope.optBoolean(it)
            } || listOf("pickupType", "pickupMode", "boardingType", "pickup_type").any {
                val value = scope.optString(it).trim().uppercase(Locale.ROOT)
                value == "1" || value in noPickup
            }
        }
    }

    fun parse(root: JSONObject, identity: DepartureIdentity, fetchedAt: Instant): DirectDeparture? {
        val events = root.optJSONArray("stopEvents") ?: return null
        val matches = (0 until events.length()).mapNotNull { events.optJSONObject(it) }.filter { event ->
            val transport = event.optJSONObject("transportation") ?: return@filter false
            val stop = event.optJSONObject("location")?.optString("id").orEmpty()
            if (stop.isNotBlank() && station(stop) != station(identity.stopId)) return@filter false
            if (pickupForbidden(event, transport)) return@filter false
            transport.optString("id") == identity.lineId &&
                transport.optJSONObject("properties")?.optString("tripCode") == identity.tripCode &&
                runCatching { Instant.parse(event.optString("departureTimePlanned")) }.getOrNull() == identity.planned
        }
        val event = matches.singleOrNull() ?: return null
        val estimated = event.optString("departureTimeEstimated").takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val cancelled = event.optBoolean("isCancelled") || statuses(event).any { it in cancellation }
        return DirectDeparture(estimated?.takeUnless { cancelled } ?: identity.planned, estimated != null && !cancelled, cancelled, fetchedAt)
    }

    suspend fun fetch(
        identity: DepartureIdentity,
        vrrEnabled: Boolean = true,
        isEnabled: () -> Boolean = { vrrEnabled },
        transport: suspend (String) -> String? = { url -> defaultDirectVrrFetch(url, isEnabled) }
    ): DirectDeparture? {
        if (!vrrEnabled || !isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID, "VRR ist deaktiviert.")
        if (identity.lineId.startsWith("offline:") || identity.lineId.startsWith("gtfs:")) return null
        val start = identity.planned.minusSeconds(120).atZone(ZoneId.of("Europe/Berlin"))
        val params = mapOf("outputFormat" to "rapidJSON", "language" to "de", "type_dm" to "stop", "name_dm" to identity.stopId,
            "mode" to "direct", "limit" to "40", "useRealtime" to "1",
            "itdDate" to start.toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE),
            "itdTime" to start.format(DateTimeFormatter.ofPattern("HHmm", Locale.ROOT)))
        val query = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        if (!isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID)
        val body = transport("https://openservice.vrr.de/static03/XML_DM_REQUEST?$query")
        if (!vrrEnabled || !isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID, "VRR ist deaktiviert.")
        if (body == null) return null
        return parse(JSONObject(body), identity, Instant.now())
    }

    private suspend fun defaultDirectVrrFetch(url: String, isEnabled: () -> Boolean): String? = withContext(Dispatchers.IO) {
        if (!isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID)
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000; connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (!isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID)
            if (connection.responseCode != 200) return@withContext null
            connection.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder(); val buffer = CharArray(8192)
                while (true) { val n = reader.read(buffer); if (n < 0) break; text.append(buffer, 0, n); require(text.length <= 1_500_000) }
                text.toString()
            }
        } finally { connection.disconnect() }
    }
}

internal fun WatchLibrary.canStart(choice: WatchDeparture, journey: String, context: String, now: Instant): Boolean =
    watchVrrAllowed(settings) && !localChoices && choicesFresh(now) && context.isNotBlank() && selected == context &&
        journey == settings["journey_key"].orEmpty() && !choice.cancelled && choice in departures &&
        !choice.id.startsWith("offline:") && !choice.id.startsWith("gtfs:") &&
        choice.at?.let { !it.isBefore(now.minusSeconds(30)) } == true

/** A route change started on the watch is shown as done only when the phone reports the new journey. */
object WatchStartFlow {
    enum class Result { WAITING, DONE, FAILED }

    fun resolve(previousJourney: String, currentJourney: String, feedbackArrived: Boolean): Result = when {
        currentJourney.isNotEmpty() && currentJourney != previousJourney -> Result.DONE
        feedbackArrived -> Result.FAILED
        else -> Result.WAITING
    }

    /**
     * The phone answers "Fahrt wird verfolgt" before the updated library (with the new
     * journey key) reaches the watch. That acknowledgement must wait for the journey
     * update instead of failing the start prematurely.
     */
    fun resolve(previousJourney: String, currentJourney: String, feedbackArrived: Boolean, feedbackMessage: String?): Result = when {
        currentJourney.isNotEmpty() && currentJourney != previousJourney -> Result.DONE
        feedbackArrived && feedbackMessage == "Fahrt wird verfolgt" -> Result.WAITING
        feedbackArrived -> Result.FAILED
        else -> Result.WAITING
    }
}

/** What a complication shows: the tracked ride first, otherwise the departure chosen for the tile. */
data class ComplicationFace(val title: String, val value: String, val description: String,
    val countdownTo: Instant?, val validUntil: Instant?, val longValue: String? = null) {
    companion object {
        fun of(res: android.content.res.Resources, ride: WatchRide?, tile: de.luca.mitfahrt.shared.WatchTile?,
            now: Instant): ComplicationFace {
            val current = ride?.takeIf { it.active }
            if (current != null) {
                val state = WatchFreshness.state(current, now)
                val resolved = current.resolvedTimeState()
                val liveTarget = current.liveTargetAt()?.takeIf {
                    resolved == null || resolved == ResolvedTimeState.LIVE || resolved == ResolvedTimeState.DEMO
                }
                val planned = current.plannedTargetAt()
                val title = current.line.take(7).ifBlank { res.getString(R.string.map_bus) }
                val end = WatchFreshness.usableUntil(current)
                val liveEnd = current.freshnessAnchor().plusSeconds(120)
                val unavailable = ComplicationFace(title, "–", res.getString(R.string.face_no_time), null, null)
                return when {
                    state == WatchDataState.EXPIRED -> unavailable
                    current.cancelled -> ComplicationFace(title, res.getString(R.string.status_cancelled),
                        res.getString(R.string.face_line_cancel, current.line), null, end)
                    state == WatchDataState.LIVE && liveTarget != null && liveEnd > now -> {
                        val clock = WatchFreshness.clock(liveTarget)
                        val event = res.getString(if (current.boarded) R.string.preview_arrival else R.string.face_departure)
                        ComplicationFace(title, clock, res.getString(R.string.face_line_live, current.line, event, clock),
                            liveTarget, minOf(end, liveEnd), "${current.line} · $clock")
                    }
                    planned != null -> {
                        val clock = WatchFreshness.clock(planned)
                        val note = res.getString(if (state == WatchDataState.OFFLINE) R.string.data_old else R.string.face_no_live)
                        ComplicationFace(title, clock, res.getString(R.string.face_schedule_detail, current.line, clock, note),
                            null, end, current.line + " · " + res.getString(R.string.face_schedule, clock))
                    }
                    state == WatchDataState.OFFLINE && current.fetchedAt != null -> {
                        val stamp = WatchFreshness.clock(current.fetchedAt ?: current.sentAt)
                        ComplicationFace(res.getString(R.string.face_title_stale), stamp,
                            res.getString(R.string.face_last_updated, stamp), null, end)
                    }
                    else -> unavailable
                }
            }
            val chosen = tile?.takeIf { it.fetchedAt <= now.plusSeconds(30) && it.fetchedAt.plusSeconds(120) > now }
            val at = chosen?.at?.takeIf { it.isAfter(now) }
            if (chosen != null && at != null) {
                val clock = WatchFreshness.clock(at)
                val source = res.getString(if (chosen.live) R.string.nav_live else R.string.face_planned)
                return ComplicationFace(chosen.line.take(7).ifBlank { res.getString(R.string.map_bus) }, clock,
                    "${chosen.title} · ${chosen.line} $source $clock", at.takeIf { chosen.live },
                    minOf(at, chosen.fetchedAt.plusSeconds(120)), "${chosen.line} · $clock")
            }
            return ComplicationFace(res.getString(R.string.app_name), "–", res.getString(R.string.face_no_ride), null, null)
        }
    }
}

/**
 * Selects the authoritative [WatchRide] between the direct ride channel (`/mitfahrt/ride/v2` or `/v1`)
 * and the optional companion library copy. On ties, use the direct v2 metadata together with the
 * estimate from the optional channel: both were generated from the same captured phone state.
 */
internal fun selectActiveWatchRide(ride: WatchRide?, library: WatchLibrary): WatchRide? {
    if (!watchVrrAllowed(library.settings)) return library.restrictSources().ride
    val libRide = if (library.sentAt != Instant.EPOCH) library.ride else null
    if (libRide == null) return ride
    if (ride == null) return libRide
    return when {
        ride.sentAt.isAfter(libRide.sentAt) -> ride
        libRide.sentAt.isAfter(ride.sentAt) -> libRide
        ride.active != libRide.active || ride.line != libRide.line || ride.destination != libRide.destination ||
            ride.boarded != libRide.boarded || ride.nextStop != libRide.nextStop -> libRide
        ride.hasV2Metadata() -> ride.copy(positionEstimate = libRide.positionEstimate)
        else -> libRide
    }
}

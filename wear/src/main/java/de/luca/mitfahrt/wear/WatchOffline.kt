package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchLibrary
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
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class WatchDataState { LIVE, OFFLINE, EXPIRED }

/** How usable the last phone snapshot still is when the phone does not answer. */
object WatchFreshness {
    /** A stored snapshot is shown for this long, clearly as an old state, then hidden. */
    const val USABLE_MINUTES = 30L

    fun state(ride: WatchRide, now: Instant): WatchDataState {
        if (!ride.stale(now)) return WatchDataState.LIVE
        val age = Duration.between(ride.sentAt, now).toMinutes()
        val referenceTarget = ride.liveTargetAt() ?: ride.plannedTargetAt()
        val over = referenceTarget?.let { now.isAfter(it.plusSeconds(15 * 60)) } == true
        return if (age in 0..USABLE_MINUTES && !over) WatchDataState.OFFLINE else WatchDataState.EXPIRED
    }

    fun label(ride: WatchRide, now: Instant): String = when (state(ride, now)) {
        WatchDataState.LIVE -> ""
        WatchDataState.OFFLINE -> "Offline · Stand ${clock(ride.fetchedAt ?: ride.sentAt)}"
        WatchDataState.EXPIRED -> "Letzter Stand zu alt"
    }

    fun clock(at: Instant): String = at.atZone(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("HH:mm"))
}

/** The tracked departure's identity, sent by the phone in the companion settings. */
data class DepartureIdentity(val stopId: String, val lineId: String, val tripCode: String, val planned: Instant) {
    companion object {
        fun from(settings: Map<String, String>): DepartureIdentity? {
            val stop = settings["ride_stop_id"].orEmpty(); val line = settings["ride_line_id"].orEmpty()
            val trip = settings["ride_trip_code"].orEmpty()
            val planned = settings["ride_planned"]?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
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

    fun parse(root: JSONObject, identity: DepartureIdentity, fetchedAt: Instant): DirectDeparture? {
        val events = root.optJSONArray("stopEvents") ?: return null
        val matches = (0 until events.length()).mapNotNull { events.optJSONObject(it) }.filter { event ->
            val transport = event.optJSONObject("transportation") ?: return@filter false
            transport.optString("id") == identity.lineId &&
                transport.optJSONObject("properties")?.optString("tripCode") == identity.tripCode &&
                runCatching { Instant.parse(event.optString("departureTimePlanned")) }.getOrNull() == identity.planned
        }
        val event = matches.singleOrNull() ?: return null
        val estimated = event.optString("departureTimeEstimated").takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val status = event.optString("realtimeStatus") + event.optJSONArray("realtimeStatus")?.toString().orEmpty()
        val cancelled = event.optBoolean("isCancelled") || status.contains("CANCELLED") || status.contains("DELETED")
        return DirectDeparture(estimated ?: identity.planned, estimated != null, cancelled, fetchedAt)
    }

    suspend fun fetch(
        identity: DepartureIdentity,
        vrrEnabled: Boolean = true,
        isEnabled: () -> Boolean = { vrrEnabled },
        transport: suspend (String) -> String? = ::defaultDirectVrrFetch
    ): DirectDeparture? {
        if (!vrrEnabled || !isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID, "VRR ist deaktiviert.")
        val params = mapOf("outputFormat" to "rapidJSON", "language" to "de", "type_dm" to "stop", "name_dm" to identity.stopId,
            "mode" to "direct", "limit" to "40", "useRealtime" to "1",
            "itdDate" to identity.planned.atZone(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("yyyyMMdd")),
            "itdTime" to identity.planned.minusSeconds(120).atZone(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("HHmm")))
        val query = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val body = transport("https://openservice.vrr.de/static03/XML_DM_REQUEST?$query")
        if (!vrrEnabled || !isEnabled()) throw SourceDisabledException(TransitSources.VRR_EFA_ID, "VRR ist deaktiviert.")
        if (body == null) return null
        return parse(JSONObject(body), identity, Instant.now())
    }

    private suspend fun defaultDirectVrrFetch(url: String): String? = withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000; connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != 200) return@withContext null
            connection.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder(); val buffer = CharArray(8192)
                while (true) { val n = reader.read(buffer); if (n < 0) break; text.append(buffer, 0, n); require(text.length <= 1_500_000) }
                text.toString()
            }
        } finally { connection.disconnect() }
    }
}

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
        fun of(ride: WatchRide?, tile: de.luca.mitfahrt.shared.WatchTile?, now: Instant): ComplicationFace {
            val current = ride?.takeIf { it.active }
            if (current != null) {
                val state = WatchFreshness.state(current, now)
                val resolvedState = current.resolvedTimeState()
                val liveTarget = current.liveTargetAt()?.takeIf {
                    resolvedState == null || resolvedState == ResolvedTimeState.LIVE || resolvedState == ResolvedTimeState.DEMO
                }
                val plannedTarget = current.plannedTargetAt()
                val title = current.line.take(7).ifBlank { "Bus" }
                return when {
                    current.cancelled -> ComplicationFace(title, "Ausfall", "Linie ${current.line} fällt aus", null, null)
                    state == WatchDataState.EXPIRED ->
                        ComplicationFace(title, "–", "Mitfahrt · keine aktuelle Zeit", null, null)
                    state == WatchDataState.LIVE && liveTarget != null -> ComplicationFace(
                        title, WatchFreshness.clock(liveTarget),
                        "Linie ${current.line} · ${if (current.boarded) "Ankunft" else "Abfahrt"} ${WatchFreshness.clock(liveTarget)}",
                        liveTarget, current.freshnessAnchor().plusSeconds(120),
                        "${current.line} · ${WatchFreshness.clock(liveTarget)}"
                    )
                    plannedTarget != null -> {
                        val clock = WatchFreshness.clock(plannedTarget)
                        val note = if (state == WatchDataState.OFFLINE) "Stand veraltet" else "keine Live-Zeit"
                        ComplicationFace(
                            title, clock,
                            "Linie ${current.line} · Plan $clock · $note",
                            null, current.sentAt.plusSeconds(WatchFreshness.USABLE_MINUTES * 60),
                            "${current.line} · Plan $clock"
                        )
                    }
                    state == WatchDataState.OFFLINE -> ComplicationFace("Stand", WatchFreshness.clock(current.fetchedAt ?: current.sentAt),
                        "Offline · letzter Stand ${WatchFreshness.clock(current.fetchedAt ?: current.sentAt)}", null,
                        current.sentAt.plusSeconds(WatchFreshness.USABLE_MINUTES * 60))
                    else -> ComplicationFace(title, "–", "Mitfahrt · keine aktuelle Zeit", null, null)
                }
            }
            val chosen = tile?.takeIf { now.epochSecond - it.fetchedAt.epochSecond in -60..120 }
            val at = chosen?.at?.takeIf { it.isAfter(now) }
            if (chosen != null && at != null) return ComplicationFace(chosen.line.take(7).ifBlank { "Bus" }, WatchFreshness.clock(at),
                "${chosen.title} · ${chosen.line} ${if (chosen.live) "live" else "laut Fahrplan"} ${WatchFreshness.clock(at)}",
                at.takeIf { chosen.live }, chosen.fetchedAt.plusSeconds(120), "${chosen.line} · ${WatchFreshness.clock(at)}")
            return ComplicationFace("Mitfahrt", "–", "Mitfahrt · keine Fahrt", null, null)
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

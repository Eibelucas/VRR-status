package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.AdapterStopDeparture
import de.luca.mitfahrt.shared.transit.CancellationRecord
import de.luca.mitfahrt.shared.transit.CancellationScope
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.PickupMode
import de.luca.mitfahrt.shared.transit.PredictionKind
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.ScopedTripId
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.StopEventKind
import de.luca.mitfahrt.shared.transit.StopPrediction
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import de.luca.mitfahrt.shared.transit.SourceCapability
import java.util.Locale

/**
 * [TransitSourceAdapter] against the self-hosted Mitfahrt server (`server/`) JSON contract:
 * `GET /api/v1/stops?region=&q=&limit=` and `GET /api/v1/departures?region=&stop_id=&limit=`.
 *
 * Strict checks: the response `regionId` must equal the descriptor region, rows whose
 * `sourceId` is neither the descriptor id nor the region id (the server names its single
 * source after the region) are dropped, coordinates must be finite and in range, and all
 * reads are bounded with explicit timeouts. No credentials are ever sent or stored.
 */
class MitfahrtServerAdapter(
    override val descriptor: SourceDescriptor,
    private val baseUrl: String,
    private val transport: suspend (url: String) -> JSONObject = ::defaultServerTransport,
    private val clock: () -> Instant = Instant::now
) : TransitSourceAdapter {

    init {
        require(validServerUrl(baseUrl)) { "MitfahrtServerAdapter requires a valid baseUrl" }
        require(descriptor.regionId.isNotBlank()) { "descriptor.regionId must not be blank" }
    }

    private val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')

    /** Server currently names the per-region source after the region (`sourceId == regionId`). */
    private fun sourceMatches(serverSourceId: String?): Boolean =
        serverSourceId == null || serverSourceId.isBlank() ||
            serverSourceId == descriptor.id || serverSourceId == descriptor.regionId

    override suspend fun searchStops(query: String): List<TransitStop> {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return emptyList()
        val url = buildUrl(
            "/api/v1/stops",
            mapOf("region" to descriptor.regionId, "q" to cleaned, "limit" to "30")
        )
        val root = fetch(url)
        requireRegion(root)
        val stops = root.optJSONArray("stops")?.objects().orEmpty()
        return stops.mapNotNull { obj ->
            val stopId = obj.str("stopId").trim()
            val name = obj.str("name").trim()
            if (stopId.isBlank() || name.isBlank()) return@mapNotNull null
            if (!sourceMatches(obj.str("sourceId").ifBlank { null })) return@mapNotNull null
            val lat = obj.optDoubleOrNull("latitude")?.takeIf { it.isFinite() && it in -90.0..90.0 }
            val lon = obj.optDoubleOrNull("longitude")?.takeIf { it.isFinite() && it in -180.0..180.0 }
            val point = if (lat != null && lon != null && !(lat == 0.0 && lon == 0.0)) lat to lon else null
            TransitStop(
                regionId = descriptor.regionId,
                sourceId = descriptor.id,
                stopId = stopId,
                name = name,
                latitude = point?.first,
                longitude = point?.second
            )
        }.distinctBy { it.stopId }
    }

    override suspend fun stopDepartures(
        stopId: String,
        stopName: String,
        now: Instant
    ): List<AdapterStopDeparture> {
        val cleanStopId = stopId.trim()
        if (cleanStopId.isBlank()) return emptyList()
        val url = buildUrl(
            "/api/v1/departures",
            mapOf("region" to descriptor.regionId, "stop_id" to cleanStopId, "limit" to "50")
        )
        val root = fetch(url)
        requireRegion(root)
        require(root.str("stopId") == cleanStopId) { "Falsche Haltestelle in Serverantwort." }
        val fetchedAt = root.instant("fetchedAt") ?: root.instant("lastSuccessfulFetchAt") ?: clock()
        val evaluatedAt = root.instant("evaluatedAt") ?: now
        val rows = root.optJSONArray("departures")?.objects().orEmpty()
        return rows.mapNotNull { obj ->
            if (!sourceMatches(obj.str("sourceId").ifBlank { null })) return@mapNotNull null
            val tripId = obj.str("tripId").trim()
            val line = obj.str("line").trim().ifBlank { obj.str("lineId").trim() }
            if (tripId.isBlank() || line.isBlank()) return@mapNotNull null
            val planned = obj.instant("plannedAt") ?: return@mapNotNull null
            val observed = obj.instant("observedAt")
            val fresh = observed != null && now.epochSecond - observed.epochSecond in -30..120
            val live = obj.instant("liveAt")?.takeIf {
                fresh && obj.str("timeState") == "LIVE" && SourceCapability.PREDICTIONS in descriptor.capabilities
            }
            val platform = obj.str("platformLabel").takeIf(String::isNotBlank)
                ?: obj.str("platform").takeIf(String::isNotBlank)
            val pickupMode = parsePickupMode(obj.str("pickupMode"))
            if (pickupMode == PickupMode.NO_PICKUP) return@mapNotNull null
            val bookingRequired = obj.optBoolean("bookingRequired", false) || pickupMode.bookingRequired
            val effectivePickupMode = if (bookingRequired && pickupMode == PickupMode.REGULAR) {
                PickupMode.ON_DEMAND
            } else {
                pickupMode
            }
            val cancelled = fresh && obj.str("timeState") == "CANCELLED" &&
                SourceCapability.CANCELLATIONS in descriptor.capabilities && obj.optBoolean("cancelled", false)
            val provenance = DataProvenance(
                source = descriptor,
                observedAt = if (live != null || cancelled) observed ?: fetchedAt else fetchedAt,
                fetchedAt = fetchedAt
            )
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    lineId = obj.str("lineId").ifBlank { line },
                    tripId = tripId,
                    serviceDate = obj.str("serviceDate").takeIf { it.isNotBlank() }?.let { java.time.LocalDate.parse(it) }
                        ?: planned.atZone(OfflineBoards.zone).toLocalDate()
                ),
                line = line,
                destination = obj.str("destination").trim(),
                stopId = obj.str("stopId").ifBlank { cleanStopId },
                stopName = obj.str("stopName").ifBlank { stopName },
                platform = platform,
                schedule = ScheduledStopTime(
                    arrival = null,
                    departure = planned,
                    platform = platform,
                    provenance = provenance
                ),
                prediction = live?.let { liveAt ->
                    StopPrediction(
                        eventKind = StopEventKind.DEPARTURE,
                        predictedAt = liveAt,
                        platform = platform,
                        kind = PredictionKind.OPERATOR_FORECAST,
                        provenance = provenance
                    )
                },
                cancellation = if (cancelled) {
                    CancellationRecord(
                        scope = CancellationScope.TRIP_CANCELLED,
                        reason = null,
                        provenance = provenance
                    )
                } else {
                    null
                },
                vehicleObservation = null,
                originStatus = if (live != null || cancelled) DataOriginStatus.LIVE_OPERATIONAL else DataOriginStatus.SCHEDULE_ONLY,
                bookingRequired = bookingRequired,
                pickupMode = effectivePickupMode,
                platformCount = obj.optInt("platformCount", 0).coerceAtLeast(0)
            )
        }.distinctBy { Triple(it.tripKey, it.stopId, it.schedule?.departure) }
            .sortedBy { it.schedule?.departure ?: evaluatedAt }
    }

    private fun requireRegion(root: JSONObject) {
        require(root.opt("schemaVersion") == 1) { "Unbekannte Serverversion." }
        val regionId = root.str("regionId").trim()
        require(regionId == descriptor.regionId) {
            "Mitfahrt-Server antwortet für eine andere Region (${regionId.ifBlank { "?" }})."
        }
        val sourceId = root.str("sourceId").trim().ifBlank { null }
        require(sourceMatches(sourceId)) {
            "Mitfahrt-Server antwortet mit fremder Quelle (${root.str("sourceId")})."
        }
    }

    private suspend fun fetch(url: String): JSONObject = try {
        transport(url)
    } catch (cancelled: CancellationException) {
        throw cancelled
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        return "$normalizedBaseUrl$path?$query"
    }

    companion object {
        /** Server pickup strings (`server/mitfahrt_server/gtfs_loader.booking_info`) -> app model. */
        fun parsePickupMode(raw: String): PickupMode = when (raw.trim().uppercase(Locale.ROOT)) {
            "PHONE_BOOKING" -> PickupMode.PHONE_BOOKING
            "COORDINATE_WITH_DRIVER", "DRIVER_COORDINATION" -> PickupMode.DRIVER_COORDINATION
            "DEMAND_RESPONSIVE", "ON_DEMAND", "ON_DEMAND_BOOKING" -> PickupMode.ON_DEMAND
            "NO_PICKUP" -> PickupMode.NO_PICKUP
            else -> PickupMode.REGULAR
        }

        fun validServerUrl(raw: String): Boolean = runCatching {
            val uri = URI(raw.trim())
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                host.isNotEmpty() && (uri.port == -1 || uri.port in 1..65535) &&
                listOf("vrr.de", "vrs.de", "vrsinfo.de").none { host == it || host.endsWith(".$it") } &&
                (uri.scheme.equals("https", true) ||
                    (uri.scheme.equals("http", true) && host in setOf("127.0.0.1", "localhost", "[::1]")))
        }.getOrDefault(false)

        private const val MAX_RESPONSE_BYTES = 1024 * 1024

        internal suspend fun defaultServerTransport(url: String): JSONObject = withContext(Dispatchers.IO) {
            val conn = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.connectTimeout = 8_000
                conn.readTimeout = 12_000
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                if (code != 200) {
                    runCatching { conn.errorStream?.close() }
                    throw IllegalStateException("Mitfahrt-Server ist gerade nicht erreichbar ($code).")
                }
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        require(out.size() + read <= MAX_RESPONSE_BYTES) { "Antwort des Mitfahrt-Servers ist zu groß." }
                        out.write(buffer, 0, read)
                    }
                }
                JSONObject(out.toString(Charsets.UTF_8.name()))
            } finally {
                conn.disconnect()
            }
        }
    }
}

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key, Double.NaN).takeIf { it.isFinite() } else null

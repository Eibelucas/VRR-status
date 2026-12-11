package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.AdapterStopDeparture
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.CancellationRecord
import de.luca.mitfahrt.shared.transit.CancellationScope
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.PredictionKind
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.ScopedTripId
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.StopEventKind
import de.luca.mitfahrt.shared.transit.StopPrediction
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.shared.transit.TransitStop
import java.time.Instant

/**
 * Reference [TransitSourceAdapter] backed by [VrrClient].
 *
 * Delegates all network gating and in-flight source checks to [VrrClient] so disabling VRR stops
 * requests immediately and discards late responses.
 */
class VrrStopBoardAdapter(
    private val vrr: VrrClient,
    override val descriptor: SourceDescriptor = TransitSources.vrrEfa(BuiltInRegionProfiles.MOENCHENGLADBACH.id),
    private val newOnly: Boolean = (descriptor.regionId == BuiltInRegionProfiles.MOENCHENGLADBACH.id)
) : TransitSourceAdapter {

    override suspend fun searchStops(query: String): List<TransitStop> =
        vrr.search(query).map { stop ->
            TransitStop(
                regionId = descriptor.regionId,
                sourceId = descriptor.id,
                stopId = stop.id,
                name = stop.name,
                latitude = stop.point?.lat,
                longitude = stop.point?.lon,
                distanceMeters = stop.distance
            )
        }

    override suspend fun stopDepartures(
        stopId: String,
        stopName: String,
        now: Instant
    ): List<AdapterStopDeparture> =
        vrr.departures(Stop(stopId, stopName), newOnly = newOnly, observedAt = now).map { dep ->
            dep.toAdapterDeparture(descriptor, now)
        }

    private fun Departure.toAdapterDeparture(
        source: SourceDescriptor,
        fetchedAt: Instant
    ): AdapterStopDeparture {
        val observed = observedAt ?: fetchedAt
        val planProvenance = DataProvenance(
            source = source,
            observedAt = fetchedAt,
            fetchedAt = fetchedAt
        )
        val liveProvenance = DataProvenance(
            source = source,
            observedAt = observed,
            fetchedAt = fetchedAt
        )
        val cleanPlatform = platform.takeIf(String::isNotBlank)
        return AdapterStopDeparture(
            tripKey = ScopedTripId(
                regionId = source.regionId,
                sourceId = source.id,
                lineId = lineId.ifBlank { line },
                tripId = tripCode.ifBlank { "$line-${planned.epochSecond}" },
                serviceDate = planned.atZone(OfflineBoards.zone).toLocalDate()
            ),
            line = line,
            destination = destination,
            stopId = stopId,
            stopName = stopName,
            platform = cleanPlatform,
            schedule = ScheduledStopTime(
                arrival = null,
                departure = planned,
                platform = cleanPlatform,
                provenance = planProvenance
            ),
            prediction = estimated?.let { estimate ->
                StopPrediction(
                    eventKind = StopEventKind.DEPARTURE,
                    predictedAt = estimate,
                    platform = cleanPlatform,
                    kind = PredictionKind.OPERATOR_FORECAST,
                    provenance = liveProvenance
                )
            },
            cancellation = if (cancelled) {
                CancellationRecord(
                    scope = CancellationScope.TRIP_CANCELLED,
                    reason = notices.firstOrNull(),
                    provenance = liveProvenance
                )
            } else {
                null
            },
            vehicleObservation = null,
            originStatus = DataOriginStatus.LIVE_OPERATIONAL,
            bookingRequired = bookingRequired || pickupMode.bookingRequired,
            pickupMode = pickupMode,
            platformCount = platformCount
        )
    }
}

/**
 * Reference [TransitSourceAdapter] reading locally stored [OfflineBoards] schedules.
 *
 * Emits schedule-only departures (`originStatus = DataOriginStatus.SCHEDULE_ONLY`) without
 * live predictions, cancellations, or network fallback.
 */
class LocalOfflineBoardAdapter(
    private val offlineBoards: OfflineBoards,
    override val descriptor: SourceDescriptor = TransitSources.localOfflineTimetable(BuiltInRegionProfiles.MOENCHENGLADBACH.id),
    private val localStops: () -> List<Stop> = { emptyList() }
) : TransitSourceAdapter {

    override suspend fun searchStops(query: String): List<TransitStop> {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return emptyList()
        return localStops()
            .filter { SavedStops.matches(it, cleaned) }
            .map { stop ->
                TransitStop(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    stopId = stop.id,
                    name = stop.name,
                    latitude = stop.point?.lat,
                    longitude = stop.point?.lon,
                    distanceMeters = stop.distance
                )
            }
    }

    override suspend fun stopDepartures(
        stopId: String,
        stopName: String,
        now: Instant
    ): List<AdapterStopDeparture> {
        val day = now.atZone(OfflineBoards.zone).toLocalDate()
        // Overnight lookahead: tomorrow's board covers early-morning departures of the next
        // service day; `asDepartures` drops rows before `now`, so merging is safe.
        val boards = listOfNotNull(
            offlineBoards.getById(stopId, day),
            offlineBoards.getById(stopId, day.plusDays(1))
        )
        if (boards.isEmpty()) return emptyList()
        val board = boards.first()
        val provenance = DataProvenance(
            source = descriptor,
            observedAt = board.savedAt,
            fetchedAt = now
        )
        val platformCount = boards.flatMap { it.departures }
            .map { it.platform }.filter(String::isNotBlank).toSet().size
        val departures = boards.flatMap { it.asDepartures(Stop(stopId, stopName), now) }
            .distinctBy { it.key }
            .sortedBy { it.planned }
        return departures.map { dep ->
            val cleanPlatform = dep.platform.takeIf(String::isNotBlank)
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    lineId = dep.lineId.ifBlank { dep.line },
                    tripId = dep.tripCode,
                    serviceDate = dep.planned.atZone(OfflineBoards.zone).toLocalDate()
                ),
                line = dep.line,
                destination = dep.destination,
                stopId = dep.stopId,
                stopName = dep.stopName,
                platform = cleanPlatform,
                schedule = ScheduledStopTime(
                    arrival = null,
                    departure = dep.planned,
                    platform = cleanPlatform,
                    provenance = provenance
                ),
                prediction = null,
                cancellation = null,
                vehicleObservation = null,
                originStatus = DataOriginStatus.SCHEDULE_ONLY,
                platformCount = platformCount
            )
        }
    }
}

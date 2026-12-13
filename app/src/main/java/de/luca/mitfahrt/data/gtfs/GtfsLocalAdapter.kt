package de.luca.mitfahrt.data.gtfs

import de.luca.mitfahrt.shared.transit.AdapterStopDeparture
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.ScopedTripId
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.shared.transit.TransitStop
import java.time.Instant

/**
 * Operator-independent [TransitSourceAdapter] reading locally imported GTFS timetables.
 *
 * Emits schedule-only departures (`originStatus = DataOriginStatus.SCHEDULE_ONLY`) carrying source
 * attribution and explicit `validUntil` bounds; expired feeds emit no valid departures.
 *
 * The descriptor may be supplied explicitly so the same store can back region-specific local
 * sources (for example `local-gtfs-koeln` in the Köln profile) without a hardcoded ID that would be
 * filtered out by [de.luca.mitfahrt.shared.transit.StopBoardQueryService].
 */
class GtfsLocalAdapter(
    private val store: LocalGtfsStore,
    private val regionId: String = BuiltInRegionProfiles.LOCAL_ONLY.id,
    private val explicitDescriptor: SourceDescriptor? = null
) : TransitSourceAdapter {

    override val descriptor: SourceDescriptor
        get() = explicitDescriptor?.copy(
            displayName = store.currentMetadata()?.sourceDisplayName ?: explicitDescriptor.displayName
        ) ?: TransitSources.localGtfs(
            sourceId = TransitSources.LOCAL_GTFS_IMPORT_ID,
            regionId = regionId,
            displayName = store.currentMetadata()?.sourceDisplayName ?: "Lokaler GTFS-Fahrplan"
        )

    override suspend fun searchStops(query: String): List<TransitStop> {
        val activeDescriptor = descriptor
        return store.searchStops(query).map { stop ->
            TransitStop(
                regionId = activeDescriptor.regionId,
                sourceId = activeDescriptor.id,
                stopId = stop.stopId,
                name = stop.name,
                latitude = stop.latitude,
                longitude = stop.longitude
            )
        }
    }

    override suspend fun stopDepartures(
        stopId: String,
        stopName: String,
        now: Instant
    ): List<AdapterStopDeparture> {
        val meta = store.currentMetadata() ?: return emptyList()
        if (meta.isExpired(now) || meta.isNotYetValid(now)) return emptyList()
        val activeDescriptor = descriptor
        val provenance = DataProvenance(
            source = activeDescriptor,
            observedAt = meta.importedAt,
            fetchedAt = now,
            validUntil = meta.validUntilInstant
        )
        return store.nextDepartures(stopId = stopId, now = now).map { dep ->
            val cleanPlatform = dep.platform.takeIf(String::isNotBlank)
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = activeDescriptor.regionId,
                    sourceId = activeDescriptor.id,
                    lineId = "gtfs:${dep.line}",
                    tripId = "${dep.tripId}-${dep.serviceDate}",
                    serviceDate = dep.serviceDate
                ),
                line = dep.line,
                destination = dep.destination,
                stopId = dep.stopId,
                stopName = dep.stopName.ifBlank { stopName },
                platform = cleanPlatform,
                schedule = ScheduledStopTime(
                    arrival = null,
                    departure = dep.departureInstant,
                    platform = cleanPlatform,
                    provenance = provenance
                ),
                prediction = null,
                cancellation = null,
                vehicleObservation = null,
                originStatus = DataOriginStatus.SCHEDULE_ONLY,
                bookingRequired = dep.bookingRequired,
                pickupMode = dep.pickupMode,
                platformCount = dep.platformCount
            )
        }
    }
}

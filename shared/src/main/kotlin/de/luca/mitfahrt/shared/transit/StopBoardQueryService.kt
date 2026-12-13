package de.luca.mitfahrt.shared.transit

import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

/** Resolved departure row for a stop board, including data origin and live-resolution status. */
data class ResolvedStopBoardEntry(
    val status: ResolvedRideStatus,
    val platform: String? = null,
    val originStatus: DataOriginStatus,
    val bookingRequired: Boolean = false,
    val pickupMode: PickupMode = PickupMode.REGULAR,
    /** Number of distinct platforms known for the stop (0 = unknown, never guessed). */
    val platformCount: Int = 0
) {
    val isFictionalNotLive: Boolean
        get() = originStatus == DataOriginStatus.FICTIONAL_NOT_LIVE

    /** More than two platforms is a hub where a platform must be shown next to the time. */
    val isMultiPlatformHub: Boolean
        get() = platformCount > 2
}

/** Shared resolved stop board combining regional adapters via [RideStatusResolver]. */
data class ResolvedStopBoard(
    val regionProfile: RegionProfile,
    val stopId: String,
    val stopName: String,
    val evaluatedAt: Instant,
    val departures: List<ResolvedStopBoardEntry>,
    val liveMapVisible: Boolean,
    val liveCapability: CapabilityAvailability,
    val usedSourceIds: Set<String>,
    val unavailableSourceIds: Set<String>
)

/**
 * Executes stop searches and stop-board queries against registered [TransitSourceAdapter]s
 * scoped strictly to a [RegionProfile].
 *
 * Guarantees:
 * - Only adapters declared in [profile] with [TRANSIT_ADAPTER_CONTRACT_VERSION] are queried.
 * - Disabled sources are skipped before invocation AND discarded if disabled while in flight.
 * - Source-scoped stop/trip IDs never imply a match across independent adapters.
 * - No silent fallback to VRR or other regions occurs when a source is disabled or unavailable.
 * - Live map visibility is derived solely from active sources declaring [SourceCapability.VEHICLE_POSITIONS].
 */
class StopBoardQueryService(
    private val profile: RegionProfile,
    adapters: List<TransitSourceAdapter>,
    private val policy: SourcePolicy = profile.toPolicy(),
    private val isSourceEnabled: (String) -> Boolean = { it !in policy.disabledSources }
) {
    private val activeAdapters: List<TransitSourceAdapter> = adapters.filter { adapter ->
        adapter.contractVersion == TRANSIT_ADAPTER_CONTRACT_VERSION &&
            profile.entryFor(adapter.descriptor.id) != null &&
            adapter.descriptor.regionId == profile.id
    }

    suspend fun searchStops(query: String): List<TransitStop> {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return emptyList()
        val seen = linkedMapOf<Pair<String, String>, TransitStop>()
        for (adapter in activeAdapters) {
            val sourceId = adapter.descriptor.id
            if (!currentlyEnabled(sourceId)) continue
            val hits = try {
                adapter.searchStops(cleaned)
            } catch (_: SourceDisabledException) {
                continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            if (!currentlyEnabled(sourceId)) continue
            hits.forEach { stop ->
                if (stop.regionId == profile.id && stop.sourceId == sourceId) {
                    seen.putIfAbsent(sourceId to stop.stopId, stop)
                }
            }
        }
        return seen.values.filter { currentlyEnabled(it.sourceId) }
    }

    suspend fun queryStopBoard(
        stopId: String,
        stopName: String = stopId,
        now: Instant = Instant.now()
    ): ResolvedStopBoard {
        val runtimeStates = linkedMapOf<String, SourceState>()
        val usedSources = linkedSetOf<String>()
        val unavailableSources = linkedSetOf<String>()
        val records = mutableListOf<AdapterStopDeparture>()

        for (adapter in activeAdapters) {
            val sourceId = adapter.descriptor.id
            if (!currentlyEnabled(sourceId)) {
                runtimeStates[sourceId] = SourceState.DISABLED
                continue
            }
            val adapterRecords = try {
                adapter.stopDepartures(stopId, stopName, now)
            } catch (_: SourceDisabledException) {
                runtimeStates[sourceId] = SourceState.DISABLED
                continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                runtimeStates[sourceId] = SourceState.UNAVAILABLE
                unavailableSources += sourceId
                continue
            }
            if (!currentlyEnabled(sourceId)) {
                runtimeStates[sourceId] = SourceState.DISABLED
                continue
            }
            usedSources += sourceId
            records += adapterRecords.filter { row ->
                row.tripKey.regionId == profile.id && row.tripKey.sourceId == sourceId &&
                    listOfNotNull(
                        row.schedule?.provenance, row.prediction?.provenance,
                        row.cancellation?.provenance, row.vehicleObservation?.provenance
                    ).all { it.source.regionId == profile.id && it.source.id == sourceId }
            }
        }

        // Re-check dynamic disabled sources so late in-flight results cannot leak through policy.
        val dynamicallyDisabled = profile.sources
            .map { it.descriptor.id }
            .filterNot { currentlyEnabled(it) }
            .toSet()
        val effectivePolicy = policy.copy(
            disabledSources = policy.disabledSources + dynamicallyDisabled
        )

        val entries = resolveRecords(
            records = records.filter { it.tripKey.sourceId !in effectivePolicy.disabledSources },
            stopId = stopId,
            stopName = stopName,
            effectivePolicy = effectivePolicy,
            runtimeStates = runtimeStates,
            now = now
        )

        val descriptors = profile.descriptors()
        val liveCapability = resolveRegionLiveCapability(descriptors, effectivePolicy, runtimeStates)

        return ResolvedStopBoard(
            regionProfile = profile,
            stopId = stopId,
            stopName = stopName,
            evaluatedAt = now,
            departures = entries,
            liveMapVisible = profile.liveMapAllowed(effectivePolicy),
            liveCapability = liveCapability,
            usedSourceIds = usedSources.filterNot { it in effectivePolicy.disabledSources }.toSet(),
            unavailableSourceIds = unavailableSources
        )
    }

    private fun currentlyEnabled(sourceId: String): Boolean =
        sourceId !in policy.disabledSources && isSourceEnabled(sourceId)

    private fun resolveRecords(
        records: List<AdapterStopDeparture>,
        stopId: String,
        stopName: String,
        effectivePolicy: SourcePolicy,
        runtimeStates: Map<String, SourceState>,
        now: Instant
    ): List<ResolvedStopBoardEntry> {
        if (records.isEmpty()) return emptyList()

        // Matching IDs in two independent feeds are not proof of the same trip.
        // Cross-source merging needs an explicit, verified mapping, not a string collision.
        val grouped = records.groupBy { row ->
            row.tripKey to row.stopId.ifBlank { stopId }
        }
        val descriptors = profile.descriptors()

        return grouped.values.mapNotNull { bucket ->
            // Coordinates alone cannot represent a departure or an arrival estimate.
            if (bucket.none { it.schedule != null || it.prediction != null || it.cancellation != null }) {
                return@mapNotNull null
            }
            val primary = bucket.firstOrNull() ?: return@mapNotNull null
            val input = RideStatusInput(
                tripKey = primary.tripKey,
                line = primary.line,
                destination = primary.destination,
                stopId = primary.stopId.ifBlank { stopId },
                stopName = primary.stopName.ifBlank { stopName },
                eventKind = StopEventKind.DEPARTURE,
                boarded = false,
                schedules = bucket.mapNotNull { it.schedule },
                predictions = bucket.mapNotNull { it.prediction },
                cancellations = bucket.mapNotNull { it.cancellation },
                vehicleObservations = bucket.mapNotNull { it.vehicleObservation },
                availableSources = descriptors,
                sourceRuntimeStates = runtimeStates
            )
            val resolved = RideStatusResolver.resolve(input, effectivePolicy, now)
            val originStatus = mergeOriginStatus(bucket.map { it.originStatus })
            val platform = bucket.firstNotNullOfOrNull { it.platform?.takeIf(String::isNotBlank) }
                ?: bucket.firstNotNullOfOrNull { it.prediction?.platform?.takeIf(String::isNotBlank) }
                ?: bucket.firstNotNullOfOrNull { it.schedule?.platform?.takeIf(String::isNotBlank) }
            ResolvedStopBoardEntry(
                status = resolved,
                platform = platform,
                originStatus = originStatus,
                bookingRequired = bucket.any { it.bookingRequired },
                pickupMode = bucket.map { it.pickupMode }.firstOrNull { it != PickupMode.REGULAR }
                    ?: PickupMode.REGULAR,
                platformCount = bucket.maxOfOrNull { it.platformCount } ?: 0
            )
        }.sortedBy { entry ->
            entry.status.time.displayAt ?: entry.status.time.plannedAt ?: Instant.MAX
        }
    }

    private fun mergeOriginStatus(origins: List<DataOriginStatus>): DataOriginStatus = when {
        DataOriginStatus.FICTIONAL_NOT_LIVE in origins -> DataOriginStatus.FICTIONAL_NOT_LIVE
        DataOriginStatus.LIVE_OPERATIONAL in origins -> DataOriginStatus.LIVE_OPERATIONAL
        else -> DataOriginStatus.SCHEDULE_ONLY
    }

    private fun resolveRegionLiveCapability(
        descriptors: List<SourceDescriptor>,
        effectivePolicy: SourcePolicy,
        runtimeStates: Map<String, SourceState>
    ): CapabilityAvailability {
        // Only adapters that are actually declared as a live adapter and registered in the profile
        // may make a region look live-capable. Fictional previews and unregistered descriptors never do.
        val predictionSources = descriptors.filter { descriptor ->
            SourceCapability.PREDICTIONS in descriptor.capabilities &&
                profile.entryFor(descriptor.id)?.connectionMode == ProfileConnectionMode.LIVE_ADAPTER
        }
        if (predictionSources.isEmpty()) return CapabilityAvailability.UNSUPPORTED_BY_REGION
        val states = predictionSources.map { effectivePolicy.effectiveState(it.id, runtimeStates) }
        return when {
            SourceState.ENABLED in states -> CapabilityAvailability.AVAILABLE
            SourceState.UNAVAILABLE in states -> CapabilityAvailability.TEMPORARILY_UNAVAILABLE
            SourceState.DISABLED in states -> CapabilityAvailability.DISABLED_BY_USER
            else -> CapabilityAvailability.UNSUPPORTED_BY_REGION
        }
    }
}

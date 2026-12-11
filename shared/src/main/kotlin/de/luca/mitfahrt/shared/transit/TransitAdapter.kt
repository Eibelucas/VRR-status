package de.luca.mitfahrt.shared.transit

import java.time.Instant

const val TRANSIT_ADAPTER_CONTRACT_VERSION = 1

/** Marks whether adapter records come from an operational live feed, local schedule, or fictional test data. */
enum class DataOriginStatus {
    LIVE_OPERATIONAL,
    SCHEDULE_ONLY,
    FICTIONAL_NOT_LIVE
}

/** Normalized stop search hit returned by a [TransitSourceAdapter]. */
data class TransitStop(
    val regionId: String,
    val sourceId: String,
    val stopId: String,
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distanceMeters: Int? = null
)

/** Normalized departure record emitted by a [TransitSourceAdapter] before shared status resolution. */
data class AdapterStopDeparture(
    val tripKey: ScopedTripId,
    val line: String,
    val destination: String,
    val stopId: String,
    val stopName: String,
    val platform: String? = null,
    val schedule: ScheduledStopTime?,
    val prediction: StopPrediction? = null,
    val cancellation: CancellationRecord? = null,
    val vehicleObservation: VehicleObservation? = null,
    val originStatus: DataOriginStatus = DataOriginStatus.LIVE_OPERATIONAL,
    /** True only when the source explicitly requires a booking/call before boarding. */
    val bookingRequired: Boolean = false,
    val pickupMode: PickupMode = PickupMode.REGULAR,
    /** Number of distinct platforms known for the stop or its parent station (0 = unknown). */
    val platformCount: Int = 0
)

/**
 * Versioned contract for regional and local transit data providers.
 *
 * Implementations provide normalized stops and departures for a single [descriptor]; the shared
 * [StopBoardQueryService] handles source-enable gates, capability checks, and status resolution.
 */
interface TransitSourceAdapter {
    val contractVersion: Int
        get() = TRANSIT_ADAPTER_CONTRACT_VERSION

    val descriptor: SourceDescriptor

    suspend fun searchStops(query: String): List<TransitStop>

    suspend fun stopDepartures(
        stopId: String,
        stopName: String = stopId,
        now: Instant = Instant.now()
    ): List<AdapterStopDeparture>
}

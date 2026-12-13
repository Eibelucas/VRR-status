package de.luca.mitfahrt.shared.transit

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Schema version for the shared, operator-agnostic ride and status model. */
const val TRANSIT_MODEL_SCHEMA_VERSION = 1

/** High-level category of a transit or local data source. */
enum class SourceKind {
    FEDERATION_REALTIME,
    OPERATOR_REALTIME,
    LOCAL_SCHEDULE,
    DEVICE_LOCATION,
    DEMO
}

/** Capabilities a source adapter can declare independently per region or feed. */
enum class SourceCapability {
    STOPS_AND_SCHEDULE,
    PREDICTIONS,
    CANCELLATIONS,
    VEHICLE_POSITIONS,
    ROUTE_GEOMETRY
}

/** Runtime availability state of a configured source. */
enum class SourceState {
    ENABLED,
    DISABLED,
    UNAVAILABLE,
    UNSUPPORTED
}

/** Versioned descriptor of a transit or device data source. */
data class SourceDescriptor(
    val id: String,
    val displayName: String,
    val regionId: String,
    val operatorId: String? = null,
    val kind: SourceKind,
    val capabilities: Set<SourceCapability>,
    val adapterSchemaVersion: Int = TRANSIT_MODEL_SCHEMA_VERSION
) {
    init {
        require(id.isNotBlank()) { "SourceDescriptor.id must not be blank" }
        require(displayName.isNotBlank()) { "SourceDescriptor.displayName must not be blank" }
        require(regionId.isNotBlank()) { "SourceDescriptor.regionId must not be blank" }
        require(adapterSchemaVersion >= 1) { "SourceDescriptor.adapterSchemaVersion must be >= 1" }
    }
}

/** Policy governing source disabling, source priority per data kind, and freshness thresholds. */
data class SourcePolicy(
    val disabledSources: Set<String> = emptySet(),
    val predictionPriority: List<String> = emptyList(),
    val schedulePriority: List<String> = emptyList(),
    val vehiclePositionPriority: List<String> = emptyList(),
    val maxPredictionAge: Duration = Duration.ofSeconds(120),
    val maxVehicleAge: Duration = Duration.ofSeconds(90),
    val maxGpsProgressAge: Duration = Duration.ofSeconds(45),
    val maxClockSkew: Duration = Duration.ofSeconds(30),
    val maxForecastConflictDelta: Duration = Duration.ofSeconds(180)
) {
    init {
        require(!maxPredictionAge.isNegative) { "maxPredictionAge must not be negative" }
        require(!maxVehicleAge.isNegative) { "maxVehicleAge must not be negative" }
        require(!maxGpsProgressAge.isNegative) { "maxGpsProgressAge must not be negative" }
        require(!maxClockSkew.isNegative) { "maxClockSkew must not be negative" }
        require(!maxForecastConflictDelta.isNegative) { "maxForecastConflictDelta must not be negative" }
    }

    /** Fails closed: any source disabled in policy or runtime states remains [SourceState.DISABLED]. */
    fun effectiveState(sourceId: String, runtimeStates: Map<String, SourceState> = emptyMap()): SourceState {
        if (sourceId in disabledSources) return SourceState.DISABLED
        return runtimeStates[sourceId] ?: SourceState.ENABLED
    }
}

/** Freshness evaluation outcome for a single provenance record. */
enum class FreshnessStatus {
    FRESH,
    STALE,
    INVALID_TIMESTAMP,
    DISABLED,
    UNAVAILABLE,
    UNSUPPORTED
}

/** Origin, observation/fetch timestamps, and optional explicit validity bound for any data item. */
data class DataProvenance(
    val source: SourceDescriptor,
    val observedAt: Instant,
    val fetchedAt: Instant,
    val validUntil: Instant? = null
) {
    /** Uses the older timestamp so a fresh fetch never revives an old observation. */
    val effectiveTimestamp: Instant get() = minOf(observedAt, fetchedAt)
}

/** Result of evaluating a [DataProvenance] at a reference instant. */
data class FreshnessEvaluation(
    val status: FreshnessStatus,
    val effectiveTimestamp: Instant,
    val age: Duration
)

/** Region- and source-scoped trip identifier preventing collisions across operators. */
data class ScopedTripId(
    val regionId: String,
    val sourceId: String,
    val lineId: String,
    val tripId: String,
    val serviceDate: LocalDate
) {
    init {
        require(regionId.isNotBlank()) { "ScopedTripId.regionId must not be blank" }
        require(sourceId.isNotBlank()) { "ScopedTripId.sourceId must not be blank" }
        require(lineId.isNotBlank()) { "ScopedTripId.lineId must not be blank" }
        require(tripId.isNotBlank()) { "ScopedTripId.tripId must not be blank" }
    }
}

/** Whether a stop event represents arrival (alighting) or departure (boarding). */
enum class StopEventKind {
    ARRIVAL,
    DEPARTURE
}

/**
 * How a departure may be boarded. Operator-agnostic and never inferred from a stop name:
 * callers must map explicit feed fields (GTFS `pickup_type`, EFA boarding flags, …).
 */
enum class PickupMode {
    REGULAR,
    NO_PICKUP,
    PHONE_BOOKING,
    DRIVER_COORDINATION,
    ON_DEMAND;

    val bookingRequired: Boolean
        get() = this == PHONE_BOOKING || this == DRIVER_COORDINATION || this == ON_DEMAND
}

/** Planned timetable entry at a stop with full provenance. */
data class ScheduledStopTime(
    val arrival: Instant?,
    val departure: Instant?,
    val platform: String? = null,
    val provenance: DataProvenance
) {
    fun timeFor(kind: StopEventKind): Instant? = when (kind) {
        StopEventKind.ARRIVAL -> arrival ?: departure
        StopEventKind.DEPARTURE -> departure ?: arrival
    }

    fun exactTimeFor(kind: StopEventKind): Instant? = when (kind) {
        StopEventKind.ARRIVAL -> arrival
        StopEventKind.DEPARTURE -> departure
    }
}

/** Distinguishes direct operator predictions from delay extrapolations. */
enum class PredictionKind {
    OPERATOR_FORECAST,
    EXTRAPOLATED_DELAY
}

/** Live arrival or departure prediction at a stop, strictly separated from vehicle coordinates. */
data class StopPrediction(
    val eventKind: StopEventKind,
    val predictedAt: Instant,
    val platform: String? = null,
    val kind: PredictionKind = PredictionKind.OPERATOR_FORECAST,
    val provenance: DataProvenance
)

/** Scope of a transit cancellation or skipped stop. */
enum class CancellationScope {
    TRIP_CANCELLED,
    STOP_SKIPPED,
    PARTIAL_CANCELLATION
}

/** Reported cancellation or stop skip with source provenance. */
data class CancellationRecord(
    val scope: CancellationScope,
    val reason: String? = null,
    val provenance: DataProvenance
)

/** Confidence level linking a vehicle observation to a specific trip. */
enum class VehicleMatchConfidence {
    OPERATOR_CONFIRMED,
    USER_SELECTED,
    AUTO_CANDIDATE,
    UNCONFIRMED
}

/** Live vehicle position telemetry, kept distinct from stop arrival/departure forecasts. */
data class VehicleObservation(
    val vehicleId: String,
    val latitude: Double,
    val longitude: Double,
    val headingDegrees: Double? = null,
    val reportedDelaySeconds: Int? = null,
    val matchConfidence: VehicleMatchConfidence = VehicleMatchConfidence.UNCONFIRMED,
    val provenance: DataProvenance
) {
    fun hasValidCoordinates(): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0 &&
            (latitude != 0.0 || longitude != 0.0)
}

/** Local device-location progress state along a boarded route. */
enum class DeviceProgressKind {
    INACTIVE,
    TRACKING,
    OFF_ROUTE,
    ON_FOOT
}

/** Stop progress derived from the phone's local location, never treated as an operator prediction. */
data class DeviceLocationProgress(
    val passedStopIndex: Int,
    val status: DeviceProgressKind,
    val accuracyMeters: Float? = null,
    val provenance: DataProvenance
)

/** Resolved display state for a stop time across phone, watch, tiles, and widgets. */
enum class ResolvedTimeState {
    LIVE,
    SCHEDULE_ONLY,
    STALE_FALLBACK_TO_SCHEDULE,
    NO_LIVE_TIME,
    CANCELLED,
    DEMO
}

/** Availability of live prediction capability for the active region/policy. */
enum class CapabilityAvailability {
    AVAILABLE,
    DISABLED_BY_USER,
    UNSUPPORTED_BY_REGION,
    TEMPORARILY_UNAVAILABLE
}

/** Visibility state for optional capabilities such as live vehicle positions. */
enum class FeatureVisibility {
    VISIBLE,
    HIDDEN_UNSUPPORTED,
    HIDDEN_SOURCE_DISABLED,
    STALE,
    UNAVAILABLE_TEMPORARILY,
    INVALID_DATA,
    NO_OBSERVATION
}

/** Kind of disagreement between two active sources. */
enum class ConflictKind {
    PREDICTION_VS_PREDICTION,
    PREDICTION_VS_VEHICLE_DELAY
}

/** Details retained when an enabled source's prediction was rejected as stale or invalid. */
data class StaleDataDetail(
    val source: SourceDescriptor,
    val observedAt: Instant,
    val fetchedAt: Instant,
    val age: Duration,
    val status: FreshnessStatus
)

/** Explicit discrepancy between active sources exceeding the configured threshold. */
data class SourceConflict(
    val kind: ConflictKind,
    val primarySourceId: String,
    val secondarySourceId: String,
    val primaryDelaySeconds: Long?,
    val secondaryDelaySeconds: Long?,
    val divergenceSeconds: Long
)

/** Resolved time payload preserving planned time, live prediction, age, and fallback semantics. */
data class ResolvedStopTime(
    val plannedAt: Instant?,
    val plannedProvenance: DataProvenance?,
    val liveAt: Instant?,
    val liveProvenance: DataProvenance?,
    val displayAt: Instant?,
    val delaySeconds: Long?,
    val state: ResolvedTimeState,
    val countdownAllowed: Boolean,
    val activeDataAge: Duration?,
    val stalePrediction: StaleDataDetail? = null,
    val conflict: SourceConflict? = null
)

/** Resolved cancellation state for the target stop or trip. */
data class CancellationStatus(
    val cancelled: Boolean,
    val scope: CancellationScope? = null,
    val reason: String? = null,
    val provenance: DataProvenance? = null
)

/** Resolved live vehicle visibility and latest fresh observation if allowed. */
data class ResolvedVehicleStatus(
    val featureVisibility: FeatureVisibility,
    val observation: VehicleObservation? = null,
    val age: Duration? = null
)

/** Resolved phone-location stop progress, separate from schedule/prediction times. */
data class ResolvedDeviceProgress(
    val available: Boolean,
    val status: DeviceProgressKind,
    val passedStopIndex: Int? = null,
    val age: Duration? = null,
    val fresh: Boolean = false,
    val provenance: DataProvenance? = null
)

/** Complete input bundle fed into [RideStatusResolver.resolve]. */
data class RideStatusInput(
    val tripKey: ScopedTripId,
    val line: String,
    val destination: String,
    val stopId: String,
    val stopName: String,
    val eventKind: StopEventKind,
    val boarded: Boolean,
    val schedules: List<ScheduledStopTime> = emptyList(),
    val predictions: List<StopPrediction> = emptyList(),
    val cancellations: List<CancellationRecord> = emptyList(),
    val vehicleObservations: List<VehicleObservation> = emptyList(),
    val deviceProgress: DeviceLocationProgress? = null,
    val availableSources: List<SourceDescriptor> = emptyList(),
    val sourceRuntimeStates: Map<String, SourceState> = emptyMap(),
    val demo: Boolean = false
)

/** Single authoritative ride status shared by phone, watch, tiles, and widgets. */
data class ResolvedRideStatus(
    val schemaVersion: Int = TRANSIT_MODEL_SCHEMA_VERSION,
    val evaluatedAt: Instant,
    val tripKey: ScopedTripId,
    val line: String,
    val destination: String,
    val stopId: String,
    val stopName: String,
    val eventKind: StopEventKind,
    val boarded: Boolean,
    val time: ResolvedStopTime,
    val liveCapability: CapabilityAvailability,
    val cancellation: CancellationStatus,
    val vehiclePosition: ResolvedVehicleStatus,
    val deviceProgress: ResolvedDeviceProgress,
    val activeSourceIds: Set<String>
)

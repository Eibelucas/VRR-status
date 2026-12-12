package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.CancellationRecord
import de.luca.mitfahrt.shared.transit.CancellationScope
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.DeviceLocationProgress
import de.luca.mitfahrt.shared.transit.DeviceProgressKind
import de.luca.mitfahrt.shared.transit.PredictionKind
import de.luca.mitfahrt.shared.transit.ResolvedRideStatus
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.RideStatusInput
import de.luca.mitfahrt.shared.transit.RideStatusResolver
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.ScopedTripId
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.SourceState
import de.luca.mitfahrt.shared.transit.StopEventKind
import de.luca.mitfahrt.shared.transit.StopPrediction
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.shared.transit.VehicleMatchConfidence
import de.luca.mitfahrt.shared.transit.VehicleObservation
import java.time.Instant
import java.time.ZoneId

/** Maps the legacy [TrackingState] and [Ride] onto the shared, source-aware [RideStatusResolver]. */
fun TrackingState.resolveRideStatus(
    now: Instant = Instant.now(),
    policy: SourcePolicy = SourcePolicy(),
    localSchedule: ScheduledStopTime? = null
): ResolvedRideStatus? {
    val currentRide = ride ?: return null
    val boarding = currentRide.boardingTime()
    val boardingStop = currentRide.stops.getOrNull(currentRide.boardingIndex)
    val targetStop = currentRide.displayTarget()
    val eventKind = if (!currentRide.boarded && boarding.isArrival) StopEventKind.ARRIVAL
    else if (!currentRide.boarded) StopEventKind.DEPARTURE
    else StopEventKind.ARRIVAL

    val stopId = if (!currentRide.boarded) boardingStop?.id ?: currentRide.departure.stopId else targetStop.id
    val stopName = if (!currentRide.boarded) boardingStop?.name ?: currentRide.departure.stopName else targetStop.name

    val isLocalOffline = currentRide.departure.localSchedule
    val primarySource: SourceDescriptor = when {
        currentRide.demo -> TransitSources.demo()
        currentRide.departure.lineId.startsWith("gtfs:") -> TransitSources.localGtfsImport()
        isLocalOffline -> TransitSources.localOfflineTimetable()
        else -> TransitSources.vrrEfa()
    }
    val predictionSource: SourceDescriptor? = when {
        currentRide.demo -> primarySource
        isLocalOffline -> null
        else -> primarySource
    }

    val schedules = buildList {
        val plannedArrival = if (!currentRide.boarded) boardingStop?.arrival else targetStop.arrival ?: targetStop.departure
        val plannedDeparture = if (!currentRide.boarded) {
            boardingStop?.departure ?: currentRide.departure.planned
        } else {
            targetStop.departure
        }
        if (plannedArrival != null || plannedDeparture != null) {
            add(
                ScheduledStopTime(
                    arrival = plannedArrival,
                    departure = plannedDeparture,
                    platform = if (!currentRide.boarded) currentRide.departure.platform.ifBlank { null } else null,
                    provenance = DataProvenance(
                        source = primarySource,
                        observedAt = currentRide.fetchedAt,
                        fetchedAt = currentRide.fetchedAt
                    )
                )
            )
        }
        if (localSchedule != null) add(localSchedule)
    }

    val predictions = buildList {
        if (predictionSource != null) {
            if (!currentRide.boarded) {
                when {
                    boardingStop?.estimatedArrival != null -> add(
                        StopPrediction(
                            eventKind = StopEventKind.ARRIVAL,
                            predictedAt = boardingStop.estimatedArrival,
                            platform = currentRide.departure.platform.ifBlank { null },
                            kind = PredictionKind.OPERATOR_FORECAST,
                            provenance = DataProvenance(
                                source = predictionSource,
                                observedAt = currentRide.fetchedAt,
                                fetchedAt = currentRide.fetchedAt
                            )
                        )
                    )
                    boardingStop?.estimatedDeparture != null -> add(
                        StopPrediction(
                            eventKind = StopEventKind.DEPARTURE,
                            predictedAt = boardingStop.estimatedDeparture,
                            platform = currentRide.departure.platform.ifBlank { null },
                            kind = PredictionKind.OPERATOR_FORECAST,
                            provenance = DataProvenance(
                                source = predictionSource,
                                observedAt = currentRide.fetchedAt,
                                fetchedAt = currentRide.fetchedAt
                            )
                        )
                    )
                    currentRide.departure.estimated != null -> add(
                        StopPrediction(
                            eventKind = StopEventKind.DEPARTURE,
                            predictedAt = currentRide.departure.estimated,
                            platform = currentRide.departure.platform.ifBlank { null },
                            kind = PredictionKind.OPERATOR_FORECAST,
                            provenance = DataProvenance(
                                source = predictionSource,
                                observedAt = currentRide.departure.observedAt ?: Instant.EPOCH,
                                fetchedAt = currentRide.fetchedAt
                            )
                        )
                    )
                }
            } else {
                val directEst = targetStop.estimatedArrival ?: targetStop.estimatedDeparture
                if (directEst != null) {
                    add(
                        StopPrediction(
                            eventKind = StopEventKind.ARRIVAL,
                            predictedAt = directEst,
                            kind = PredictionKind.OPERATOR_FORECAST,
                            provenance = DataProvenance(
                                source = predictionSource,
                                observedAt = currentRide.fetchedAt,
                                fetchedAt = currentRide.fetchedAt
                            )
                        )
                    )
                } else if (currentRide.offsetSeconds != 0L) {
                    targetStop.effective(currentRide.offsetSeconds)?.let { extrapolated ->
                        add(
                            StopPrediction(
                                eventKind = StopEventKind.ARRIVAL,
                                predictedAt = extrapolated,
                                kind = PredictionKind.EXTRAPOLATED_DELAY,
                                provenance = DataProvenance(
                                    source = predictionSource,
                                    // An undated delay is an extrapolation from the timetable, never a
                                    // fresh live observation; EPOCH keeps it out of the LIVE path.
                                    observedAt = currentRide.departure.observedAt ?: Instant.EPOCH,
                                    fetchedAt = currentRide.fetchedAt
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    val cancellations = buildList {
        if (predictionSource != null) {
            if (currentRide.departure.cancelled) {
                add(
                    CancellationRecord(
                        scope = CancellationScope.TRIP_CANCELLED,
                        provenance = DataProvenance(
                            source = predictionSource,
                            observedAt = currentRide.departure.observedAt ?: currentRide.fetchedAt,
                            fetchedAt = currentRide.fetchedAt
                        )
                    )
                )
            } else if ((!currentRide.boarded && boardingStop?.cancelled == true) ||
                (currentRide.boarded && targetStop.cancelled)
            ) {
                add(
                    CancellationRecord(
                        scope = CancellationScope.STOP_SKIPPED,
                        provenance = DataProvenance(
                            source = predictionSource,
                            observedAt = currentRide.fetchedAt,
                            fetchedAt = currentRide.fetchedAt
                        )
                    )
                )
            }
        }
    }

    val vehicleObservations = buildList {
        val vehicle = liveBus.vehicle
        if (!currentRide.demo && liveBus.journeyKey == currentRide.departure.key && vehicle != null) {
            val confidence = when {
                liveBus.confirmed -> VehicleMatchConfidence.OPERATOR_CONFIRMED
                liveBus.selectedVehicleId == vehicle.id -> VehicleMatchConfidence.USER_SELECTED
                liveBus.auto.holdsVehicle -> VehicleMatchConfidence.AUTO_CANDIDATE
                else -> VehicleMatchConfidence.UNCONFIRMED
            }
            add(
                VehicleObservation(
                    vehicleId = vehicle.id,
                    latitude = vehicle.point.lat,
                    longitude = vehicle.point.lon,
                    headingDegrees = liveBus.heading,
                    reportedDelaySeconds = vehicle.delaySeconds,
                    matchConfidence = confidence,
                    provenance = DataProvenance(
                        source = TransitSources.newVehicles(),
                        observedAt = vehicle.observedAt,
                        fetchedAt = liveBus.fetchedAt ?: vehicle.observedAt
                    )
                )
            )
        }
    }

    val mappedProgress = gpsProgress
        ?.takeIf { !currentRide.demo && it.journeyKey == currentRide.departure.key && it.active }
        ?.let { progress ->
            val kind = when (progress.status) {
                GpsProgressStatus.INACTIVE -> DeviceProgressKind.INACTIVE
                GpsProgressStatus.TRACKING -> DeviceProgressKind.TRACKING
                GpsProgressStatus.OFF_ROUTE -> DeviceProgressKind.OFF_ROUTE
                GpsProgressStatus.ON_FOOT -> DeviceProgressKind.ON_FOOT
            }
            val timestamp = progress.confirmedAt ?: progress.lastFixAt ?: Instant.EPOCH
            DeviceLocationProgress(
                passedStopIndex = progress.passedIndex,
                status = kind,
                accuracyMeters = progress.lastAccuracy,
                provenance = DataProvenance(
                    source = TransitSources.deviceLocation(),
                    observedAt = timestamp,
                    fetchedAt = progress.lastFixAt ?: timestamp
                )
            )
        }

    val availableSources = buildList {
        add(primarySource)
        if (localSchedule != null && localSchedule.provenance.source.id != primarySource.id) {
            add(localSchedule.provenance.source)
        }
        if (!currentRide.demo && currentRide.departure.newOperated) {
            add(TransitSources.newVehicles())
        }
    }

    val runtimeStates = buildMap {
        if (!currentRide.demo && !isLocalOffline && (!running || lastRefreshFailed)) {
            put(TransitSources.VRR_EFA_ID, SourceState.UNAVAILABLE)
        }
    }

    val serviceDate = currentRide.departure.planned.atZone(ZoneId.of("Europe/Berlin")).toLocalDate()
    val tripKey = ScopedTripId(
        regionId = primarySource.regionId,
        sourceId = primarySource.id,
        lineId = currentRide.departure.lineId.ifBlank { currentRide.departure.line.ifBlank { "unknown" } },
        tripId = currentRide.departure.tripCode.ifBlank { currentRide.departure.key },
        serviceDate = serviceDate
    )

    val input = RideStatusInput(
        tripKey = tripKey,
        line = currentRide.departure.line,
        destination = shortName(targetStop.name),
        stopId = stopId,
        stopName = stopName,
        eventKind = eventKind,
        boarded = currentRide.boarded,
        schedules = schedules,
        predictions = predictions,
        cancellations = cancellations,
        vehicleObservations = vehicleObservations,
        deviceProgress = mappedProgress,
        availableSources = availableSources,
        sourceRuntimeStates = runtimeStates,
        demo = currentRide.demo
    )

    return RideStatusResolver.resolve(input, policy, now)
}

/** Consistent human-readable source label shared between phone and watch displays. */
fun ResolvedRideStatus.sourceDisplayLabel(extrapolated: Boolean = false): String = when (time.state) {
    ResolvedTimeState.DEMO -> "Demo"
    ResolvedTimeState.CANCELLED -> time.liveProvenance?.source?.displayName ?: "Fällt aus"
    ResolvedTimeState.LIVE -> if (extrapolated) "Geschätzt" else time.liveProvenance?.source?.displayName ?: "Live"
    ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE,
    ResolvedTimeState.NO_LIVE_TIME -> "Keine Live-Zeit"
    ResolvedTimeState.SCHEDULE_ONLY -> time.plannedProvenance?.source?.displayName ?: "Fahrplan"
}

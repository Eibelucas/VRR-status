package de.luca.mitfahrt.shared.transit

import java.time.Instant
import java.time.LocalDate

/** Strictly fictional transit fixtures for testing multi-source ride resolution. */
object FictionalTransitFixtures {

    val baseNow: Instant = Instant.parse("2026-12-09T08:00:00Z")
    val serviceDate: LocalDate = LocalDate.of(2026, 12, 9)

    val federationSource = SourceDescriptor(
        id = "muster-verbund-efa",
        displayName = "Muster-Verbund EFA",
        regionId = "musterstadt",
        operatorId = null,
        kind = SourceKind.FEDERATION_REALTIME,
        capabilities = setOf(
            SourceCapability.STOPS_AND_SCHEDULE,
            SourceCapability.PREDICTIONS,
            SourceCapability.CANCELLATIONS,
            SourceCapability.ROUTE_GEOMETRY
        )
    )

    val busOperatorVehiclesSource = SourceDescriptor(
        id = "stadtbus-nord-vehicles",
        displayName = "Stadtbus Nord Fahrzeuge",
        regionId = "musterstadt",
        operatorId = "stadtbus-nord",
        kind = SourceKind.OPERATOR_REALTIME,
        capabilities = setOf(SourceCapability.VEHICLE_POSITIONS)
    )

    val railOperatorRealtimeSource = SourceDescriptor(
        id = "stadtbahn-sued-rt",
        displayName = "Stadtbahn Süd Echtzeit",
        regionId = "musterstadt",
        operatorId = "stadtbahn-sued",
        kind = SourceKind.OPERATOR_REALTIME,
        capabilities = setOf(
            SourceCapability.STOPS_AND_SCHEDULE,
            SourceCapability.PREDICTIONS,
            SourceCapability.CANCELLATIONS
        )
    )

    val localGtfsSource = SourceDescriptor(
        id = "local-gtfs-musterstadt",
        displayName = "Lokaler GTFS-Fahrplan Musterstadt",
        regionId = "musterstadt",
        operatorId = null,
        kind = SourceKind.LOCAL_SCHEDULE,
        capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
    )

    val phoneGpsSource = SourceDescriptor(
        id = "device-location",
        displayName = "Handy-Standort",
        regionId = "musterstadt",
        operatorId = null,
        kind = SourceKind.DEVICE_LOCATION,
        capabilities = emptySet()
    )

    val busTripKey = ScopedTripId(
        regionId = "musterstadt",
        sourceId = federationSource.id,
        lineId = "muster:M12",
        tripId = "trip-m12-0805",
        serviceDate = serviceDate
    )

    val railTripKey = ScopedTripId(
        regionId = "musterstadt",
        sourceId = railOperatorRealtimeSource.id,
        lineId = "muster:S9",
        tripId = "trip-s9-0810",
        serviceDate = serviceDate
    )

    fun provenance(
        source: SourceDescriptor,
        observedAt: Instant = baseNow.minusSeconds(15),
        fetchedAt: Instant = baseNow.minusSeconds(10),
        validUntil: Instant? = null
    ) = DataProvenance(
        source = source,
        observedAt = observedAt,
        fetchedAt = fetchedAt,
        validUntil = validUntil
    )

    fun plannedDeparture(
        source: SourceDescriptor = federationSource,
        plannedAt: Instant = baseNow.plusSeconds(300),
        observedAt: Instant = baseNow.minusSeconds(30),
        fetchedAt: Instant = baseNow.minusSeconds(10),
        platform: String? = "Steig B"
    ) = ScheduledStopTime(
        arrival = null,
        departure = plannedAt,
        platform = platform,
        provenance = provenance(source, observedAt, fetchedAt)
    )

    fun prediction(
        source: SourceDescriptor = federationSource,
        predictedAt: Instant = baseNow.plusSeconds(420),
        observedAt: Instant = baseNow.minusSeconds(20),
        fetchedAt: Instant = baseNow.minusSeconds(10),
        validUntil: Instant? = null,
        eventKind: StopEventKind = StopEventKind.DEPARTURE,
        kind: PredictionKind = PredictionKind.OPERATOR_FORECAST
    ) = StopPrediction(
        eventKind = eventKind,
        predictedAt = predictedAt,
        kind = kind,
        provenance = provenance(source, observedAt, fetchedAt, validUntil)
    )

    fun vehicle(
        source: SourceDescriptor = busOperatorVehiclesSource,
        observedAt: Instant = baseNow.minusSeconds(15),
        fetchedAt: Instant = baseNow.minusSeconds(5),
        latitude: Double = 51.0012,
        longitude: Double = 6.0034,
        reportedDelaySeconds: Int? = 120,
        matchConfidence: VehicleMatchConfidence = VehicleMatchConfidence.OPERATOR_CONFIRMED
    ) = VehicleObservation(
        vehicleId = "fictional-bus-42",
        latitude = latitude,
        longitude = longitude,
        headingDegrees = 90.0,
        reportedDelaySeconds = reportedDelaySeconds,
        matchConfidence = matchConfidence,
        provenance = provenance(source, observedAt, fetchedAt)
    )

    fun baseBusInput(
        schedules: List<ScheduledStopTime> = listOf(plannedDeparture(federationSource)),
        predictions: List<StopPrediction> = emptyList(),
        cancellations: List<CancellationRecord> = emptyList(),
        vehicleObservations: List<VehicleObservation> = emptyList(),
        deviceProgress: DeviceLocationProgress? = null,
        availableSources: List<SourceDescriptor> = listOf(federationSource, busOperatorVehiclesSource, localGtfsSource),
        sourceRuntimeStates: Map<String, SourceState> = emptyMap(),
        boarded: Boolean = false,
        eventKind: StopEventKind = StopEventKind.DEPARTURE,
        demo: Boolean = false
    ) = RideStatusInput(
        tripKey = busTripKey,
        line = "M12",
        destination = "Lindenplatz",
        stopId = "muster:stop:nordbahnhof",
        stopName = "Musterstadt Nordbahnhof",
        eventKind = eventKind,
        boarded = boarded,
        schedules = schedules,
        predictions = predictions,
        cancellations = cancellations,
        vehicleObservations = vehicleObservations,
        deviceProgress = deviceProgress,
        availableSources = availableSources,
        sourceRuntimeStates = sourceRuntimeStates,
        demo = demo
    )
}

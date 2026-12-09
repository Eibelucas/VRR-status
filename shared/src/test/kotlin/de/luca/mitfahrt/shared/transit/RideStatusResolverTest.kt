package de.luca.mitfahrt.shared.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class RideStatusResolverTest {

    private val now = FictionalTransitFixtures.baseNow

    @Test
    fun `fresh prediction preserves planned time delay age and provenance`() {
        val planned = now.plusSeconds(300)
        val predicted = now.plusSeconds(480)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    predictedAt = predicted,
                    observedAt = now.minusSeconds(25),
                    fetchedAt = now.minusSeconds(10)
                )
            ),
            vehicleObservations = listOf(FictionalTransitFixtures.vehicle(observedAt = now.minusSeconds(15)))
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(TRANSIT_MODEL_SCHEMA_VERSION, resolved.schemaVersion)
        assertEquals(ResolvedTimeState.LIVE, resolved.time.state)
        assertEquals(planned, resolved.time.plannedAt)
        assertEquals(predicted, resolved.time.liveAt)
        assertEquals(predicted, resolved.time.displayAt)
        assertEquals(180L, resolved.time.delaySeconds)
        assertTrue(resolved.time.countdownAllowed)
        assertEquals(Duration.ofSeconds(25), resolved.time.activeDataAge)
        assertEquals(FictionalTransitFixtures.federationSource.id, resolved.time.liveProvenance?.source?.id)
        assertEquals(CapabilityAvailability.AVAILABLE, resolved.liveCapability)
        assertEquals(FeatureVisibility.VISIBLE, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.time.stalePrediction)
    }

    @Test
    fun `stale observation is not revived by a fresh fetch and falls back to schedule`() {
        val planned = now.plusSeconds(300)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    predictedAt = now.plusSeconds(420),
                    observedAt = now.minusSeconds(180),
                    fetchedAt = now.minusSeconds(5)
                )
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE, resolved.time.state)
        assertEquals(planned, resolved.time.plannedAt)
        assertNull(resolved.time.liveAt)
        assertEquals(planned, resolved.time.displayAt)
        assertFalse(resolved.time.countdownAllowed)
        assertEquals(FreshnessStatus.STALE, resolved.time.stalePrediction?.status)
        assertEquals(Duration.ofSeconds(180), resolved.time.stalePrediction?.age)
        assertEquals(setOf(FictionalTransitFixtures.federationSource.id), resolved.activeSourceIds)
    }

    @Test
    fun `expired validUntil and future clock skew mark prediction stale or invalid`() {
        val planned = now.plusSeconds(300)
        val expiredInput = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    observedAt = now.minusSeconds(10),
                    fetchedAt = now.minusSeconds(5),
                    validUntil = now.minusSeconds(1)
                )
            )
        )
        val expiredResolved = RideStatusResolver.resolve(expiredInput, now = now)
        assertEquals(ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE, expiredResolved.time.state)
        assertEquals(FreshnessStatus.STALE, expiredResolved.time.stalePrediction?.status)
        assertFalse(expiredResolved.time.countdownAllowed)

        val futureInput = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    observedAt = now.plusSeconds(90),
                    fetchedAt = now.minusSeconds(5)
                )
            )
        )
        val futureResolved = RideStatusResolver.resolve(futureInput, now = now)
        assertEquals(ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE, futureResolved.time.state)
        assertEquals(FreshnessStatus.INVALID_TIMESTAMP, futureResolved.time.stalePrediction?.status)
        assertFalse(futureResolved.time.countdownAllowed)
    }

    @Test
    fun `stale prediction without schedule produces no live time`() {
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = emptyList(),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    observedAt = now.minusSeconds(200),
                    fetchedAt = now.minusSeconds(10)
                )
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.NO_LIVE_TIME, resolved.time.state)
        assertNull(resolved.time.plannedAt)
        assertNull(resolved.time.liveAt)
        assertNull(resolved.time.displayAt)
        assertFalse(resolved.time.countdownAllowed)
        assertNotNull(resolved.time.stalePrediction)
    }

    @Test
    fun `stale vehicle observation hides vehicle position without affecting fresh prediction`() {
        val input = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(FictionalTransitFixtures.prediction()),
            vehicleObservations = listOf(
                FictionalTransitFixtures.vehicle(
                    observedAt = now.minusSeconds(120),
                    fetchedAt = now.minusSeconds(5)
                )
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.LIVE, resolved.time.state)
        assertEquals(FeatureVisibility.STALE, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.vehiclePosition.observation)
        assertEquals(Duration.ofSeconds(120), resolved.vehiclePosition.age)
    }

    @Test
    fun `disabled federation source leaks no schedule prediction stale detail or cancellation and falls back to local gtfs`() {
        val localPlanned = now.plusSeconds(360)
        val federationPlanned = now.plusSeconds(300)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(
                FictionalTransitFixtures.plannedDeparture(
                    source = FictionalTransitFixtures.federationSource,
                    plannedAt = federationPlanned,
                    platform = "Steig A"
                ),
                FictionalTransitFixtures.plannedDeparture(
                    source = FictionalTransitFixtures.localGtfsSource,
                    plannedAt = localPlanned,
                    platform = "Steig B"
                )
            ),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.federationSource,
                    predictedAt = now.plusSeconds(390),
                    observedAt = now.minusSeconds(15),
                    fetchedAt = now.minusSeconds(5)
                ),
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.federationSource,
                    predictedAt = now.plusSeconds(410),
                    observedAt = now.minusSeconds(240),
                    fetchedAt = now.minusSeconds(200)
                )
            ),
            cancellations = listOf(
                CancellationRecord(
                    scope = CancellationScope.TRIP_CANCELLED,
                    reason = "Ausfall laut Verbund",
                    provenance = FictionalTransitFixtures.provenance(FictionalTransitFixtures.federationSource)
                )
            ),
            vehicleObservations = listOf(
                FictionalTransitFixtures.vehicle(
                    source = FictionalTransitFixtures.busOperatorVehiclesSource,
                    observedAt = now.minusSeconds(10)
                )
            )
        )
        val policy = SourcePolicy(disabledSources = setOf(FictionalTransitFixtures.federationSource.id))

        val resolved = RideStatusResolver.resolve(input, policy = policy, now = now)

        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, resolved.time.state)
        assertEquals(localPlanned, resolved.time.plannedAt)
        assertEquals(localPlanned, resolved.time.displayAt)
        assertEquals(FictionalTransitFixtures.localGtfsSource.id, resolved.time.plannedProvenance?.source?.id)
        assertNull(resolved.time.liveAt)
        assertNull(resolved.time.liveProvenance)
        assertNull(resolved.time.stalePrediction)
        assertNull(resolved.time.conflict)
        assertFalse(resolved.time.countdownAllowed)
        assertFalse(resolved.cancellation.cancelled)
        assertNull(resolved.cancellation.provenance)
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, resolved.liveCapability)

        // Operator vehicle telemetry remains visible, but never becomes a boarding prediction.
        assertEquals(FeatureVisibility.VISIBLE, resolved.vehiclePosition.featureVisibility)
        assertNotNull(resolved.vehiclePosition.observation)
        assertFalse(FictionalTransitFixtures.federationSource.id in resolved.activeSourceIds)
        assertEquals(
            setOf(
                FictionalTransitFixtures.localGtfsSource.id,
                FictionalTransitFixtures.busOperatorVehiclesSource.id
            ),
            resolved.activeSourceIds
        )
    }

    @Test
    fun `all sources disabled leaves no live time no vehicle and empty active sources`() {
        val input = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(FictionalTransitFixtures.prediction()),
            vehicleObservations = listOf(FictionalTransitFixtures.vehicle())
        )
        val policy = SourcePolicy(
            disabledSources = setOf(
                FictionalTransitFixtures.federationSource.id,
                FictionalTransitFixtures.busOperatorVehiclesSource.id,
                FictionalTransitFixtures.localGtfsSource.id
            )
        )

        val resolved = RideStatusResolver.resolve(input, policy = policy, now = now)

        assertEquals(ResolvedTimeState.NO_LIVE_TIME, resolved.time.state)
        assertNull(resolved.time.plannedAt)
        assertNull(resolved.time.displayAt)
        assertFalse(resolved.time.countdownAllowed)
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, resolved.liveCapability)
        assertEquals(FeatureVisibility.HIDDEN_SOURCE_DISABLED, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.vehiclePosition.observation)
        assertTrue(resolved.activeSourceIds.isEmpty())
    }

    @Test
    fun `missing vehicle capability hides vehicle feature while prediction stays live`() {
        val input = RideStatusInput(
            tripKey = FictionalTransitFixtures.railTripKey,
            line = "S9",
            destination = "Südkreuz",
            stopId = "muster:stop:sued",
            stopName = "Musterstadt Süd",
            eventKind = StopEventKind.DEPARTURE,
            boarded = false,
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(FictionalTransitFixtures.railOperatorRealtimeSource)),
            predictions = listOf(FictionalTransitFixtures.prediction(FictionalTransitFixtures.railOperatorRealtimeSource)),
            availableSources = listOf(FictionalTransitFixtures.railOperatorRealtimeSource, FictionalTransitFixtures.localGtfsSource)
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.LIVE, resolved.time.state)
        assertTrue(resolved.time.countdownAllowed)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.vehiclePosition.observation)
    }

    @Test
    fun `unavailable vehicle feed reports temporarily unavailable without blocking live prediction`() {
        val input = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(FictionalTransitFixtures.prediction()),
            vehicleObservations = emptyList(),
            sourceRuntimeStates = mapOf(FictionalTransitFixtures.busOperatorVehiclesSource.id to SourceState.UNAVAILABLE)
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.LIVE, resolved.time.state)
        assertEquals(FeatureVisibility.UNAVAILABLE_TEMPORARILY, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.vehiclePosition.observation)
    }

    @Test
    fun `invalid vehicle coordinates are rejected as invalid data`() {
        val input = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(FictionalTransitFixtures.prediction()),
            vehicleObservations = listOf(
                FictionalTransitFixtures.vehicle(latitude = 0.0, longitude = 0.0),
                FictionalTransitFixtures.vehicle(latitude = Double.NaN, longitude = 6.0)
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(FeatureVisibility.INVALID_DATA, resolved.vehiclePosition.featureVisibility)
        assertNull(resolved.vehiclePosition.observation)
    }

    @Test
    fun `prediction priority picks configured source and fails over when unavailable`() {
        val fedPred = FictionalTransitFixtures.prediction(
            source = FictionalTransitFixtures.federationSource,
            predictedAt = now.plusSeconds(360)
        )
        val opPred = FictionalTransitFixtures.prediction(
            source = FictionalTransitFixtures.railOperatorRealtimeSource,
            predictedAt = now.plusSeconds(390)
        )
        val policy = SourcePolicy(
            predictionPriority = listOf(
                FictionalTransitFixtures.railOperatorRealtimeSource.id,
                FictionalTransitFixtures.federationSource.id
            )
        )

        val inputPreferred = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(fedPred, opPred),
            availableSources = listOf(
                FictionalTransitFixtures.federationSource,
                FictionalTransitFixtures.railOperatorRealtimeSource
            )
        )
        val resolvedPreferred = RideStatusResolver.resolve(inputPreferred, policy = policy, now = now)
        assertEquals(
            FictionalTransitFixtures.railOperatorRealtimeSource.id,
            resolvedPreferred.time.liveProvenance?.source?.id
        )
        assertEquals(opPred.predictedAt, resolvedPreferred.time.liveAt)

        val inputFailover = inputPreferred.copy(
            sourceRuntimeStates = mapOf(FictionalTransitFixtures.railOperatorRealtimeSource.id to SourceState.UNAVAILABLE)
        )
        val resolvedFailover = RideStatusResolver.resolve(inputFailover, policy = policy, now = now)
        assertEquals(
            FictionalTransitFixtures.federationSource.id,
            resolvedFailover.time.liveProvenance?.source?.id
        )
        assertEquals(fedPred.predictedAt, resolvedFailover.time.liveAt)
    }

    @Test
    fun `source conflict surfaces prediction disagreement and confirmed vehicle delay divergence`() {
        val planned = now.plusSeconds(300)
        val predConflictInput = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.federationSource,
                    predictedAt = planned.plusSeconds(60)
                ),
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.railOperatorRealtimeSource,
                    predictedAt = planned.plusSeconds(300)
                )
            ),
            availableSources = listOf(
                FictionalTransitFixtures.federationSource,
                FictionalTransitFixtures.railOperatorRealtimeSource
            )
        )
        val policy = SourcePolicy(
            predictionPriority = listOf(
                FictionalTransitFixtures.federationSource.id,
                FictionalTransitFixtures.railOperatorRealtimeSource.id
            )
        )
        val predConflict = RideStatusResolver.resolve(predConflictInput, policy = policy, now = now)
        assertEquals(ConflictKind.PREDICTION_VS_PREDICTION, predConflict.time.conflict?.kind)
        assertEquals(240L, predConflict.time.conflict?.divergenceSeconds)

        val vehicleConflictInput = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.federationSource,
                    predictedAt = planned.plusSeconds(60)
                )
            ),
            vehicleObservations = listOf(
                FictionalTransitFixtures.vehicle(
                    reportedDelaySeconds = 300,
                    matchConfidence = VehicleMatchConfidence.OPERATOR_CONFIRMED
                )
            )
        )
        val vehicleConflict = RideStatusResolver.resolve(vehicleConflictInput, now = now)
        assertEquals(ConflictKind.PREDICTION_VS_VEHICLE_DELAY, vehicleConflict.time.conflict?.kind)
        assertEquals(240L, vehicleConflict.time.conflict?.divergenceSeconds)

        val unconfirmedVehicleInput = vehicleConflictInput.copy(
            vehicleObservations = listOf(
                FictionalTransitFixtures.vehicle(
                    reportedDelaySeconds = 300,
                    matchConfidence = VehicleMatchConfidence.UNCONFIRMED
                )
            )
        )
        val noConflict = RideStatusResolver.resolve(unconfirmedVehicleInput, now = now)
        assertNull(noConflict.time.conflict)
    }

    @Test
    fun `active cancellation suppresses countdown while keeping planned time`() {
        val planned = now.plusSeconds(300)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(plannedAt = planned)),
            predictions = listOf(FictionalTransitFixtures.prediction(predictedAt = planned.plusSeconds(120))),
            cancellations = listOf(
                CancellationRecord(
                    scope = CancellationScope.TRIP_CANCELLED,
                    reason = "Fahrt fällt aus",
                    provenance = FictionalTransitFixtures.provenance(FictionalTransitFixtures.federationSource)
                )
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertTrue(resolved.cancellation.cancelled)
        assertEquals(CancellationScope.TRIP_CANCELLED, resolved.cancellation.scope)
        assertEquals(ResolvedTimeState.CANCELLED, resolved.time.state)
        assertEquals(planned, resolved.time.plannedAt)
        assertNull(resolved.time.liveAt)
        assertNull(resolved.time.displayAt)
        assertFalse(resolved.time.countdownAllowed)
    }

    @Test
    fun `device location progress stays strictly separate from stop predictions`() {
        val planned = now.plusSeconds(300)
        val input = FictionalTransitFixtures.baseBusInput(
            boarded = true,
            eventKind = StopEventKind.ARRIVAL,
            schedules = listOf(
                ScheduledStopTime(
                    arrival = planned,
                    departure = null,
                    provenance = FictionalTransitFixtures.provenance(FictionalTransitFixtures.localGtfsSource)
                )
            ),
            predictions = emptyList(),
            availableSources = listOf(FictionalTransitFixtures.localGtfsSource),
            deviceProgress = DeviceLocationProgress(
                passedStopIndex = 3,
                status = DeviceProgressKind.TRACKING,
                accuracyMeters = 18f,
                provenance = FictionalTransitFixtures.provenance(
                    source = FictionalTransitFixtures.phoneGpsSource,
                    observedAt = now.minusSeconds(12),
                    fetchedAt = now.minusSeconds(12)
                )
            )
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertTrue(resolved.deviceProgress.available)
        assertTrue(resolved.deviceProgress.fresh)
        assertEquals(3, resolved.deviceProgress.passedStopIndex)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, resolved.time.state)
        assertNull(resolved.time.liveAt)
        assertFalse(resolved.time.countdownAllowed)
    }

    @Test
    fun `pure local schedule without realtime sources resolves schedule only and hides unsupported features`() {
        val planned = now.plusSeconds(420)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(
                FictionalTransitFixtures.plannedDeparture(
                    source = FictionalTransitFixtures.localGtfsSource,
                    plannedAt = planned
                )
            ),
            availableSources = listOf(FictionalTransitFixtures.localGtfsSource)
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, resolved.time.state)
        assertEquals(planned, resolved.time.plannedAt)
        assertEquals(planned, resolved.time.displayAt)
        assertFalse(resolved.time.countdownAllowed)
        assertEquals(CapabilityAvailability.UNSUPPORTED_BY_REGION, resolved.liveCapability)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, resolved.vehiclePosition.featureVisibility)
        assertEquals(setOf(FictionalTransitFixtures.localGtfsSource.id), resolved.activeSourceIds)
    }

    @Test
    fun `prediction from source without predictions capability is rejected`() {
        val planned = now.plusSeconds(300)
        val input = FictionalTransitFixtures.baseBusInput(
            schedules = listOf(FictionalTransitFixtures.plannedDeparture(FictionalTransitFixtures.localGtfsSource, planned)),
            predictions = listOf(
                FictionalTransitFixtures.prediction(
                    source = FictionalTransitFixtures.busOperatorVehiclesSource,
                    predictedAt = planned.plusSeconds(60)
                )
            ),
            availableSources = listOf(FictionalTransitFixtures.localGtfsSource, FictionalTransitFixtures.busOperatorVehiclesSource)
        )

        val resolved = RideStatusResolver.resolve(input, now = now)

        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, resolved.time.state)
        assertNull(resolved.time.liveAt)
        assertNull(resolved.time.stalePrediction)
        assertFalse(resolved.time.countdownAllowed)
        assertEquals(CapabilityAvailability.UNSUPPORTED_BY_REGION, resolved.liveCapability)
    }

    @Test
    fun `resolution is deterministic across repeated calls with identical inputs`() {
        val input = FictionalTransitFixtures.baseBusInput(
            predictions = listOf(FictionalTransitFixtures.prediction()),
            vehicleObservations = listOf(FictionalTransitFixtures.vehicle())
        )

        val first = RideStatusResolver.resolve(input, now = now)
        val second = RideStatusResolver.resolve(input, now = now)

        assertEquals(first, second)
    }
}

package de.luca.mitfahrt.shared.transit

import java.time.Duration
import java.time.Instant
import kotlin.math.abs

/**
 * Deterministic, pure resolver turning multi-source transit inputs into one shared [ResolvedRideStatus]
 * for phone, watch, tiles, and widgets.
 */
object RideStatusResolver {

    private const val MAX_PLAUSIBLE_VEHICLE_DELAY_SECONDS = 5400

    /** Evaluates timestamp validity, explicit expiry, and maximum age for a single [DataProvenance]. */
    fun evaluateFreshness(
        provenance: DataProvenance,
        now: Instant,
        maxAge: Duration?,
        maxClockSkew: Duration = Duration.ofSeconds(30),
        sourceState: SourceState = SourceState.ENABLED
    ): FreshnessEvaluation {
        val effective = provenance.effectiveTimestamp
        val rawAge = Duration.between(effective, now)
        val clampedAge = if (rawAge.isNegative) Duration.ZERO else rawAge

        when (sourceState) {
            SourceState.DISABLED -> return FreshnessEvaluation(FreshnessStatus.DISABLED, effective, clampedAge)
            SourceState.UNAVAILABLE -> return FreshnessEvaluation(FreshnessStatus.UNAVAILABLE, effective, clampedAge)
            SourceState.UNSUPPORTED -> return FreshnessEvaluation(FreshnessStatus.UNSUPPORTED, effective, clampedAge)
            SourceState.ENABLED -> Unit
        }

        val maxFuture = now.plus(maxClockSkew)
        if (provenance.observedAt.isAfter(maxFuture) || provenance.fetchedAt.isAfter(maxFuture)) {
            return FreshnessEvaluation(FreshnessStatus.INVALID_TIMESTAMP, effective, clampedAge)
        }

        if (provenance.validUntil != null && now.isAfter(provenance.validUntil)) {
            return FreshnessEvaluation(FreshnessStatus.STALE, effective, clampedAge)
        }

        if (maxAge != null && clampedAge > maxAge) {
            return FreshnessEvaluation(FreshnessStatus.STALE, effective, clampedAge)
        }

        return FreshnessEvaluation(FreshnessStatus.FRESH, effective, clampedAge)
    }

    /**
     * Resolves schedule, live predictions, cancellations, vehicle position, and local device progress
     * strictly respecting disabled sources, capabilities, freshness limits, and priority rules.
     */
    fun resolve(
        input: RideStatusInput,
        policy: SourcePolicy = SourcePolicy(),
        now: Instant = Instant.now()
    ): ResolvedRideStatus {
        val resolvedSchedule = resolveSchedule(input, policy, now)
        val plannedAt = resolvedSchedule?.timeFor(input.eventKind)
        val plannedProvenance = resolvedSchedule?.provenance

        val cancellation = resolveCancellation(input, policy, now)
        val vehicleStatus = resolveVehicle(input, policy, now)
        val deviceProgress = resolveDeviceProgress(input, policy, now)
        val liveCapability = resolveLiveCapability(input, policy)

        val evaluatedPredictions = evaluatePredictions(input, policy, now)
        val freshPredictions = evaluatedPredictions
            .filter { it.eval.status == FreshnessStatus.FRESH }
            .sortedWith(freshPredictionComparator(policy.predictionPriority))

        val primaryPrediction = freshPredictions.firstOrNull()
        val resolvedTime = buildResolvedTime(
            input = input,
            policy = policy,
            plannedAt = plannedAt,
            plannedProvenance = plannedProvenance,
            cancellation = cancellation,
            freshPredictions = freshPredictions,
            primaryPrediction = primaryPrediction,
            allPredictions = evaluatedPredictions,
            vehicleStatus = vehicleStatus
        )

        val activeSources = buildSet {
            resolvedTime.plannedProvenance?.source?.id?.let(::add)
            resolvedTime.liveProvenance?.source?.id?.let(::add)
            cancellation.provenance?.source?.id?.let(::add)
            vehicleStatus.observation?.provenance?.source?.id?.let(::add)
            deviceProgress.provenance?.takeIf { deviceProgress.fresh }?.source?.id?.let(::add)
        }

        return ResolvedRideStatus(
            schemaVersion = TRANSIT_MODEL_SCHEMA_VERSION,
            evaluatedAt = now,
            tripKey = input.tripKey,
            line = input.line,
            destination = input.destination,
            stopId = input.stopId,
            stopName = input.stopName,
            eventKind = input.eventKind,
            boarded = input.boarded,
            time = resolvedTime,
            liveCapability = liveCapability,
            cancellation = cancellation,
            vehiclePosition = vehicleStatus,
            deviceProgress = deviceProgress,
            activeSourceIds = activeSources
        )
    }

    private data class EvaluatedPrediction(
        val prediction: StopPrediction,
        val eval: FreshnessEvaluation
    )

    private data class EvaluatedVehicle(
        val observation: VehicleObservation,
        val eval: FreshnessEvaluation
    )

    private fun resolveSchedule(
        input: RideStatusInput,
        policy: SourcePolicy,
        now: Instant
    ): ScheduledStopTime? {
        return input.schedules
            .asSequence()
            .filter { schedule ->
                val source = schedule.provenance.source
                val state = policy.effectiveState(source.id, input.sourceRuntimeStates)
                state != SourceState.DISABLED &&
                    state != SourceState.UNSUPPORTED &&
                    SourceCapability.STOPS_AND_SCHEDULE in source.capabilities &&
                    schedule.timeFor(input.eventKind) != null &&
                    evaluateFreshness(
                        provenance = schedule.provenance,
                        now = now,
                        maxAge = null,
                        maxClockSkew = policy.maxClockSkew,
                        sourceState = SourceState.ENABLED
                    ).status == FreshnessStatus.FRESH
            }
            .sortedWith(
                compareBy<ScheduledStopTime> { priorityIndex(it.provenance.source.id, policy.schedulePriority) }
                    .thenBy {
                        val state = policy.effectiveState(it.provenance.source.id, input.sourceRuntimeStates)
                        if (state == SourceState.ENABLED) 0 else 1
                    }
                    .thenBy { if (it.provenance.source.kind == SourceKind.LOCAL_SCHEDULE) 1 else 0 }
                    .thenByDescending { it.provenance.effectiveTimestamp }
                    .thenBy { it.provenance.source.id }
            )
            .firstOrNull()
    }

    private fun resolveCancellation(
        input: RideStatusInput,
        policy: SourcePolicy,
        now: Instant
    ): CancellationStatus {
        val active = input.cancellations
            .asSequence()
            .filter { record ->
                val source = record.provenance.source
                val state = policy.effectiveState(source.id, input.sourceRuntimeStates)
                if (state == SourceState.DISABLED || SourceCapability.CANCELLATIONS !in source.capabilities) {
                    return@filter false
                }
                val maxAge = if (record.provenance.validUntil != null) null else policy.maxPredictionAge
                evaluateFreshness(
                    provenance = record.provenance,
                    now = now,
                    maxAge = maxAge,
                    maxClockSkew = policy.maxClockSkew,
                    sourceState = state
                ).status == FreshnessStatus.FRESH
            }
            .sortedWith(
                compareBy<CancellationRecord> { priorityIndex(it.provenance.source.id, policy.predictionPriority) }
                    .thenByDescending { it.provenance.effectiveTimestamp }
                    .thenBy { it.provenance.source.id }
            )
            .firstOrNull()
            ?: return CancellationStatus(cancelled = false)

        return CancellationStatus(
            cancelled = true,
            scope = active.scope,
            reason = active.reason,
            provenance = active.provenance
        )
    }

    private fun evaluatePredictions(
        input: RideStatusInput,
        policy: SourcePolicy,
        now: Instant
    ): List<EvaluatedPrediction> {
        return input.predictions
            .asSequence()
            .filter { prediction ->
                val source = prediction.provenance.source
                val state = policy.effectiveState(source.id, input.sourceRuntimeStates)
                state != SourceState.DISABLED &&
                    SourceCapability.PREDICTIONS in source.capabilities &&
                    prediction.eventKind == input.eventKind
            }
            .map { prediction ->
                val state = policy.effectiveState(prediction.provenance.source.id, input.sourceRuntimeStates)
                EvaluatedPrediction(
                    prediction = prediction,
                    eval = evaluateFreshness(
                        provenance = prediction.provenance,
                        now = now,
                        maxAge = policy.maxPredictionAge,
                        maxClockSkew = policy.maxClockSkew,
                        sourceState = state
                    )
                )
            }
            .toList()
    }

    private fun buildResolvedTime(
        input: RideStatusInput,
        policy: SourcePolicy,
        plannedAt: Instant?,
        plannedProvenance: DataProvenance?,
        cancellation: CancellationStatus,
        freshPredictions: List<EvaluatedPrediction>,
        primaryPrediction: EvaluatedPrediction?,
        allPredictions: List<EvaluatedPrediction>,
        vehicleStatus: ResolvedVehicleStatus
    ): ResolvedStopTime {
        if (input.demo) {
            val liveAt = primaryPrediction?.prediction?.predictedAt
            val displayAt = liveAt ?: plannedAt
            return ResolvedStopTime(
                plannedAt = plannedAt,
                plannedProvenance = plannedProvenance,
                liveAt = liveAt,
                liveProvenance = primaryPrediction?.prediction?.provenance,
                displayAt = displayAt,
                delaySeconds = if (plannedAt != null && liveAt != null) liveAt.epochSecond - plannedAt.epochSecond else null,
                state = ResolvedTimeState.DEMO,
                countdownAllowed = displayAt != null,
                activeDataAge = primaryPrediction?.eval?.age
            )
        }

        if (cancellation.cancelled) {
            return ResolvedStopTime(
                plannedAt = plannedAt,
                plannedProvenance = plannedProvenance,
                liveAt = null,
                liveProvenance = null,
                displayAt = null,
                delaySeconds = null,
                state = ResolvedTimeState.CANCELLED,
                countdownAllowed = false,
                activeDataAge = null
            )
        }

        if (primaryPrediction != null) {
            val liveAt = primaryPrediction.prediction.predictedAt
            val delaySeconds = plannedAt?.let { liveAt.epochSecond - it.epochSecond }
            val conflict = detectConflict(
                policy = policy,
                plannedAt = plannedAt,
                primary = primaryPrediction,
                freshPredictions = freshPredictions,
                vehicleStatus = vehicleStatus
            )
            return ResolvedStopTime(
                plannedAt = plannedAt,
                plannedProvenance = plannedProvenance,
                liveAt = liveAt,
                liveProvenance = primaryPrediction.prediction.provenance,
                displayAt = liveAt,
                delaySeconds = delaySeconds,
                state = ResolvedTimeState.LIVE,
                countdownAllowed = true,
                activeDataAge = primaryPrediction.eval.age,
                conflict = conflict
            )
        }

        val staleCandidate = allPredictions
            .filter { it.eval.status != FreshnessStatus.FRESH }
            .sortedWith(
                compareBy<EvaluatedPrediction> { priorityIndex(it.prediction.provenance.source.id, policy.predictionPriority) }
                    .thenByDescending { it.eval.effectiveTimestamp }
                    .thenBy { it.prediction.provenance.source.id }
            )
            .firstOrNull()

        val staleDetail = staleCandidate?.let {
            StaleDataDetail(
                source = it.prediction.provenance.source,
                observedAt = it.prediction.provenance.observedAt,
                fetchedAt = it.prediction.provenance.fetchedAt,
                age = it.eval.age,
                status = it.eval.status
            )
        }

        val fallbackState = when {
            staleDetail != null && plannedAt != null -> ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE
            plannedAt != null -> ResolvedTimeState.SCHEDULE_ONLY
            else -> ResolvedTimeState.NO_LIVE_TIME
        }

        return ResolvedStopTime(
            plannedAt = plannedAt,
            plannedProvenance = plannedProvenance,
            liveAt = null,
            liveProvenance = null,
            displayAt = plannedAt,
            delaySeconds = null,
            state = fallbackState,
            countdownAllowed = false,
            activeDataAge = null,
            stalePrediction = staleDetail
        )
    }

    private fun detectConflict(
        policy: SourcePolicy,
        plannedAt: Instant?,
        primary: EvaluatedPrediction,
        freshPredictions: List<EvaluatedPrediction>,
        vehicleStatus: ResolvedVehicleStatus
    ): SourceConflict? {
        val thresholdSeconds = policy.maxForecastConflictDelta.seconds
        if (primary.prediction.kind == PredictionKind.OPERATOR_FORECAST) {
            val competing = freshPredictions.firstOrNull { candidate ->
                candidate.prediction.kind == PredictionKind.OPERATOR_FORECAST &&
                    candidate.prediction.provenance.source.id != primary.prediction.provenance.source.id &&
                    abs(candidate.prediction.predictedAt.epochSecond - primary.prediction.predictedAt.epochSecond) >= thresholdSeconds
            }
            if (competing != null) {
                val divergence = abs(competing.prediction.predictedAt.epochSecond - primary.prediction.predictedAt.epochSecond)
                return SourceConflict(
                    kind = ConflictKind.PREDICTION_VS_PREDICTION,
                    primarySourceId = primary.prediction.provenance.source.id,
                    secondarySourceId = competing.prediction.provenance.source.id,
                    primaryDelaySeconds = plannedAt?.let { primary.prediction.predictedAt.epochSecond - it.epochSecond },
                    secondaryDelaySeconds = plannedAt?.let { competing.prediction.predictedAt.epochSecond - it.epochSecond },
                    divergenceSeconds = divergence
                )
            }
        }

        val vehicle = vehicleStatus.observation?.takeIf { vehicleStatus.featureVisibility == FeatureVisibility.VISIBLE }
        val trustedVehicle = vehicle?.takeIf {
            it.matchConfidence == VehicleMatchConfidence.OPERATOR_CONFIRMED ||
                it.matchConfidence == VehicleMatchConfidence.USER_SELECTED
        }
        val vehicleDelay = trustedVehicle?.reportedDelaySeconds?.takeIf {
            abs(it) <= MAX_PLAUSIBLE_VEHICLE_DELAY_SECONDS
        }?.toLong()

        if (trustedVehicle != null && vehicleDelay != null && plannedAt != null) {
            val primaryDelay = primary.prediction.predictedAt.epochSecond - plannedAt.epochSecond
            val divergence = abs(primaryDelay - vehicleDelay)
            if (divergence >= thresholdSeconds) {
                return SourceConflict(
                    kind = ConflictKind.PREDICTION_VS_VEHICLE_DELAY,
                    primarySourceId = primary.prediction.provenance.source.id,
                    secondarySourceId = trustedVehicle.provenance.source.id,
                    primaryDelaySeconds = primaryDelay,
                    secondaryDelaySeconds = vehicleDelay,
                    divergenceSeconds = divergence
                )
            }
        }

        return null
    }

    private fun resolveVehicle(
        input: RideStatusInput,
        policy: SourcePolicy,
        now: Instant
    ): ResolvedVehicleStatus {
        val vehicleSources = (input.availableSources + input.vehicleObservations.map { it.provenance.source })
            .filter { SourceCapability.VEHICLE_POSITIONS in it.capabilities }
            .distinctBy { it.id }

        if (vehicleSources.isEmpty()) {
            return ResolvedVehicleStatus(FeatureVisibility.HIDDEN_UNSUPPORTED)
        }

        val enabledSources = vehicleSources.filter {
            policy.effectiveState(it.id, input.sourceRuntimeStates) != SourceState.DISABLED
        }
        if (enabledSources.isEmpty()) {
            return ResolvedVehicleStatus(FeatureVisibility.HIDDEN_SOURCE_DISABLED)
        }

        // A source the runtime reports as unsupported (e.g. no such feature in this region) must
        // hide the vehicle layer entirely instead of surfacing an empty "no observation" state.
        val supportedSources = enabledSources.filter {
            policy.effectiveState(it.id, input.sourceRuntimeStates) != SourceState.UNSUPPORTED
        }
        if (supportedSources.isEmpty()) {
            return ResolvedVehicleStatus(FeatureVisibility.HIDDEN_UNSUPPORTED)
        }

        val evaluated = input.vehicleObservations
            .asSequence()
            .filter { obs ->
                val source = obs.provenance.source
                val state = policy.effectiveState(source.id, input.sourceRuntimeStates)
                state != SourceState.DISABLED && SourceCapability.VEHICLE_POSITIONS in source.capabilities
            }
            .map { obs ->
                val state = policy.effectiveState(obs.provenance.source.id, input.sourceRuntimeStates)
                EvaluatedVehicle(
                    observation = obs,
                    eval = evaluateFreshness(
                        provenance = obs.provenance,
                        now = now,
                        maxAge = policy.maxVehicleAge,
                        maxClockSkew = policy.maxClockSkew,
                        sourceState = state
                    )
                )
            }
            .toList()

        val freshValid = evaluated
            .filter { it.observation.hasValidCoordinates() && it.eval.status == FreshnessStatus.FRESH }
            .sortedWith(
                compareBy<EvaluatedVehicle> { priorityIndex(it.observation.provenance.source.id, policy.vehiclePositionPriority) }
                    .thenByDescending { it.eval.effectiveTimestamp }
                    .thenBy { it.observation.matchConfidence.ordinal }
                    .thenBy { it.observation.vehicleId }
            )
            .firstOrNull()

        if (freshValid != null) {
            return ResolvedVehicleStatus(
                featureVisibility = FeatureVisibility.VISIBLE,
                observation = freshValid.observation,
                age = freshValid.eval.age
            )
        }

        if (evaluated.any { !it.observation.hasValidCoordinates() }) {
            return ResolvedVehicleStatus(FeatureVisibility.INVALID_DATA)
        }

        val stale = evaluated
            .filter { it.eval.status == FreshnessStatus.STALE || it.eval.status == FreshnessStatus.INVALID_TIMESTAMP }
            .sortedWith(
                compareBy<EvaluatedVehicle> { priorityIndex(it.observation.provenance.source.id, policy.vehiclePositionPriority) }
                    .thenByDescending { it.eval.effectiveTimestamp }
            )
            .firstOrNull()

        if (stale != null) {
            return ResolvedVehicleStatus(
                featureVisibility = FeatureVisibility.STALE,
                observation = null,
                age = stale.eval.age
            )
        }

        val anyUnavailable = enabledSources.any {
            policy.effectiveState(it.id, input.sourceRuntimeStates) == SourceState.UNAVAILABLE
        }
        return if (anyUnavailable) {
            ResolvedVehicleStatus(FeatureVisibility.UNAVAILABLE_TEMPORARILY)
        } else {
            ResolvedVehicleStatus(FeatureVisibility.NO_OBSERVATION)
        }
    }

    private fun resolveDeviceProgress(
        input: RideStatusInput,
        policy: SourcePolicy,
        now: Instant
    ): ResolvedDeviceProgress {
        val progress = input.deviceProgress ?: return ResolvedDeviceProgress(
            available = false,
            status = DeviceProgressKind.INACTIVE
        )
        val state = policy.effectiveState(progress.provenance.source.id, input.sourceRuntimeStates)
        if (state == SourceState.DISABLED) {
            return ResolvedDeviceProgress(
                available = false,
                status = DeviceProgressKind.INACTIVE
            )
        }
        val eval = evaluateFreshness(
            provenance = progress.provenance,
            now = now,
            maxAge = policy.maxGpsProgressAge,
            maxClockSkew = policy.maxClockSkew,
            sourceState = state
        )
        val fresh = eval.status == FreshnessStatus.FRESH && progress.status == DeviceProgressKind.TRACKING
        return ResolvedDeviceProgress(
            available = true,
            status = progress.status,
            passedStopIndex = progress.passedStopIndex.takeIf { it >= 0 },
            age = eval.age,
            fresh = fresh,
            provenance = progress.provenance
        )
    }

    private fun resolveLiveCapability(
        input: RideStatusInput,
        policy: SourcePolicy
    ): CapabilityAvailability {
        val predictionSources = (input.availableSources + input.predictions.map { it.provenance.source })
            .filter { SourceCapability.PREDICTIONS in it.capabilities }
            .distinctBy { it.id }

        if (predictionSources.isEmpty()) return CapabilityAvailability.UNSUPPORTED_BY_REGION

        val states = predictionSources.map { policy.effectiveState(it.id, input.sourceRuntimeStates) }
        return when {
            SourceState.ENABLED in states -> CapabilityAvailability.AVAILABLE
            SourceState.UNAVAILABLE in states -> CapabilityAvailability.TEMPORARILY_UNAVAILABLE
            SourceState.DISABLED in states -> CapabilityAvailability.DISABLED_BY_USER
            else -> CapabilityAvailability.UNSUPPORTED_BY_REGION
        }
    }

    private fun freshPredictionComparator(priority: List<String>): Comparator<EvaluatedPrediction> =
        compareBy<EvaluatedPrediction> { it.prediction.kind.ordinal }
            .thenBy { priorityIndex(it.prediction.provenance.source.id, priority) }
            .thenByDescending { it.eval.effectiveTimestamp }
            .thenBy { it.prediction.provenance.source.id }

    private fun priorityIndex(sourceId: String, priority: List<String>): Int {
        val idx = priority.indexOf(sourceId)
        return if (idx >= 0) idx else Int.MAX_VALUE
    }
}

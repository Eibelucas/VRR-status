package de.luca.mitfahrt.watch

import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.reports.DelayEvidence
import de.luca.mitfahrt.shared.WatchPositionEstimate
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.TransitSources
import java.time.Instant

fun TrackingState.watchSnapshot(
    now: Instant = Instant.now(),
    policy: SourcePolicy = SourcePolicy(),
    localSchedule: ScheduledStopTime? = null,
    positionEstimateEnabled: Boolean = true,
    gpsEnabled: Boolean = true
): WatchRide {
    val ride = ride ?: return WatchRide(now)
    val resolved = resolveRideStatus(now, policy, localSchedule) ?: return WatchRide(now)
    val positionEstimate = if (positionEstimateEnabled && !resolved.cancellation.cancelled) {
        ride.positionEstimateForDisplay(now, running && !lastRefreshFailed, policy, TravelEstimator.estimate(this, now, gpsEnabled))
            ?.takeIf { ride.boarded || !resolved.time.countdownAllowed }
            ?.let { WatchPositionEstimate(it.seconds, it.basis, it.measuredAt) }
    } else null
    val boarding = ride.boardingTime()
    val vrrDisabled = TransitSources.VRR_EFA_ID in policy.disabledSources && !ride.demo &&
        !ride.departure.localSchedule
    val extrapolatedBoarded = ride.boarded && !ride.demo && !vrrDisabled &&
        ride.displayTarget().estimated == null && ride.departure.estimated != null

    val boardingAt = when {
        ride.boarded -> if (ride.demo) boarding.at else null
        resolved.time.state == ResolvedTimeState.DEMO -> resolved.time.displayAt
        resolved.time.countdownAllowed -> resolved.time.liveAt
        else -> null
    }
    val terminalAt = when {
        !ride.boarded -> if (vrrDisabled) null else ride.displayTarget().effective(ride.offsetSeconds)
        resolved.time.liveAt != null -> resolved.time.liveAt
        resolved.time.state == ResolvedTimeState.DEMO -> resolved.time.displayAt
        extrapolatedBoarded && resolved.time.stalePrediction != null -> ride.displayTarget().effective(ride.offsetSeconds)
        else -> resolved.time.plannedAt
    }
    val plannedBoardingAt = when {
        !ride.boarded -> resolved.time.plannedAt
        vrrDisabled -> null
        else -> ride.stops.getOrNull(ride.boardingIndex)?.planned ?: ride.departure.planned
    }
    val plannedTerminalAt = if (ride.boarded) resolved.time.plannedAt else if (vrrDisabled) null else ride.displayTarget().planned

    val sourceTimestamp = when {
        vrrDisabled && resolved.time.plannedProvenance == null -> null
        resolved.time.liveProvenance != null -> resolved.time.liveProvenance!!.effectiveTimestamp
        resolved.time.stalePrediction != null -> minOf(resolved.time.stalePrediction!!.observedAt, resolved.time.stalePrediction!!.fetchedAt)
        resolved.time.plannedProvenance != null -> resolved.time.plannedProvenance!!.effectiveTimestamp
        else -> ride.fetchedAt
    }

    val liveObservedAt = resolved.time.liveProvenance?.effectiveTimestamp
        ?: resolved.time.stalePrediction?.let { minOf(it.observedAt, it.fetchedAt) }

    val sourceLabel = when {
        ride.demo -> "Demo"
        resolved.time.state == ResolvedTimeState.NO_LIVE_TIME -> "Keine Live-Zeit"
        ride.departure.localSchedule -> "Lokaler Fahrplan"
        !ride.boarded && !resolved.time.countdownAllowed -> "Keine Live-Zeit"
        resolved.time.state == ResolvedTimeState.LIVE -> if (extrapolatedBoarded) "Geschätzt" else "VRR live"
        extrapolatedBoarded && resolved.time.stalePrediction != null -> "Geschätzt"
        resolved.time.state == ResolvedTimeState.CANCELLED -> "Fällt aus"
        resolved.time.plannedProvenance?.source?.id == TransitSources.LOCAL_OFFLINE_TIMETABLE_ID -> "Lokaler Fahrplan"
        else -> "Fahrplan"
    }

    val delay = if (vrrDisabled || !resolved.time.countdownAllowed && !(extrapolatedBoarded && resolved.time.stalePrediction != null)) {
        ""
    } else {
        DelayEvidence.timingFor(
            ride,
            if (ride.boarded) ride.nextIndex(now).coerceAtMost(ride.stops.lastIndex) else ride.boardingIndex
        )?.shortDelay.orEmpty()
    }

    return WatchRide(
        sentAt = now,
        active = true,
        running = running,
        fetchedAt = sourceTimestamp,
        line = ride.departure.line,
        destination = shortName(ride.displayTarget().name),
        nextStop = ride.nextStopToTarget(now)?.name?.let(::shortName) ?: "Ziel laut Fahrtverlauf",
        boarded = ride.boarded,
        boardingAt = boardingAt,
        boardingIsArrival = boarding.isArrival,
        terminalAt = terminalAt,
        source = sourceLabel,
        delay = delay,
        demo = ride.demo,
        cancelled = resolved.cancellation.cancelled,
        refreshFailed = lastRefreshFailed,
        plannedBoardingAt = plannedBoardingAt,
        plannedTerminalAt = plannedTerminalAt,
        liveObservedAt = liveObservedAt,
        sourceId = resolved.time.liveProvenance?.source?.id ?: resolved.time.plannedProvenance?.source?.id.orEmpty(),
        timeState = resolved.time.state.name,
        dataAgeSeconds = resolved.time.activeDataAge?.seconds
            ?: resolved.time.stalePrediction?.age?.seconds
            ?: -1L,
        positionEstimate = positionEstimate
    )
}

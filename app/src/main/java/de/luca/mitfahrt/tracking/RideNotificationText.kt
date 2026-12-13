package de.luca.mitfahrt.tracking

import android.content.res.Resources
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.reports.DisplayDelay
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil

internal fun Resources.connectionText(
    companion: JourneyCompanion, ride: Ride?, next: Ride?, now: Instant, vrrEnabled: Boolean
): String? {
    val status = JourneyCompanions.nextStatus(companion, next, now, vrrEnabled) ?: return null
    val transfer = JourneyCompanions.transfer(companion, ride, next, now)
    val timing = when {
        status.cancelled -> getString(R.string.leg_hint_cancel)
        transfer?.risk == TransferRisk.MISSED -> getString(R.string.leg_hint_missed)
        transfer?.risk == TransferRisk.TIGHT -> getString(R.string.leg_hint_tight,
            getString(R.string.departure_minutes, transfer.slackSeconds / 60))
        status.forecast != null -> getString(R.string.leg_live, clockTime(status.forecast))
        status.planned != null -> getString(R.string.leg_plan, clockTime(status.planned))
        else -> return null
    }
    return listOfNotNull(getString(R.string.leg_transfer_info, status.line, timing),
        PlatformHubHelper.formatPlatform(status.platform)?.let(::platformText)).joinToString(", ")
}

internal fun Resources.leaveText(guidance: LeaveGuidance, compact: Boolean = false): String? {
    val minutes = ceil(guidance.secondsUntilLeave / 60.0).toInt()
    return when (guidance.state) {
        ReachabilityState.TOO_LATE -> getString(R.string.widget_late)
        ReachabilityState.TIGHT -> getString(R.string.widget_tight)
        ReachabilityState.POSSIBLE -> when {
            minutes <= 0 -> getString(R.string.widget_go)
            compact -> getString(R.string.widget_leave, minutes)
            else -> getString(if (guidance.approximate) R.string.ride_leave_est else R.string.ride_leave,
                getString(R.string.departure_minutes, minutes))
        }
        else -> null
    }
}

internal fun Resources.delayText(delay: DisplayDelay): String {
    val timing = delay.timing
    val label = when {
        timing.delaySeconds in 1..59 -> getString(R.string.ride_late_small)
        timing.delaySeconds > 0 -> getString(R.string.status_delayed_minutes, timing.delayMinutes)
        timing.delaySeconds in -59..-1 -> getString(R.string.ride_early_small)
        timing.delaySeconds < 0 -> getString(R.string.ride_early, getString(R.string.departure_minutes, abs(timing.delayMinutes)))
        else -> getString(R.string.ride_on_time)
    }
    return getString(if (delay.atBoarding) R.string.ride_at_boarding else R.string.ride_at_next, label)
}

/** Pair each prediction with the timetable event it describes, even during long station stops. */
internal fun Ride.alertDelayMinutes(now: Instant): Int? {
    if (demo || departure.cancelled || isStale(now)) return null
    val stop = if (boarded) displayTarget() else stops.getOrNull(boardingIndex) ?: return null
    if (stop.cancelled) return null
    val boarding = if (!boarded) liveBoardingTime(now) ?: return null else null
    val arrival = boarding?.isArrival ?: (stop.estimatedArrival != null)
    val forecast = boarding?.at ?: stop.estimated ?: return null
    val planned = if (arrival) stop.arrival else stop.departure ?: departure.planned.takeUnless { boarded }
    return planned?.let { ((forecast.epochSecond - it.epochSecond) / 60).toInt() }
}

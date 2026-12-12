package de.luca.mitfahrt.data

import android.content.res.Resources
import de.luca.mitfahrt.R
import java.time.Duration
import java.time.Instant

/**
 * One short line about where the assigned bus is, for the ongoing notification. Only a fresh NEW
 * position of the bus belonging to this ride; never an inferred or old position.
 */
object PositionHint {
    fun text(state: TrackingState, now: Instant, res: Resources? = null): String? {
        val ride = state.ride?.takeUnless { it.demo || it.departure.cancelled } ?: return null
        val live = state.liveBus
        val bus = live.vehicle?.takeIf { live.journeyKey == ride.departure.key && it.isFresh(now) &&
            (live.confirmed || live.selectedVehicleId == it.id || live.auto.holdsVehicle) } ?: return null
        val age = Duration.between(bus.observedAt, now).seconds.coerceAtLeast(0)
        val ageText = if (age < 60) res?.getString(R.string.ride_age_seconds, age) ?: "vor $age s"
            else res?.getString(R.string.time_minutes, age / 60) ?: "vor ${age / 60} Min"
        if (ride.boarded) return res?.getString(R.string.ride_position, ageText) ?: "Bus laut NEW $ageText"
        val boarding = ride.stops.getOrNull(ride.boardingIndex)?.point ?: return res?.getString(R.string.ride_position, ageText) ?: "Bus laut NEW $ageText"
        val metres = boarding.distanceTo(bus.point)
        val distance = when {
            metres < 80 -> res?.getString(R.string.ride_boarding_here) ?: "am Einstieg"
            metres < 1000 -> res?.getString(R.string.ride_metres, (metres / 50).toInt() * 50) ?: "${(metres / 50).toInt() * 50} m entfernt"
            else -> res?.getString(R.string.ride_km, metres / 1000) ?: "%.1f km entfernt".format(java.util.Locale.GERMANY, metres / 1000)
        }
        return res?.getString(R.string.ride_distance, distance, ageText) ?: "Bus $distance · $ageText"
    }
}

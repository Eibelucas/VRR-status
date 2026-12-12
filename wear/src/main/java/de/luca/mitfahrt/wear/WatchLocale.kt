package de.luca.mitfahrt.wear

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.independentSchedule
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.TransitSources
import java.time.Instant
import java.util.Locale
import kotlin.math.ceil

/** Phone preference also applies when Android creates a tile or complication without an Activity. */
internal fun Context.watchResources(library: WatchLibrary): Resources {
    val config = Configuration(resources.configuration)
    val language = library.settings["app_language"]?.takeIf { it == "de" || it == "en" }
        ?: config.locales[0].language
    config.setLocale(if (language == "en") Locale.ENGLISH else Locale.GERMAN)
    return createConfigurationContext(config).resources
}

internal fun Resources.watchSource(ride: WatchRide, now: Instant): String = when {
    ride.demo -> getString(R.string.source_demo)
    ride.independentSchedule -> getString(R.string.local_timetable)
    ride.cancelled && WatchFreshness.state(ride, now) != WatchDataState.EXPIRED -> getString(R.string.trip_cancelled)
    ride.sourceId == TransitSources.VRR_EFA_ID && !ride.stale(now) && ride.resolvedTimeState() == ResolvedTimeState.LIVE ->
        getString(R.string.direct_live)
    ride.sourceId == TransitSources.VRR_EFA_ID && ride.plannedTargetAt() != null -> getString(R.string.nav_schedule)
    ride.resolvedTimeState() == ResolvedTimeState.NO_LIVE_TIME -> getString(R.string.trip_no_live)
    ride.sourceId.isNotBlank() -> ride.sourceId
    else -> ride.source
}

internal fun Resources.leaveGuidance(library: WatchLibrary, now: Instant): String? {
    if (now.epochSecond - library.sentAt.epochSecond !in -30..120) return null
    val settings = library.settings
    return when (settings["leave_state"]) {
        "CANCELLED" -> getString(R.string.trip_cancelled)
        "DEPARTED" -> getString(R.string.trip_departed)
        "TOO_LATE" -> getString(R.string.trip_late)
        "TIGHT" -> getString(R.string.trip_tight)
        "POSSIBLE" -> {
            val leaveAt = settings["leave_at"]?.toLongOrNull() ?: return null
            val minutes = ceil((leaveAt - now.toEpochMilli()) / 60_000.0).toInt()
            when {
                minutes <= 0 -> getString(R.string.trip_leave_now)
                settings["leave_approx"] == "true" -> counted(R.plurals.trip_leave_approx, minutes)
                else -> counted(R.plurals.trip_leave_after, minutes)
            }
        }
        else -> settings["leave_label"]?.takeIf { it.isNotBlank() }
    }
}

internal fun Resources.counted(@androidx.annotation.PluralsRes id: Int, number: Number): String {
    val count = number.toLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    return getQuantityString(id, count, count)
}

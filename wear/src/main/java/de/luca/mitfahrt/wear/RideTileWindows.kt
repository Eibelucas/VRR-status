package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import java.util.Locale

internal data class RideTileWindow(val startMillis: Long, val endMillis: Long)

private val watchClockFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Europe/Berlin"))

/** Minute boundaries and freshness expiry are known without waking the phone or a timer. */
internal fun rideTileWindows(ride: WatchRide?, now: Instant): List<RideTileWindow> {
    if (ride?.active != true) return emptyList()
    ride.usablePositionEstimate(now)?.let { estimate ->
        val expiry = minOf(estimate.expiresAt, ride.sentAt.plusSeconds(121))
        return buildList {
            add(RideTileWindow(now.toEpochMilli(), expiry.toEpochMilli()))
            // The tile can drop the estimate and show the schedule even when the phone is disconnected.
            ride.plannedTargetAt()?.let { planned ->
                val planExpiry = minOf(ride.sentAt.plusSeconds(WatchFreshness.USABLE_MINUTES * 60), planned.plusSeconds(15 * 60))
                if (planExpiry > expiry) add(RideTileWindow(expiry.toEpochMilli(), planExpiry.toEpochMilli()))
            }
        }
    }
    if (ride.stale(now)) {
        // No usable position estimate, but a v2 planned schedule may still be shown offline:
        // keep the tile on the planned fallback instead of collapsing to "Daten veraltet".
        val planned = ride.plannedTargetAt()
        if (!ride.cancelled && planned != null && WatchFreshness.state(ride, now) == WatchDataState.OFFLINE) {
            val end = minOf(ride.sentAt.plusSeconds(WatchFreshness.USABLE_MINUTES * 60), planned.plusSeconds(15 * 60))
            if (end.isAfter(now)) return listOf(RideTileWindow(now.toEpochMilli(), end.toEpochMilli()))
        }
        return emptyList()
    }
    val expiry = minOf(ride.sentAt.epochSecond + 121, requireNotNull(ride.fetchedAt).epochSecond + 121) * 1000
    val target = ride.liveTargetAt()?.toEpochMilli()
    val windows = mutableListOf<RideTileWindow>()
    var cursor = now.toEpochMilli()
    // Freshness is bounded to at most three minutes, including tolerated future clock skew.
    repeat(8) {
        if (cursor >= expiry) return windows
        val minutes = target?.let { ceil((it - cursor).coerceAtLeast(0) / 60_000.0).toLong() } ?: 0L
        val boundary = if (minutes > 0) target!! - (minutes - 1) * 60_000 else expiry
        val end = minOf(expiry, maxOf(cursor + 1, boundary))
        windows += RideTileWindow(cursor, end)
        cursor = end
    }
    return windows
}

internal data class RideTimeDisplay(val value: String, val detail: String)

/**
 * Missing or expired live times never turn into a synthetic zero-minute arrival or live countdown.
 * When a v2 planned schedule time is present and the snapshot is not expired, displays the exact
 * planned clock time clearly labelled as schedule (never live).
 */
internal fun rideTimeDisplay(
    ride: WatchRide,
    now: Instant,
    minutesOnly: Boolean = false,
    expired: Boolean = false
): RideTimeDisplay {
    if (ride.cancelled) return RideTimeDisplay("Fällt aus", "Andere Fahrt wählen")
    if (!expired) ride.usablePositionEstimate(now)?.let { estimate ->
        val source = if (estimate.basis == "bus") "Busposition" else "GPS"
        return RideTimeDisplay("${estimate.minutes} Min", "Geschätzt · $source")
    }
    val resolvedState = ride.resolvedTimeState()
    val liveTarget = ride.liveTargetAt()
    val plannedTarget = ride.plannedTargetAt()
    val snapshotStale = expired || ride.stale(now)
    val liveAllowed = !snapshotStale && liveTarget != null &&
        (resolvedState == null || resolvedState == ResolvedTimeState.LIVE || resolvedState == ResolvedTimeState.DEMO)

    if (liveAllowed) {
        val target = liveTarget!!
        val seconds = (target.epochSecond - now.epochSecond).coerceAtLeast(0)
        val value = when {
            !ride.boarded && seconds == 0L -> "Erwartet"
            ride.boarded || minutesOnly -> "${ceil(seconds / 60.0).toInt()} Min"
            else -> "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
        }
        val detail = when {
            ride.boarded -> "bis zum Ziel"
            ride.boardingIsArrival -> "bis dein Bus kommt"
            else -> "bis zur Abfahrt"
        }
        return RideTimeDisplay(value, detail)
    }

    val withinUsableOfflineWindow = !expired && WatchFreshness.state(ride, now) != WatchDataState.EXPIRED
    if (plannedTarget != null && withinUsableOfflineWindow) {
        val clock = watchClockFormatter.format(plannedTarget)
        val detail = when {
            !ride.running -> "Plan · Fahrt pausiert"
            snapshotStale || resolvedState == ResolvedTimeState.STALE_FALLBACK_TO_SCHEDULE -> "Plan · Stand veraltet"
            else -> "Plan · keine Live-Zeit"
        }
        return RideTimeDisplay(clock, detail)
    }

    if (snapshotStale) {
        return RideTimeDisplay("–", if (!ride.running) "Fahrt pausiert" else "Daten veraltet")
    }
    return RideTimeDisplay("–", if (ride.boarded) "Ankunft unbekannt" else "Keine Live-Zeit")
}

package de.luca.mitfahrt.watch

import de.luca.mitfahrt.data.Departure
import de.luca.mitfahrt.data.liveEstimate
import de.luca.mitfahrt.data.localSchedule
import de.luca.mitfahrt.data.shortName
import de.luca.mitfahrt.shared.WatchCompanion
import de.luca.mitfahrt.shared.WatchDeparture
import java.time.Instant

internal data class WatchBoard(val departures: List<WatchDeparture>, val choicesAt: Instant?, val localChoices: Boolean)

/** A re-send cannot extend the acceptance window or turn a stale estimate into a scheduled time. */
internal fun watchBoard(choices: List<Departure>, loadedAt: Instant, now: Instant): WatchBoard {
    if (choices.isEmpty() || !WatchCompanion.choicesFresh(loadedAt, now)) return WatchBoard(emptyList(), null, false)
    var oldest = loadedAt
    val departures = choices.mapNotNull { departure ->
        val live = departure.liveEstimate(now)?.takeUnless { departure.localSchedule }
        val at = live ?: departure.planned
        if (at.isBefore(now.minusSeconds(30))) return@mapNotNull null
        if (live != null) oldest = minOf(oldest, departure.observedAt ?: loadedAt)
        WatchDeparture(departure.key, departure.line, shortName(departure.destination),
            at, live != null, departure.cancelled)
    }
    return WatchBoard(departures, oldest, choices.any { it.localSchedule })
}

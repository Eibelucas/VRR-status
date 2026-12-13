package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchLibrary
import java.time.Instant

internal data class WatchHandoff(val line: String, val destination: String, val stop: String,
    val platform: String, val contextId: String)

/** A disconnected watch must expire its own handoff and any newer platform prediction. */
internal fun WatchLibrary.currentHandoff(now: Instant): WatchHandoff? {
    if (!DirectVrr.isAllowed(settings) || now.epochSecond - sentAt.epochSecond !in -30..300) return null
    val line = settings["handoff_line"]?.takeIf { it.isNotBlank() } ?: return null
    val token = settings["handoff_until"].orEmpty()
    val until = token.toLongOrNull()?.let(Instant::ofEpochMilli)
        ?: if (token.isEmpty()) sentAt.plusSeconds(120) else return null
    if (!until.isAfter(now) || until.isAfter(sentAt.plusSeconds(300))) return null
    val observed = settings["handoff_observed"]?.toLongOrNull()?.let(Instant::ofEpochMilli) ?: sentAt
    val platform = if (now.epochSecond - observed.epochSecond in -30..120)
        settings["handoff_platform"] else settings["handoff_plan_platform"]
    return WatchHandoff(line, settings["handoff_dest"].orEmpty(), settings["handoff_stop"].orEmpty(),
        platform.orEmpty(), token)
}

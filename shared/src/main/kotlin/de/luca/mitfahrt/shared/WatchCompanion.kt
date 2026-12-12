package de.luca.mitfahrt.shared

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant

data class WatchEntry(val kind: String, val id: String, val title: String, val detail: String = "")
data class WatchDeparture(val id: String, val line: String, val destination: String,
    val at: Instant?, val live: Boolean, val cancelled: Boolean = false)
data class WatchTarget(val index: Int, val name: String)
data class WatchTile(val kind: String, val id: String, val title: String, val line: String,
    val destination: String, val at: Instant?, val live: Boolean, val fetchedAt: Instant)
data class WatchLibrary(val sentAt: Instant, val entries: List<WatchEntry> = emptyList(),
    val selected: String = "", val departures: List<WatchDeparture> = emptyList(),
    val targets: List<WatchTarget> = emptyList(), val settings: Map<String, String> = emptyMap(),
    val message: String = "", val tile: WatchTile? = null, val ride: WatchRide? = null,
    val choicesAt: Instant? = null, val localChoices: Boolean = false) {
    /** A heartbeat is not a new board query. Older phones only supplied the send time. */
    fun choicesFresh(now: Instant): Boolean = WatchCompanion.choicesFresh(choicesAt ?: sentAt, now)
}
data class WatchCommand(val action: String, val id: String = "", val journey: String = "", val contextId: String = "")

/** A separate optional companion channel keeps installed v1 ride clients compatible. */
object WatchCompanion {
    const val LIBRARY = "/mitfahrt/library/v1"
    const val COMMAND = "/mitfahrt/command/v1"
    const val RESULT = "/mitfahrt/command-result/v1"
    const val MAX_BYTES = 65_536
    private const val POSITION_ESTIMATE = "ride_position_estimate"
    private const val PLANNED_BOARDING = "ride_planned_boarding"
    private const val PLANNED_TERMINAL = "ride_planned_terminal"
    private const val TIME_STATE = "ride_time_state"
    private const val OBSERVED = "ride_live_observed"
    private const val SOURCE = "ride_source_id"
    private const val DATA_AGE = "ride_data_age"
    private const val CHOICES_AT = "departures_at"
    private const val LOCAL_CHOICES = "departures_local"
    private const val VRR = de.luca.mitfahrt.shared.transit.TransitSources.SETTING_VRR_ENABLED
    private val metadata = setOf(POSITION_ESTIMATE, PLANNED_BOARDING, PLANNED_TERMINAL, TIME_STATE,
        OBSERVED, SOURCE, DATA_AGE, CHOICES_AT, LOCAL_CHOICES)

    fun choicesFresh(loadedAt: Instant, now: Instant): Boolean =
        loadedAt != Instant.EPOCH && !loadedAt.isAfter(now) && java.time.Duration.between(loadedAt, now) <= java.time.Duration.ofSeconds(120)

    private val actions = setOf(
        "browse", "start", "board", "arrival", "stop", "target", "refresh",
        "map_mode", "next_leg", "missed_passed", "missed_full", "switch_alternate", "dismiss_alternate"
    )

    private data class EncodeLimits(val entries: Int, val departures: Int, val targets: Int,
        val settings: Int, val textLength: Int, val includeTile: Boolean = true)

    /**
     * Never throws for oversized content: progressively trims lists, settings and field
     * lengths until the payload fits [MAX_BYTES]. Ride metadata stays first in settings.
     */
    fun encode(value: WatchLibrary): ByteArray {
        val attempts = listOf(
            EncodeLimits(60, 12, 150, 64, 768),
            EncodeLimits(30, 8, 80, 32, 384),
            EncodeLimits(12, 4, 40, 16, 192),
            EncodeLimits(4, 2, 12, 12, 96),
            EncodeLimits(0, 0, 0, 10, 64, includeTile = false)
        )
        var lastFailure: IllegalArgumentException? = null
        for (limits in attempts) {
            try {
                return write { out -> encodeInto(out, value, limits) }
            } catch (failure: IllegalArgumentException) {
                lastFailure = failure
            }
        }
        // Final safety net: an empty library always fits and keeps the channel decodable.
        return write { out -> encodeInto(out, value.copy(entries = emptyList(), departures = emptyList(),
            targets = emptyList(), settings = value.settings.filterKeys { it == VRR || it in metadata },
            message = "", tile = null), attempts.last()) }
            .also { check(it.size <= MAX_BYTES) { "Watch companion payload exceeds limit" } }
            ?: throw lastFailure ?: IllegalStateException("Watch companion encode failed")
    }

    private fun encodeInto(out: DataOutputStream, value: WatchLibrary, limits: EncodeLimits) {
        fun text(value: String) = out.writeUTF(value.take(limits.textLength))
        out.writeLong(value.sentAt.toEpochMilli())
        out.writeInt(value.entries.take(limits.entries).size)
        value.entries.take(limits.entries).forEach { text(it.kind); text(it.id); text(it.title); text(it.detail) }
        text(value.selected)
        out.writeInt(value.departures.take(limits.departures).size)
        value.departures.take(limits.departures).forEach {
            text(it.id); text(it.line); text(it.destination)
            out.writeBoolean(it.at != null); it.at?.let { at -> out.writeLong(at.toEpochMilli()) }
            out.writeBoolean(it.live); out.writeBoolean(it.cancelled)
        }
        out.writeInt(value.targets.take(limits.targets).size)
        value.targets.take(limits.targets).forEach { out.writeInt(it.index); text(it.name) }
        // Optional metadata on the existing channel: older watches keep decoding the same ride.
        val settings = buildMap {
            value.settings[VRR]?.let { put(VRR, it) }
            value.choicesAt?.let { put(CHOICES_AT, it.toEpochMilli().toString()) }
            if (value.localChoices) put(LOCAL_CHOICES, "true")
            value.ride?.let { ride ->
                ride.liveObservedAt?.let { put(OBSERVED, it.toEpochMilli().toString()) }
                if (ride.sourceId.isNotBlank()) put(SOURCE, ride.sourceId.take(128))
                if (ride.dataAgeSeconds >= 0L) put(DATA_AGE, ride.dataAgeSeconds.toString())
                ride.positionEstimate?.let { put(POSITION_ESTIMATE, it.encode()) }
                ride.plannedBoardingAt?.let { put(PLANNED_BOARDING, it.toEpochMilli().toString()) }
                ride.plannedTerminalAt?.let { put(PLANNED_TERMINAL, it.toEpochMilli().toString()) }
                if (ride.timeState.isNotEmpty()) put(TIME_STATE, ride.timeState)
            }
            putAll(value.settings.filterKeys { it !in metadata })
        }
        out.writeInt(settings.size.coerceAtMost(limits.settings))
        settings.entries.take(limits.settings).forEach { text(it.key); text(it.value) }
        text(value.message)
        val tile = if (limits.includeTile) value.tile else null
        out.writeBoolean(tile != null)
        tile?.let {
            text(it.kind); text(it.id); text(it.title); text(it.line); text(it.destination)
            out.writeBoolean(it.at != null); it.at?.let { at -> out.writeLong(at.toEpochMilli()) }
            out.writeBoolean(it.live); out.writeLong(it.fetchedAt.toEpochMilli())
        }
        out.writeBoolean(value.ride != null)
        value.ride?.let { ride ->
            val snapshot = WatchProtocol.encodeV1(ride)
            out.writeInt(snapshot.size); out.write(snapshot)
        }
    }

    fun decode(bytes: ByteArray): WatchLibrary = read(bytes) { input ->
        val sent = Instant.ofEpochMilli(input.readLong())
        val entries = List(input.count(60)) { WatchEntry(input.text(), input.text(), input.text(), input.text()) }
        val selected = input.text()
        val departures = List(input.count(12)) { WatchDeparture(input.text(), input.text(), input.text(),
            if (input.readBoolean()) Instant.ofEpochMilli(input.readLong()) else null, input.readBoolean(), input.readBoolean()) }
        val targets = List(input.count(150)) { WatchTarget(input.readInt().also { require(it in 0..1000) }, input.text()) }
        val settings = List(input.count(64)) { input.text() to input.text() }.toMap()
        val message = input.text()
        val tile = if (input.available() > 0 && input.readBoolean()) WatchTile(input.text(), input.text(), input.text(),
            input.text(), input.text(), if (input.readBoolean()) Instant.ofEpochMilli(input.readLong()) else null,
            input.readBoolean(), Instant.ofEpochMilli(input.readLong())) else null
        val ride = if (input.available() > 0 && input.readBoolean()) {
            val size = input.count(WatchProtocol.MAX_BYTES)
            WatchProtocol.decode(ByteArray(size).also(input::readFully))
        } else null
        val positionEstimate = WatchPositionEstimate.decode(settings[POSITION_ESTIMATE])
        fun planned(key: String) = settings[key]?.toLongOrNull()?.let(Instant::ofEpochMilli)
        WatchLibrary(sent, entries, selected, departures, targets, settings - metadata, message, tile,
            ride?.copy(
                positionEstimate = positionEstimate,
                plannedBoardingAt = planned(PLANNED_BOARDING) ?: ride.plannedBoardingAt,
                plannedTerminalAt = planned(PLANNED_TERMINAL) ?: ride.plannedTerminalAt,
                timeState = settings[TIME_STATE] ?: ride.timeState,
                liveObservedAt = planned(OBSERVED) ?: ride.liveObservedAt,
                sourceId = settings[SOURCE] ?: ride.sourceId,
                dataAgeSeconds = settings[DATA_AGE]?.toLongOrNull() ?: ride.dataAgeSeconds
            ), choicesAt = planned(CHOICES_AT), localChoices = settings[LOCAL_CHOICES] == "true")
    }

    fun encodeCommand(command: WatchCommand): ByteArray {
        require(command.action in actions)
        return write { it.text(command.action); it.text(command.id); it.text(command.journey); it.text(command.contextId) }
    }

    fun decodeCommand(bytes: ByteArray): WatchCommand = read(bytes) {
        val action = it.text(); val id = it.text(); val journey = it.text()
        WatchCommand(action, id, journey, if (it.available() > 0) it.text() else "").also { command -> require(command.action in actions) }
    }

    private fun write(body: (DataOutputStream) -> Unit): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out -> out.writeInt(1); body(out) }
    }.toByteArray().also { require(it.size <= MAX_BYTES) }
    private fun <T> read(bytes: ByteArray, body: (DataInputStream) -> T): T {
        require(bytes.size <= MAX_BYTES)
        return DataInputStream(ByteArrayInputStream(bytes)).use {
            require(it.readInt() == 1)
            body(it).also { _ -> require(it.available() == 0) }
        }
    }
    private fun DataOutputStream.text(value: String) { writeUTF(value.take(768)) }
    private fun DataInputStream.text(): String = readUTF().also { require(it.length <= 768) }
    private fun DataInputStream.count(max: Int) = readInt().also { require(it in 0..max) }
}

package de.luca.mitfahrt.shared

import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import java.io.*
import java.time.Instant

data class WatchRide(
    val sentAt: Instant,
    val active: Boolean = false,
    val running: Boolean = false,
    val fetchedAt: Instant? = null,
    val line: String = "",
    val destination: String = "",
    val nextStop: String = "",
    val boarded: Boolean = false,
    val boardingAt: Instant? = null,
    val boardingIsArrival: Boolean = false,
    val terminalAt: Instant? = null,
    val source: String = "",
    val delay: String = "",
    val demo: Boolean = false,
    val cancelled: Boolean = false,
    val refreshFailed: Boolean = false,
    val plannedBoardingAt: Instant? = null,
    val plannedTerminalAt: Instant? = null,
    val liveObservedAt: Instant? = null,
    val sourceId: String = "",
    val timeState: String = "",
    val dataAgeSeconds: Long = -1L,
    val positionEstimate: WatchPositionEstimate? = null
) {
    /** Republishing a snapshot must never extend the life of an older observation. */
    fun freshnessAnchor(): Instant = listOfNotNull(sentAt, fetchedAt, liveObservedAt).minOrNull() ?: sentAt

    fun stale(now: Instant): Boolean = !running || refreshFailed || fetchedAt == null ||
        now.epochSecond - fetchedAt.epochSecond !in -60..120 ||
        liveObservedAt?.let { now.epochSecond - it.epochSecond !in -60..120 } == true ||
        now.epochSecond - sentAt.epochSecond !in -60..120

    fun hasV2Metadata(): Boolean = plannedBoardingAt != null || plannedTerminalAt != null ||
        liveObservedAt != null || sourceId.isNotEmpty() || timeState.isNotEmpty() || dataAgeSeconds >= 0L

    fun resolvedTimeState(): ResolvedTimeState? = ResolvedTimeState.entries.firstOrNull { it.name == timeState }

    fun usablePositionEstimate(now: Instant): WatchPositionEstimate? =
        positionEstimate?.takeIf {
            active && running && !demo && !cancelled &&
                now.epochSecond - sentAt.epochSecond in -60..120 &&
                !now.isBefore(it.measuredAt.minusSeconds(15)) && now < it.expiresAt
        }

    fun plannedTargetAt(): Instant? = if (boarded) plannedTerminalAt else plannedBoardingAt

    fun liveTargetAt(): Instant? = if (boarded) {
        val resolved = resolvedTimeState()
        terminalAt?.takeIf { resolved == null || resolved == ResolvedTimeState.LIVE || resolved == ResolvedTimeState.DEMO }
    } else {
        boardingAt
    }
}

object WatchProtocol {
    const val PATH = "/mitfahrt/ride/v1"
    const val PATH_V2 = "/mitfahrt/ride/v2"
    const val REQUEST = "/mitfahrt/request/v1"
    const val MAX_BYTES = 8192
    const val VERSION_V1 = 1
    const val VERSION_V2 = 2

    fun encode(ride: WatchRide): ByteArray = if (ride.hasV2Metadata()) encodeV2(ride) else encodeV1(ride)

    fun encodeV1(ride: WatchRide): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION_V1)
            writeV1Fields(out, ride)
        }
    }.toByteArray().also { require(it.size <= MAX_BYTES) }

    fun encodeV2(ride: WatchRide): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION_V2)
            writeV1Fields(out, ride)
            out.instant(ride.plannedBoardingAt)
            out.instant(ride.plannedTerminalAt)
            out.instant(ride.liveObservedAt)
            out.writeUTF(ride.sourceId.take(128))
            out.writeUTF(ride.timeState.take(64))
            out.writeLong(ride.dataAgeSeconds)
        }
    }.toByteArray().also { require(it.size <= MAX_BYTES) }

    fun decode(bytes: ByteArray): WatchRide {
        require(bytes.size <= MAX_BYTES)
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val version = input.readInt()
            require(version == VERSION_V1 || version == VERSION_V2) { "Unsupported watch protocol" }
            val sentAt = Instant.ofEpochMilli(input.readLong())
            val active = input.readBoolean()
            val running = input.readBoolean()
            val fetchedAt = input.instant()
            val line = input.readUTF()
            val destination = input.readUTF()
            val nextStop = input.readUTF()
            val boarded = input.readBoolean()
            val boardingAt = input.instant()
            val boardingIsArrival = input.readBoolean()
            val terminalAt = input.instant()
            val source = input.readUTF()
            val delay = input.readUTF()
            val demo = input.readBoolean()
            val cancelled = input.readBoolean()
            val refreshFailed = input.readBoolean()
            if (version == VERSION_V1) {
                WatchRide(
                    sentAt = sentAt, active = active, running = running, fetchedAt = fetchedAt,
                    line = line, destination = destination, nextStop = nextStop, boarded = boarded,
                    boardingAt = boardingAt, boardingIsArrival = boardingIsArrival, terminalAt = terminalAt,
                    source = source, delay = delay, demo = demo, cancelled = cancelled, refreshFailed = refreshFailed
                ).also { require(input.available() == 0) }
            } else {
                WatchRide(
                    sentAt = sentAt, active = active, running = running, fetchedAt = fetchedAt,
                    line = line, destination = destination, nextStop = nextStop, boarded = boarded,
                    boardingAt = boardingAt, boardingIsArrival = boardingIsArrival, terminalAt = terminalAt,
                    source = source, delay = delay, demo = demo, cancelled = cancelled, refreshFailed = refreshFailed,
                    plannedBoardingAt = input.instant(),
                    plannedTerminalAt = input.instant(),
                    liveObservedAt = input.instant(),
                    sourceId = input.readUTF(),
                    timeState = input.readUTF(),
                    dataAgeSeconds = input.readLong()
                ).also { require(input.available() == 0) }
            }
        }
    }

    private fun writeV1Fields(out: DataOutputStream, ride: WatchRide) {
        out.writeLong(ride.sentAt.toEpochMilli())
        out.writeBoolean(ride.active); out.writeBoolean(ride.running)
        out.instant(ride.fetchedAt)
        listOf(ride.line, ride.destination, ride.nextStop).forEach { out.writeUTF(it.take(256)) }
        out.writeBoolean(ride.boarded); out.instant(ride.boardingAt)
        out.writeBoolean(ride.boardingIsArrival); out.instant(ride.terminalAt)
        out.writeUTF(ride.source.take(256)); out.writeUTF(ride.delay.take(256))
        out.writeBoolean(ride.demo); out.writeBoolean(ride.cancelled); out.writeBoolean(ride.refreshFailed)
    }

    private fun DataOutputStream.instant(value: Instant?) { writeBoolean(value != null); value?.let { writeLong(it.toEpochMilli()) } }
    private fun DataInputStream.instant(): Instant? = if (readBoolean()) Instant.ofEpochMilli(readLong()) else null
}

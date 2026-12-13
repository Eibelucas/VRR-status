package de.luca.mitfahrt.data.gtfs

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import de.luca.mitfahrt.R
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import de.luca.mitfahrt.shared.transit.PickupMode

/** Keep diagnostics stable and free of feed content. Translate only for the current UI. */
enum class GtfsIssue(@StringRes val text: Int = 0, @PluralsRes val limitText: Int = 0) {
    CLEAR_FAILED(R.string.gtfs_error_clear_failed),
    FOLDER(R.string.gtfs_error_folder),
    STAGING(R.string.gtfs_error_staging),
    OUTDATED(R.string.gtfs_error_outdated),
    ZIP_SIZE(R.string.gtfs_error_zip_size),
    INVALID_ZIP(R.string.gtfs_error_invalid_zip),
    ENTRIES(limitText = R.plurals.gtfs_error_entries),
    DUPLICATE(R.string.gtfs_error_duplicate),
    UNPACKED(R.string.gtfs_error_unpacked),
    CORRUPT(R.string.gtfs_error_corrupt),
    REQUIRED(R.string.gtfs_error_required),
    CALENDAR(R.string.gtfs_error_calendar),
    SERVICE(R.string.gtfs_error_service),
    TRIPS(R.string.gtfs_error_trips),
    STOPS(R.string.gtfs_error_stops),
    DEPARTURES(R.string.gtfs_error_departures),
    ZONE(R.string.gtfs_error_zone),
    ZONES(R.string.gtfs_error_zones),
    RANGE(R.string.gtfs_error_range),
    TRIP_LIMIT(limitText = R.plurals.gtfs_error_trip_limit),
    STOP_LIMIT(limitText = R.plurals.gtfs_error_stop_limit),
    BACKUP(R.string.gtfs_error_backup),
    REPLACE_FAILED(R.string.gtfs_error_replace_failed),
    ACTIVATE_FAILED(R.string.gtfs_error_activate_failed),
    PATH_INVALID(R.string.gtfs_error_path_invalid),
    PATH_EMPTY(R.string.gtfs_error_path_empty),
    PATH_UNSAFE(R.string.gtfs_error_path_unsafe),
    PATH_DEPTH(R.string.gtfs_error_path_depth),
    OPEN_FAILED(R.string.gtfs_error_open_failed),
    ENTRY_LIMIT(R.string.gtfs_error_entry_limit),
    READ_FAILED(R.string.gtfs_error_read_failed)
}

class GtfsImportException(val issue: GtfsIssue, vararg val details: Any) : Exception(issue.name)

sealed interface GtfsImportMessage {
    data class Imported(val feed: GtfsFeedMetadata) : GtfsImportMessage
    data object Removed : GtfsImportMessage
    data class Failure(val issue: GtfsIssue, val details: List<Any> = emptyList()) : GtfsImportMessage
}

/** Resource limits guarding local GTFS ZIP ingestion against zip bombs and oversized feeds. */
data class GtfsImportLimits(
    val maxZipBytes: Long = 50L * 1024 * 1024,
    val maxUnpackedBytes: Long = 200L * 1024 * 1024,
    val maxEntryBytes: Long = 100L * 1024 * 1024,
    val maxEntries: Int = 200,
    val maxStops: Int = 100_000,
    val maxTrips: Int = 500_000
)

/** Metadata and validity bounds for the active imported local GTFS schedule. */
data class GtfsFeedMetadata(
    val feedId: String,
    val fileName: String,
    val publisherName: String,
    val feedVersion: String,
    val agencyName: String,
    val timezone: String,
    val validFrom: LocalDate,
    val validTo: LocalDate,
    val licenseInfo: String,
    val importedAt: Instant,
    val stopCount: Int,
    val routeCount: Int,
    val tripCount: Int,
    val stopTimeCount: Int,
    /** Boardable stop times requiring booking/call (Rufbus/AST/`pickup_type` 2–3). */
    val onDemandCount: Int = 0,
    /** Stop times excluded from boards because `pickup_type == 1` (no boarding). */
    val noPickupCount: Int = 0,
    /** Largest time on an active trip on the final service day. Missing in older indexes. */
    val finalServiceSeconds: Int = 0
) {
    val bookingRequiredCount: Int get() = onDemandCount
    val zoneId: ZoneId
        get() = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.of("Europe/Berlin"))

    /** Keep the final service day's overnight trips without admitting later service dates. */
    val validUntilInstant: Instant
        get() = maxOf(validTo.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1),
            GtfsTime.toInstant(validTo, finalServiceSeconds, zoneId))

    fun isExpired(now: Instant): Boolean = now.isAfter(validUntilInstant)

    fun isNotYetValid(now: Instant): Boolean =
        now.isBefore(validFrom.atStartOfDay(zoneId).toInstant())

    val sourceDisplayName: String
        get() {
            val label = publisherName.ifBlank { agencyName }.trim()
            return if (label.isNotEmpty()) "GTFS lokal · $label" else "GTFS lokal"
        }
}

internal fun GtfsFeedMetadata.localizedName(strings: android.content.res.Resources): String {
    val label = publisherName.ifBlank { agencyName }.trim()
    return if (label.isEmpty()) strings.getString(R.string.search_gtfs_plain)
        else strings.getString(R.string.search_gtfs_name, label)
}

/** Whether the imported timetable can supply the current offline departure board. */
enum class GtfsModeStatus {
    ONLINE_WITHOUT_IMPORT,
    STORED_IN_OTHER_MODE,
    LOCAL_WITHOUT_IMPORT,
    LOCAL_UPCOMING,
    LOCAL_EXPIRED,
    LOCAL_CURRENT;

    companion object {
        fun resolve(usingLocalMode: Boolean, feed: GtfsFeedMetadata?, now: Instant): GtfsModeStatus = when {
            !usingLocalMode && feed == null -> ONLINE_WITHOUT_IMPORT
            !usingLocalMode -> STORED_IN_OTHER_MODE
            feed == null -> LOCAL_WITHOUT_IMPORT
            feed.isNotYetValid(now) -> LOCAL_UPCOMING
            feed.isExpired(now) -> LOCAL_EXPIRED
            else -> LOCAL_CURRENT
        }
    }
}

/** Checked but not activated. Examples are labels only, not a second copy of the timetable. */
data class GtfsImportPreview(
    val metadata: GtfsFeedMetadata,
    val stopExamples: List<String>,
    val routeExamples: List<String> = emptyList()
) {
    fun wouldReplaceUsableSchedule(active: GtfsFeedMetadata?, now: Instant): Boolean =
        active != null && !active.isNotYetValid(now) && !active.isExpired(now) &&
            (metadata.isNotYetValid(now) || metadata.isExpired(now))
}

data class GtfsStop(
    val stopId: String,
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val platformCode: String = "",
    val parentStation: String = ""
)

/** Prefer the structured code; only fall back to an explicitly labelled suffix in the stop name. */
internal object GtfsPlatformCode {
    private val labelledSuffix = Regex(
        """(?:^|[\s,;])(Bussteig|Steig|Bstg?|Gleis)[.\s:-]*([0-9]+[a-z]?)$""",
        RegexOption.IGNORE_CASE
    )

    fun resolve(code: String, stopName: String): String {
        if (code.isNotBlank()) return code.trim()
        val match = labelledSuffix.find(stopName.trim()) ?: return ""
        val prefix = if (match.groupValues[1].equals("Gleis", ignoreCase = true)) "Gleis" else "Steig"
        return "$prefix ${match.groupValues[2]}"
    }
}

data class GtfsCalendarRule(
    val serviceId: String,
    val weekdayMask: Int,
    val startDate: LocalDate,
    val endDate: LocalDate
)

data class GtfsScheduledDeparture(
    val tripId: String,
    val line: String,
    val destination: String,
    val stopId: String,
    val stopName: String,
    val platform: String,
    val departureInstant: Instant,
    val serviceDate: LocalDate,
    /** Explicit feed pickup semantics; never inferred from the stop name. */
    val pickupMode: PickupMode = PickupMode.REGULAR,
    /** Number of distinct platforms known for this stop/parent station (0 = unknown). */
    val platformCount: Int = 0,
    val stopSequence: Int = -1
) {
    val bookingRequired: Boolean get() = pickupMode.bookingRequired
}

/** One retained stop of a trip, including the terminal that is not offered as a departure. */
data class GtfsTripStop(
    val tripId: String,
    val sequence: Int,
    val stopId: String,
    val stopName: String,
    val arrivalInstant: Instant?,
    val departureInstant: Instant?,
    val platform: String,
    val pickupMode: PickupMode = PickupMode.REGULAR
)

/** Validates ZIP entry paths strictly against path traversal and unsafe characters. */
object GtfsPathSafety {
    val supportedFiles: Set<String> = setOf(
        "stops.txt",
        "routes.txt",
        "trips.txt",
        "stop_times.txt",
        "calendar.txt",
        "calendar_dates.txt",
        "feed_info.txt",
        "agency.txt",
        "translations.txt",
        "attributions.txt",
        "licenses.txt"
    )

    /**
     * Validates [rawName] and returns the normalized lowercase GTFS filename if supported, or
     * `null` for benign directory entries or unsupported optional GTFS files (e.g. `shapes.txt`).
     * Throws [GtfsImportException] on any path traversal, absolute path, backslash, or deep nesting.
     */
    fun validateAndNormalizeEntry(rawName: String): String? {
        if (rawName.isBlank() ||
            rawName.any { it == '\u0000' || it.isISOControl() } ||
            rawName.startsWith("/") ||
            rawName.contains('\\') ||
            rawName.contains(':')
        ) {
            throw GtfsImportException(GtfsIssue.PATH_INVALID, rawName)
        }
        val trimmed = rawName.removeSuffix("/")
        if (trimmed.isEmpty()) {
            throw GtfsImportException(GtfsIssue.PATH_EMPTY)
        }
        val segments = trimmed.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            throw GtfsImportException(GtfsIssue.PATH_UNSAFE, rawName)
        }
        if (segments.size > 2) {
            throw GtfsImportException(GtfsIssue.PATH_DEPTH, rawName)
        }
        if (rawName.endsWith("/")) return null
        val fileName = segments.last().lowercase(Locale.ROOT)
        return fileName.takeIf { it in supportedFiles }
    }
}

/** RFC 4180 CSV line parser handling quoted values, escaped quotes, and UTF-8 BOM. */
object GtfsCsv {
    fun stripBom(line: String): String =
        if (line.startsWith('\uFEFF')) line.substring(1) else line

    /**
     * Reads one logical CSV record, joining physical lines while a quoted field is still open.
     * Needed for feeds that embed newlines inside quoted stop names or headsigns.
     */
    fun readRecord(reader: java.io.BufferedReader): String? {
        val record = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: return record.toString().takeIf { it.isNotEmpty() }
            if (record.isNotEmpty()) record.append('\n')
            record.append(line)
            if (isCompleteRecord(record)) return record.toString()
        }
    }

    private fun isCompleteRecord(text: CharSequence): Boolean {
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            if (text[i] == '"') {
                if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            }
            i++
        }
        return !inQuotes
    }

    fun parseLine(rawLine: String): List<String> {
        val out = ArrayList<String>(8)
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < rawLine.length) {
            val ch = rawLine[i]
            when {
                inQuotes && ch == '"' -> {
                    if (i + 1 < rawLine.length && rawLine[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                }
                !inQuotes && ch == '"' -> inQuotes = true
                !inQuotes && ch == ',' -> {
                    out += current.toString()
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
            i++
        }
        out += current.toString()
        return out
    }
}

/** Parses GTFS `HH:MM:SS` times (including `>= 24:00:00`) and resolves them to [Instant]. */
object GtfsTime {
    fun parseSeconds(raw: String): Int? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val parts = text.split(':')
        if (parts.size != 3) return null
        val hours = parts[0].toIntOrNull() ?: return null
        val minutes = parts[1].toIntOrNull() ?: return null
        val seconds = parts[2].toIntOrNull() ?: return null
        if (hours !in 0..47 || minutes !in 0..59 || seconds !in 0..59) return null
        return hours * 3600 + minutes * 60 + seconds
    }

    /** Per GTFS specification: service day starts 12 hours before noon in [zone]. */
    fun toInstant(serviceDate: LocalDate, seconds: Int, zone: ZoneId): Instant {
        val serviceOrigin = serviceDate.atTime(12, 0).atZone(zone).minusHours(12).toInstant()
        return serviceOrigin.plusSeconds(seconds.toLong())
    }

    fun parseDate(raw: String): LocalDate? {
        val text = raw.trim()
        if (text.length != 8) return null
        return runCatching { LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
    }
}

/** Evaluates GTFS `calendar.txt` + `calendar_dates.txt` exception rules. */
object GtfsCalendarEvaluator {
    fun weekdayBit(day: DayOfWeek): Int = when (day) {
        DayOfWeek.MONDAY -> 1 shl 0
        DayOfWeek.TUESDAY -> 1 shl 1
        DayOfWeek.WEDNESDAY -> 1 shl 2
        DayOfWeek.THURSDAY -> 1 shl 3
        DayOfWeek.FRIDAY -> 1 shl 4
        DayOfWeek.SATURDAY -> 1 shl 5
        DayOfWeek.SUNDAY -> 1 shl 6
    }

    fun isServiceActive(
        serviceId: String,
        date: LocalDate,
        rules: Map<String, GtfsCalendarRule>,
        exceptions: Map<Pair<String, LocalDate>, Int>
    ): Boolean {
        val exception = exceptions[serviceId to date]
        if (exception != null) {
            return exception == 1
        }
        val rule = rules[serviceId] ?: return false
        if (date.isBefore(rule.startDate) || date.isAfter(rule.endDate)) return false
        return (rule.weekdayMask and weekdayBit(date.dayOfWeek)) != 0
    }
}

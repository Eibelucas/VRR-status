package de.luca.mitfahrt.data.gtfs

import android.content.Context
import de.luca.mitfahrt.shared.transit.PickupMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.abs

/**
 * Operator-independent local GTFS importer and offline query index.
 *
 * All validation, ZIP bomb protection, path-safety checks, and stop-time bucketing happen inside an
 * isolated staging directory. A previous index can be restored if activation is interrupted.
 */
class LocalGtfsStore(
    private val rootDir: File,
    private val limits: GtfsImportLimits = GtfsImportLimits(),
    private val clock: () -> Instant = Instant::now
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "local_gtfs"))

    private val activeDir = File(rootDir, "active")
    private val previousDir = File(rootDir, "previous")
    private val activeIndexLock = Any()
    private data class StagedImport(val directory: File, val preview: GtfsImportPreview)
    private var staged: StagedImport? = null
    private var cachedFeedId: String? = null
    private var cachedStops: List<GtfsStop> = emptyList()
    private val mutableMetadata = MutableStateFlow(restoreActiveIndex())
    val metadata: StateFlow<GtfsFeedMetadata?> = mutableMetadata.asStateFlow()

    fun currentMetadata(): GtfsFeedMetadata? = mutableMetadata.value

    @Synchronized
    fun clear() {
        discardPreview()
        // Remove the recovery copy before clearing so a later launch cannot restore deleted data.
        synchronized(activeIndexLock) {
            if (!previousDir.deleteRecursively() || !activeDir.deleteRecursively()) {
                throw GtfsImportException("Der lokale Fahrplan konnte nicht vollständig entfernt werden.")
            }
            cachedFeedId = null
            cachedStops = emptyList()
            mutableMetadata.value = null
        }
    }

    @Synchronized
    fun importZip(
        input: InputStream,
        fileName: String = "gtfs.zip",
        importedAt: Instant = clock()
    ): GtfsFeedMetadata = activatePreview(prepareZip(input, fileName, importedAt))

    @Synchronized
    fun prepareZip(
        input: InputStream,
        fileName: String = "gtfs.zip",
        importedAt: Instant = clock()
    ): GtfsImportPreview {
        discardPreview()
        if (!rootDir.isDirectory && !rootDir.mkdirs()) {
            throw GtfsImportException("Lokales GTFS-Verzeichnis konnte nicht erstellt werden.")
        }
        // A killed process may leave one unconfirmed import. It can never become active on restart.
        rootDir.listFiles()?.filter { it.name.startsWith("staging-") }?.forEach { it.deleteRecursively() }
        val stagingDir = File(rootDir, "staging-${UUID.randomUUID()}")
        try {
            if (!stagingDir.mkdirs()) {
                throw GtfsImportException("Temporäres GTFS-Verzeichnis konnte nicht erstellt werden.")
            }
            val zipFile = File(stagingDir, "input.zip")
            copyBoundedZip(input, zipFile)

            val rawDir = File(stagingDir, "raw").apply { mkdirs() }
            extractValidatedEntries(zipFile, rawDir)
            zipFile.delete()

            val indexDir = File(stagingDir, "index").apply { mkdirs() }
            val (builtMetadata, routeExamples) = buildIndex(rawDir, indexDir, fileName, importedAt)
            rawDir.deleteRecursively()

            val stopExamples = File(indexDir, "stops.tsv").useLines { lines ->
                lines.mapNotNull(::decodeStopLine).map { it.name }.distinct().take(6).toList()
            }
            return GtfsImportPreview(builtMetadata, stopExamples, routeExamples).also {
                staged = StagedImport(stagingDir, it)
            }
        } finally {
            if (staged?.directory != stagingDir) stagingDir.deleteRecursively()
        }
    }

    @Synchronized
    fun activatePreview(preview: GtfsImportPreview): GtfsFeedMetadata {
        val candidate = staged?.takeIf { it.preview === preview }
            ?: throw GtfsImportException("Diese Vorschau ist nicht mehr verfügbar. Wähle die Datei neu aus.")
        synchronized(activeIndexLock) {
            swapActiveIndex(File(candidate.directory, "index"))
            cachedFeedId = null
            cachedStops = emptyList()
            mutableMetadata.value = candidate.preview.metadata
        }
        discardPreview()
        return candidate.preview.metadata
    }

    @Synchronized
    fun discardPreview() {
        staged?.directory?.deleteRecursively()
        staged = null
    }

    fun searchStops(query: String, limit: Int = 30): List<GtfsStop> = synchronized(activeIndexLock) {
        val stopsFile = File(activeDir, "stops.tsv")
        if (!stopsFile.isFile) return emptyList()
        val terms = normalizeSearch(query).split(' ').filter(String::isNotBlank)
        if (terms.isEmpty()) return emptyList()
        val results = mutableListOf<GtfsStop>()
        stopsFile.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence().forEach { line ->
                if (line.isBlank()) return@forEach
                val stop = decodeStopLine(line) ?: return@forEach
                val haystack = normalizeSearch("${stop.name} ${stop.stopId}")
                if (terms.all { it in haystack }) {
                    results += stop
                    if (results.size >= limit) return results
                }
            }
        }
        return results
    }

    fun nextDepartures(
        stopId: String,
        now: Instant = clock(),
        horizon: Duration = Duration.ofHours(6),
        limit: Int = 25
    ): List<GtfsScheduledDeparture> = synchronized(activeIndexLock) {
        val meta = readMetadataFromDisk() ?: return emptyList()
        if (meta.isExpired(now) || meta.isNotYetValid(now)) return emptyList()

        val allStops = loadAllStops()
        val matchedStopIds = linkedSetOf(sanitizeField(stopId))
        val stopNamesById = linkedMapOf<String, String>()
        val stopPlatformsById = linkedMapOf<String, String>()
        allStops.forEach { stop ->
            stopNamesById[stop.stopId] = stop.name
            stopPlatformsById[stop.stopId] = GtfsPlatformCode.resolve(stop.platformCode, stop.name)
            if (stop.parentStation == stopId) {
                matchedStopIds += stop.stopId
            }
        }
        if (matchedStopIds.isEmpty()) return emptyList()
        val platformCounts = platformCounts(allStops)

        val (rules, exceptions) = loadServices() ?: return emptyList()
        val zone = meta.zoneId
        val windowStart = now.minusSeconds(60)
        val windowEnd = now.plus(horizon)

        // Include previous service date to resolve overnight trips with >= 24:00:00 times.
        val windowStartDate = windowStart.atZone(zone).toLocalDate()
        val windowEndDate = windowEnd.atZone(zone).toLocalDate()
        val candidateDates = buildList {
            var cursor = windowStartDate.minusDays(1)
            while (!cursor.isAfter(windowEndDate)) {
                if (cursor in meta.validFrom..meta.validTo) add(cursor)
                cursor = cursor.plusDays(1)
            }
        }

        val allServiceIds = (rules.keys + exceptions.keys.map { it.first }).toSet()
        val activeServicesByDate = candidateDates.associateWith { date ->
            allServiceIds.filterTo(hashSetOf()) { serviceId ->
                GtfsCalendarEvaluator.isServiceActive(serviceId, date, rules, exceptions)
            }
        }
        if (activeServicesByDate.values.all { it.isEmpty() }) return emptyList()

        val bucketIndices = matchedStopIds.mapTo(linkedSetOf()) { bucketIndex(sanitizeField(it)) }
        val results = mutableListOf<GtfsScheduledDeparture>()
        for (bucket in bucketIndices) {
            val file = File(activeDir, "buckets/b%02d.tsv".format(bucket))
            if (!file.isFile) continue
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                reader.lineSequence().forEach { line ->
                    if (line.isBlank()) return@forEach
                    val cols = line.split('\t')
                    if (cols.size < 7) return@forEach
                    val rowStopId = sanitizeField(cols[0])
                    if (rowStopId !in matchedStopIds) return@forEach
                    val serviceId = cols[1]
                    val depSeconds = cols[2].toIntOrNull() ?: return@forEach
                    val lineName = cols[3]
                    val destination = cols[4]
                    // Legacy indexes stored stop_headsign in column 5; it is not a platform.
                    val platform = stopPlatformsById[rowStopId].orEmpty()
                    val tripId = cols[6]
                    val pickupMode = pickupModeOf(cols.getOrNull(7)?.toIntOrNull())
                    val stopSequence = cols.getOrNull(8)?.toIntOrNull() ?: -1

                    candidateDates.forEach { serviceDate ->
                        if (serviceId !in activeServicesByDate[serviceDate].orEmpty()) return@forEach
                        val instant = GtfsTime.toInstant(serviceDate, depSeconds, zone)
                        if (!instant.isBefore(windowStart) && !instant.isAfter(windowEnd)) {
                            results += GtfsScheduledDeparture(
                                tripId = tripId,
                                line = lineName,
                                destination = destination,
                                stopId = rowStopId,
                                stopName = stopNamesById[rowStopId] ?: rowStopId,
                                platform = platform,
                                departureInstant = instant,
                                serviceDate = serviceDate,
                                pickupMode = pickupMode,
                                platformCount = platformCounts[rowStopId] ?: 0,
                                stopSequence = stopSequence
                            )
                        }
                    }
                }
            }
        }
        return results
            .sortedBy { it.departureInstant }
            .take(limit)
    }

    /**
     * All retained stops of a trip, including the terminal that is deliberately not shown as a
     * departure. Used for transfer checks and journey companions without re-reading the ZIP.
     */
    fun tripStops(tripId: String, serviceDate: LocalDate): List<GtfsTripStop> = synchronized(activeIndexLock) {
        val meta = readMetadataFromDisk() ?: return emptyList()
        val key = sanitizeField(tripId)
        val file = File(activeDir, "trip_stops/t%02d.tsv".format(bucketIndex(key)))
        if (!file.isFile) return emptyList()
        val stops = loadAllStops().associateBy { it.stopId }
        val zone = meta.zoneId
        val out = mutableListOf<GtfsTripStop>()
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence().forEach { line ->
                if (line.isBlank()) return@forEach
                val cols = line.split('\t')
                if (cols.size < 6 || cols[0] != key) return@forEach
                val sequence = cols[1].toIntOrNull() ?: return@forEach
                val stopId = cols[2]
                if (stopId.isBlank()) return@forEach
                val arrival = cols[3].toIntOrNull()?.let { GtfsTime.toInstant(serviceDate, it, zone) }
                val departure = cols[4].toIntOrNull()?.let { GtfsTime.toInstant(serviceDate, it, zone) }
                if (arrival == null && departure == null) return@forEach
                val stop = stops[stopId]
                out += GtfsTripStop(
                    tripId = key,
                    sequence = sequence,
                    stopId = stopId,
                    stopName = stop?.name ?: stopId,
                    arrivalInstant = arrival,
                    departureInstant = departure,
                    platform = stop?.let { GtfsPlatformCode.resolve(it.platformCode, it.name) }.orEmpty(),
                    pickupMode = pickupModeOf(cols[5].toIntOrNull())
                )
            }
        }
        out.sortedBy { it.sequence }
    }

    private fun platformCounts(stops: List<GtfsStop>): Map<String, Int> {
        val groups = linkedMapOf<String, MutableSet<String>>()
        stops.forEach { stop ->
            val group = stop.parentStation.ifBlank { stop.stopId }
            val code = GtfsPlatformCode.resolve(stop.platformCode, stop.name)
            if (code.isNotBlank()) groups.getOrPut(group) { linkedSetOf() }.add(code)
        }
        if (groups.isEmpty()) return emptyMap()
        return stops.associate { stop ->
            stop.stopId to (groups[stop.parentStation.ifBlank { stop.stopId }]?.size ?: 0)
        }
    }

    private fun pickupModeOf(raw: Int?): PickupMode = when (raw) {
        1 -> PickupMode.NO_PICKUP
        2 -> PickupMode.PHONE_BOOKING
        3 -> PickupMode.DRIVER_COORDINATION
        else -> PickupMode.REGULAR
    }

    private fun copyBoundedZip(input: InputStream, target: File) {
        var totalBytes = 0L
        val buffer = ByteArray(16 * 1024)
        var headerCount = 0
        val header = ByteArray(4)

        target.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                totalBytes += read
                if (totalBytes > limits.maxZipBytes) {
                    throw GtfsImportException(
                        "Die GTFS-ZIP-Datei überschreitet das Größenlimit von ${limits.maxZipBytes / (1024 * 1024)} MB."
                    )
                }
                var offset = 0
                while (headerCount < 4 && offset < read) {
                    header[headerCount++] = buffer[offset++]
                }
                out.write(buffer, 0, read)
            }
        }
        if (headerCount < 4 ||
            header[0] != 0x50.toByte() ||
            header[1] != 0x4B.toByte()
        ) {
            throw GtfsImportException("Die ausgewählte Datei ist kein gültiges ZIP-Archiv.")
        }
    }

    private fun extractValidatedEntries(zipFile: File, rawDir: File) {
        var entryCount = 0
        var totalUnpackedBytes = 0L
        val seenSupported = hashSetOf<String>()
        val buffer = ByteArray(16 * 1024)

        try {
            ZipInputStream(FileInputStream(zipFile)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    if (entryCount > limits.maxEntries) {
                        throw GtfsImportException("Das GTFS-Archiv enthält zu viele Einträge (max. ${limits.maxEntries}).")
                    }
                    val normalized = GtfsPathSafety.validateAndNormalizeEntry(entry.name)
                    if (normalized != null && !seenSupported.add(normalized)) {
                        throw GtfsImportException("Doppelte GTFS-Datei im Archiv: $normalized")
                    }

                    var entryBytes = 0L
                    val out = normalized?.let { File(rawDir, it).outputStream() }
                    try {
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            totalUnpackedBytes += read
                            if (entryBytes > limits.maxEntryBytes || totalUnpackedBytes > limits.maxUnpackedBytes) {
                                throw GtfsImportException(
                                    "Die entpackten GTFS-Daten überschreiten das Limit von ${limits.maxUnpackedBytes / (1024 * 1024)} MB."
                                )
                            }
                            out?.write(buffer, 0, read)
                        }
                    } finally {
                        out?.close()
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: GtfsImportException) {
            throw e
        } catch (e: Exception) {
            throw GtfsImportException("Das GTFS-ZIP-Archiv ist beschädigt und kann nicht gelesen werden.")
        }
    }

    private data class BuiltIndex(val metadata: GtfsFeedMetadata, val routeExamples: List<String>)

    private fun buildIndex(
        rawDir: File,
        indexDir: File,
        fileName: String,
        importedAt: Instant
    ): BuiltIndex {
        val stopsFile = File(rawDir, "stops.txt")
        val routesFile = File(rawDir, "routes.txt")
        val tripsFile = File(rawDir, "trips.txt")
        val stopTimesFile = File(rawDir, "stop_times.txt")
        val calendarFile = File(rawDir, "calendar.txt")
        val calendarDatesFile = File(rawDir, "calendar_dates.txt")

        if (!stopsFile.isFile || !routesFile.isFile || !tripsFile.isFile || !stopTimesFile.isFile) {
            throw GtfsImportException(
                "Unvollständiger GTFS-Feed: stops.txt, routes.txt, trips.txt und stop_times.txt sind erforderlich."
            )
        }
        if (!calendarFile.isFile && !calendarDatesFile.isFile) {
            throw GtfsImportException(
                "Unvollständiger GTFS-Feed: calendar.txt oder calendar_dates.txt ist erforderlich."
            )
        }

        val (agencyName, timezone) = parseAgency(File(rawDir, "agency.txt"))
        val feedInfo = parseFeedInfo(File(rawDir, "feed_info.txt"))
        val licenseInfo = parseLicense(File(rawDir, "licenses.txt"), File(rawDir, "attributions.txt"))

        val rules = if (calendarFile.isFile) parseCalendarRules(calendarFile) else emptyMap()
        val exceptions = if (calendarDatesFile.isFile) parseCalendarExceptions(calendarDatesFile) else emptyMap()
        if (rules.isEmpty() && exceptions.isEmpty()) {
            throw GtfsImportException("Der GTFS-Feed enthält keine gültigen Verkehrstage.")
        }

        val (validFrom, validTo) = resolveValidityRange(feedInfo, rules, exceptions)
        val translations = parseTranslations(File(rawDir, "translations.txt"))
        val routes = parseRoutes(routesFile, translations)
        val trips = parseTrips(tripsFile, routes, translations)
        if (trips.isEmpty()) {
            throw GtfsImportException("Der GTFS-Feed enthält keine gültigen Fahrten (trips.txt).")
        }

        val stopNames = writeStopsIndex(stopsFile, File(indexDir, "stops.tsv"), translations)
        val stopCount = stopNames.size
        if (stopCount <= 0) {
            throw GtfsImportException("Der GTFS-Feed enthält keine gültigen Haltestellen (stops.txt).")
        }

        val finalServices = trips.values.mapTo(hashSetOf()) { it.serviceId }.filterTo(hashSetOf()) {
            GtfsCalendarEvaluator.isServiceActive(it, validTo, rules, exceptions)
        }
        val (stopTimeCount, onDemandCount, noPickupCount, finalServiceSeconds) = writeStopTimesBuckets(
            finalServices = finalServices,
            stopTimesFile = stopTimesFile,
            trips = trips,
            stopNames = stopNames,
            bucketsDir = File(indexDir, "buckets").apply { mkdirs() },
            tripStopsDir = File(indexDir, "trip_stops").apply { mkdirs() }
        )
        if (stopTimeCount <= 0) {
            throw GtfsImportException("Der GTFS-Feed enthält keine gültigen Abfahrtszeiten (stop_times.txt).")
        }

        writeServicesJson(File(indexDir, "services.json"), rules, exceptions)

        val meta = GtfsFeedMetadata(
            feedId = UUID.randomUUID().toString(),
            fileName = fileName.take(120),
            publisherName = feedInfo.publisherName,
            feedVersion = feedInfo.version,
            agencyName = agencyName,
            timezone = timezone,
            validFrom = validFrom,
            validTo = validTo,
            licenseInfo = licenseInfo,
            importedAt = importedAt,
            stopCount = stopCount,
            routeCount = routes.size,
            tripCount = trips.size,
            stopTimeCount = stopTimeCount,
            onDemandCount = onDemandCount,
            noPickupCount = noPickupCount,
            finalServiceSeconds = finalServiceSeconds
        )
        writeMetadataJson(File(indexDir, "metadata.json"), meta)
        val routeExamples = routes.values.map { it.label }.asSequence()
            .filter { it.isNotBlank() }
            .distinct()
            .sortedWith(compareBy<String>({ it.toIntOrNull() ?: Int.MAX_VALUE }, { it.lowercase(Locale.ROOT) }, { it }))
            .take(6)
            .map { it.take(50) }
            .toList()
        return BuiltIndex(meta, routeExamples)
    }

    private fun parseAgency(file: File): Pair<String, String> {
        if (!file.isFile) return "" to DEFAULT_TIMEZONE
        var name = ""
        var timezone: String? = null
        readCsv(file) { row ->
            if (name.isEmpty()) name = row("agency_name")
            val tz = row("agency_timezone")
            if (tz.isNotBlank()) {
                runCatching { ZoneId.of(tz) }.getOrElse {
                    throw GtfsImportException("Ungültige Zeitzone in agency.txt: $tz")
                }
                if (timezone != null && timezone != tz) {
                    throw GtfsImportException("Uneinheitliche Zeitzonen in agency.txt")
                }
                timezone = tz
            }
        }
        return name to (timezone ?: DEFAULT_TIMEZONE)
    }

    private data class ParsedFeedInfo(
        val publisherName: String = "",
        val version: String = "",
        val startDate: LocalDate? = null,
        val endDate: LocalDate? = null
    )

    private fun parseFeedInfo(file: File): ParsedFeedInfo {
        if (!file.isFile) return ParsedFeedInfo()
        var parsed = ParsedFeedInfo()
        var readFirst = false
        readCsv(file) { row ->
            if (readFirst) return@readCsv
            readFirst = true
            parsed = ParsedFeedInfo(
                publisherName = row("feed_publisher_name"),
                version = row("feed_version"),
                startDate = GtfsTime.parseDate(row("feed_start_date")),
                endDate = GtfsTime.parseDate(row("feed_end_date"))
            )
        }
        return parsed
    }

    private fun parseLicense(licensesFile: File, attributionsFile: File): String {
        if (licensesFile.isFile) {
            var found = ""
            readCsv(licensesFile) { row ->
                if (found.isEmpty()) {
                    found = listOf(row("license_name"), row("license_id"), row("license_url"))
                        .firstOrNull { it.isNotBlank() }.orEmpty()
                }
            }
            if (found.isNotEmpty()) return found.take(240)
        }
        if (attributionsFile.isFile) {
            var found = ""
            readCsv(attributionsFile) { row ->
                if (found.isEmpty()) {
                    found = row("organization_name").ifBlank { row("attribution_url") }
                }
            }
            if (found.isNotEmpty()) return found.take(240)
        }
        return ""
    }

    private fun parseCalendarRules(file: File): Map<String, GtfsCalendarRule> {
        val out = linkedMapOf<String, GtfsCalendarRule>()
        val days = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        readCsv(file) { row ->
            val serviceId = row("service_id")
            val start = GtfsTime.parseDate(row("start_date")) ?: return@readCsv
            val end = GtfsTime.parseDate(row("end_date")) ?: return@readCsv
            if (serviceId.isBlank() || end.isBefore(start)) return@readCsv
            var mask = 0
            days.forEachIndexed { idx, col ->
                if (row(col) == "1") mask = mask or (1 shl idx)
            }
            out[serviceId] = GtfsCalendarRule(serviceId, mask, start, end)
        }
        return out
    }

    private fun parseCalendarExceptions(file: File): Map<Pair<String, LocalDate>, Int> {
        val out = linkedMapOf<Pair<String, LocalDate>, Int>()
        readCsv(file) { row ->
            val serviceId = row("service_id")
            val date = GtfsTime.parseDate(row("date")) ?: return@readCsv
            val type = row("exception_type").toIntOrNull() ?: return@readCsv
            if (serviceId.isNotBlank() && (type == 1 || type == 2)) {
                out[serviceId to date] = type
            }
        }
        return out
    }

    private fun resolveValidityRange(
        feedInfo: ParsedFeedInfo,
        rules: Map<String, GtfsCalendarRule>,
        exceptions: Map<Pair<String, LocalDate>, Int>
    ): Pair<LocalDate, LocalDate> {
        val addedDates = exceptions.entries.filter { it.value == 1 }.map { it.key.second }
        val minDate = feedInfo.startDate
            ?: (rules.values.map { it.startDate } + addedDates).minOrNull()
        val maxDate = feedInfo.endDate
            ?: (rules.values.map { it.endDate } + addedDates).maxOrNull()
        if (minDate == null || maxDate == null || maxDate.isBefore(minDate)) {
            throw GtfsImportException("Der GTFS-Feed enthält keinen gültigen Gültigkeitszeitraum.")
        }
        return minDate to maxDate
    }

    private data class RouteInfo(val label: String, val demandResponsive: Boolean = false)

    /** Rufbus/AST signals from explicit feed fields only: `route_type` 715 / 1500–1599 or demand wording. */
    private fun isDemandResponsive(routeType: String, vararg texts: String): Boolean {
        val type = routeType.trim()
        val numeric = type.toIntOrNull()
        if (type == "715" || (numeric != null && numeric in 1500..1599)) return true
        return texts.any { text ->
            val lowered = text.lowercase(Locale.ROOT)
            DEMAND_KEYWORDS.any { it in lowered } || AST_WORD.containsMatchIn(text)
        }
    }

    private fun parseRoutes(file: File, translations: GtfsTranslations): Map<String, RouteInfo> {
        val routes = linkedMapOf<String, RouteInfo>()
        readCsv(file) { row ->
            val routeId = row("route_id")
            if (routeId.isBlank()) return@readCsv
            val raw = row("route_short_name").ifBlank { row("route_long_name") }.ifBlank { routeId }
            val label = translations.routes[routeId] ?: translations.routes[raw] ?: raw
            val demand = isDemandResponsive(
                row("route_type"), row("route_short_name"), row("route_long_name"), label
            )
            routes[routeId] = RouteInfo(sanitizeField(label), demand)
        }
        return routes
    }

    private data class TripInfo(
        val serviceId: String,
        val line: String,
        val destination: String,
        val demandResponsive: Boolean = false
    )

    private fun parseTrips(
        file: File,
        routes: Map<String, RouteInfo>,
        translations: GtfsTranslations
    ): Map<String, TripInfo> {
        val trips = linkedMapOf<String, TripInfo>()
        readCsv(file) { row ->
            val tripId = row("trip_id")
            val routeId = row("route_id")
            val serviceId = row("service_id")
            val cleanTripId = sanitizeField(tripId)
            if (cleanTripId.isBlank() || serviceId.isBlank()) return@readCsv
            if (trips.size >= limits.maxTrips) {
                throw GtfsImportException("Zu viele Fahrten im GTFS-Feed (max. ${limits.maxTrips}).")
            }
            val routeInfo = routes[routeId]
            val line = routeInfo?.label ?: routeId.ifBlank { "?" }
            val rawDestination = row("trip_headsign")
            val destination = translations.headsigns[cleanTripId]
                ?: translations.headsigns[rawDestination]
                ?: rawDestination
            val demand = (routeInfo?.demandResponsive == true) ||
                isDemandResponsive("", rawDestination, destination, row("trip_short_name"))
            trips[cleanTripId] = TripInfo(sanitizeField(serviceId), line, sanitizeField(destination), demand)
        }
        return trips
    }

    private data class GtfsTranslations(
        val stopNames: Map<String, String> = emptyMap(),
        val headsigns: Map<String, String> = emptyMap(),
        val routes: Map<String, String> = emptyMap()
    )

    /** Reads optional `translations.txt`; German rows win over undetermined, then other languages. */
    private fun parseTranslations(file: File): GtfsTranslations {
        if (!file.isFile) return GtfsTranslations()
        val stopNames = TranslationTable()
        val headsigns = TranslationTable()
        val routes = TranslationTable()
        readCsv(file) { row ->
            val table = row("table_name").lowercase(Locale.ROOT)
            val field = row("field_name").lowercase(Locale.ROOT)
            val translation = sanitizeField(row("translation"))
            if (translation.isBlank()) return@readCsv
            val language = row("language").trim()
            val rank = when {
                language.startsWith("de", ignoreCase = true) -> 2
                language.isBlank() -> 1
                else -> 0
            }
            if (rank == 0) return@readCsv
            val recordId = sanitizeField(row("record_id"))
            val fieldValue = sanitizeField(row("field_value"))
            val target = when (table to field) {
                "stops" to "stop_name" -> stopNames
                "trips" to "trip_headsign" -> headsigns
                "routes" to "route_short_name", "routes" to "route_long_name" -> routes
                else -> null
            } ?: return@readCsv
            if (recordId.isNotBlank()) target.put(recordId, translation, rank)
            if (fieldValue.isNotBlank()) target.put(fieldValue, translation, rank)
        }
        return GtfsTranslations(stopNames.snapshot(), headsigns.snapshot(), routes.snapshot())
    }

    private class TranslationTable {
        private val values = linkedMapOf<String, Pair<Int, String>>()
        fun put(key: String, value: String, rank: Int) {
            if (key.isBlank()) return
            val current = values[key]
            if (current == null || rank > current.first) values[key] = rank to value
        }
        fun snapshot(): Map<String, String> = values.mapValues { it.value.second }
    }

    private data class StopRow(
        val stopId: String,
        val name: String,
        val latitude: Double?,
        val longitude: Double?,
        val platform: String,
        val parent: String
    )

    private fun writeStopsIndex(
        stopsFile: File,
        outFile: File,
        translations: GtfsTranslations
    ): Map<String, String> {
        val names = mutableMapOf<String, String>()
        val rows = mutableListOf<StopRow>()
        var count = 0
        readCsv(stopsFile) { row ->
            val stopId = sanitizeField(row("stop_id"))
            val rawName = row("stop_name")
            if (stopId.isBlank() || rawName.isBlank()) return@readCsv
            if (++count > limits.maxStops) {
                throw GtfsImportException("Zu viele Haltestellen im GTFS-Feed (max. ${limits.maxStops}).")
            }
            val name = sanitizeField(translations.stopNames[stopId] ?: translations.stopNames[rawName] ?: rawName)
            val lat = row("stop_lat").toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val lon = row("stop_lon").toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            val hasPoint = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
            names[stopId] = name
            rows += StopRow(
                stopId = stopId,
                name = name,
                latitude = lat.takeIf { hasPoint },
                longitude = lon.takeIf { hasPoint },
                platform = sanitizeField(row("platform_code")),
                parent = sanitizeField(row("parent_station"))
            )
        }
        outFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            rows.forEach { stop ->
                writer.append(stop.stopId).append('\t')
                    .append(stop.name).append('\t')
                    .append(stop.latitude?.toString().orEmpty()).append('\t')
                    .append(stop.longitude?.toString().orEmpty()).append('\t')
                    .append(stop.platform).append('\t')
                    .append(stop.parent).append('\n')
            }
        }
        return names
    }

    private data class BucketCounts(val boardable: Int, val onDemand: Int, val noPickup: Int, val finalServiceSeconds: Int)

    private fun writeStopTimesBuckets(
        finalServices: Set<String>,
        stopTimesFile: File,
        trips: Map<String, TripInfo>,
        stopNames: Map<String, String>,
        bucketsDir: File,
        tripStopsDir: File
    ): BucketCounts {
        // The feed may be unsorted; use stop_sequence rather than file order.
        val maxSequence = mutableMapOf<String, Int>()
        val terminalStops = mutableMapOf<String, String>()
        readCsv(stopTimesFile) { row ->
            val tripId = sanitizeField(row("trip_id"))
            if (tripId !in trips) return@readCsv
            val sequence = row("stop_sequence").toIntOrNull()?.takeIf { it >= 0 } ?: return@readCsv
            if (sequence > (maxSequence[tripId] ?: -1)) {
                maxSequence[tripId] = sequence
                terminalStops[tripId] = sanitizeField(row("stop_id"))
            }
        }
        val writers = Array<BufferedWriter?>(BUCKET_COUNT) { null }
        val tripWriters = Array<BufferedWriter?>(BUCKET_COUNT) { null }
        var count = 0
        var onDemandCount = 0
        var noPickupCount = 0
        var finalServiceSeconds = 0
        try {
            readCsv(stopTimesFile) { row ->
                val tripId = sanitizeField(row("trip_id"))
                val stopId = sanitizeField(row("stop_id"))
                if (tripId.isBlank() || stopId.isBlank()) return@readCsv
                val trip = trips[tripId] ?: return@readCsv
                val sequence = row("stop_sequence").toIntOrNull()?.takeIf { it >= 0 } ?: return@readCsv
                val arrivalRaw = row("arrival_time")
                val departureRaw = row("departure_time")
                val arrivalSeconds = GtfsTime.parseSeconds(arrivalRaw)
                val departureSeconds = GtfsTime.parseSeconds(departureRaw)
                if (trip.serviceId in finalServices) {
                    finalServiceSeconds = maxOf(finalServiceSeconds, arrivalSeconds ?: 0, departureSeconds ?: 0)
                }
                val pickupRaw = row("pickup_type").toIntOrNull() ?: 0
                // Demand-responsive routes book like pickup_type=2 unless the stop explicitly
                // forbids boarding (pickup_type=1 always wins) or already requires coordination.
                val effectivePickup = when {
                    pickupRaw == 1 || pickupRaw == 3 -> pickupRaw
                    pickupRaw == 2 || trip.demandResponsive -> 2
                    else -> pickupRaw
                }

                // Retain every stop of the trip, including the terminal that is not a departure.
                val tripBucket = bucketIndex(tripId)
                val tripWriter = tripWriters[tripBucket]
                    ?: File(tripStopsDir, "t%02d.tsv".format(tripBucket)).bufferedWriter(Charsets.UTF_8).also {
                        tripWriters[tripBucket] = it
                    }
                tripWriter.append(tripId).append('\t')
                    .append(sequence.toString()).append('\t')
                    .append(stopId).append('\t')
                    .append(arrivalSeconds?.toString().orEmpty()).append('\t')
                    .append(departureSeconds?.toString().orEmpty()).append('\t')
                    .append(effectivePickup.toString()).append('\n')

                if (pickupRaw == 1) noPickupCount++
                // pickup_type=1 means no boarding; the terminal stop is never a departure either.
                if (pickupRaw == 1) return@readCsv
                if (sequence == maxSequence[tripId]) return@readCsv
                if (effectivePickup == 2 || effectivePickup == 3) onDemandCount++
                val depSeconds = departureSeconds ?: arrivalSeconds ?: return@readCsv

                val bucket = bucketIndex(stopId)
                val writer = writers[bucket]
                    ?: File(bucketsDir, "b%02d.tsv".format(bucket)).bufferedWriter(Charsets.UTF_8).also {
                        writers[bucket] = it
                    }
                val destination = sanitizeField(row("stop_headsign"))
                    .ifBlank { trip.destination }
                    .ifBlank { stopNames[terminalStops[tripId]].orEmpty() }
                    .ifBlank { trip.line }
                writer.append(stopId).append('\t')
                    .append(trip.serviceId).append('\t')
                    .append(depSeconds.toString()).append('\t')
                    .append(trip.line).append('\t')
                    .append(destination).append('\t')
                    .append('\t')
                    .append(tripId).append('\t')
                    .append(effectivePickup.toString()).append('\t')
                    .append(sequence.toString()).append('\n')
                count++
            }
        } finally {
            writers.forEach { runCatching { it?.close() } }
            tripWriters.forEach { runCatching { it?.close() } }
        }
        return BucketCounts(count, onDemandCount, noPickupCount, finalServiceSeconds)
    }

    private fun writeServicesJson(
        outFile: File,
        rules: Map<String, GtfsCalendarRule>,
        exceptions: Map<Pair<String, LocalDate>, Int>
    ) {
        val root = JSONObject()
        val rulesArr = JSONArray()
        rules.values.forEach { rule ->
            rulesArr.put(
                JSONObject()
                    .put("serviceId", rule.serviceId)
                    .put("mask", rule.weekdayMask)
                    .put("start", rule.startDate.toString())
                    .put("end", rule.endDate.toString())
            )
        }
        val excArr = JSONArray()
        exceptions.forEach { (key, type) ->
            excArr.put(
                JSONObject()
                    .put("serviceId", key.first)
                    .put("date", key.second.toString())
                    .put("type", type)
            )
        }
        root.put("rules", rulesArr).put("exceptions", excArr)
        outFile.writeText(root.toString(), Charsets.UTF_8)
    }

    private fun loadServices(): Pair<Map<String, GtfsCalendarRule>, Map<Pair<String, LocalDate>, Int>>? {
        val file = File(activeDir, "services.json")
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val rules = linkedMapOf<String, GtfsCalendarRule>()
            val rulesArr = root.optJSONArray("rules") ?: JSONArray()
            for (i in 0 until rulesArr.length()) {
                val obj = rulesArr.getJSONObject(i)
                val sid = obj.getString("serviceId")
                rules[sid] = GtfsCalendarRule(
                    serviceId = sid,
                    weekdayMask = obj.getInt("mask"),
                    startDate = LocalDate.parse(obj.getString("start")),
                    endDate = LocalDate.parse(obj.getString("end"))
                )
            }
            val exceptions = linkedMapOf<Pair<String, LocalDate>, Int>()
            val excArr = root.optJSONArray("exceptions") ?: JSONArray()
            for (i in 0 until excArr.length()) {
                val obj = excArr.getJSONObject(i)
                exceptions[obj.getString("serviceId") to LocalDate.parse(obj.getString("date"))] =
                    obj.getInt("type")
            }
            rules to exceptions
        }.getOrNull()
    }

    private fun loadAllStops(): List<GtfsStop> {
        val feedId = readMetadataFromDisk()?.feedId
        if (feedId != null && feedId == cachedFeedId) return cachedStops
        val stopsFile = File(activeDir, "stops.tsv")
        if (!stopsFile.isFile) return emptyList()
        val loaded = stopsFile.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence().mapNotNull(::decodeStopLine).toList()
        }
        if (feedId != null) {
            cachedFeedId = feedId
            cachedStops = loaded
        }
        return loaded
    }

    private fun decodeStopLine(line: String): GtfsStop? {
        val cols = line.split('\t')
        if (cols.size < 2 || cols[0].isBlank() || cols[1].isBlank()) return null
        return GtfsStop(
            stopId = cols[0],
            name = cols[1],
            latitude = cols.getOrNull(2)?.toDoubleOrNull(),
            longitude = cols.getOrNull(3)?.toDoubleOrNull(),
            platformCode = cols.getOrNull(4).orEmpty(),
            parentStation = cols.getOrNull(5).orEmpty()
        )
    }

    private fun restoreActiveIndex(): GtfsFeedMetadata? {
        // If Android stopped us between the two renames, the confirmed old index still exists.
        val active = readMetadataFromDisk()
        if (active != null || activeDir.exists() || !previousDir.isDirectory) return active
        return if (previousDir.renameTo(activeDir)) readMetadataFromDisk() else null
    }

    private fun swapActiveIndex(newIndexDir: File) {
        restoreActiveIndex()
        val hadActive = activeDir.exists()
        if (previousDir.exists() && (!hadActive || !previousDir.deleteRecursively())) {
            throw GtfsImportException("Die Sicherung des alten Fahrplans ist noch nicht verfügbar.")
        }
        if (hadActive && !activeDir.renameTo(previousDir)) {
            throw GtfsImportException("Vorhandener Fahrplan konnte nicht ersetzt werden.")
        }
        if (!newIndexDir.renameTo(activeDir)) {
            if (hadActive) previousDir.renameTo(activeDir)
            throw GtfsImportException("Neuer Fahrplan konnte nicht aktiviert werden.")
        }
        previousDir.deleteRecursively()
    }

    private fun writeMetadataJson(outFile: File, meta: GtfsFeedMetadata) {
        val json = JSONObject()
            .put("feedId", meta.feedId)
            .put("fileName", meta.fileName)
            .put("publisherName", meta.publisherName)
            .put("feedVersion", meta.feedVersion)
            .put("agencyName", meta.agencyName)
            .put("timezone", meta.timezone)
            .put("validFrom", meta.validFrom.toString())
            .put("validTo", meta.validTo.toString())
            .put("licenseInfo", meta.licenseInfo)
            .put("importedAt", meta.importedAt.toString())
            .put("stopCount", meta.stopCount)
            .put("routeCount", meta.routeCount)
            .put("tripCount", meta.tripCount)
            .put("stopTimeCount", meta.stopTimeCount)
            .put("onDemandCount", meta.onDemandCount)
            .put("noPickupCount", meta.noPickupCount)
            .put("finalServiceSeconds", meta.finalServiceSeconds)
        outFile.writeText(json.toString(), Charsets.UTF_8)
    }

    private fun readMetadataFromDisk(): GtfsFeedMetadata? {
        val file = File(activeDir, "metadata.json")
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            GtfsFeedMetadata(
                feedId = json.getString("feedId"),
                fileName = json.getString("fileName"),
                publisherName = json.optString("publisherName", ""),
                feedVersion = json.optString("feedVersion", ""),
                agencyName = json.optString("agencyName", ""),
                timezone = json.optString("timezone", DEFAULT_TIMEZONE),
                validFrom = LocalDate.parse(json.getString("validFrom")),
                validTo = LocalDate.parse(json.getString("validTo")),
                licenseInfo = json.optString("licenseInfo", ""),
                importedAt = Instant.parse(json.getString("importedAt")),
                stopCount = json.getInt("stopCount"),
                routeCount = json.getInt("routeCount"),
                tripCount = json.getInt("tripCount"),
                stopTimeCount = json.getInt("stopTimeCount"),
                onDemandCount = json.optInt("onDemandCount", 0),
                noPickupCount = json.optInt("noPickupCount", 0),
                finalServiceSeconds = json.optInt("finalServiceSeconds", 0).coerceIn(0, 172799)
            )
        }.getOrNull()
    }

    private inline fun readCsv(file: File, onRow: (lookup: (String) -> String) -> Unit) {
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
            val headerLine = GtfsCsv.readRecord(reader) ?: return
            val headers = GtfsCsv.parseLine(GtfsCsv.stripBom(headerLine))
                .mapIndexed { idx, col -> col.trim().lowercase(Locale.ROOT) to idx }
                .toMap()
            while (true) {
                val raw = GtfsCsv.readRecord(reader) ?: break
                if (raw.isBlank()) continue
                val cells = GtfsCsv.parseLine(raw)
                onRow { col ->
                    val idx = headers[col] ?: return@onRow ""
                    cells.getOrNull(idx)?.trim().orEmpty()
                }
            }
        }
    }

    private fun bucketIndex(stopId: String): Int =
        abs(sanitizeField(stopId).hashCode()) % BUCKET_COUNT

    private fun sanitizeField(value: String): String =
        value.trim().replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')

    private fun normalizeSearch(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace("ß", "ss")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    companion object {
        private const val BUCKET_COUNT = 64
        private const val DEFAULT_TIMEZONE = "Europe/Berlin"
        private val DEMAND_KEYWORDS = listOf("rufbus", "anruf", "taxibus", "anmeldung")
        private val AST_WORD = Regex("""(?<![A-Za-zÄÖÜäöüß])AST(?![A-Za-zÄÖÜäöüß])""")
    }
}

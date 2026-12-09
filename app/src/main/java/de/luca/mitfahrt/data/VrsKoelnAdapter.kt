package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.AdapterStopDeparture
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.CancellationRecord
import de.luca.mitfahrt.shared.transit.CancellationScope
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.DataProvenance
import de.luca.mitfahrt.shared.transit.PredictionKind
import de.luca.mitfahrt.shared.transit.ScheduledStopTime
import de.luca.mitfahrt.shared.transit.ScopedTripId
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.StopEventKind
import de.luca.mitfahrt.shared.transit.StopPrediction
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.shared.transit.TransitStop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * Adapter for Köln (KVB / VRS) backed by the documented VDV 431-2 TRIAS OpenService contract.
 *
 * Official VRS live feeds (`api@vrs.de`) require an individual usage agreement and personal
 * credentials (`RequestorRef` + endpoint URL) configured by the user in [AppSettings]. When not
 * configured, this adapter makes zero network calls and serves clearly marked fictional preview
 * data ([DataOriginStatus.FICTIONAL_NOT_LIVE]) for fictional test stops only.
 */
class VrsKoelnAdapter(
    baseDescriptor: SourceDescriptor = BuiltInRegionProfiles.KOELN.entryFor(TransitSources.VRS_REALTIME_ID)!!.descriptor,
    private val config: VrsOpenServiceConfig = VrsOpenServiceConfig(),
    private val transport: suspend (endpointUrl: String, xmlBody: String) -> String = ::defaultTriasTransport
) : TransitSourceAdapter {

    override val descriptor: SourceDescriptor = baseDescriptor.copy(
        displayName = if (config.isConfigured) {
            "VRS TRIAS live"
        } else {
            "VRS Köln (Testdaten · nicht live)"
        }
    )

    val isLiveConfigured: Boolean get() = config.isConfigured

    override suspend fun searchStops(query: String): List<TransitStop> {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return emptyList()
        if (!config.isConfigured) {
            return KoelnFictionalPreview.search(cleaned)
        }
        val body = VrsTriasXml.buildLocationRequest(config.requestorRef, cleaned, Instant.now())
        val response = transport(config.endpointUrl, body)
        return VrsTriasXml.parseStops(response, descriptor)
    }

    override suspend fun stopDepartures(
        stopId: String,
        stopName: String,
        now: Instant
    ): List<AdapterStopDeparture> {
        val cleanedId = stopId.trim()
        if (cleanedId.isBlank()) return emptyList()
        if (!config.isConfigured) {
            return KoelnFictionalPreview.departures(cleanedId, stopName, descriptor, now)
        }
        val body = VrsTriasXml.buildStopEventRequest(config.requestorRef, cleanedId, now)
        val response = transport(config.endpointUrl, body)
        return VrsTriasXml.parseStopEvents(
            xml = response,
            descriptor = descriptor,
            fallbackStopId = cleanedId,
            fallbackStopName = stopName,
            now = now
        )
    }
}

/** Explicitly fictional preview catalog for Köln when no VRS OpenService agreement/key is configured. */
object KoelnFictionalPreview {
    val stops: List<TransitStop> = listOf(
        TransitStop(
            regionId = BuiltInRegionProfiles.KOELN.id,
            sourceId = TransitSources.VRS_REALTIME_ID,
            stopId = "de:05315:test-dom",
            name = "Köln Muster-Dom/Hbf (Test)",
            latitude = 50.9413,
            longitude = 6.9583
        ),
        TransitStop(
            regionId = BuiltInRegionProfiles.KOELN.id,
            sourceId = TransitSources.VRS_REALTIME_ID,
            stopId = "de:05315:test-neumarkt",
            name = "Köln Muster-Neumarkt (Test)",
            latitude = 50.9356,
            longitude = 6.9482
        ),
        TransitStop(
            regionId = BuiltInRegionProfiles.KOELN.id,
            sourceId = TransitSources.VRS_REALTIME_ID,
            stopId = "de:05315:test-ehrenfeld",
            name = "Köln Muster-Ehrenfeld (Test)",
            latitude = 50.9514,
            longitude = 6.9178
        )
    )

    private val testStopIds: Set<String> = stops.mapTo(linkedSetOf()) { it.stopId }

    fun search(query: String): List<TransitStop> {
        val terms = query.trim().lowercase().split(' ').filter(String::isNotBlank)
        if (terms.isEmpty()) return stops
        return stops.filter { stop ->
            val haystack = "${stop.name} ${stop.stopId}".lowercase()
            terms.all { it in haystack }
        }
    }

    fun departures(
        stopId: String,
        stopName: String,
        descriptor: SourceDescriptor,
        now: Instant
    ): List<AdapterStopDeparture> {
        // Real or user-imported stop IDs must not be polluted with synthetic preview departures.
        if (stopId !in testStopIds) return emptyList()
        val matchedStop = stops.first { it.stopId == stopId }
        val resolvedName = stopName.takeIf { it.isNotBlank() && it != stopId } ?: matchedStop.name
        val provenance = DataProvenance(
            source = descriptor,
            observedAt = now,
            fetchedAt = now
        )
        val serviceDate = now.atZone(OfflineBoards.zone).toLocalDate()
        val planned1 = now.plusSeconds(240)
        val planned2 = now.plusSeconds(540)
        val planned3 = now.plusSeconds(840)

        return listOf(
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    lineId = "vrs-test:T18",
                    tripId = "koeln-preview-t18-${planned1.epochSecond}",
                    serviceDate = serviceDate
                ),
                line = "T18",
                destination = "Test-Klettenberg / Bonn",
                stopId = stopId,
                stopName = resolvedName,
                platform = "B",
                schedule = ScheduledStopTime(null, planned1, "B", provenance),
                prediction = StopPrediction(
                    eventKind = StopEventKind.DEPARTURE,
                    predictedAt = planned1.plusSeconds(120),
                    platform = "B",
                    kind = PredictionKind.OPERATOR_FORECAST,
                    provenance = provenance
                ),
                originStatus = DataOriginStatus.FICTIONAL_NOT_LIVE
            ),
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    lineId = "vrs-test:T1",
                    tripId = "koeln-preview-t1-${planned2.epochSecond}",
                    serviceDate = serviceDate
                ),
                line = "T1",
                destination = "Test-Bensberg",
                stopId = stopId,
                stopName = resolvedName,
                platform = "2",
                schedule = ScheduledStopTime(null, planned2, "2", provenance),
                prediction = null,
                originStatus = DataOriginStatus.FICTIONAL_NOT_LIVE
            ),
            AdapterStopDeparture(
                tripKey = ScopedTripId(
                    regionId = descriptor.regionId,
                    sourceId = descriptor.id,
                    lineId = "vrs-test:T132",
                    tripId = "koeln-preview-t132-${planned3.epochSecond}",
                    serviceDate = serviceDate
                ),
                line = "T132",
                destination = "Test-Rodenkirchen",
                stopId = stopId,
                stopName = resolvedName,
                platform = "C",
                schedule = ScheduledStopTime(null, planned3, "C", provenance),
                prediction = StopPrediction(
                    eventKind = StopEventKind.DEPARTURE,
                    predictedAt = planned3,
                    platform = "C",
                    kind = PredictionKind.OPERATOR_FORECAST,
                    provenance = provenance
                ),
                originStatus = DataOriginStatus.FICTIONAL_NOT_LIVE
            )
        )
    }
}

/** Minimal VDV 431-2 TRIAS request builder and parser for VRS stop search and departures. */
object VrsTriasXml {
    fun buildLocationRequest(
        requestorRef: String,
        query: String,
        now: Instant,
        maxResults: Int = 15
    ): String {
        val ts = DateTimeFormatter.ISO_INSTANT.format(now)
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <Trias xmlns="http://www.vdv.de/trias" xmlns:siri="http://www.siri.org.uk/siri" version="1.1">
              <ServiceRequest>
                <siri:RequestTimestamp>$ts</siri:RequestTimestamp>
                <siri:RequestorRef>${escapeXml(requestorRef)}</siri:RequestorRef>
                <RequestPayload>
                  <LocationInformationRequest>
                    <InitialInput>
                      <LocationName>${escapeXml(query)}</LocationName>
                    </InitialInput>
                    <Restrictions>
                      <Type>stop</Type>
                      <NumberOfResults>${maxResults.coerceIn(1, 30)}</NumberOfResults>
                    </Restrictions>
                  </LocationInformationRequest>
                </RequestPayload>
              </ServiceRequest>
            </Trias>
        """.trimIndent()
    }

    fun buildStopEventRequest(
        requestorRef: String,
        stopId: String,
        now: Instant,
        maxResults: Int = 25
    ): String {
        val ts = DateTimeFormatter.ISO_INSTANT.format(now)
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <Trias xmlns="http://www.vdv.de/trias" xmlns:siri="http://www.siri.org.uk/siri" version="1.1">
              <ServiceRequest>
                <siri:RequestTimestamp>$ts</siri:RequestTimestamp>
                <siri:RequestorRef>${escapeXml(requestorRef)}</siri:RequestorRef>
                <RequestPayload>
                  <StopEventRequest>
                    <Location>
                      <LocationRef>
                        <StopPointRef>${escapeXml(stopId)}</StopPointRef>
                      </LocationRef>
                      <DepArrTime>$ts</DepArrTime>
                    </Location>
                    <Params>
                      <NumberOfResults>${maxResults.coerceIn(1, 50)}</NumberOfResults>
                      <StopEventType>departure</StopEventType>
                      <IncludeRealtimeData>true</IncludeRealtimeData>
                    </Params>
                  </StopEventRequest>
                </RequestPayload>
              </ServiceRequest>
            </Trias>
        """.trimIndent()
    }

    fun parseStops(xml: String, descriptor: SourceDescriptor): List<TransitStop> {
        val parser = createParser(xml)
        val results = mutableListOf<TransitStop>()
        val stack = mutableListOf<String>()

        var inLocationResult = false
        var stopId = ""
        var stopName = ""
        var altName = ""
        var lat: Double? = null
        var lon: Double? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.orEmpty()
                    stack += tag
                    if (tag == "LocationResult") {
                        inLocationResult = true
                        stopId = ""
                        stopName = ""
                        altName = ""
                        lat = null
                        lon = null
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inLocationResult) {
                        val value = parser.text?.trim().orEmpty()
                        if (value.isNotEmpty()) {
                            when {
                                stack.endsWith("StopPoint", "StopPointRef") ||
                                    stack.endsWith("LocationResult", "StopPointRef") -> {
                                    if (stopId.isEmpty()) stopId = value
                                }
                                stack.endsWith("StopPointName", "Text") -> {
                                    if (stopName.isEmpty()) stopName = value
                                }
                                stack.endsWith("LocationName", "Text") -> {
                                    if (altName.isEmpty()) altName = value
                                }
                                stack.endsWith("GeoPosition", "Latitude") -> {
                                    lat = value.toDoubleOrNull()
                                }
                                stack.endsWith("GeoPosition", "Longitude") -> {
                                    lon = value.toDoubleOrNull()
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.orEmpty()
                    if (tag == "LocationResult" && inLocationResult) {
                        val resolvedName = stopName.ifBlank { altName }
                        if (stopId.isNotBlank() && resolvedName.isNotBlank()) {
                            results += TransitStop(
                                regionId = descriptor.regionId,
                                sourceId = descriptor.id,
                                stopId = stopId,
                                name = resolvedName,
                                latitude = lat,
                                longitude = lon
                            )
                        }
                        inLocationResult = false
                    }
                    if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                }
            }
            eventType = parser.next()
        }
        return results.distinctBy { it.stopId }
    }

    fun parseStopEvents(
        xml: String,
        descriptor: SourceDescriptor,
        fallbackStopId: String,
        fallbackStopName: String,
        now: Instant
    ): List<AdapterStopDeparture> {
        val parser = createParser(xml)
        val results = mutableListOf<AdapterStopDeparture>()
        val stack = mutableListOf<String>()

        var inEvent = false
        var stopId = ""
        var stopName = ""
        var platform = ""
        var timetabled: Instant? = null
        var estimated: Instant? = null
        var journeyRef = ""
        var operatingDay = ""
        var line = ""
        var destination = ""
        var cancelled = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.orEmpty()
                    stack += tag
                    if (tag == "StopEventResult") {
                        inEvent = true
                        stopId = ""
                        stopName = ""
                        platform = ""
                        timetabled = null
                        estimated = null
                        journeyRef = ""
                        operatingDay = ""
                        line = ""
                        destination = ""
                        cancelled = false
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inEvent) {
                        val value = parser.text?.trim().orEmpty()
                        if (value.isNotEmpty()) {
                            when {
                                stack.endsWith("CallAtStop", "StopPointRef") -> {
                                    if (stopId.isEmpty()) stopId = value
                                }
                                stack.endsWith("CallAtStop", "StopPointName", "Text") -> {
                                    if (stopName.isEmpty()) stopName = value
                                }
                                stack.endsWith("CallAtStop", "PlannedBay", "Text") -> {
                                    if (platform.isEmpty()) platform = value
                                }
                                stack.endsWith("ServiceDeparture", "TimetabledTime") -> {
                                    timetabled = parseInstant(value)
                                }
                                stack.endsWith("ServiceDeparture", "EstimatedTime") -> {
                                    estimated = parseInstant(value)
                                }
                                stack.endsWith("Service", "JourneyRef") -> {
                                    if (journeyRef.isEmpty()) journeyRef = value
                                }
                                stack.endsWith("Service", "OperatingDayRef") -> {
                                    if (operatingDay.isEmpty()) operatingDay = value
                                }
                                stack.endsWith("PublishedLineName", "Text") -> {
                                    if (line.isEmpty()) line = value
                                }
                                stack.endsWith("DestinationText", "Text") -> {
                                    if (destination.isEmpty()) destination = value
                                }
                                stack.endsWith("Service", "Cancelled") ||
                                    stack.endsWith("CallAtStop", "NotServicedStop") -> {
                                    if (value.equals("true", ignoreCase = true) || value == "1") {
                                        cancelled = true
                                    }
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.orEmpty()
                    if (tag == "StopEventResult" && inEvent) {
                        val plannedAt = timetabled
                        if (plannedAt != null && line.isNotBlank()) {
                            val provenance = DataProvenance(
                                source = descriptor,
                                observedAt = now,
                                fetchedAt = now
                            )
                            val cleanStopId = stopId.ifBlank { fallbackStopId }
                            val cleanStopName = stopName.ifBlank { fallbackStopName }
                            val cleanPlatform = platform.takeIf(String::isNotBlank)
                            val cleanLineId = "vrs:${line.trim()}"
                            val serviceDate = operatingDay.takeIf { it.length == 10 }
                                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                                ?: plannedAt.atZone(OfflineBoards.zone).toLocalDate()
                            val cleanTripId = journeyRef.ifBlank {
                                "${line.trim()}-${plannedAt.epochSecond}"
                            }
                            results += AdapterStopDeparture(
                                tripKey = ScopedTripId(
                                    regionId = descriptor.regionId,
                                    sourceId = descriptor.id,
                                    lineId = cleanLineId,
                                    tripId = cleanTripId,
                                    serviceDate = serviceDate
                                ),
                                line = line,
                                destination = destination.ifBlank { cleanStopName },
                                stopId = cleanStopId,
                                stopName = cleanStopName,
                                platform = cleanPlatform,
                                schedule = ScheduledStopTime(
                                    arrival = null,
                                    departure = plannedAt,
                                    platform = cleanPlatform,
                                    provenance = provenance
                                ),
                                prediction = estimated?.let { est ->
                                    StopPrediction(
                                        eventKind = StopEventKind.DEPARTURE,
                                        predictedAt = est,
                                        platform = cleanPlatform,
                                        kind = PredictionKind.OPERATOR_FORECAST,
                                        provenance = provenance
                                    )
                                },
                                cancellation = if (cancelled) {
                                    CancellationRecord(
                                        scope = CancellationScope.TRIP_CANCELLED,
                                        reason = "Ausfall laut VRS TRIAS",
                                        provenance = provenance
                                    )
                                } else {
                                    null
                                },
                                vehicleObservation = null,
                                originStatus = DataOriginStatus.LIVE_OPERATIONAL
                            )
                        }
                        inEvent = false
                    }
                    if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                }
            }
            eventType = parser.next()
        }
        return results
    }

    private fun createParser(xml: String): XmlPullParser {
        require(xml.isNotBlank()) { "Leere TRIAS-Antwort." }
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newPullParser().apply {
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            setInput(StringReader(xml))
        }
    }

    private fun parseInstant(raw: String): Instant? =
        runCatching { Instant.parse(raw) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()

    private fun List<String>.endsWith(vararg suffix: String): Boolean {
        if (size < suffix.size) return false
        val offset = size - suffix.size
        for (i in suffix.indices) {
            if (this[offset + i] != suffix[i]) return false
        }
        return true
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}

private suspend fun defaultTriasTransport(endpointUrl: String, xmlBody: String): String =
    withContext(Dispatchers.IO) {
        val connection = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/xml; charset=utf-8")
            setRequestProperty("Accept", "application/xml, text/xml")
        }
        try {
            connection.outputStream.use { out ->
                out.write(xmlBody.toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("VRS TRIAS HTTP $code")
            }
            body
        } finally {
            connection.disconnect()
        }
    }

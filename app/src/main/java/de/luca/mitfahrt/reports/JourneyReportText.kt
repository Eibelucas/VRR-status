package de.luca.mitfahrt.reports

import de.luca.mitfahrt.data.shortName
import java.time.Instant

/**
 * Paired planned/forecast times of one kind only: arrival-to-arrival or departure-to-departure.
 * The preferred kind wins as soon as either side of it exists; the other kind is used only when
 * the preferred kind is entirely absent. Mixing a planned arrival with a forecast departure
 * (or vice versa) would count stop dwell time as delay, so it never happens here.
 */
internal fun ReportStop.pairedTimes(preferDeparture: Boolean): Pair<Instant?, Instant?> {
    val departure = plannedDeparture to forecastDeparture
    val arrival = plannedArrival to forecastArrival
    val preferred = if (preferDeparture) departure else arrival
    val other = if (preferDeparture) arrival else departure
    return if (preferred.first != null || preferred.second != null) preferred else other
}

/** Delay in seconds for [pairedTimes], or null when either side is missing. */
internal fun ReportStop.pairedDelaySeconds(preferDeparture: Boolean): Long? {
    val (planned, forecast) = pairedTimes(preferDeparture)
    return if (planned == null || forecast == null) null else forecast.epochSecond - planned.epochSecond
}

/** Every legitimately paired delay of this stop (arrival pair and/or departure pair). */
internal fun ReportStop.pairedDelaySecondsList(): List<Long> = listOfNotNull(
    if (plannedArrival != null && forecastArrival != null) forecastArrival.epochSecond - plannedArrival.epochSecond else null,
    if (plannedDeparture != null && forecastDeparture != null) forecastDeparture.epochSecond - plannedDeparture.epochSecond else null
)

/** Layout-neutral content of a report. The screen and the PDF draw the same blocks. */
sealed interface ReportBlock {
    data class Title(val text: String, val subtitle: String) : ReportBlock
    data class Heading(val text: String) : ReportBlock
    data class Paragraph(val text: String, val strong: Boolean = false) : ReportBlock
    data class Field(val label: String, val value: String) : ReportBlock
    /** One row of the course of events: time, statement and who it comes from. */
    data class Event(val time: String, val text: String, val source: String) : ReportBlock
    data class LegHeader(val text: String, val detail: String) : ReportBlock
    /** Missing times are written as "–"; the caption below the table explains it. */
    data class StopRow(val name: String, val planned: String, val forecast: String, val note: String = "") : ReportBlock
    data class StopHeader(val name: String = "Haltestelle", val planned: String = "Fahrplan", val forecast: String = "VRR-Prognose") : ReportBlock
    data class Small(val text: String) : ReportBlock
}

object JourneyReportText {
    const val MISSING = "nicht erfasst"
    const val UNAVAILABLE = "nicht verfügbar"

    private fun clock(time: Instant?) = JourneyReport.clock(time)

    private fun delta(planned: Instant?, forecast: Instant?): String? {
        if (planned == null || forecast == null) return null
        val seconds = forecast.epochSecond - planned.epochSecond
        val minutes = seconds / 60
        return when {
            seconds in -59..59 -> "pünktlich"
            seconds > 0 -> "+$minutes Min"
            else -> "$minutes Min"
        }
    }

    /** Short sentences for the front of the report and for the list entry. */
    fun summary(report: JourneyReport): List<String> {
        val lines = mutableListOf<String>()
        val transit = report.transit
        val first = transit.firstOrNull()
        val last = transit.lastOrNull()
        val route = buildString {
            append("${JourneyReport.day(report.serviceDay)}: ${shortName(report.originName)} nach ${shortName(report.destinationName)}")
            if (transit.isNotEmpty()) append(" mit " + transit.joinToString(", dann ") { "Linie ${it.line}" + if (it.direction.isNotBlank()) " Richtung ${shortName(it.direction)}" else "" })
            append(".")
        }
        lines += route
        if (transit.size > 1) lines += "Umstieg: " + transit.dropLast(1).joinToString(", ") { shortName(it.destination?.name.orEmpty()) } + "."
        first?.origin?.let { stop ->
            val (plannedInstant, forecastInstant) = stop.pairedTimes(preferDeparture = true)
            val planned = clock(plannedInstant)
            val forecast = clock(forecastInstant)
            lines += when {
                planned == null -> "Abfahrt am Einstieg: Fahrplanzeit $UNAVAILABLE."
                forecast == null -> "Abfahrt am Einstieg laut Fahrplan $planned. Eine VRR-Prognose lag nicht vor."
                else -> "Abfahrt am Einstieg laut Fahrplan $planned, VRR-Prognose $forecast (${delta(plannedInstant, forecastInstant)})."
            }
        }
        val cancelled = report.events(ReportEventType.CANCELLED)
        if (cancelled.isNotEmpty()) lines += cancelled.joinToString(" ") { it.text + " (VRR-Angabe)." }
        val boarded = report.events(ReportEventType.BOARDED)
        when {
            report.fromArchive -> lines += "Einstieg und Ausstieg wurden für diese Fahrt nicht erfasst."
            boarded.isNotEmpty() -> boarded.forEach { lines += "${it.text} um ${clock(it.at)} (${it.source.label})." }
            report.state == ReportState.ABORTED -> {
                val from = clock(report.waitFrom); val until = clock(report.waitUntil)
                lines += if (from != null && until != null) "Gewartet von $from bis $until. Ein Einstieg wurde nicht erfasst."
                    else "Ein Einstieg wurde nicht erfasst."
                if (report.events.any { it.id.startsWith("nobus/") }) lines += "Die App hat in dieser Zeit kein passendes Fahrzeug erkannt. Das ist keine Aussage des Betreibers über einen Ausfall."
            }
            else -> lines += "Einstieg: $MISSING."
        }
        if (report.state != ReportState.ABORTED) last?.destination?.let { stop ->
            val (plannedInstant, forecastInstant) = stop.pairedTimes(preferDeparture = false)
            val planned = clock(plannedInstant)
            val forecast = clock(forecastInstant)
            lines += when {
                planned == null -> "Ankunft am Ziel: Fahrplanzeit $UNAVAILABLE."
                forecast == null -> "Ankunft am Ziel laut Fahrplan $planned. Eine VRR-Prognose lag nicht vor."
                else -> "Ankunft am Ziel laut Fahrplan $planned, VRR-Prognose $forecast (${delta(plannedInstant, forecastInstant)})."
            }
        }
        report.events(ReportEventType.TRANSFER_RISK).lastOrNull()?.let { lines += it.text + " (${it.source.label})." }
        val own = report.events(ReportEventType.OBSERVATION)
        if (own.size <= 2) own.forEach { lines += "Eigene Angabe: ${it.text}" }
        else lines += "${own.size} eigene Angaben, siehe Verlauf."
        return lines
    }

    /** One line for lists: the largest reported deviation or the missing data. */
    fun headline(report: JourneyReport): String {
        if (report.events.any { it.type == ReportEventType.CANCELLED }) return "Ausfall gemeldet"
        if (report.state == ReportState.ABORTED) return "Gewartet, kein Einstieg erfasst"
        val worst = report.transit.flatMap { leg -> leg.stops.flatMap { it.pairedDelaySecondsList() } }.maxOrNull()
        return when {
            worst == null -> "Nur Fahrplandaten, keine Prognose"
            worst >= 60 -> "Bis +${worst / 60} Min laut VRR-Prognose"
            else -> "Pünktlich laut VRR-Prognose"
        }
    }

    fun build(report: JourneyReport, options: ReportCustomization, generatedAt: Instant): List<ReportBlock> {
        val blocks = mutableListOf<ReportBlock>()
        val preliminary = report.state == ReportState.RUNNING
        // Sender lines first, like a letterhead; they are the user's own text.
        options.senderLines.forEach { blocks += ReportBlock.Small(it) }
        blocks += ReportBlock.Title("Fahrtbericht", report.title)
        if (preliminary) blocks += ReportBlock.Paragraph("Vorläufiger Stand von ${clock(generatedAt)} Uhr. Die Fahrt läuft noch; spätere Angaben fehlen.", strong = true)
        if (options.name.isNotBlank()) blocks += ReportBlock.Field("Name", options.name)
        if (options.school.isNotBlank()) blocks += ReportBlock.Field("Schule", options.school)
        if (options.schoolClass.isNotBlank()) blocks += ReportBlock.Field("Klasse", options.schoolClass)

        if (options.shows("summary")) {
            blocks += ReportBlock.Heading("Zusammenfassung")
            summary(report).forEach { blocks += ReportBlock.Paragraph(it) }
        }
        if (options.note.isNotBlank()) blocks += ReportBlock.Field("Eigene Notiz", options.note)

        if (options.shows("timeline")) {
        blocks += ReportBlock.Heading("Verlauf")
        val shown = report.events.filter { it.type != ReportEventType.NOTICE }.sortedBy { it.at }
        if (shown.isEmpty()) blocks += ReportBlock.Paragraph("Für diese Fahrt wurden keine Ereignisse erfasst.")
        shown.forEach { blocks += ReportBlock.Event(clock(it.at).orEmpty(), it.text, it.source.label) }
        val expected = listOf(ReportEventType.ARRIVED_AT_STOP to "Ankunft an der Einstiegshaltestelle",
            ReportEventType.BOARDED to "Einstieg", ReportEventType.EXITED to "Ausstieg")
        val missing = expected.filter { (type, _) -> report.events.none { it.type == type } }
            .filterNot { (type, _) -> report.state == ReportState.ABORTED && type != ReportEventType.ARRIVED_AT_STOP }
        if (missing.isNotEmpty()) blocks += ReportBlock.Small(missing.joinToString(", ") { it.second } + ": $MISSING.")
        }

        if (options.shows("connection")) {
        blocks += ReportBlock.Heading("Verbindung")
        report.legs.forEach { leg ->
            if (leg.walk) {
                val minutes = (leg.walkSeconds + 59) / 60
                blocks += ReportBlock.LegHeader("Fußweg" + if (minutes > 0) " · etwa $minutes Min" else "",
                    listOfNotNull(leg.origin?.name?.let(::shortName), leg.destination?.name?.let(::shortName)).distinct().joinToString(" → "))
                return@forEach
            }
            blocks += ReportBlock.LegHeader("Linie ${leg.line}" + if (leg.direction.isNotBlank()) " Richtung ${shortName(leg.direction)}" else "",
                listOfNotNull(leg.operator.takeIf { it.isNotBlank() && it != "?" },
                    if (leg.tracked) "begleitet" else "nicht begleitet, Daten aus der Verbindungssuche",
                    "ausgefallen gemeldet".takeIf { leg.cancelled }).joinToString(" · "))
            blocks += ReportBlock.StopHeader()
            val all = if (options.compact && leg.stops.size > 2) listOf(leg.stops.first(), leg.stops.last()) else leg.stops
            all.forEachIndexed { index, stop ->
                val first = index == 0
                val last = index == all.lastIndex
                val (plannedInstant, forecastInstant) = stop.pairedTimes(preferDeparture = first)
                val planned = clock(plannedInstant)
                val forecast = clock(forecastInstant)
                blocks += ReportBlock.StopRow(shortName(stop.name) + if (stop.platform.isNotBlank() && first) " · ${stop.platform}" else "",
                    planned ?: "–", forecast ?: "–",
                    listOfNotNull("Einstieg".takeIf { first }, "Ausstieg".takeIf { last && !first }, "Halt entfällt".takeIf { stop.cancelled }).joinToString(", "))
            }
            if (options.compact && leg.stops.size > 2) blocks += ReportBlock.Small("${leg.stops.size - 2} Zwischenhalte ausgelassen (kompakter Bericht).")
            val fetched = leg.stops.mapNotNull { it.forecastFetchedAt }.maxOrNull()
            blocks += ReportBlock.Small(if (fetched != null) "Prognosen zuletzt abgerufen ${JourneyReport.day(fetched)} ${JourneyReport.clockSeconds(fetched)}. „–“ bedeutet: vom VRR nicht geliefert."
                else "Für diese Fahrt lag keine VRR-Prognose vor, nur der Fahrplan.")
            leg.notices.forEach { blocks += ReportBlock.Small("Meldung: $it") }
        }
        }

        if (options.includes("sources") && options.shows("sources")) {
            blocks += ReportBlock.Heading("Datenquellen")
            blocks += ReportBlock.Small("Fahrplan, Prognosen, Ausfälle und Meldungen: VRR (openservice.vrr.de).")
            report.transit.filter { it.lineId.isNotBlank() }.forEach { leg ->
                blocks += ReportBlock.Small("Linie ${leg.line}: Kennung ${leg.lineId}, Fahrt ${leg.tripCode.ifBlank { UNAVAILABLE }}, zuletzt abgerufen ${leg.fetchedAt?.let { JourneyReport.day(it) + " " + JourneyReport.clockSeconds(it) } ?: UNAVAILABLE}.")
            }
            if (report.events.any { it.type == ReportEventType.VEHICLE_ASSIGNED })
                blocks += ReportBlock.Small("Fahrzeugpositionen: NEW (livebus.new.de). Die Zuordnung zum Fahrzeug ist eine Erkennung der App.")
            if (report.events.any { it.source == ReportSource.GPS })
                blocks += ReportBlock.Small("GPS-Erkennung: Standort dieses Geräts, nach Gerätezeit. Es werden nur die Ereignisse gespeichert, kein Bewegungsverlauf.")
        }
        blocks += ReportBlock.Small("Privat mit der App Mitfahrt erstellt, keine offizielle Bescheinigung. Eine Prognose ist keine bestätigte Ankunfts- oder Abfahrtszeit.")
        blocks += ReportBlock.Small("Bericht ${report.id.take(8)} · Stand ${JourneyReport.day(generatedAt)} ${JourneyReport.clockSeconds(generatedAt)}")
        return blocks
    }

    /** Compact 3-4 line plain text for quick copy/share (e.g. WhatsApp/Messenger to school or employer). */
    fun shortMessage(report: JourneyReport): String = buildString {
        val transit = report.transit
        val first = transit.firstOrNull()
        val lineStr = if (transit.isNotEmpty()) transit.joinToString(", ") { "Linie ${it.line}" } else "ÖPNV"
        appendLine("${JourneyReport.day(report.serviceDay)} · $lineStr (${shortName(report.originName)} -> ${shortName(report.destinationName)})")
        val firstOrigin = first?.origin
        val (plannedInstant, forecastInstant) = firstOrigin?.pairedTimes(preferDeparture = true) ?: (null to null)
        val planned = clock(plannedInstant)
        val forecast = clock(forecastInstant)
        val cancelled = report.events(ReportEventType.CANCELLED).isNotEmpty() || transit.any { it.cancelled }
        when {
            cancelled -> appendLine("Status: Ausfall gemeldet (laut VRR-Live-Daten).")
            planned != null && forecast != null -> {
                val diff = delta(plannedInstant, forecastInstant)
                appendLine("Einstieg: Plan $planned Uhr, VRR-Prognose $forecast Uhr ($diff).")
            }
            else -> appendLine("Status: ${headline(report)}.")
        }
        val own = report.events(ReportEventType.OBSERVATION)
        if (own.isNotEmpty()) {
            appendLine("Eigene Angabe: ${own.joinToString("; ") { it.text }}")
        }
        append("Quelle: VRR-Echtzeitdaten, dokumentiert mit Mitfahrt.")
    }

    /** Local punctuality stats over saved journey reports (purely on-device, never transmitted). */
    fun punctuality(reports: List<JourneyReport>, windowDays: Int = 30, now: Instant = Instant.now()): PunctualitySummary {
        val cutoff = now.minusSeconds(windowDays.coerceIn(1, 365) * 86_400L)
        val recent = reports.filter { it.serviceDay >= cutoff }
        var delayed3 = 0
        var delayed5 = 0
        var cancelled = 0
        val delays = mutableListOf<Int>()
        recent.forEach { report ->
            val isCancelled = report.events.any { it.type == ReportEventType.CANCELLED } || report.transit.any { it.cancelled }
            if (isCancelled) {
                cancelled++
                return@forEach
            }
            val worstSec = report.transit.flatMap { leg -> leg.stops.flatMap { it.pairedDelaySecondsList() } }.maxOrNull()
            if (worstSec != null) {
                val mins = (worstSec / 60).toInt()
                delays += mins.coerceAtLeast(0)
                if (mins >= 3) delayed3++
                if (mins >= 5) delayed5++
            }
        }
        val sorted = delays.sorted()
        val median = if (sorted.isEmpty()) null else sorted[sorted.size / 2]
        return PunctualitySummary(
            totalReports = recent.size,
            delayed3Plus = delayed3,
            delayed5Plus = delayed5,
            cancelled = cancelled,
            medianDelayMinutes = median
        )
    }

    /** Builds a combined PDF summary across multiple reports (e.g. last 30 days for school or employer). */
    fun summaryPdfBlocks(reports: List<JourneyReport>, title: String, generatedAt: Instant): List<ReportBlock> {
        val blocks = mutableListOf<ReportBlock>()
        val stats = punctuality(reports, windowDays = 365, now = generatedAt)
        blocks += ReportBlock.Title("Sammelbericht", title)
        blocks += ReportBlock.Heading("Übersicht")
        blocks += ReportBlock.Field("Erfasste Fahrten", "${stats.totalReports}")
        blocks += ReportBlock.Field("Verspätungen ab 3 Min", "${stats.delayed3Plus}")
        blocks += ReportBlock.Field("Verspätungen ab 5 Min", "${stats.delayed5Plus}")
        blocks += ReportBlock.Field("Ausfälle gemeldet", "${stats.cancelled}")
        stats.medianDelayMinutes?.let { blocks += ReportBlock.Field("Typische Abweichung (Median)", "+$it Min") }
        blocks += ReportBlock.Heading("Einzelfahrten")
        val listedCutoff = generatedAt.minusSeconds(365L * 86_400L)
        reports.filter { it.serviceDay >= listedCutoff }.sortedByDescending { it.serviceDay }.forEach { report ->
            blocks += ReportBlock.LegHeader(
                "${JourneyReport.day(report.serviceDay)} · ${report.title}",
                listOfNotNull(
                    report.lines.takeIf { it.isNotBlank() }?.let { "Linie $it" },
                    headline(report)
                ).joinToString(" · ")
            )
            val own = report.events(ReportEventType.OBSERVATION)
            if (own.isNotEmpty()) {
                blocks += ReportBlock.Small("Eigene Angabe: ${own.joinToString("; ") { it.text }}")
            }
        }
        blocks += ReportBlock.Small("Privat mit der App Mitfahrt erstellt (lokale VRR-Auswertung, keine offizielle Bescheinigung).")
        blocks += ReportBlock.Small("Stand ${JourneyReport.day(generatedAt)} ${JourneyReport.clockSeconds(generatedAt)}")
        return blocks
    }
}

data class PunctualitySummary(
    val totalReports: Int,
    val delayed3Plus: Int,
    val delayed5Plus: Int,
    val cancelled: Int,
    val medianDelayMinutes: Int?
)

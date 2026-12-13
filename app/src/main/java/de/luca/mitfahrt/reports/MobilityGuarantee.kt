package de.luca.mitfahrt.reports

import de.luca.mitfahrt.data.shortName
import java.time.Instant

/**
 * Evaluates whether a journey report may qualify for the NRW Mobilitätsgarantie
 * (official VRR departure delay >= 20 minutes or official cancellation).
 * Always phrased cautiously ("könnte greifen") and never asserts legal entitlement.
 */
data class MobilityGuaranteeInfo(
    val line: String,
    val stopName: String,
    val plannedTime: String,
    val forecastOrStatus: String,
    val delayMinutes: Int?,
    val cancelled: Boolean,
    val capturedAt: String,
    val tripCode: String,
    val summaryBlock: String,
    val officialUrl: String = OFFICIAL_URL
) {
    val headline: String
        get() = if (cancelled) {
            "Ausfall gemeldet · Mobilitätsgarantie NRW könnte greifen"
        } else {
            "+${delayMinutes ?: 20} Min am Einstieg · Mobilitätsgarantie NRW könnte greifen"
        }

    companion object {
        const val THRESHOLD_MINUTES = 20
        const val OFFICIAL_URL = "https://www.mobil.nrw/fahren/mobigarantie.html"
    }
}

object MobilityGuarantee {
    /**
     * Checks each transit leg's own official VRR data (never user-only observations or stale
     * guesses) and reports the leg that actually qualifies, so a cancellation of leg 2 is
     * never blamed on leg 1. Returns null when no leg reaches 20 minutes or is cancelled.
     * Departure delay is always departure-to-departure (boarding stop).
     */
    fun check(report: JourneyReport): MobilityGuaranteeInfo? {
        // Evaluate every transit leg in order; report the first actually affected one.
        for (leg in report.transit) {
            val origin = leg.origin ?: continue
            val cancelled = leg.cancelled || origin.cancelled ||
                report.events.any {
                    it.type == ReportEventType.CANCELLED && it.source == ReportSource.OPERATOR &&
                        it.legKey == leg.key
                }
            val (planned, forecast) = origin.pairedTimes(preferDeparture = true)
            val delayMin = if (planned != null && forecast != null) {
                ((forecast.epochSecond - planned.epochSecond) / 60).toInt()
            } else null

            if (!cancelled && (delayMin == null || delayMin < MobilityGuaranteeInfo.THRESHOLD_MINUTES)) continue

            val plannedStr = JourneyReport.clock(planned) ?: "unbekannt"
            val statusStr = when {
                cancelled -> "Ausfall (laut VRR)"
                forecast != null && delayMin != null -> "${JourneyReport.clock(forecast)} (+$delayMin Min laut VRR)"
                else -> "Verspätung >= 20 Min (laut VRR)"
            }
            val capturedInstant: Instant = origin.forecastFetchedAt ?: report.updatedAt
            val capturedClock = JourneyReport.clock(capturedInstant)
            val capturedStr = "${JourneyReport.day(capturedInstant)}" +
                if (capturedClock != null) ", $capturedClock" else ""
            val stopShort = shortName(origin.name)
            val block = buildString {
                appendLine("Mobilitätsgarantie NRW – Datenzusammenfassung (Mitfahrt)")
                appendLine("Datum: ${JourneyReport.day(report.serviceDay)}")
                appendLine("Linie: ${leg.line}" + if (leg.direction.isNotBlank()) " Richtung ${shortName(leg.direction)}" else "")
                appendLine("Einstieg: $stopShort")
                if (planned != null) appendLine("Planmäßige Abfahrt: $plannedStr Uhr")
                else appendLine("Planmäßige Abfahrt: $plannedStr")
                appendLine("VRR-Meldung: $statusStr")
                if (leg.key.isNotBlank()) appendLine("Fahrtkennung: ${leg.key}")
                if (capturedClock != null) appendLine("Abrufzeitpunkt: $capturedStr Uhr")
                else appendLine("Abrufzeitpunkt: $capturedStr")
                append("Hinweis: Automatisierte Zusammenfassung aus VRR-Live-Daten. Anspruch bitte anhand der offiziellen Bedingungen prüfen (${MobilityGuaranteeInfo.OFFICIAL_URL}).")
            }
            return MobilityGuaranteeInfo(
                line = leg.line,
                stopName = stopShort,
                plannedTime = plannedStr,
                forecastOrStatus = statusStr,
                delayMinutes = delayMin,
                cancelled = cancelled,
                capturedAt = capturedStr,
                tripCode = leg.key,
                summaryBlock = block
            )
        }
        return null
    }
}

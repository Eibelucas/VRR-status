package de.luca.mitfahrt.reports

import android.app.Application
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.data.RouteFixtures.T0
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/** Audit-fix regressions. All places/lines/results here are fictional examples. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class ReportAuditFixesTest {
    @get:Rule val temporary = TemporaryFolder()
    private var now: Instant = T0
    private val options = ReportCustomization()

    private fun report(
        legs: List<ReportLeg>, events: List<ReportEvent> = emptyList(),
        id: String = "11111111-1111-4111-8111-111111111111",
        updatedAt: Instant = T0, createdAt: Instant = T0
    ) = JourneyReport(id, "ride/test", createdAt, updatedAt, ReportState.FINISHED,
        "Musterstadt Nordbahnhof", "Musterstadt Südstadt", legs, events)

    private fun leg(key: String, line: String, origin: ReportStop, cancelled: Boolean = false) =
        ReportLeg(key, line = line, direction = "Musterstadt Südstadt", operator = "Musterverkehr",
            stops = listOf(origin, ReportStop("${key}-end", "Musterstadt Südstadt",
                plannedArrival = origin.plannedDeparture?.plusSeconds(600))),
            cancelled = cancelled, tracked = true, fetchedAt = T0)

    @Test fun `leg 2 cancellation is reported on leg 2, never blamed on leg 1`() {
        val leg1 = leg("leg-a", "F9", ReportStop("s1", "Musterstadt Nordbahnhof",
            plannedDeparture = T0, forecastDeparture = T0.plusSeconds(60), forecastFetchedAt = T0))
        val leg2 = leg("leg-b", "F10", ReportStop("s2", "Musterstadt Mitte",
            plannedDeparture = T0.plusSeconds(900), forecastFetchedAt = T0), cancelled = true)
        val event = ReportEvent("cancelled/leg-b", ReportEventType.CANCELLED, ReportSource.OPERATOR,
            T0.plusSeconds(300), "Linie F10: Fahrt als ausgefallen gemeldet", "leg-b", T0.plusSeconds(300))
        val info = MobilityGuarantee.check(report(listOf(leg1, leg2), listOf(event)))!!
        assertEquals("F10", info.line)
        assertEquals("leg-b", info.tripCode)
        assertTrue(info.cancelled)
        assertTrue(info.summaryBlock.contains("Linie: F10"))
    }

    @Test fun `mobility guarantee uses departure-to-departure and no dwell time`() {
        // Planned arrival 07:00, planned departure 07:05, forecast departure on time.
        // Mixing arrival-plan with departure-forecast would invent +5 min; the +25 min below is real.
        val stop = ReportStop("s1", "Musterstadt Nordbahnhof",
            plannedArrival = T0, plannedDeparture = T0.plusSeconds(300),
            forecastDeparture = T0.plusSeconds(300 + 25 * 60), forecastFetchedAt = T0)
        val info = MobilityGuarantee.check(report(listOf(leg("k", "F10", stop))))!!
        assertEquals(25, info.delayMinutes)
    }

    @Test fun `captured date comes from capturedInstant and unknown plan has no Uhr`() {
        val fetched = Instant.parse("2026-03-02T07:00:00Z") // 02.03.2026 in Europe/Berlin
        val stop = ReportStop("s1", "Musterstadt Nordbahnhof", forecastFetchedAt = fetched)
        val info = MobilityGuarantee.check(report(listOf(leg("k", "F10", stop, cancelled = true))))!!
        assertTrue(info.capturedAt, info.capturedAt.startsWith("02.03.2026"))
        assertEquals("unbekannt", info.plannedTime)
        assertFalse(info.summaryBlock, info.summaryBlock.contains("unbekannt Uhr"))
        assertTrue(info.summaryBlock.contains("Planmäßige Abfahrt: unbekannt\n"))
    }

    @Test fun `arrival and departure delays are never mixed for headline and punctuality`() {
        // Arrival planned 07:00 but no arrival forecast; departure pair is exactly on time.
        // The old mixed calculation (plannedArrival vs forecastDeparture) would report +5 min.
        val stop = ReportStop("s1", "Musterstadt Nordbahnhof",
            plannedArrival = T0, plannedDeparture = T0.plusSeconds(300),
            forecastDeparture = T0.plusSeconds(300), forecastFetchedAt = T0)
        val destination = ReportStop("s2", "Musterstadt Südstadt",
            plannedArrival = T0.plusSeconds(1200), forecastArrival = T0.plusSeconds(1200))
        val fitted = report(listOf(ReportLeg("k", line = "F10", stops = listOf(stop, destination), tracked = true)))
        assertEquals("Pünktlich laut VRR-Prognose", JourneyReportText.headline(fitted))
        val stats = JourneyReportText.punctuality(listOf(fitted), windowDays = 365,
            now = stop.plannedArrival!!.plusSeconds(3600))
        assertEquals(0, stats.medianDelayMinutes)
        assertEquals(0, stats.delayed3Plus)
    }

    @Test fun `punctuality filters strictly by serviceDay not updatedAt`() {
        val old = report(listOf(leg("k", "F10", ReportStop("s1", "Musterstadt Nordbahnhof",
            plannedDeparture = T0, forecastDeparture = T0.plusSeconds(600)))),
            updatedAt = T0.plusSeconds(400L * 86_400))
        val stats = JourneyReportText.punctuality(listOf(old), windowDays = 30, now = T0.plusSeconds(400L * 86_400))
        assertEquals(0, stats.totalReports)
    }

    @Test fun `summary pdf lists only trips inside the same 365 day window as the totals`() {
        val recent = report(listOf(leg("k", "F10", ReportStop("s1", "Musterstadt Nordbahnhof",
            plannedDeparture = T0, forecastDeparture = T0))), id = "22222222-2222-4222-8222-222222222222")
        val ancientInstant = T0.minusSeconds(400L * 86_400)
        val ancient = report(listOf(leg("k2", "F11", ReportStop("s9", "Musterstadt Altstadt",
            plannedDeparture = ancientInstant, forecastDeparture = ancientInstant))),
            id = "33333333-3333-4333-8333-333333333333")
        val blocks = JourneyReportText.summaryPdfBlocks(listOf(recent, ancient), "Sammelbericht", T0.plusSeconds(86_400))
        val text = blocks.joinToString("\n") { it.toString() }
        assertTrue(text.contains("Musterstadt Nordbahnhof"))
        assertFalse(text, text.contains("Musterstadt Altstadt"))
        val fields = blocks.filterIsInstance<ReportBlock.Field>()
        assertEquals("1", fields.first { it.label == "Erfasste Fahrten" }.value)
    }

    @Test fun `planned leg notices are stripped of HTML before they reach a report`() {
        val ride = RouteFixtures.ride().copy(trackingStartedAt = T0,
            departure = RouteFixtures.ride().departure.copy(notices = listOf("<b>Baustelle</b> an der Musterallee &amp; Umleitung")))
        val started = JourneyReportRecorder.start("44444444-4444-4444-8444-444444444444", ride, null, T0)
        val updated = JourneyReportRecorder.update(started, ReportSnapshot(ride), T0.plusSeconds(30))
        val notices = updated.transit.flatMap { it.notices }
        assertTrue(notices.toString(), notices.any { it == "Baustelle an der Musterallee & Umleitung" })
        assertTrue(notices.none { it.contains("<") || it.contains("&amp;") })
    }

    @Test fun `export advances updatedAt`() {
        val dir = File(temporary.root, "journeys-export")
        val store = JourneyReportStore(dir, { options }, { 0 }, { now }) { blocks, target ->
            target.writeText(blocks.joinToString("\n")); 1 }
        val riding = RouteFixtures.ride().copy(trackingStartedAt = T0)
        val saved = store.sync(ReportSnapshot(riding), auto = true)!!
        now = T0.plusSeconds(900)
        store.export(saved.id)
        assertEquals(now, store.state.value.single().updatedAt)
    }

    @Test fun `batch export removes stale batch pdfs and clear removes the batch folder`() {
        val dir = File(temporary.root, "journeys-batch")
        val store = JourneyReportStore(dir, { options }, { 0 }, { now }) { blocks, target ->
            target.writeText(blocks.joinToString("\n")); 1 }
        val riding = RouteFixtures.ride().copy(trackingStartedAt = T0)
        val saved = store.sync(ReportSnapshot(riding), auto = true)!!
        val batch = File(dir, "batch").apply { mkdirs() }
        val stale = File(batch, "Sammelbericht-alt.pdf").apply {
            writeText("stale"); setLastModified(now.toEpochMilli() - 25L * 3600_000)
        }
        val fresh = File(batch, "Sammelbericht-frisch.pdf").apply { writeText("fresh") }
        store.exportBatch(listOf(saved), "Sammelbericht")
        assertFalse("stale batch pdf removed", stale.exists())
        assertTrue(fresh.exists())
        assertTrue(store.clear())
        assertFalse("batch folder removed by clear", batch.exists())
    }

    @Test fun `export file names never contain consecutive dots`() {
        val fitted = report(listOf(leg("k", "F10", ReportStop("s1", "Musterstadt Nordbahnhof", plannedDeparture = T0))))
        assertFalse(ReportCustomization(filename = "Bericht..alt").exportName(fitted, 1).contains(".."))
        assertFalse(ReportCustomization(filename = "..").exportName(fitted, 1).contains(".."))
        val evidence = DelayEvidence.fromRide(RouteFixtures.ride(boarded = true, delaySeconds = 300L), 1, T0)
        assertFalse(ReportCustomization(filename = "A...B").exportName(evidence).contains(".."))
    }

    /** Bitmap stand-in: exercises the real PDF layout code ending (sender lines, fields, 4-column rows). */
    private class BitmapPages : JourneyReportPdf.Pages {
        var pages = 0
        override fun start(number: Int): android.graphics.Canvas {
            val created = android.graphics.Bitmap.createBitmap(
                JourneyReportPdf.PAGE_WIDTH * 2, JourneyReportPdf.PAGE_HEIGHT * 2,
                android.graphics.Bitmap.Config.ARGB_8888)
            pages++
            return android.graphics.Canvas(created).apply {
                drawColor(android.graphics.Color.WHITE); scale(2f, 2f)
            }
        }
        override fun finish() { pages = pages }
    }

    @Test fun `pdf layout with sender lines, long fields and long stop rows renders fully`() {
        val fitted = report(listOf(
            ReportLeg("k", line = "F10", direction = "Musterstadt Südstadt", tracked = true, stops = listOf(
                ReportStop("s1", "Musterstadt Nordbahnhof, Bahnsteigende Ostseite, langer Zusatztext für den Umbruch",
                    plannedArrival = T0, plannedDeparture = T0.plusSeconds(300),
                    forecastArrival = T0.plusSeconds(1200), forecastDeparture = T0.plusSeconds(1500),
                    forecastFetchedAt = T0),
                ReportStop("s2", "Musterstadt Südstadt",
                    plannedArrival = T0.plusSeconds(1200), forecastArrival = T0.plusSeconds(1500))))))
        val custom = ReportCustomization(name = "Max Muster", senderLines = listOf("Familie Muster", "Musterstraße 1"))
        val pages = BitmapPages()
        val count = JourneyReportPdf.render(JourneyReportText.build(fitted, custom, T0), pages)
        assertTrue(count >= 1)
        assertEquals(count, pages.pages)
    }
}

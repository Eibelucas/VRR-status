package de.luca.mitfahrt.data.backup

import android.app.Application
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.data.RouteFixtures.T0
import de.luca.mitfahrt.reports.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** BackupMerge audit regressions. All names are fictional. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupMergeAuditTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun report(id: String, updatedSeconds: Long, exports: List<ReportExport> = emptyList()) =
        JourneyReport(id, "ride/test", T0, T0.plusSeconds(updatedSeconds), ReportState.FINISHED,
            "Musterstadt Nordbahnhof", "Musterstadt Südstadt",
            listOf(ReportLeg("k", line = "F10", stops = listOf(
                ReportStop("s1", "Musterstadt Nordbahnhof", plannedDeparture = T0)))),
            exports = exports)

    @Test fun `older backup merges non-colliding exports and never writes orphan pdfs`() {
        val reportsDir = temporary.newFolder("reports")
        val journeys = File(reportsDir, "journeys").apply { mkdirs() }
        val id = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val existing = report(id, 5000, listOf(ReportExport(1, T0, false, "lokal-1.pdf")))
        File(journeys, "$id.json").writeText(existing.encode())
        File(journeys, id).apply { mkdirs() }.let {
            File(it, "lokal-1.pdf").writeText("%PDF-1.4 lokal")
            File(it, "export-1.json").writeText(existing.encode())
            File(it, "verwaist-alt.pdf").writeText("%PDF-1.4 orphan")
        }
        // Incoming is older, so the report itself is not taken; export 2 is new, export 1 collides.
        val incoming = report(id, 100, listOf(
            ReportExport(1, T0, false, "fremd-1.pdf"),
            ReportExport(2, T0, false, "backup-2.pdf")))
        val pdf = "%PDF-1.4 backup".toByteArray()
        val contents = BackupContents(T0, emptyList(), listOf(incoming),
            mapOf(id to mapOf(
                "fremd-1.pdf" to pdf,
                "backup-2.pdf" to pdf,
                "export-2.json" to incoming.encode().toByteArray(),
                "niemals-auf-platte.pdf" to pdf
            )), emptyList())

        val result = BackupMerge.reports(contents, reportsDir)

        val persisted = JourneyReport.decode(File(journeys, "$id.json").readText())
        assertEquals(listOf(1, 2), persisted.exports.map { it.number })
        assertEquals("lokal-1.pdf", persisted.exports.first { it.number == 1 }.fileName)
        assertEquals(5000L, persisted.updatedAt.epochSecond - T0.epochSecond)
        val folder = File(journeys, id)
        assertTrue(File(folder, "backup-2.pdf").exists())
        assertTrue(File(folder, "lokal-1.pdf").exists())
        assertFalse("orphaned backup pdf must not be written", File(folder, "niemals-auf-platte.pdf").exists())
        assertFalse("orphaned pre-existing pdf is cleaned", File(folder, "verwaist-alt.pdf").exists())
        assertEquals(1, result.exports)
    }

    @Test fun `route chips group by key so changing stop names do not duplicate`() {
        // Same stop ids (same key), slightly different display names on the two journeys.
        val base = RouteFixtures.ride(boarded = true).copy(trackingStartedAt = T0)
        val renamedRide = base.copy(stops = base.stops.mapIndexed { index, stop ->
            if (index == base.boardingIndex) stop.copy(name = "Musterstadt Nordbahnhof (alt)") else stop
        })
        val first = ArchivedJourney("11111111-1111-4111-8111-111111111111", base, T0, T0)
        val second = ArchivedJourney("22222222-2222-4222-8222-222222222222", renamedRide,
            T0.plusSeconds(3600), T0.plusSeconds(3600))
        assertNotEquals(PunctualityStats.route(first).label, PunctualityStats.route(second).label)
        val routes = PunctualityStats.routes(listOf(first, second))
        assertEquals(1, routes.size)
        assertEquals(PunctualityStats.route(first).key, routes.single().key)
    }
}

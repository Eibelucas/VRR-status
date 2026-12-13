package de.luca.mitfahrt.data.gtfs

import de.luca.mitfahrt.shared.transit.DataOriginStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** External data stays in a temporary directory. See src/test/python/gtfs_integration.py. */
class GtfsArchiveComparisonTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun compareIndependentTimetableWithReopenedIndex() = runBlocking {
        val path = System.getenv("MITFAHRT_GTFS_CASE")
        assumeTrue(!path.isNullOrBlank())
        val expected = JSONObject(File(requireNotNull(path)).readText())
        val archive = File(expected.getString("archive"))
        val day = LocalDate.parse(expected.getString("date"))
        val line = expected.getString("line")
        val boards = expected.getJSONObject("boards")
        assertTrue(boards.length() > 0)
        val root = folder.newFolder()
        val store = LocalGtfsStore(root)
        val preview = archive.inputStream().use { store.prepareZip(it, archive.name) }
        assertNull(store.currentMetadata())
        store.activatePreview(preview)
        val reopened = LocalGtfsStore(root)
        assertEquals(preview.metadata, reopened.currentMetadata())
        val adapter = GtfsLocalAdapter(reopened)
        val midnight = day.atStartOfDay(preview.metadata.zoneId).toInstant()
        for (station in boards.keys()) {
            val rows = boards.getJSONArray(station)
            val actual = reopened.nextDepartures(station, midnight, Duration.ofHours(50), 100_000)
                .filter { it.line == line && it.serviceDate == day }
            assertEquals(rows.length(), actual.size)
            val byTrip = actual.associateBy { it.tripId to it.stopSequence }
            assertEquals(actual.size, byTrip.size)
            for (index in 0 until rows.length()) {
                val row = rows.getJSONArray(index)
                val entry = byTrip.getValue(row.getString(0) to row.getInt(2))
                assertEquals(row.getString(1), entry.stopId)
                assertEquals(Instant.ofEpochSecond(row.getLong(3)), entry.departureInstant)
                assertEquals(row.getString(4), entry.platform)
                assertEquals(row.getString(5), entry.destination)
                assertEquals(expected.getJSONObject("platformCounts").getInt(station), entry.platformCount)
            }
            val first = rows.getJSONArray(0)
            val trip = reopened.tripStops(first.getString(0), day)
            val sequence = expected.getJSONObject("tripSequences").getJSONArray(station)
            assertEquals(sequence.length(), trip.size)
            trip.forEachIndexed { index, stop ->
                assertEquals(sequence.getJSONArray(index).getString(0), stop.stopId)
                assertEquals(sequence.getJSONArray(index).getInt(1), stop.sequence)
            }
            val sample = byTrip.getValue(first.getString(0) to first.getInt(2))
            val board = adapter.stopDepartures(sample.stopId, sample.stopName, sample.departureInstant)
            val departure = board.first { it.line == line && it.schedule?.departure == sample.departureInstant }
            assertEquals(DataOriginStatus.SCHEDULE_ONLY, departure.originStatus)
            assertNull(departure.prediction)
            assertNull(departure.cancellation)
        }
    }
}

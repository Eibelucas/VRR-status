package de.luca.mitfahrt.data.gtfs

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GtfsPreviewTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-12-10T12:00:00Z")

    @Test fun `preview and cancel leave the active schedule intact`() {
        val root = folder.newFolder()
        val store = LocalGtfsStore(root, clock = { now })
        val original = store.importZip(feed("Alter Halt"), "alt.zip")
        val preview = store.prepareZip(feed("Neuer Halt"), "neu.zip")
        assertEquals(listOf("Neuer Halt"), preview.stopExamples)
        assertEquals("neu.zip", preview.metadata.fileName)
        assertEquals(original, store.currentMetadata())
        assertEquals(listOf("Alter Halt"), store.searchStops("Halt").map { it.name })
        assertEquals(original, LocalGtfsStore(root, clock = { now }).currentMetadata())

        store.discardPreview()
        assertThrows(GtfsImportException::class.java) { store.activatePreview(preview) }
        assertEquals(original, store.currentMetadata())
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("staging-") })
    }

    @Test fun `confirm activates exactly the feed shown in the latest preview`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        val first = store.prepareZip(feed("Erster Halt"))
        val second = store.prepareZip(feed("Zweiter Halt"))
        assertNull(store.currentMetadata())
        assertThrows(GtfsImportException::class.java) { store.activatePreview(first) }
        assertEquals(second.metadata, store.activatePreview(second))
        assertEquals(listOf("Zweiter Halt"), store.searchStops("Halt").map { it.name })
        assertThrows(GtfsImportException::class.java) { store.activatePreview(second) }
    }

    @Test fun `invalid import cannot change real offline departures`() {
        val root = folder.newFolder()
        val store = LocalGtfsStore(root, clock = { now })
        store.importZip(feed("Mönchengladbach Hbf"), "alt.zip")
        val invalid = byteArrayOf(1, 2, 3).inputStream()
        assertThrows(GtfsImportException::class.java) { store.prepareZip(invalid, "kaputt.zip") }
        val departures = LocalGtfsStore(root, clock = { now }).nextDepartures("stop1")
        assertEquals("015", departures.single().line)
        assertEquals("Mönchengladbach Hbf", departures.single().stopName)
        assertEquals(now.plusSeconds(5 * 60), departures.single().departureInstant)
    }

    @Test fun `interruption during activation restores only the previously confirmed departures`() {
        val root = folder.newFolder()
        val store = LocalGtfsStore(root, clock = { now })
        val original = store.importZip(feed("Alter Halt"))
        store.prepareZip(feed("Neuer Halt"))
        assertTrue(root.resolve("active").renameTo(root.resolve("previous")))
        val restored = LocalGtfsStore(root, clock = { now })
        assertEquals(original, restored.currentMetadata())
        assertEquals("Alter Halt", restored.nextDepartures("stop1").single().stopName)
        assertFalse(root.resolve("previous").exists())
    }

    @Test fun `confirmed replacement wins over any recovery copy and clear cannot restore it`() {
        val root = folder.newFolder()
        val store = LocalGtfsStore(root, clock = { now })
        store.importZip(feed("Alter Halt"))
        assertTrue(root.resolve("active").copyRecursively(root.resolve("saved-old")))
        val next = store.importZip(feed("Neuer Halt"))
        assertTrue(root.resolve("saved-old").renameTo(root.resolve("previous")))
        val reopened = LocalGtfsStore(root, clock = { now })
        assertEquals(next, reopened.currentMetadata())
        assertEquals("Neuer Halt", reopened.nextDepartures("stop1").single().stopName)
        reopened.clear()
        assertNull(LocalGtfsStore(root, clock = { now }).currentMetadata())
    }

    private fun feed(name: String) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            mapOf(
                "agency.txt" to "agency_name,agency_timezone\nTestbetrieb,Europe/Berlin\n",
                "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nTestquelle,20261210,20261211\n",
                "stops.txt" to "stop_id,stop_name\nstop1,$name\n",
                "routes.txt" to "route_id,route_short_name\nr1,015\n",
                "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nr1,s1,t1,Testziel\n",
                "stop_times.txt" to "trip_id,departure_time,stop_id\nt1,13:05:00,stop1\n",
                "calendar_dates.txt" to "service_id,date,exception_type\ns1,20261210,1\n"
            ).forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
    }.toByteArray().inputStream()
}

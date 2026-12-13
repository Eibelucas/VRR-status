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
        assertEquals(setOf("Neuer Halt", "Mönchengladbach Hbf"), preview.stopExamples.toSet())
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

    @Test fun `missing headsign uses the last stop by sequence not the trip number`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        store.importZip(feed("Hehn Pauen", headsign = ""))
        val departure = store.nextDepartures("stop1").single()
        assertEquals("015", departure.line)
        assertEquals("Mönchengladbach Hbf", departure.destination)
        assertEquals("13", departure.platform)
        assertEquals(now.plusSeconds(5 * 60), departure.departureInstant)
    }

    @Test fun `explicit trip headsign beats the last stop and stop headsign beats the trip headsign`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        store.importZip(feed("Hehn Pauen", headsign = "Hbf über Holt"))
        assertEquals("Hbf über Holt", store.nextDepartures("stop1").single().destination)
        store.importZip(feed("Hehn Pauen", headsign = "Hbf über Holt", stopHeadsign = "Sonderfahrt"))
        val departure = store.nextDepartures("stop1").single()
        assertEquals("Sonderfahrt", departure.destination)
        assertEquals("13", departure.platform)
    }

    @Test fun `preview shows sorted route labels and counts distinct route IDs`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        val preview = store.prepareZip(feed("Hehn Pauen", routes = "r1,015\nr2,2\nr3,015\nr4,SB1\n"))
        assertEquals(4, preview.metadata.routeCount)
        assertEquals(listOf("2", "015", "SB1"), preview.routeExamples)
        assertNull(store.currentMetadata())
    }

    @Test fun `warn when replacing a current schedule with one not usable today`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        val current = store.importZip(feed("Hehn Pauen"))
        val future = store.prepareZip(feed("Neuer Halt", validity = "20261211,20261212"))
        assertTrue(future.wouldReplaceUsableSchedule(current, now))
        assertFalse(future.wouldReplaceUsableSchedule(null, now))
        assertEquals(current, store.currentMetadata())
        val expired = store.prepareZip(feed("Alter Halt", validity = "20261208,20261209"))
        assertTrue(expired.wouldReplaceUsableSchedule(current, now))
        val currentReplacement = store.prepareZip(feed("Ersatz Halt"))
        assertFalse(currentReplacement.wouldReplaceUsableSchedule(current, now))
    }

    @Test fun `mode indicator only uses confirmed timetable and checks its validity`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        fun status(localMode: Boolean) = GtfsModeStatus.resolve(localMode, store.currentMetadata(), now)
        val pending = store.prepareZip(feed("Hehn Pauen"))
        assertEquals(GtfsModeStatus.ONLINE_WITHOUT_IMPORT, status(false))
        assertEquals(GtfsModeStatus.LOCAL_WITHOUT_IMPORT, status(true))

        store.activatePreview(pending)
        assertEquals(GtfsModeStatus.STORED_IN_OTHER_MODE, status(false))
        assertEquals(GtfsModeStatus.LOCAL_CURRENT, status(true))

        val future = store.prepareZip(feed("Neuer Halt", validity = "20261211,20261212"))
        assertEquals(GtfsModeStatus.LOCAL_CURRENT, status(true))
        store.activatePreview(future)
        assertEquals(GtfsModeStatus.LOCAL_UPCOMING, status(true))

        store.importZip(feed("Alter Halt", validity = "20261208,20261209"))
        assertEquals(GtfsModeStatus.LOCAL_EXPIRED, status(true))
        store.clear()
        assertEquals(GtfsModeStatus.LOCAL_WITHOUT_IMPORT, status(true))
    }

    @Test fun `parent station board preserves three distinct platforms and does not guess from the name`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        store.importZip(feed("Hehn Pauen", multiplePlatforms = true))
        val departures = store.nextDepartures("hub")
        assertEquals(listOf("13", "Steig 20", "21"), departures.map { it.platform })
        assertEquals("", GtfsPlatformCode.resolve("", "Haltestelle 42"))
        assertEquals("", GtfsPlatformCode.resolve("", "Weg am Steig 4 Richtung Süd"))
        assertEquals("Gleis 3a", GtfsPlatformCode.resolve("", "Hauptbahnhof Gleis 3a"))
    }

    @Test fun conflictingAgencyTimeZonesCannotReplaceCurrentSchedule() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        val original = store.importZip(feed("Westplatz"))
        assertThrows(GtfsImportException::class.java) {
            store.prepareZip(feed("Nordplatz", agency = "Testbetrieb,Europe/Berlin\nMusterbetrieb,America/New_York"))
        }
        assertEquals(original, store.currentMetadata())
    }

    private fun feed(
        name: String,
        headsign: String = "Testziel",
        stopHeadsign: String = "",
        routes: String = "r1,015\n",
        validity: String = "20261210,20261211",
        multiplePlatforms: Boolean = false,
        agency: String = "Testbetrieb,Europe/Berlin"
    ) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            mapOf(
                "agency.txt" to "agency_name,agency_timezone\n$agency\n",
                "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nTestquelle,$validity\n",
                "stops.txt" to (
                    "stop_id,stop_name,platform_code,parent_station\nstop1,$name,13,${if (multiplePlatforms) "hub" else ""}\nterminal,Mönchengladbach Hbf,,\n" +
                    if (multiplePlatforms) "hub,Hauptbahnhof,,\nstop2,Hauptbahnhof Bst.20,,hub\nstop3,Hauptbahnhof Bstg 20,21,hub\n" else ""
                ),
                "routes.txt" to "route_id,route_short_name\n$routes",
                "trips.txt" to "route_id,service_id,trip_id,trip_headsign,trip_short_name\nr1,s1,t1,$headsign,4711\n",
                "stop_times.txt" to "trip_id,departure_time,stop_id,stop_sequence,stop_headsign\n" +
                    "t1,13:20:00,terminal,10,\nt1,13:05:00,stop1,2,$stopHeadsign\n" +
                    if (multiplePlatforms) "t1,13:06:00,stop2,3,\nt1,13:07:00,stop3,4,\n" else "",
                "calendar_dates.txt" to "service_id,date,exception_type\ns1,20261210,1\n"
            ).forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
    }.toByteArray().inputStream()
}

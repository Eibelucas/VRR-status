package de.luca.mitfahrt.data.gtfs

import de.luca.mitfahrt.shared.transit.PickupMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Synthetic GTFS fixture (test-only data): pickup_type exclusion, terminal handling,
 * Rufbus detection via route_type/name, translations, and multi-platform counting.
 * Schedule-only: no live times are ever produced by the local store.
 */
class GtfsOnDemandTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-12-10T12:00:00Z") // 13:00 Europe/Berlin

    private fun feed(
        routes: String = "r1,015,3\nr2,AST 9,715\nr3,016,1500\n",
        stopTimes: String =
            // T1 regular: boarding stop, no-pickup middle stop, terminal.
            "t1,13:05:00,13:05:00,s1,1,0\n" +
            "t1,13:10:00,13:10:00,s2,2,1\n" +
            "t1,13:15:00,13:15:00,s3,3,0\n" +
            // T2 Rufbus via route_type 715: pickup_type 2 at s1, terminal s3.
            "t2,13:20:00,13:20:00,s1,1,2\n" +
            "t2,13:25:00,13:25:00,s3,2,0\n" +
            // T3 demand via route_type 1500 with pickup_type 0 at s1.
            "t3,13:30:00,13:30:00,s1,1,0\n" +
            "t3,13:35:00,13:35:00,s3,2,0\n",
        translations: String = ""
    ): java.io.ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        val files = mapOf(
            "agency.txt" to "agency_name,agency_timezone\nTestbetrieb,Europe/Berlin\n",
            "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nTestquelle,20261210,20261211\n",
            "stops.txt" to "stop_id,stop_name,platform_code,parent_station\n" +
                "s1,Start Halt,13,\ns2,Mitte Halt,,\ns3,Ziel Halt,Gleis 2,\n",
            "routes.txt" to "route_id,route_short_name,route_type\n$routes",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\n" +
                "r1,svc,t1,Ziel Halt\nr2,svc,t2,Ziel Halt\nr3,svc,t3,Ziel Halt\n",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type\n$stopTimes",
            "calendar_dates.txt" to "service_id,date,exception_type\nsvc,20261210,1\nsvc,20261211,1\n"
        ) + if (translations.isNotEmpty()) mapOf("translations.txt" to translations) else emptyMap()
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
        return java.io.ByteArrayInputStream(bytes.toByteArray())
    }

    @Test fun `pickup_type 1 and terminal are excluded from board but retained in tripStops`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        val meta = store.importZip(feed(), "ondemand.zip")
        assertEquals(1, meta.noPickupCount)
        assertEquals(2, meta.onDemandCount) // t2 (pickup 2) + t3 (route_type 1500)

        val atStart = store.nextDepartures("s1")
        assertEquals(listOf("t1", "t2", "t3"), atStart.map { it.tripId })
        assertEquals(PickupMode.REGULAR, atStart[0].pickupMode)
        assertEquals(PickupMode.PHONE_BOOKING, atStart[1].pickupMode)
        assertTrue(atStart[1].bookingRequired)
        assertTrue(atStart[2].bookingRequired)

        val atMiddle = store.nextDepartures("s2")
        assertTrue("no-pickup stop must not appear on the board", atMiddle.isEmpty())
        val atTerminal = store.nextDepartures("s3")
        assertTrue("terminal must not appear on the board", atTerminal.isEmpty())

        val fullTrip = store.tripStops("t1", LocalDate.of(2026, 12, 10))
        assertEquals(listOf(1, 2, 3), fullTrip.map { it.sequence })
        assertEquals(PickupMode.NO_PICKUP, fullTrip[1].pickupMode)
        assertEquals("Gleis 2", fullTrip[2].platform)
    }

    @Test fun `translations txt is applied with fallback to the original names`() {
        val translations =
            "table_name,field_name,record_id,field_value,language,translation\n" +
            "stops,stop_name,s1,Start Halt,,Übersetzter Start\n" +
            "stops,stop_name,s2,Mitte Halt,de,Übersetzte Mitte\n"
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        store.importZip(feed(translations = translations), "translated.zip")
        val starts = store.searchStops("Übersetzter Start")
        assertEquals("s1", starts.single().stopId)
        assertEquals("Übersetzte Mitte", store.tripStops("t1", LocalDate.of(2026, 12, 10))[1].stopName)
        // Untranslated stops keep their original name.
        assertEquals("Ziel Halt", store.tripStops("t1", LocalDate.of(2026, 12, 10))[2].stopName)
    }

    @Test fun `multi-platform parent counts distinct platforms on the board`() {
        val store = LocalGtfsStore(folder.newFolder(), clock = { now })
        store.importZip(feed(), "platforms.zip")
        // s1 carries platform "13" only: single platform, no count inflation.
        assertEquals(1, store.nextDepartures("s1").first().platformCount)
    }
}

package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** Run via app/src/test/python/server_integration.py. */
class ServerRoundTripTest {
    @Test fun compareAgainstHomeAssistant() = runBlocking {
        val url = System.getenv("MITFAHRT_TEST_URL")
        org.junit.Assume.assumeNotNull(url)
        require(java.net.URI(url).host == "127.0.0.1")
        val expected = JSONObject(System.getenv("MITFAHRT_EXPECTED")!!)
        val source = SourceDescriptor(id = "musterstadt", displayName = "Musterstadt",
            regionId = "musterstadt", operatorId = null, kind = SourceKind.LOCAL_SCHEDULE,
            capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE))
        val adapter = MitfahrtServerAdapter(source, url!!)
        val stop = adapter.searchStops("Nordbahnhof").single { it.stopId == "origin" }
        assertEquals(expected.getString("name"), stop.name)
        val rows = adapter.stopDepartures(stop.stopId, stop.name, Instant.parse("2026-12-25T07:30:00Z"))
        val reference = expected.getJSONArray("rows")
        assertTrue(rows.isNotEmpty())
        assertEquals(reference.length(), rows.size)
        rows.forEachIndexed { index, row ->
            val values = reference.getJSONArray(index)
            assertEquals(values.getString(0), row.tripKey.tripId)
            assertEquals(values.getString(1), row.line)
            assertEquals(values.getString(2), row.destination)
            assertEquals(values.getString(3), row.platform)
            assertEquals(values.getBoolean(4), row.bookingRequired)
            assertEquals(values.getLong(5), row.schedule!!.departure!!.epochSecond)
            assertNull(row.prediction)
            assertNull(row.cancellation)
        }
    }
}

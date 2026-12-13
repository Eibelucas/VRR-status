package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.PickupMode
import de.luca.mitfahrt.shared.transit.SourceCapability
import de.luca.mitfahrt.shared.transit.SourceDescriptor
import de.luca.mitfahrt.shared.transit.SourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/** Contract tests against the `server/` JSON shape using a fake transport (no network). */
class MitfahrtServerAdapterTest {

    private val now: Instant = Instant.parse("2026-12-10T08:00:00Z")
    private val descriptor = SourceDescriptor(
        id = "custom-test",
        displayName = "Custom Test Server",
        regionId = "test-region",
        operatorId = null,
        kind = SourceKind.LOCAL_SCHEDULE,
        capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
    )

    @Test fun rejectCredentialsRedirectTargetsAndMalformedContracts() = runBlocking {
        listOf("https://user:pw@server.invalid", "https://server.invalid/?key=value",
            "https://efa.vrr.de", "https://vrs.de", "http://public.invalid", "https://server.invalid:99999")
            .forEach { assertFalse(it, MitfahrtServerAdapter.validServerUrl(it)) }
        for (root in listOf(JSONObject().put("schemaVersion", 2).put("stopId", "a"),
                JSONObject().put("schemaVersion", 1).put("stopId", "b"))) {
            root.put("regionId", descriptor.regionId)
            val failure = runCatching { adapter({ root }).stopDepartures("a", "A", now) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
    }

    @Test fun scheduleCannotClaimLiveOrCancellationAndKeepsOvernightDate() = runBlocking {
        val root = JSONObject("""{"schemaVersion":1,"regionId":"test-region","stopId":"a","departures":[
            {"tripId":"t","line":"F10","serviceDate":"2026-12-09","plannedAt":"2026-12-10T00:10:00Z",
             "observedAt":"2026-12-10T08:00:00Z","timeState":"LIVE","liveAt":"2026-12-10T08:20:00Z","cancelled":true},
            {"tripId":"u","line":"F10","pickupMode":"NO_PICKUP","plannedAt":"2026-12-10T08:30:00Z"}]}""")
        val row = adapter({ root }).stopDepartures("a", "A", now).single()
        assertEquals("2026-12-09", row.tripKey.serviceDate.toString())
        assertTrue(row.prediction == null && row.cancellation == null)
    }

    private fun adapter(rootFor: (String) -> JSONObject, captured: MutableList<String> = mutableListOf()) =
        MitfahrtServerAdapter(descriptor, "https://server.invalid:8088", transport = { url ->
            captured += url
            rootFor(url)
        }, clock = { now })

    @Test fun `searchStops maps server stops and requires the matching region`() = runBlocking {
        val urls = mutableListOf<String>()
        val adapter = adapter({ url ->
            if (url.contains("/api/v1/stops")) {
                JSONObject(
                    """
                    {"schemaVersion":1,"regionId":"test-region","sourceId":"test-region",
                     "stops":[
                       {"stopId":"s1","name":"Test Halt","latitude":51.0,"longitude":6.0,"platformCode":"13","platformCount":3,"isMultiPlatformHub":true},
                       {"stopId":"s2","name":"Ohne Koordinaten","latitude":null,"longitude":null},
                       {"stopId":"","name":"Kaputt","latitude":51.0,"longitude":6.0}]}
                    """.trimIndent()
                )
            } else {
                JSONObject()
            }
        }, urls)

        val stops = adapter.searchStops("Test")
        assertEquals(listOf("s1", "s2"), stops.map { it.stopId })
        assertEquals("custom-test", stops[0].sourceId)
        assertEquals("test-region", stops[0].regionId)
        assertEquals(51.0, stops[0].latitude!!, 1e-9)
        assertTrue(urls.single().startsWith("https://server.invalid:8088/api/v1/stops?"))
        assertTrue(urls.single().contains("region=test-region"))
    }

    @Test fun `region mismatch is rejected strictly`() = runBlocking {
        val adapter = adapter({
            JSONObject("""{"schemaVersion":1,"regionId":"other-region","sourceId":"other-region","stops":[]}""")
        })
        try {
            adapter.searchStops("Test")
            fail("expected region mismatch to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun `departures carry booking flags, platform labels and schedule-only origin`() = runBlocking {
        val adapter = adapter({ url ->
            assertTrue(url.contains("/api/v1/departures"))
            assertTrue(url.contains("stop_id=s1"))
            JSONObject(
                """
                {"schemaVersion":1,"regionId":"test-region","stopId":"s1","stopName":"Test Halt",
                 "evaluatedAt":"2026-12-10T08:00:00Z","lastSuccessfulFetchAt":"2026-12-10T07:00:00Z","departures":[
                   {"tripId":"t1","lineId":"r1","line":"015","destination":"Test Ziel","stopId":"s1","stopName":"Test Halt",
                    "platform":"13","platformLabel":"Steig 13","plannedAt":"2026-12-10T08:05:00Z","liveAt":null,
                    "delaySeconds":null,"sourceId":"test-region","bookingRequired":false,"pickupMode":"REGULAR","cancelled":false},
                   {"tripId":"t2","lineId":"r2","line":"AST 9","destination":"Test Ziel","stopId":"s1","stopName":"Test Halt",
                    "platform":null,"platformLabel":"Steig nicht angegeben","plannedAt":"2026-12-10T08:20:00Z","liveAt":null,
                    "sourceId":"test-region","bookingRequired":true,"pickupMode":"DEMAND_RESPONSIVE","cancelled":false},
                   {"tripId":"t3","lineId":"r3","line":"9","destination":"Fremd","stopId":"s1","stopName":"Test Halt",
                    "platform":"1","platformLabel":"Steig 1","plannedAt":"2026-12-10T08:30:00Z","liveAt":null,
                    "sourceId":"fremd-region","bookingRequired":false,"pickupMode":"REGULAR","cancelled":false}]}
                """.trimIndent()
            )
        })

        val deps = adapter.stopDepartures("s1", "Test Halt", now)
        assertEquals(listOf("t1", "t2"), deps.map { it.tripKey.tripId })
        assertFalse(deps[0].bookingRequired)
        assertEquals(PickupMode.REGULAR, deps[0].pickupMode)
        assertEquals("Steig 13", deps[0].platform)
        assertTrue(deps[1].bookingRequired)
        assertEquals(PickupMode.ON_DEMAND, deps[1].pickupMode)
        assertEquals("Steig nicht angegeben", deps[1].platform)
        assertTrue(deps.all { it.originStatus == DataOriginStatus.SCHEDULE_ONLY })
        assertTrue(deps.all { it.prediction == null })
        assertEquals(Instant.parse("2026-12-10T07:00:00Z"), deps[0].schedule!!.provenance.fetchedAt)
    }

    @Test fun `cancellation propagates from the transport`() = runBlocking {
        val adapter = MitfahrtServerAdapter(descriptor, "https://server.invalid", transport = {
            throw CancellationException("cancelled")
        })
        try {
            adapter.searchStops("Test")
            fail("expected CancellationException")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test fun `pickup strings from the server map onto the shared model`() {
        assertEquals(PickupMode.PHONE_BOOKING, MitfahrtServerAdapter.parsePickupMode("PHONE_BOOKING"))
        assertEquals(PickupMode.DRIVER_COORDINATION, MitfahrtServerAdapter.parsePickupMode("COORDINATE_WITH_DRIVER"))
        assertEquals(PickupMode.ON_DEMAND, MitfahrtServerAdapter.parsePickupMode("DEMAND_RESPONSIVE"))
        assertEquals(PickupMode.NO_PICKUP, MitfahrtServerAdapter.parsePickupMode("NO_PICKUP"))
        assertEquals(PickupMode.REGULAR, MitfahrtServerAdapter.parsePickupMode("REGULAR"))
        assertEquals(PickupMode.REGULAR, MitfahrtServerAdapter.parsePickupMode(""))
    }
}

package de.luca.mitfahrt.data

import de.luca.mitfahrt.shared.transit.PickupMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Synthetic EFA fixtures: no-pickup exclusion, Rufbus detection, offset-date-time parsing. */
class EfaOnDemandTest {

    private val now: Instant = Instant.parse("2026-12-10T08:00:00Z")

    private fun event(
        tripCode: Int,
        line: String = "015",
        productClass: Int = 5,
        platform: String = "13",
        extraTransport: String = "",
        extraEvent: String = "",
        planned: String = "2026-12-10T08:05:00Z"
    ): String = """
        {"location":{"id":"de:test:stop:1:$platform","name":"Test Hbf","properties":{"platformName":"$platform"}},
         "departureTimePlanned":"$planned","departureTimeEstimated":null,
         $extraEvent
         "transportation":{"id":"new:$line","number":"$line","product":{"class":$productClass},
           "operator":{"code":"NEW"},"destination":{"name":"Test Ziel"},
           "properties":{"tripCode":$tripCode}$extraTransport}}
    """.trimIndent()

    private fun board(vararg events: String): List<Departure> =
        EfaParser.departures(JSONObject("""{"stopEvents":[${events.joinToString(",")}]}"""), observedAt = now)

    @Test fun `no-pickup and disembark-only departures are excluded from the board`() {
        val regular = event(1)
        val noPickupFlag = event(2, extraEvent = """"noPickup":true,""")
        val pickupTypeOne = event(3, extraTransport = ""","pickupType":"1"""")
        val disembarkOnly = event(4, extraEvent = """"properties":{"pickupMode":"DISEMBARK_ONLY"},""")
        val deps = board(regular, noPickupFlag, pickupTypeOne, disembarkOnly)
        assertEquals(listOf("1"), deps.map { it.tripCode })
    }

    @Test fun `ride keeps every stop including no-pickup and terminal stops`() {
        val departure = board(event(7)).single()
        val root = JSONObject(
            """
            {"leg":{"transportation":{"id":"new:015","properties":{"tripCode":"7"}},
             "stopSequence":[
               {"id":"de:test:stop:1:13","name":"Test Hbf","departureTimePlanned":"2026-12-10T08:05:00Z"},
               {"id":"de:test:stop:2","name":"Mitte","arrivalTimePlanned":"2026-12-10T08:10:00Z","departureTimePlanned":"2026-12-10T08:10:00Z"},
               {"id":"de:test:end","name":"Endhalt","arrivalTimePlanned":"2026-12-10T08:15:00Z"}]}}
            """.trimIndent()
        )
        val ride = EfaParser.ride(root, departure, now)
        assertEquals(3, ride.stops.size)
        assertEquals("Endhalt", ride.terminal.name)
    }

    @Test fun `rufbus by product class 10 and by explicit wording requires booking`() {
        val byClass = board(event(10, productClass = 10)).single()
        assertTrue(byClass.bookingRequired)
        assertEquals(PickupMode.ON_DEMAND, byClass.pickupMode)

        val byName = board(event(11, productClass = 5, extraTransport = ""","name":"Rufbus 015"""")).single()
        assertTrue(byName.bookingRequired)

        val regular = board(event(12)).single()
        assertFalse(regular.bookingRequired)
        assertEquals(PickupMode.REGULAR, regular.pickupMode)
    }

    @Test fun `offset date-time values parse and platform count reflects the board`() {
        val deps = board(
            event(20, planned = "2026-12-10T09:05:00+01:00", platform = "1"),
            event(21, planned = "2026-12-10T09:06:00+01:00", platform = "2"),
            event(22, planned = "2026-12-10T09:07:00+01:00", platform = "3")
        )
        assertEquals(Instant.parse("2026-12-10T08:05:00Z"), deps.first().planned)
        assertTrue(deps.all { it.platformCount == 3 })
    }
}

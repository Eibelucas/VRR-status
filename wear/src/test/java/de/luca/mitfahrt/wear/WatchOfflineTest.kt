package de.luca.mitfahrt.wear

import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.WatchTile
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourceDisabledException
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/** Synthetic snapshots and VRR answers. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "de")
class WatchOfflineTest {
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val t0 = Instant.parse("2026-11-18T07:00:00Z")
    private fun ride(sent: Instant, boarding: Instant = t0.plusSeconds(600)) = WatchRide(sent, active = true, running = true,
        fetchedAt = sent, line = "007", destination = "Hbf", boardingAt = boarding)

    @Test fun `old snapshot is offline for a while, then expires`() {
        val r = ride(t0)
        assertEquals(WatchDataState.LIVE, WatchFreshness.state(r, t0.plusSeconds(60)))
        assertEquals(WatchDataState.OFFLINE, WatchFreshness.state(r, t0.plusSeconds(300)))
        assertEquals("Offline · Stand 08:00", WatchFreshness.label(res, r, t0.plusSeconds(300)))
        assertEquals(WatchDataState.EXPIRED, WatchFreshness.state(r, t0.plusSeconds(31 * 60)))
        assertEquals("long after the departure", WatchDataState.EXPIRED, WatchFreshness.state(ride(t0, t0.plusSeconds(60)), t0.plusSeconds(20 * 60)))
    }

    private val identity = DepartureIdentity("de:05116:23007", "new:80007: :H:m26", "4711", Instant.parse("2026-11-18T07:10:00Z"))
    private fun event(line: String, trip: String, planned: String, estimated: String? = null, cancelled: Boolean = false) =
        """{"departureTimePlanned":"$planned",${estimated?.let { "\"departureTimeEstimated\":\"$it\"," } ?: ""}"isCancelled":$cancelled,
           "transportation":{"id":"$line","properties":{"tripCode":"$trip"}}}"""

    @Test fun `direct VRR result only for exactly this departure`() {
        val root = JSONObject("""{"stopEvents":[${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z", "2026-11-18T07:13:00Z")},
            ${event("new:80007: :H:m26", "4712", "2026-11-18T07:20:00Z", "2026-11-18T07:21:00Z")}]}""")
        val result = DirectVrr.parse(root, identity, t0)!!
        assertEquals(Instant.parse("2026-11-18T07:13:00Z"), result.at); assertTrue(result.live)
        val other = JSONObject("""{"stopEvents":[${event("new:80017: :H:m26", "4711", "2026-11-18T07:10:00Z", "2026-11-18T07:13:00Z")}]}""")
        assertNull("other line", DirectVrr.parse(other, identity, t0))
        val plan = DirectVrr.parse(JSONObject("""{"stopEvents":[${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z")}]}"""), identity, t0)!!
        assertFalse(plan.live)
        val twice = JSONObject("""{"stopEvents":[${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z")},${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z")}]}""")
        assertNull("ambiguous", DirectVrr.parse(twice, identity, t0))
        assertTrue(DirectVrr.parse(JSONObject("""{"stopEvents":[${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z", cancelled = true)}]}"""), identity, t0)!!.cancelled)
        assertNull(DepartureIdentity.from(mapOf("ride_stop_id" to "x")))
        assertEquals(identity, DepartureIdentity.from(mapOf("ride_stop_id" to identity.stopId, "ride_line_id" to identity.lineId,
            "ride_trip_code" to identity.tripCode, "ride_planned" to identity.planned.toString())))
    }

    @Test fun `DirectVrr makes zero network requests when VRR is disabled`() = runBlocking {
        assertTrue(DirectVrr.isAllowed(emptyMap()))
        assertFalse(DirectVrr.isAllowed(mapOf(TransitSources.SETTING_VRR_ENABLED to "false")))
        var calls = 0
        val failure = runCatching {
            DirectVrr.fetch(identity, vrrEnabled = false) {
                calls++
                """{"stopEvents":[]}"""
            }
        }.exceptionOrNull()
        assertTrue(failure is SourceDisabledException)
        assertEquals(0, calls)
    }

    @Test fun `reconnect keeps newer snapshot and protects v2 planned times against v1 library duplicates`() {
        val planned = t0.plusSeconds(300) // 08:05 Europe/Berlin
        val v2Live = WatchRide(
            sentAt = t0,
            active = true,
            running = true,
            fetchedAt = t0,
            line = "M12",
            destination = "Lindenplatz",
            boardingAt = t0.plusSeconds(420),
            plannedBoardingAt = planned,
            sourceId = TransitSources.VRR_EFA_ID,
            timeState = ResolvedTimeState.LIVE.name,
            dataAgeSeconds = 5L
        )
        val v1SameTime = WatchProtocol.decode(WatchProtocol.encodeV1(v2Live))
        val libraryWithV1 = WatchLibrary(sentAt = t0, ride = v1SameTime)

        // Same timestamp: v2 metadata from PATH_V2 wins over v1 library duplicate and WatchStore ignores v1 overwrite.
        assertFalse(shouldAcceptRideSnapshot(v2Live, v1SameTime))
        assertFalse(shouldAcceptRideSnapshot(v2Live, v2Live.copy(sentAt = t0.minusSeconds(10))))
        val chosen = selectActiveWatchRide(v2Live, libraryWithV1)!!
        assertTrue(chosen.hasV2Metadata())
        assertEquals(planned, chosen.plannedBoardingAt)

        // After disconnect (>120s), watch falls back to planned time on complication without countdown.
        val disconnectedAt = t0.plusSeconds(180)
        val offlineComp = ComplicationFace.of(res, chosen, null, disconnectedAt)
        assertEquals("08:05", offlineComp.value)
        assertNull(offlineComp.countdownTo)
        assertTrue(offlineComp.description.contains("Stand veraltet"))

        // After reconnect, newer schedule-only v2 snapshot replaces offline state with fresh planned display.
        val reconnectAt = t0.plusSeconds(240)
        val v2Schedule = v2Live.copy(
            sentAt = reconnectAt,
            fetchedAt = reconnectAt,
            boardingAt = null,
            sourceId = TransitSources.LOCAL_OFFLINE_TIMETABLE_ID,
            timeState = ResolvedTimeState.SCHEDULE_ONLY.name,
            dataAgeSeconds = -1L
        )
        assertTrue(shouldAcceptRideSnapshot(v2Live, v2Schedule))
        val reconnected = selectActiveWatchRide(v2Schedule, libraryWithV1)!!
        assertEquals(reconnectAt, reconnected.sentAt)
        assertEquals(WatchDataState.LIVE, WatchFreshness.state(reconnected, reconnectAt.plusSeconds(10)))
        assertEquals(RideTimeDisplay("08:05", "Plan · keine Live-Zeit"), rideTimeDisplay(res, reconnected, reconnectAt.plusSeconds(10)))
    }

    @Test fun `in-flight DirectVrr is discarded on disable and v1 watches lose DepartureIdentity once synced`() = runBlocking {
        var enabled = true
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val job = async {
            runCatching {
                DirectVrr.fetch(identity, vrrEnabled = true, isEnabled = { enabled }) {
                    started.complete(Unit)
                    gate.await()
                    """{"stopEvents":[${event("new:80007: :H:m26", "4711", "2026-11-18T07:10:00Z", "2026-11-18T07:13:00Z")}]}"""
                }
            }
        }
        started.await()
        enabled = false
        gate.complete(Unit)
        assertTrue(job.await().exceptionOrNull() is SourceDisabledException)

        // Disconnected legacy watch library before sync still carries DepartureIdentity (documented boundary).
        val legacyBeforeSync = mapOf(
            "ride_stop_id" to identity.stopId,
            "ride_line_id" to identity.lineId,
            "ride_trip_code" to identity.tripCode,
            "ride_planned" to identity.planned.toString()
        )
        assertNotNull(DepartureIdentity.from(legacyBeforeSync))

        // Synced WatchLibrary when VRR is off removes ride_* identity keys, disabling DirectVrr even for v1 APKs.
        val syncedAfterDisable = mapOf(TransitSources.SETTING_VRR_ENABLED to "false")
        assertNull(DepartureIdentity.from(syncedAfterDisable))
        assertFalse(DirectVrr.isAllowed(syncedAfterDisable))
    }

    @Test fun `watch switches only after the phone reports the new journey`() {
        assertEquals(WatchStartFlow.Result.WAITING, WatchStartFlow.resolve("old", "old", false))
        assertEquals(WatchStartFlow.Result.DONE, WatchStartFlow.resolve("old", "new", false))
        assertEquals("phone refused, e.g. stale choice", WatchStartFlow.Result.FAILED, WatchStartFlow.resolve("old", "old", true))
        assertEquals(WatchStartFlow.Result.DONE, WatchStartFlow.resolve("", "new", true))
    }

    @Test fun `complication falls back safely`() {
        val live = ComplicationFace.of(res, ride(t0), null, t0.plusSeconds(30))
        assertEquals(t0.plusSeconds(600), live.countdownTo); assertEquals("007", live.title)
        val offline = ComplicationFace.of(res, ride(t0), null, t0.plusSeconds(300))
        assertNull("no countdown from old data", offline.countdownTo); assertEquals("Stand", offline.title)
        assertEquals("–", ComplicationFace.of(res, ride(t0), null, t0.plusSeconds(40 * 60)).value)
        val tile = WatchTile("route", "r", "Schule", "017", "Hbf", t0.plusSeconds(400), true, t0)
        assertEquals("017", ComplicationFace.of(res, null, tile, t0.plusSeconds(30)).title)
        assertEquals("Mitfahrt", ComplicationFace.of(res, null, tile, t0.plusSeconds(300)).title)
        assertEquals("Ausfall", ComplicationFace.of(res, ride(t0).copy(cancelled = true), null, t0).value)
    }

    @Test fun directRequestUsesOneLocalDateTimeAcrossMidnightAndRejectsLateDisable() = runBlocking {
        var url = ""
        val chosen = identity.copy(planned = Instant.parse("2026-12-10T23:01:00Z"))
        DirectVrr.fetch(chosen) { url = it; null }
        assertTrue(url.contains("itdDate=20261210"))
        assertTrue(url.contains("itdTime=2359"))
        var allowed = 0
        var sent = 0
        val result = runCatching { DirectVrr.fetch(chosen, isEnabled = { ++allowed == 1 }) { sent++; null } }
        assertTrue(result.exceptionOrNull() is SourceDisabledException)
        DirectVrr.fetch(chosen.copy(lineId = "gtfs:F10")) { sent++; null }
        assertEquals(0, sent)
        val settings = mapOf("ride_stop_id" to identity.stopId, "ride_line_id" to identity.lineId,
            "ride_trip_code" to identity.tripCode, "ride_planned" to identity.planned.toString())
        assertNull(DepartureIdentity.from(settings + (TransitSources.SETTING_VRR_ENABLED to "false")))
        assertNull(DepartureIdentity.from(settings + ("ride_line_id" to "offline:F10")))
    }

    @Test fun directEventMustBeBoardableAtTheSelectedStationAndHaveAnExactStatus() {
        val selected = identity.copy(stopId = "de:00000:10")
        val item = JSONObject(event(selected.lineId, selected.tripCode, selected.planned.toString(),
            selected.planned.plusSeconds(60).toString()))
        val root = JSONObject().put("stopEvents", org.json.JSONArray().put(item))
        item.put("location", JSONObject().put("id", "de:00000:11:1:1"))
        assertNull(DirectVrr.parse(root, selected, t0))
        item.put("location", JSONObject().put("id", "de:00000:10:1:1"))
        item.put("realtimeStatus", "NOT_CANCELLED")
        assertFalse(DirectVrr.parse(root, selected, t0)!!.cancelled)
        item.put("realtimeStatus", org.json.JSONArray().put("canceled"))
        val cancel = DirectVrr.parse(root, selected, t0)!!
        assertTrue(cancel.cancelled)
        assertFalse(cancel.live)
        item.put("realtimeStatus", "NO_BOARDING")
        assertNull(DirectVrr.parse(root, selected, t0))
        item.remove("realtimeStatus")
        item.put("properties", JSONObject().put("pickupType", 1))
        assertNull(DirectVrr.parse(root, selected, t0))
    }

    @Test fun startRequiresTheSameJourneyBoardAndUnexpiredChoice() {
        val choice = de.luca.mitfahrt.shared.WatchDeparture("trip", "F10", "Musterstadt", t0.plusSeconds(180), true)
        val library = WatchLibrary(t0, selected = "route/a", departures = listOf(choice),
            settings = mapOf("journey_key" to "a"), choicesAt = t0.minusSeconds(120))
        assertTrue(library.canStart(choice, "a", "route/a", t0))
        assertFalse(library.canStart(choice, "a", "route/a", t0.plusMillis(1)))
        assertFalse(library.canStart(choice, "b", "route/a", t0))
        assertFalse(library.canStart(choice, "a", "route/b", t0))
        assertFalse(library.canStart(choice.copy(line = "F11"), "a", "route/a", t0))
        assertFalse(library.copy(localChoices = true).canStart(choice, "a", "route/a", t0))
        assertFalse(library.copy(settings = library.settings + (TransitSources.SETTING_VRR_ENABLED to "false"))
            .canStart(choice, "a", "route/a", t0))
    }
}

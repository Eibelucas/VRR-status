package de.luca.mitfahrt.data

import android.app.Application
import android.content.Context
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.CapabilityAvailability
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.FeatureVisibility
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourceKind
import de.luca.mitfahrt.shared.transit.StopBoardQueryService
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** Integration tests for [VrrStopBoardAdapter], [LocalOfflineBoardAdapter], and [StopBoardQueryService]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TransitAdaptersTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2026-06-15T10:00:00Z")
    private val today = now.atZone(OfflineBoards.zone).toLocalDate()

    private val mgStop = Stop("test:mg:100", "Musterplatz MG", GeoPoint(51.1901, 6.4401))
    private val ddStop = Stop("test:d:300", "Musterallee Düsseldorf", GeoPoint(51.2201, 6.7801))
    private val localStop = Stop("test:local:400", "Musterschule Lokal")

    @Before
    fun cleanUp() {
        app.getSharedPreferences(AppSettingsStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "offline_boards").deleteRecursively()
    }

    @Test
    fun `moenchengladbach resolves live VRR when enabled and falls back cleanly to offline board with zero VRR calls when disabled`() = runBlocking {
        val boards = OfflineBoards(app)
        boards.save(
            mgStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(1800),
                departures = listOf(OfflineDeparture("T01", "Muster-Campus", now.plusSeconds(300), "1")),
                reachedEnd = true
            )
        )

        val vrrCalls = AtomicInteger(0)
        var vrrEnabled = true
        val vrr = VrrClient(
            isEnabled = { vrrEnabled },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                efaDeparturesJson(
                    lineId = "new:T01",
                    lineNumber = "T01",
                    operatorCode = "NEW",
                    destination = "Muster-Campus",
                    stopId = mgStop.id,
                    stopName = mgStop.name,
                    platform = "2",
                    tripCode = "trip-mg-1",
                    planned = now.plusSeconds(300),
                    estimated = now.plusSeconds(420)
                )
            }
        )

        val enabledSettings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.MOENCHENGLADBACH.id,
                TransitSources.SETTING_VRR_ENABLED to "true"
            )
        )
        assertTrue(enabledSettings.liveMapAllowed())

        val liveService = buildService(enabledSettings, vrr, boards) { vrrEnabled }
        val liveBoard = liveService.queryStopBoard(mgStop.id, mgStop.name, now)
        assertEquals(1, vrrCalls.get())
        assertTrue(liveBoard.liveMapVisible)
        assertEquals(CapabilityAvailability.AVAILABLE, liveBoard.liveCapability)
        val liveEntry = liveBoard.departures.first { it.originStatus == DataOriginStatus.LIVE_OPERATIONAL }
        assertEquals(ResolvedTimeState.LIVE, liveEntry.status.time.state)
        assertEquals(now.plusSeconds(420), liveEntry.status.time.liveAt)

        // Now disable VRR: outgoing VRR call count must stay at 1 (0 new calls).
        vrrEnabled = false
        val disabledSettings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.MOENCHENGLADBACH.id,
                TransitSources.SETTING_VRR_ENABLED to "false"
            )
        )
        val offlineService = buildService(disabledSettings, vrr, boards) { vrrEnabled }
        val offlineBoard = offlineService.queryStopBoard(mgStop.id, mgStop.name, now)

        assertEquals(1, vrrCalls.get())
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, offlineBoard.liveCapability)
        assertEquals(1, offlineBoard.departures.size)
        val fallback = offlineBoard.departures.single()
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, fallback.status.time.state)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, fallback.originStatus)
    }

    @Test
    fun `mid-flight VRR disable discards late VrrStopBoardAdapter response`() = runBlocking {
        val boards = OfflineBoards(app)
        var vrrEnabled = true
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val vrr = VrrClient(
            isEnabled = { true }, // Force gate testing at VrrClient/StopBoardQueryService post-await level
            transport = { _, _ ->
                started.complete(Unit)
                gate.await()
                efaDeparturesJson(
                    lineId = "new:T01",
                    lineNumber = "T01",
                    operatorCode = "NEW",
                    destination = "Verspätete Antwort",
                    stopId = mgStop.id,
                    stopName = mgStop.name,
                    platform = "2",
                    tripCode = "trip-late-1",
                    planned = now.plusSeconds(300),
                    estimated = now.plusSeconds(420)
                )
            }
        )
        val settings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.MOENCHENGLADBACH.id,
                TransitSources.SETTING_VRR_ENABLED to "true"
            )
        )
        val service = buildService(settings, vrr, boards) { vrrEnabled }

        val job = async { service.queryStopBoard(mgStop.id, mgStop.name, now) }
        started.await()
        vrrEnabled = false
        gate.complete(Unit)
        val board = job.await()

        assertTrue(board.departures.isEmpty())
        assertFalse(TransitSources.VRR_EFA_ID in board.usedSourceIds)
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, board.liveCapability)
    }

    @Test
    fun `duesseldorf allows non-NEW VRR departures while hiding live map`() = runBlocking {
        val boards = OfflineBoards(app)
        val vrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                efaDeparturesJson(
                    lineId = "dd:U75",
                    lineNumber = "U75-Test",
                    operatorCode = "RHB-TEST",
                    destination = "Musterhaus Düsseldorf",
                    stopId = ddStop.id,
                    stopName = ddStop.name,
                    platform = "3",
                    tripCode = "trip-dd-1",
                    planned = now.plusSeconds(360),
                    estimated = now.plusSeconds(420)
                )
            }
        )
        val settings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.DUESSELDORF.id,
                TransitSources.SETTING_VRR_ENABLED to "true"
            )
        )
        assertFalse(settings.liveMapAllowed())

        val board = buildService(settings, vrr, boards) { true }
            .queryStopBoard(ddStop.id, ddStop.name, now)

        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.AVAILABLE, board.liveCapability)
        assertEquals(1, board.departures.size)
        val entry = board.departures.single()
        assertEquals("U75-Test", entry.status.line)
        assertEquals(ResolvedTimeState.LIVE, entry.status.time.state)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, entry.status.vehiclePosition.featureVisibility)
    }

    @Test
    fun `local-only profile ignores enabled VRR setting and resolves offline board`() = runBlocking {
        val boards = OfflineBoards(app)
        boards.save(
            localStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(900),
                departures = listOf(OfflineDeparture("L99", "Musterort Lokal", now.plusSeconds(480), "A")),
                reachedEnd = true
            )
        )
        val vrrCalls = AtomicInteger(0)
        val vrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                JSONObject("""{"stopEvents":[]}""")
            }
        )
        val settings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.LOCAL_ONLY.id,
                TransitSources.SETTING_VRR_ENABLED to "true"
            )
        )
        assertFalse(settings.liveMapAllowed())

        val board = buildService(settings, vrr, boards) { true }
            .queryStopBoard(localStop.id, localStop.name, now)

        assertEquals(0, vrrCalls.get())
        assertEquals(setOf(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID), board.usedSourceIds)
        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.UNSUPPORTED_BY_REGION, board.liveCapability)
        assertEquals(1, board.departures.size)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, board.departures.single().status.time.state)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, board.departures.single().originStatus)
    }

    private fun buildService(
        settings: AppSettings,
        vrr: VrrClient,
        boards: OfflineBoards,
        vrrRuntimeEnabled: () -> Boolean
    ): StopBoardQueryService {
        val profile = settings.regionProfile()
        val policy = settings.toSourcePolicy()
        val adapters = buildList<TransitSourceAdapter> {
            profile.entryFor(TransitSources.VRR_EFA_ID)?.let { entry ->
                add(VrrStopBoardAdapter(vrr, entry.descriptor))
            }
            profile.sources
                // The fixture only owns saved offline boards, not a second imported GTFS feed.
                .filter { it.descriptor.kind == SourceKind.LOCAL_SCHEDULE &&
                    it.descriptor.id != TransitSources.LOCAL_GTFS_IMPORT_ID }
                .forEach { entry ->
                    add(LocalOfflineBoardAdapter(boards, entry.descriptor) { listOf(mgStop, ddStop, localStop) })
                }
        }
        return StopBoardQueryService(
            profile = profile,
            adapters = adapters,
            policy = policy,
            isSourceEnabled = { id ->
                id !in policy.disabledSources && (id != TransitSources.VRR_EFA_ID || vrrRuntimeEnabled())
            }
        )
    }

    private fun efaDeparturesJson(
        lineId: String,
        lineNumber: String,
        operatorCode: String,
        destination: String,
        stopId: String,
        stopName: String,
        platform: String,
        tripCode: String,
        planned: Instant,
        estimated: Instant?
    ): JSONObject {
        val estimatedPart = estimated?.let { """"departureTimeEstimated":"$it",""" }.orEmpty()
        return JSONObject(
            """
            {
              "stopEvents": [
                {
                  "departureTimePlanned": "$planned",
                  $estimatedPart
                  "location": {
                    "id": "$stopId",
                    "name": "$stopName",
                    "properties": { "platformName": "$platform" }
                  },
                  "transportation": {
                    "id": "$lineId",
                    "number": "$lineNumber",
                    "disassembledName": "$lineNumber",
                    "operator": { "code": "$operatorCode" },
                    "destination": { "name": "$destination" },
                    "properties": { "tripCode": "$tripCode" }
                  }
                }
              ]
            }
            """.trimIndent()
        )
    }
}

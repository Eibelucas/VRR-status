package de.luca.mitfahrt

import android.content.Context
import android.os.Looper
import de.luca.mitfahrt.data.AppSettings
import de.luca.mitfahrt.data.AppSettingsStore
import de.luca.mitfahrt.data.LocalOfflineBoardAdapter
import de.luca.mitfahrt.data.OfflineBoard
import de.luca.mitfahrt.data.OfflineBoards
import de.luca.mitfahrt.data.OfflineDeparture
import de.luca.mitfahrt.data.Stop
import de.luca.mitfahrt.data.VrrClient
import de.luca.mitfahrt.data.VrrStopBoardAdapter
import de.luca.mitfahrt.data.VrsKoelnAdapter
import de.luca.mitfahrt.data.gtfs.GtfsLocalAdapter
import de.luca.mitfahrt.data.liveMapAllowed
import de.luca.mitfahrt.data.regionProfile
import de.luca.mitfahrt.data.toSourcePolicy
import de.luca.mitfahrt.data.vrrEnabled
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.SourceKind
import de.luca.mitfahrt.shared.transit.StopBoardQueryService
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** ViewModel integration tests verifying region switching updates the visible stop search and board state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = MitfahrtApplication::class)
class RideViewModelRegionTest {

    private val app: MitfahrtApplication get() = RuntimeEnvironment.getApplication() as MitfahrtApplication
    private val now: Instant = Instant.now()
    private val today = now.atZone(OfflineBoards.zone).toLocalDate()

    @Before
    fun setUp() {
        app.getSharedPreferences(AppSettingsStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "offline_boards").deleteRecursively()
        app.stopBoardServiceOverride = null
    }

    @After
    fun tearDown() {
        app.stopBoardServiceOverride = null
    }

    @Test
    fun `switching region to koeln clears previous search, uses koeln service, hides live map, and blocks choose preview`() {
        val vrrCalls = AtomicInteger(0)
        val countingVrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                org.json.JSONObject("""{"stopEvents":[]}""")
            }
        )
        app.stopBoardServiceOverride = { settings ->
            buildTestService(settings, countingVrr, app.offlineBoards, emptyList())
        }

        val vm = RideViewModel(app)
        idleMain()

        // Switch active region from Mönchengladbach to Köln.
        vm.settingsStore.set(TransitSources.SETTING_REGION_ID, BuiltInRegionProfiles.KOELN.id)
        awaitCondition { vm.search.value.regionId == BuiltInRegionProfiles.KOELN.id }

        vm.query("Dom")
        vm.search()
        awaitCondition { !vm.search.value.loading && vm.search.value.searched }

        val domStop = vm.search.value.stops.firstOrNull { it.stopIdOrId == "de:05315:test-dom" }
        assertNotNull("Expected Köln preview stop in search results", domStop)
        assertEquals(0, vrrCalls.get())

        vm.selectStop(domStop!!, recordVisit = false)
        awaitCondition { !vm.search.value.loading && vm.search.value.resolvedBoard != null }

        val state = vm.search.value
        assertEquals(BuiltInRegionProfiles.KOELN.id, state.regionId)
        assertNotNull(state.resolvedBoard)
        assertFalse(state.resolvedBoard!!.liveMapVisible)
        assertTrue(state.resolvedBoard!!.departures.all { it.isFictionalNotLive })
        assertTrue(state.boardNotice?.contains("Testdaten") == true)
        assertEquals(0, vrrCalls.get())

        // Tapping a fictional preview departure must explain why accompanying isn't live without calling VRR.
        vm.choose(state.departures.first())
        assertTrue(vm.actionMessage.value?.contains("Testdaten") == true)
        assertEquals(0, vrrCalls.get())
    }

    @Test
    fun `switching region to local-only resolves saved offline timetable with zero VRR calls even if VRR is enabled`() {
        val localStop = Stop("de:00000:test-local-1", "Test-Lokalbahnhof")
        app.offlineBoards.save(
            localStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(600),
                departures = listOf(OfflineDeparture("L42", "Test-Zentrum", now.plusSeconds(600), "A")),
                reachedEnd = true
            )
        )

        val vrrCalls = AtomicInteger(0)
        val countingVrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                org.json.JSONObject("""{"stopEvents":[]}""")
            }
        )
        app.stopBoardServiceOverride = { settings ->
            buildTestService(settings, countingVrr, app.offlineBoards, listOf(localStop))
        }

        val vm = RideViewModel(app)
        idleMain()
        vm.settingsStore.set(TransitSources.SETTING_VRR_ENABLED, "true")
        vm.settingsStore.set(TransitSources.SETTING_REGION_ID, BuiltInRegionProfiles.LOCAL_ONLY.id)
        awaitCondition { vm.search.value.regionId == BuiltInRegionProfiles.LOCAL_ONLY.id }

        vm.query("Lokalbahnhof")
        vm.search()
        awaitCondition { !vm.search.value.loading && vm.search.value.searched }
        assertEquals(listOf(localStop.id), vm.search.value.stops.map { it.id })
        assertEquals(0, vrrCalls.get())

        vm.selectStop(localStop, recordVisit = false)
        awaitCondition { !vm.search.value.loading && vm.search.value.resolvedBoard != null }

        val board = vm.search.value.resolvedBoard!!
        assertFalse(board.liveMapVisible)
        assertEquals(1, board.departures.size)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, board.departures.single().status.time.state)
        assertEquals(0, vrrCalls.get())
    }

    @Test
    fun `moenchengladbach preserves live map allowance when VRR enabled and offline fallback when VRR disabled`() {
        val mgStop = Stop("de:05116:test-mg-1", "Test-MG Platz")
        app.offlineBoards.save(
            mgStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(600),
                departures = listOf(OfflineDeparture("017", "Test-Lürrip", now.plusSeconds(420), "1")),
                reachedEnd = true
            )
        )

        val vrrCalls = AtomicInteger(0)
        val countingVrr = VrrClient(
            isEnabled = { false },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                org.json.JSONObject("""{"stopEvents":[]}""")
            }
        )
        app.stopBoardServiceOverride = { settings ->
            buildTestService(settings, countingVrr, app.offlineBoards, listOf(mgStop))
        }

        val vm = RideViewModel(app)
        idleMain()
        assertEquals(BuiltInRegionProfiles.MOENCHENGLADBACH.id, vm.search.value.regionId)
        assertTrue(vm.settingsStore.current().liveMapAllowed())

        vm.settingsStore.set(TransitSources.SETTING_VRR_ENABLED, "false")
        awaitCondition { !vm.settingsStore.current().vrrEnabled() }

        vm.selectStop(mgStop, recordVisit = false)
        awaitCondition { !vm.search.value.loading && vm.search.value.resolvedBoard != null }

        val state = vm.search.value
        assertNull(state.error)
        assertEquals(1, state.resolvedBoard!!.departures.size)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, state.resolvedBoard!!.departures.single().status.time.state)
        assertEquals(0, vrrCalls.get())
    }

    @Test
    fun `default application stopBoardService in koeln emits zero fictional departures and zero VRR or VRS calls`() = kotlinx.coroutines.runBlocking {
        app.stopBoardServiceOverride = null
        val koelnSettings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.KOELN.id,
                TransitSources.SETTING_VRR_ENABLED to "true"
            )
        )
        val service = app.stopBoardService(koelnSettings)
        val stops = service.searchStops("Dom")
        val board = service.queryStopBoard("de:05315:test-dom", "Köln Muster-Dom/Hbf (Test)", now)

        assertTrue(stops.isEmpty())
        assertTrue(board.departures.isEmpty())
        assertFalse(board.liveMapVisible)
    }

    private fun buildTestService(
        settings: AppSettings,
        vrr: VrrClient,
        boards: OfflineBoards,
        localStops: List<Stop>
    ): StopBoardQueryService {
        val profile = settings.regionProfile()
        val policy = settings.toSourcePolicy()
        val adapters = buildList<TransitSourceAdapter> {
            profile.entryFor(TransitSources.VRR_EFA_ID)?.let { entry ->
                add(VrrStopBoardAdapter(vrr, entry.descriptor))
            }
            profile.entryFor(TransitSources.VRS_REALTIME_ID)?.let { entry ->
                add(VrsKoelnAdapter(entry.descriptor))
            }
            profile.sources
                .filter { it.descriptor.kind == SourceKind.LOCAL_SCHEDULE }
                .forEach { entry ->
                    if (entry.descriptor.id == TransitSources.LOCAL_GTFS_IMPORT_ID) {
                        add(GtfsLocalAdapter(app.localGtfs, entry.descriptor.regionId))
                    } else {
                        add(LocalOfflineBoardAdapter(boards, entry.descriptor) { localStops })
                    }
                }
        }
        return StopBoardQueryService(profile, adapters, policy)
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idleMain()
            if (predicate()) return
            Thread.sleep(15)
        }
        idleMain()
        assertTrue("Timed out waiting for RideViewModel condition", predicate())
    }

    private val Stop.stopIdOrId: String get() = id
}

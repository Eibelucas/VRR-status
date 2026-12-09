package de.luca.mitfahrt.data

import android.app.Application
import android.content.Context
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.CapabilityAvailability
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.FeatureVisibility
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.StopBoardQueryService
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** Tests for [VrsKoelnAdapter], [VrsTriasXml], [KoelnFictionalPreview], and VRS settings validation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VrsKoelnAdapterTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2026-12-09T12:00:00Z")
    private val today = now.atZone(OfflineBoards.zone).toLocalDate()
    private val koelnProfile = BuiltInRegionProfiles.KOELN
    private val vrsDesc = koelnProfile.entryFor(TransitSources.VRS_REALTIME_ID)!!.descriptor
    private val localDesc = koelnProfile.entryFor(TransitSources.LOCAL_GTFS_KOELN_ID)!!.descriptor

    @Before
    fun cleanUp() {
        app.getSharedPreferences(AppSettingsStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "offline_boards").deleteRecursively()
    }

    @Test
    fun `unconfigured koeln adapter uses fictional non-live preview with zero network or VRR calls`() = runBlocking {
        val triasCalls = AtomicInteger(0)
        val vrrCalls = AtomicInteger(0)
        val vrr = countingVrrClient(vrrCalls)
        val adapter = VrsKoelnAdapter(
            baseDescriptor = vrsDesc,
            config = VrsOpenServiceConfig(),
            transport = { _, _ ->
                triasCalls.incrementAndGet()
                ""
            }
        )
        assertFalse(adapter.isLiveConfigured)

        val service = buildKoelnService(adapter, vrr, OfflineBoards(app))
        val stops = service.searchStops("Dom")
        assertTrue(stops.any { it.stopId == "de:05315:test-dom" })

        val board = service.queryStopBoard("de:05315:test-dom", "Köln Muster-Dom/Hbf (Test)", now)
        assertEquals(0, triasCalls.get())
        assertEquals(0, vrrCalls.get())
        assertFalse(board.liveMapVisible)
        assertTrue(board.departures.isNotEmpty())
        assertTrue(board.departures.all { it.isFictionalNotLive })
        assertTrue(board.departures.all { it.originStatus == DataOriginStatus.FICTIONAL_NOT_LIVE })
        assertTrue(
            board.departures.all {
                it.status.vehiclePosition.featureVisibility == FeatureVisibility.HIDDEN_UNSUPPORTED
            }
        )
    }

    @Test
    fun `unconfigured koeln does not mix fictional rows into saved local custom stop`() = runBlocking {
        val realLocalStop = Stop("de:05315:local-900", "Köln Lokale Test-Haltestelle")
        val boards = OfflineBoards(app)
        boards.save(
            realLocalStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(1200),
                departures = listOf(OfflineDeparture("18", "Test-Bonn", now.plusSeconds(360), "1")),
                reachedEnd = true
            )
        )

        val adapter = VrsKoelnAdapter(baseDescriptor = vrsDesc, config = VrsOpenServiceConfig())
        val service = buildKoelnService(adapter, countingVrrClient(AtomicInteger(0)), boards, listOf(realLocalStop))
        val board = service.queryStopBoard(realLocalStop.id, realLocalStop.name, now)

        assertEquals(1, board.departures.size)
        val entry = board.departures.single()
        assertFalse(entry.isFictionalNotLive)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, entry.originStatus)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, entry.status.time.state)
    }

    @Test
    fun `configured VRS TRIAS adapter parses stops, planned time, live prediction, cancellation, and source`() = runBlocking {
        val triasCalls = AtomicInteger(0)
        val vrrCalls = AtomicInteger(0)
        var lastRequestBody = ""
        val adapter = VrsKoelnAdapter(
            baseDescriptor = vrsDesc,
            config = VrsOpenServiceConfig(
                endpointUrl = "https://trias.example.invalid/trias",
                requestorRef = "test-requestor-only"
            ),
            transport = { _, xml ->
                triasCalls.incrementAndGet()
                lastRequestBody = xml
                if ("LocationInformationRequest" in xml) {
                    sampleTriasLocationResponse()
                } else {
                    sampleTriasStopEventResponse(now)
                }
            }
        )
        assertTrue(adapter.isLiveConfigured)

        val service = buildKoelnService(adapter, countingVrrClient(vrrCalls), OfflineBoards(app))
        val stops = service.searchStops("Musterplatz")
        assertEquals(1, stops.size)
        assertEquals("de:05315:test-999", stops.single().stopId)
        assertEquals("Köln Musterplatz", stops.single().name)
        assertTrue("test-requestor-only" in lastRequestBody)

        val board = service.queryStopBoard("de:05315:test-999", "Köln Musterplatz", now)
        assertEquals(2, triasCalls.get())
        assertEquals(0, vrrCalls.get())
        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.AVAILABLE, board.liveCapability)
        assertEquals(2, board.departures.size)

        val live = board.departures[0]
        assertFalse(live.isFictionalNotLive)
        assertEquals(DataOriginStatus.LIVE_OPERATIONAL, live.originStatus)
        assertEquals(ResolvedTimeState.LIVE, live.status.time.state)
        assertEquals(now.plusSeconds(300), live.status.time.plannedAt)
        assertEquals(now.plusSeconds(480), live.status.time.liveAt)
        assertEquals("VRS TRIAS live", live.status.time.liveProvenance?.source?.displayName)
        assertEquals("B", live.platform)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, live.status.vehiclePosition.featureVisibility)

        val cancelled = board.departures[1]
        assertTrue(cancelled.status.cancellation.cancelled)
        assertEquals(ResolvedTimeState.CANCELLED, cancelled.status.time.state)
    }

    @Test
    fun `configured VRS TRIAS outage falls back cleanly to local schedule without VRR calls`() = runBlocking {
        val stop = Stop("de:05315:test-999", "Köln Musterplatz")
        val boards = OfflineBoards(app)
        boards.save(
            stop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(1800),
                departures = listOf(OfflineDeparture("1", "Test-Weiden", now.plusSeconds(420), "2")),
                reachedEnd = true
            )
        )
        val vrrCalls = AtomicInteger(0)
        val failingVrs = VrsKoelnAdapter(
            baseDescriptor = vrsDesc,
            config = VrsOpenServiceConfig(
                endpointUrl = "https://trias.example.invalid/trias",
                requestorRef = "test-requestor-only"
            ),
            transport = { _, _ -> throw IOException("Simulated VRS outage") }
        )

        val service = buildKoelnService(failingVrs, countingVrrClient(vrrCalls), boards, listOf(stop))
        val board = service.queryStopBoard(stop.id, stop.name, now)

        assertEquals(0, vrrCalls.get())
        assertFalse(board.liveMapVisible)
        assertTrue(TransitSources.VRS_REALTIME_ID in board.unavailableSourceIds)
        assertEquals(1, board.departures.size)
        val entry = board.departures.single()
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, entry.status.time.state)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, entry.originStatus)
        assertEquals(localDesc.displayName, entry.status.time.plannedProvenance?.source?.displayName)
    }

    @Test
    fun `disabling VRR while koeln is selected does not disable VRS or trigger VRR`() = runBlocking {
        val vrrCalls = AtomicInteger(0)
        val adapter = VrsKoelnAdapter(
            baseDescriptor = vrsDesc,
            config = VrsOpenServiceConfig(
                endpointUrl = "https://trias.example.invalid/trias",
                requestorRef = "test-requestor-only"
            ),
            transport = { _, _ -> sampleTriasStopEventResponse(now) }
        )
        val settings = AppSettings(
            mapOf(
                TransitSources.SETTING_REGION_ID to BuiltInRegionProfiles.KOELN.id,
                TransitSources.SETTING_VRR_ENABLED to "false"
            )
        )
        val policy = settings.toSourcePolicy()
        assertFalse(settings.liveMapAllowed())
        assertFalse(TransitSources.VRS_REALTIME_ID in policy.disabledSources)

        val board = buildKoelnService(adapter, countingVrrClient(vrrCalls), OfflineBoards(app), emptyList(), policy)
            .queryStopBoard("de:05315:test-999", "Köln Musterplatz", now)

        assertEquals(0, vrrCalls.get())
        assertEquals(2, board.departures.size)
        assertEquals(ResolvedTimeState.LIVE, board.departures.first().status.time.state)
    }

    @Test
    fun `VRS OpenService settings reject insecure URLs or unsafe RequestorRef tokens and default empty`() {
        val defaults = AppSettings()
        assertFalse(defaults.vrsOpenServiceConfig().isConfigured)
        assertEquals("", defaults.vrsOpenServiceConfig().endpointUrl)
        assertEquals("", defaults.vrsOpenServiceConfig().requestorRef)

        val cleaned = SettingsCatalog.clean(
            mapOf(
                TransitSources.SETTING_VRS_TRIAS_ENDPOINT to "http://insecure.example.invalid/trias",
                TransitSources.SETTING_VRS_REQUESTOR_REF to "bad<tag>"
            )
        )
        assertNull(cleaned[TransitSources.SETTING_VRS_TRIAS_ENDPOINT])
        assertNull(cleaned[TransitSources.SETTING_VRS_REQUESTOR_REF])

        val valid = SettingsCatalog.clean(
            mapOf(
                TransitSources.SETTING_VRS_TRIAS_ENDPOINT to "https://trias.example.invalid/trias",
                TransitSources.SETTING_VRS_REQUESTOR_REF to "vrs_client_01"
            )
        )
        assertEquals("https://trias.example.invalid/trias", valid[TransitSources.SETTING_VRS_TRIAS_ENDPOINT])
        assertEquals("vrs_client_01", valid[TransitSources.SETTING_VRS_REQUESTOR_REF])
    }

    private fun countingVrrClient(calls: AtomicInteger): VrrClient = VrrClient(
        isEnabled = { true },
        transport = { _, _ ->
            calls.incrementAndGet()
            org.json.JSONObject("""{"stopEvents":[]}""")
        }
    )

    private fun buildKoelnService(
        vrsAdapter: VrsKoelnAdapter,
        vrr: VrrClient,
        boards: OfflineBoards,
        localStops: List<Stop> = emptyList(),
        policy: de.luca.mitfahrt.shared.transit.SourcePolicy = koelnProfile.toPolicy()
    ): StopBoardQueryService {
        val adapters: List<TransitSourceAdapter> = listOf(
            // Register a VRR adapter intentionally to verify StopBoardQueryService keeps it blocked in Köln.
            VrrStopBoardAdapter(vrr, TransitSources.vrrEfa(BuiltInRegionProfiles.MOENCHENGLADBACH.id)),
            vrsAdapter,
            LocalOfflineBoardAdapter(boards, localDesc) { localStops }
        )
        return StopBoardQueryService(koelnProfile, adapters, policy)
    }

    private fun sampleTriasLocationResponse(): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <trias:Trias xmlns:trias="http://www.vdv.de/trias" version="1.1">
          <trias:ServiceDelivery>
            <trias:DeliveryPayload>
              <trias:LocationInformationResponse>
                <trias:LocationResult>
                  <trias:Location>
                    <trias:StopPoint>
                      <trias:StopPointRef>de:05315:test-999</trias:StopPointRef>
                      <trias:StopPointName><trias:Text>Köln Musterplatz</trias:Text></trias:StopPointName>
                    </trias:StopPoint>
                    <trias:GeoPosition>
                      <trias:Longitude>6.9501</trias:Longitude>
                      <trias:Latitude>50.9401</trias:Latitude>
                    </trias:GeoPosition>
                  </trias:Location>
                </trias:LocationResult>
              </trias:LocationInformationResponse>
            </trias:DeliveryPayload>
          </trias:ServiceDelivery>
        </trias:Trias>
    """.trimIndent()

    private fun sampleTriasStopEventResponse(base: Instant): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <Trias xmlns="http://www.vdv.de/trias" version="1.1">
          <ServiceDelivery>
            <DeliveryPayload>
              <StopEventResponse>
                <StopEventResult>
                  <StopEvent>
                    <ThisCall>
                      <CallAtStop>
                        <StopPointRef>de:05315:test-999</StopPointRef>
                        <StopPointName><Text>Köln Musterplatz</Text></StopPointName>
                        <PlannedBay><Text>B</Text></PlannedBay>
                        <ServiceDeparture>
                          <TimetabledTime>${base.plusSeconds(300)}</TimetabledTime>
                          <EstimatedTime>${base.plusSeconds(480)}</EstimatedTime>
                        </ServiceDeparture>
                      </CallAtStop>
                    </ThisCall>
                    <Service>
                      <OperatingDayRef>2026-12-09</OperatingDayRef>
                      <JourneyRef>vrs-trip-1</JourneyRef>
                      <PublishedLineName><Text>18</Text></PublishedLineName>
                      <DestinationText><Text>Test-Bonn Hbf</Text></DestinationText>
                    </Service>
                  </StopEvent>
                </StopEventResult>
                <StopEventResult>
                  <StopEvent>
                    <ThisCall>
                      <CallAtStop>
                        <StopPointRef>de:05315:test-999</StopPointRef>
                        <StopPointName><Text>Köln Musterplatz</Text></StopPointName>
                        <ServiceDeparture>
                          <TimetabledTime>${base.plusSeconds(600)}</TimetabledTime>
                        </ServiceDeparture>
                      </CallAtStop>
                    </ThisCall>
                    <Service>
                      <OperatingDayRef>2026-12-09</OperatingDayRef>
                      <JourneyRef>vrs-trip-2</JourneyRef>
                      <PublishedLineName><Text>16</Text></PublishedLineName>
                      <DestinationText><Text>Test-Sürth</Text></DestinationText>
                      <Cancelled>true</Cancelled>
                    </Service>
                  </StopEvent>
                </StopEventResult>
              </StopEventResponse>
            </DeliveryPayload>
          </ServiceDelivery>
        </Trias>
    """.trimIndent()
}

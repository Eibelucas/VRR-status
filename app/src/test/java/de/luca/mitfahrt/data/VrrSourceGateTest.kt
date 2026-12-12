package de.luca.mitfahrt.data

import android.app.Application
import android.content.Context
import de.luca.mitfahrt.shared.transit.SourceDisabledException
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.widgets.ActiveRideInput
import de.luca.mitfahrt.widgets.FetchFailure
import de.luca.mitfahrt.widgets.TimeKind
import de.luca.mitfahrt.widgets.WidgetConfig
import de.luca.mitfahrt.widgets.WidgetKind
import de.luca.mitfahrt.widgets.WidgetPresenter
import de.luca.mitfahrt.widgets.WidgetRepository
import de.luca.mitfahrt.widgets.WidgetSnapshot
import de.luca.mitfahrt.widgets.WidgetStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** Request-counting regression tests proving VRR=off blocks all VRR calls and stale VRR caches. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VrrSourceGateTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2026-12-09T08:00:00Z")
    private val fictionalStop = Stop(
        id = "muster:stop:nord",
        name = "Musterstadt Nord",
        point = GeoPoint(51.001, 6.002)
    )
    private val fictionalDeparture = Departure(
        lineId = "muster:M12",
        line = "M12",
        destination = "Musterstadt Lindenplatz",
        stopId = fictionalStop.id,
        stopName = fictionalStop.name,
        tripCode = "1001",
        planned = now.plusSeconds(300),
        estimated = now.plusSeconds(420),
        platform = "1",
        observedAt = now.minusSeconds(10),
        operator = "MUSTERBUS"
    )
    private val fictionalRide = Ride(
        departure = fictionalDeparture,
        stops = listOf(
            RideStop(
                id = fictionalStop.id,
                name = fictionalStop.name,
                point = GeoPoint(51.001, 6.002),
                arrival = null,
                departure = now.plusSeconds(300),
                estimatedDeparture = now.plusSeconds(420)
            ),
            RideStop(
                id = "muster:stop:linden",
                name = "Musterstadt Lindenplatz",
                point = GeoPoint(51.011, 6.012),
                arrival = now.plusSeconds(900),
                departure = null,
                estimatedArrival = now.plusSeconds(1020)
            )
        ),
        boardingIndex = 0,
        fetchedAt = now.minusSeconds(5),
        boarded = false
    )

    @Before
    fun cleanUp() {
        app.getSharedPreferences(AppSettingsStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "offline_boards").deleteRecursively()
        File(app.cacheDir, "test_shapes.json").delete()
    }

    @Test
    fun disabledSourceCannotRestoreOrRepublishOldUpdates() {
        val settings = AppSettingsStore(app)
        val store = RideStore(app)
        val timestamp = Instant.now()
        val cached = fictionalRide.copy(
            fetchedAt = timestamp, gpsPassedIndex = 0, targetStopIndex = 1,
            departure = fictionalDeparture.copy(cancelled = true, notices = listOf("Musterhinweis")),
            stops = listOf(fictionalRide.stops.first(), fictionalRide.terminal.copy(
                arrival = timestamp.plusSeconds(900), estimatedArrival = timestamp.plusSeconds(960), cancelled = true))
        )
        store.setRide(cached)
        assertTrue(settings.set(TransitSources.SETTING_VRR_ENABLED, "false"))
        store.hideVrrUpdates()
        store.update { it.copy(ride = cached, candidates = listOf(cached.departure)) }
        assertTrue(store.state.value.candidates.isEmpty())
        val restarted = RideStore(app)
        listOf(store.state.value.ride, store.lastRide.value, restarted.state.value.ride, restarted.lastRide.value).forEach {
            val ride = requireNotNull(it)
            assertEquals(cached.departure.key, ride.departure.key)
            assertEquals(0, ride.gpsPassedIndex)
            assertEquals(1, ride.targetStopIndex)
            assertNull(ride.departure.estimated)
            assertNull(ride.departure.observedAt)
            assertTrue(ride.departure.platform.isEmpty() && ride.departure.notices.isEmpty())
            assertFalse(ride.departure.cancelled)
            assertTrue(ride.stops.none { stop -> stop.cancelled || stop.estimated != null })
        }
        val model = WidgetPresenter.present(
            WidgetConfig(WidgetKind.ACTIVE, info = de.luca.mitfahrt.widgets.InfoLevel.DETAILED),
            WidgetSnapshot(), timestamp, active = ActiveRideInput(cached, true, false, false))
        assertTrue(model.rows.isNotEmpty())
        assertTrue(model.rows.all { it.timeKind == TimeKind.SCHEDULE && it.title != "Musterhinweis" })
        val local = fictionalRide.copy(departure = fictionalDeparture.copy(lineId = "gtfs:F10"))
        assertEquals(local, local.forVrrSetting(false))
        settings.close()
    }

    @Test
    fun `disabled VrrClient performs zero outgoing calls across every endpoint and clears path cache`() = runBlocking {
        var enabled = true
        val requests = AtomicInteger(0)
        val client = VrrClient(
            isEnabled = { enabled },
            transport = { endpoint, _ ->
                requests.incrementAndGet()
                if (endpoint == "XML_STOPSEQCOORD_REQUEST") {
                    JSONObject(
                        """{"leg":{"transportation":{"id":"muster:M12","properties":{"tripCode":"1001"}},"coords":[[51.001,6.002],[51.011,6.012]]}}"""
                    )
                } else {
                    JSONObject()
                }
            }
        )

        // Populate tripCoords cache while enabled.
        val cachedBefore = client.tripPath(fictionalDeparture)
        assertEquals(2, cachedBefore?.size)
        assertEquals(1, requests.get())
        assertEquals(2, client.tripPath(fictionalDeparture)?.size)
        assertEquals(1, requests.get())

        // Disable VRR: every endpoint must throw SourceDisabledException with 0 outgoing calls.
        enabled = false
        requests.set(0)

        val calls: List<suspend () -> Unit> = listOf(
            { client.search("Musterstadt") },
            { client.resolveStop(Stop("raw:1", "Musterstadt")) },
            { client.nearbyWithin(GeoPoint(51.001, 6.002), 500) },
            { client.departures(fictionalStop) },
            { client.offlineTimetable(fictionalStop, LocalDate.of(2026, 12, 9)) },
            { client.ride(fictionalDeparture) },
            { client.tripPath(fictionalDeparture) },
            { client.platforms(fictionalStop.id) },
            { client.linesByNumber("M12") },
            { client.servingLines(fictionalStop.id) },
            { client.lineStops("muster:M12") },
            {
                client.trips(
                    TripQuery(
                        origin = TripPlace(PlaceKind.STOP, "muster:stop:nord", "Nord"),
                        destination = TripPlace(PlaceKind.STOP, "muster:stop:linden", "Lindenplatz")
                    ),
                    TripPage(TripTimeMode.DEPART, now)
                )
            },
            { client.plannerStops("Musterstadt") }
        )

        calls.forEach { call ->
            val failure = runCatching { call() }.exceptionOrNull()
            assertTrue("Expected SourceDisabledException, got $failure", failure is SourceDisabledException)
        }
        assertEquals(0, requests.get())
    }

    @Test
    fun `route shape repository performs zero calls and hides cached variants when VRR is off`() = runBlocking {
        val requests = AtomicInteger(0)
        val cache = RouteShapeCache(File(app.cacheDir, "test_shapes.json"))
        val street = RouteFixtures.street
        val baseRide = RouteFixtures.ride()
        cache.put(RouteShape.variantKey(baseRide), street)

        val repo = RouteShapeRepository(
            fetchTrip = {
                requests.incrementAndGet()
                street
            },
            cache = cache,
            isVrrEnabled = { false }
        )

        assertNull(repo.load(baseRide))
        assertEquals(0, requests.get())
    }

    @Test
    fun `offline prefetcher sends zero VRR requests when VRR source setting is off`() = runBlocking {
        val requests = AtomicInteger(0)
        val client = VrrClient(
            isEnabled = { false },
            transport = { _, _ ->
                requests.incrementAndGet()
                JSONObject()
            }
        )
        val settings = AppSettings(
            values = mapOf(
                "offline_prefetch" to "true",
                TransitSources.SETTING_VRR_ENABLED to "false"
            )
        )
        val plan = RoutePlan(
            id = "r1",
            name = "Zur Schule",
            origin = fictionalStop,
            destination = Stop("muster:stop:linden", "Lindenplatz"),
            line = "M12"
        )

        OfflinePrefetcher.prefetchIfDue(app, settings, listOf(plan), OfflineBoards(app), client, now)

        assertEquals(0, requests.get())
    }

    @Test
    fun `widget repository blocks VRR calls, drops stale VRR snapshots, and keeps local offline timetable`() = runBlocking {
        val requests = AtomicInteger(0)
        val vrr = VrrClient(
            isEnabled = { false },
            transport = { _, _ ->
                requests.incrementAndGet()
                JSONObject()
            }
        )
        val boards = OfflineBoards(app)
        val repoWithoutBoard = WidgetRepository(
            context = app,
            vrrProvider = { vrr },
            isVrrEnabled = { false },
            offlineBoardsProvider = { boards },
            routePlansProvider = { emptyList() },
            activeStateProvider = { ActiveRideInput(fictionalRide, tracking = true, refreshFailed = false, vrrEnabled = false) },
            smartRouteSelector = { _, _ -> null }
        )
        val stalePrevious = WidgetSnapshot(
            fetchedAt = now.minusSeconds(20),
            departures = listOf(fictionalDeparture),
            ride = fictionalRide
        )
        val stopConfig = WidgetConfig(WidgetKind.STOP, fictionalStop.id, fictionalStop.name)

        val disabledSnap = repoWithoutBoard.fetch(stopConfig, stalePrevious, now)
        assertEquals(0, requests.get())
        assertEquals(FetchFailure.SOURCE_DISABLED, disabledSnap.failure)
        assertTrue(disabledSnap.departures.isEmpty())
        assertNull(disabledSnap.fetchedAt)

        val presented = WidgetPresenter.present(stopConfig, disabledSnap, now)
        assertEquals(WidgetStatus.ERROR, presented.status)
        assertTrue(presented.rows.isEmpty())
        assertTrue(presented.statusLine?.contains("VRR deaktiviert") == true)

        // Even if an old cached snapshot somehow still held VRR departures, presenter hides them under SOURCE_DISABLED.
        val leakedCachePresented = WidgetPresenter.present(
            stopConfig,
            stalePrevious.copy(failure = FetchFailure.SOURCE_DISABLED, offlineFallback = false),
            now
        )
        assertTrue(leakedCachePresented.rows.isEmpty())

        // Now save a local offline timetable for today: it remains usable with 0 VRR requests.
        val today = now.atZone(ZoneId.of("Europe/Berlin")).toLocalDate()
        boards.save(
            fictionalStop,
            OfflineBoard(
                day = today,
                savedAt = now.minusSeconds(120),
                departures = listOf(OfflineDeparture("M12", "Lindenplatz", now.plusSeconds(600), "1")),
                reachedEnd = true
            )
        )
        val local = requireNotNull(boards.get(fictionalStop, today))
        boards.save(fictionalStop, local.copy(fromVrr = true))
        assertTrue(repoWithoutBoard.fetch(stopConfig, stalePrevious, now).departures.isEmpty())
        assertTrue(boards.get(fictionalStop, today)!!.fromVrr)
        boards.save(fictionalStop, local)
        val localSnap = repoWithoutBoard.fetch(stopConfig, stalePrevious, now)
        assertEquals(0, requests.get())
        assertTrue(localSnap.offlineFallback)
        assertEquals(FetchFailure.SOURCE_DISABLED, localSnap.failure)
        assertEquals(1, localSnap.departures.size)

        val localPresented = WidgetPresenter.present(stopConfig, localSnap, now)
        assertEquals(1, localPresented.rows.size)
        assertEquals(TimeKind.SCHEDULE, localPresented.rows.single().timeKind)
        assertTrue(localPresented.statusLine?.contains("Fahrplan (lokal)") == true)

        // Active ride widget also blocks VRR refresh and suppresses VRR predictions when disabled.
        val activeConfig = WidgetConfig(WidgetKind.ACTIVE, action = "ride")
        val activeSnap = repoWithoutBoard.fetch(activeConfig, stalePrevious, now)
        assertEquals(0, requests.get())
        assertEquals(FetchFailure.SOURCE_DISABLED, activeSnap.failure)
        assertNull(activeSnap.ride)

        val activeModel = WidgetPresenter.present(
            activeConfig,
            stalePrevious,
            now,
            active = ActiveRideInput(fictionalRide, tracking = true, refreshFailed = false, vrrEnabled = false)
        )
        assertTrue(activeModel.rows.none { it.timeKind == TimeKind.LIVE || it.timeKind == TimeKind.PROGNOSIS })
    }

    @Test
    fun `other sources like NewVehicleClient remain operational when VRR is disabled`() = runBlocking {
        val settings = AppSettings(mapOf(TransitSources.SETTING_VRR_ENABLED to "false"))
        assertFalse(settings.vrrEnabled())
        assertEquals(setOf(TransitSources.VRR_EFA_ID), settings.toSourcePolicy().disabledSources)

        val newRequests = AtomicInteger(0)
        val newClient = NewVehicleClient(
            clock = { now },
            request = {
                newRequests.incrementAndGet()
                """{"bus42":{"raw":{"lat":51.001,"lon":6.002,"time":${now.epochSecond - 5},"route":"M12","terminus":"Lindenplatz"},"geomatching":{"IS_GEORTET":true,"IS_ONLINE":true,"LI_NR":"M12"}}}"""
            }
        )
        val vehicles = newClient.fetch()
        assertEquals(1, newRequests.get())
        assertEquals(1, vehicles.size)
        assertEquals("M12", vehicles.single().line)
    }

    @Test
    fun `mid-flight VRR disable discards late responses from caches and displays`() = runBlocking {
        // 1. VrrClient: tripPath & ride must not populate tripCoords if VRR is disabled while awaiting transport.
        var clientEnabled = true
        val gate = CompletableDeferred<Unit>()
        val vrrRequests = AtomicInteger(0)
        val gatedClient = VrrClient(
            isEnabled = { clientEnabled },
            transport = { endpoint, _ ->
                vrrRequests.incrementAndGet()
                gate.await()
                when (endpoint) {
                    "XML_STOPSEQCOORD_REQUEST" -> JSONObject(
                        """{"leg":{"transportation":{"id":"muster:M12","properties":{"tripCode":"1001"}},"coords":[[51.001,6.002],[51.011,6.012]]}}"""
                    )
                    else -> JSONObject()
                }
            }
        )
        val pathJob = async { runCatching { gatedClient.tripPath(fictionalDeparture) } }
        while (vrrRequests.get() == 0) kotlinx.coroutines.yield()
        clientEnabled = false
        gate.complete(Unit)
        val lateResult = pathJob.await()
        assertTrue(lateResult.exceptionOrNull() is SourceDisabledException)
        // Re-enabling must not serve a stale cached path from the aborted in-flight response.
        clientEnabled = true
        val secondGateClient = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                vrrRequests.incrementAndGet()
                JSONObject("""{"leg":{"transportation":{"id":"muster:M12","properties":{"tripCode":"1001"}},"coords":[[51.001,6.002],[51.011,6.012]]}}""")
            }
        )
        assertEquals(1, vrrRequests.get())
        // Also verify same instance didn't cache: second call while disabled throws before transport.
        clientEnabled = false
        assertTrue(runCatching { gatedClient.tripPath(fictionalDeparture) }.exceptionOrNull() is SourceDisabledException)
        assertEquals(1, vrrRequests.get())
        secondGateClient.clearCaches()

        // 2. RouteShapeRepository: late response must not write RouteShapeCache.
        var shapeEnabled = true
        val shapeStarted = CompletableDeferred<Unit>()
        val shapeGate = CompletableDeferred<Unit>()
        val shapeCacheFile = File(app.cacheDir, "test_shapes.json").apply { delete() }
        val shapeCache = RouteShapeCache(shapeCacheFile)
        val shapeRepo = RouteShapeRepository(
            fetchTrip = {
                shapeStarted.complete(Unit)
                shapeGate.await()
                RouteFixtures.street
            },
            cache = shapeCache,
            isVrrEnabled = { shapeEnabled }
        )
        val baseRide = RouteFixtures.ride()
        val shapeJob = async { shapeRepo.load(baseRide) }
        shapeStarted.await()
        shapeEnabled = false
        shapeGate.complete(Unit)
        assertNull(shapeJob.await())
        assertNull(shapeCache.get(RouteShape.variantKey(baseRide)))

        // 3. OfflinePrefetcher: late response must not write OfflineBoards.
        var prefetchEnabled = true
        val prefetchStarted = CompletableDeferred<Unit>()
        val prefetchGate = CompletableDeferred<Unit>()
        val prefetchVrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                prefetchStarted.complete(Unit)
                prefetchGate.await()
                JSONObject("""{"stopEvents":[]}""")
            }
        )
        val boards = OfflineBoards(app)
        val plan = RoutePlan(
            id = "r1",
            name = "Muster",
            origin = fictionalStop,
            destination = Stop("muster:stop:linden", "Lindenplatz"),
            line = "M12"
        )
        val prefetchJob = async {
            OfflinePrefetcher.prefetchIfDue(
                context = app,
                settings = AppSettings(mapOf("offline_prefetch" to "true")),
                plans = listOf(plan),
                boards = boards,
                vrr = prefetchVrr,
                now = now,
                isVrrEnabled = { prefetchEnabled },
                checkWifi = false
            )
        }
        prefetchStarted.await()
        prefetchEnabled = false
        prefetchGate.complete(Unit)
        prefetchJob.await()
        val today = now.atZone(ZoneId.of("Europe/Berlin")).toLocalDate()
        assertNull(boards.get(fictionalStop, today))

        // 4. TripSearchEngine: late results must not enter state or cache.
        var searchAllowed = true
        val searchStarted = CompletableDeferred<Unit>()
        val searchGate = CompletableDeferred<Unit>()
        val engine = TripSearchEngine(
            scope = this,
            fetch = { _, _ ->
                searchStarted.complete(Unit)
                searchGate.await()
                emptyList()
            },
            isAllowed = { searchAllowed }
        )
        val query = TripQuery(
            origin = TripPlace(PlaceKind.STOP, fictionalStop.id, fictionalStop.name),
            destination = TripPlace(PlaceKind.STOP, "muster:stop:linden", "Lindenplatz")
        )
        engine.search(query)
        searchStarted.await()
        searchAllowed = false
        searchGate.complete(Unit)
        kotlinx.coroutines.yield()
        assertTrue(engine.state.value.journeys.isEmpty())
        assertEquals("VRR ist deaktiviert.", engine.state.value.error)

        // 5. WidgetRepository: late VRR departures must be discarded on disable.
        var widgetVrrEnabled = true
        val widgetStarted = CompletableDeferred<Unit>()
        val widgetGate = CompletableDeferred<Unit>()
        val widgetVrr = VrrClient(
            isEnabled = { true },
            transport = { _, _ ->
                widgetStarted.complete(Unit)
                widgetGate.await()
                JSONObject(
                    """{"stopEvents":[{"departureTimePlanned":"2026-12-09T08:05:00Z","departureTimeEstimated":"2026-12-09T08:07:00Z","transportation":{"id":"muster:M12","disassembledName":"M12","destination":{"name":"Lindenplatz"},"properties":{"tripCode":"1001"}}}]}"""
                )
            }
        )
        val widgetRepo = WidgetRepository(
            context = app,
            vrrProvider = { widgetVrr },
            isVrrEnabled = { widgetVrrEnabled },
            offlineBoardsProvider = { boards },
            routePlansProvider = { emptyList() },
            activeStateProvider = { ActiveRideInput(null, tracking = false, refreshFailed = false, vrrEnabled = widgetVrrEnabled) },
            smartRouteSelector = { _, _ -> null }
        )
        val stopConfig = WidgetConfig(WidgetKind.STOP, fictionalStop.id, fictionalStop.name)
        val widgetJob = async { widgetRepo.fetch(stopConfig, WidgetSnapshot(), now) }
        widgetStarted.await()
        widgetVrrEnabled = false
        widgetGate.complete(Unit)
        val widgetResult = widgetJob.await()
        assertEquals(FetchFailure.SOURCE_DISABLED, widgetResult.failure)
        assertTrue(widgetResult.departures.isEmpty())
    }
}

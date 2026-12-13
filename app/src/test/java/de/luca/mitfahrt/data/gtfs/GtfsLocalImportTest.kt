package de.luca.mitfahrt.data.gtfs

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.RideViewModel
import de.luca.mitfahrt.data.AppSettingsStore
import de.luca.mitfahrt.data.Stop
import de.luca.mitfahrt.data.VrrClient
import de.luca.mitfahrt.data.VrrStopBoardAdapter
import de.luca.mitfahrt.data.toSourcePolicy
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.CapabilityAvailability
import de.luca.mitfahrt.shared.transit.DataOriginStatus
import de.luca.mitfahrt.shared.transit.FeatureVisibility
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import de.luca.mitfahrt.shared.transit.StopBoardQueryService
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Tests for operator-independent local GTFS import and local-mode departure resolution using
 * strictly fictional in-memory ZIP fixtures (zero checked-in raw operator feeds).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = MitfahrtApplication::class)
class GtfsLocalImportTest {

    private val app: MitfahrtApplication get() = RuntimeEnvironment.getApplication() as MitfahrtApplication
    private val berlin = ZoneId.of("Europe/Berlin")
    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        app.getSharedPreferences(AppSettingsStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "local_gtfs").deleteRecursively()
        app.stopBoardServiceOverride = null
        app.localGtfs.clear()
        tempRoot = File(app.cacheDir, "gtfs-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        app.stopBoardServiceOverride = null
        app.localGtfs.clear()
        tempRoot.deleteRecursively()
    }

    @Test
    fun `valid GTFS ZIP imports, searches stops, and resolves departures with source and validity`() = runBlocking {
        val store = LocalGtfsStore(File(tempRoot, "store1"))
        val importedAt = Instant.parse("2026-12-09T08:00:00Z")
        val zipBytes = buildGtfsZip(
            "agency.txt" to "agency_id,agency_name,agency_url,agency_timezone\nA1,Muster-Verkehrsbetrieb,https://example.invalid,Europe/Berlin\n",
            "feed_info.txt" to "feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version\nMuster-Verbund,https://example.invalid,de,20261201,20261231,2026.12\n",
            "licenses.txt" to "license_id,license_name,license_url\nzero,Testlizenz CC0,https://example.invalid/license\n",
            "stops.txt" to """
                stop_id,stop_name,stop_lat,stop_lon,platform_code,parent_station
                stop:100,Muster-Hauptbahnhof,50.9410,6.9580,,
                stop:100:b,Muster-Hauptbahnhof Steig B,50.9411,6.9581,B,stop:100
                stop:200,Muster-Rathaus,50.9350,6.9490,1,
                stop:300,Muster-Endpunkt,50.9300,6.9400,,
            """.trimIndent() + "\n",
            "routes.txt" to "route_id,agency_id,route_short_name,route_long_name,route_type\nR1,A1,L18,Stadtbahn L18,0\n",
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nALL,1,1,1,1,1,1,1,20261201,20261231\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nR1,ALL,T1,Muster-Südstadt\n",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT1,10:15:00,10:15:00,stop:100:b,1\nT1,10:25:00,10:25:00,stop:300,2\n"
        )

        val meta = store.importZip(ByteArrayInputStream(zipBytes), "muster-gtfs.zip", importedAt)
        assertEquals("Muster-Verbund", meta.publisherName)
        assertEquals("2026.12", meta.feedVersion)
        assertEquals("Testlizenz CC0", meta.licenseInfo)
        assertEquals(LocalDate.of(2026, 12, 1), meta.validFrom)
        assertEquals(LocalDate.of(2026, 12, 31), meta.validTo)
        assertEquals(4, meta.stopCount)
        assertEquals(1, meta.tripCount)

        val queryTime = ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, berlin).toInstant()
        val adapter = GtfsLocalAdapter(store, BuiltInRegionProfiles.LOCAL_ONLY.id)
        val service = StopBoardQueryService(BuiltInRegionProfiles.LOCAL_ONLY, listOf(adapter))

        val stops = service.searchStops("Hauptbahnhof")
        assertTrue(stops.any { it.stopId == "stop:100" })

        val board = service.queryStopBoard("stop:100", "Muster-Hauptbahnhof", queryTime)
        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.UNSUPPORTED_BY_REGION, board.liveCapability)
        assertEquals(1, board.departures.size)

        val entry = board.departures.single()
        assertFalse(entry.isFictionalNotLive)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, entry.originStatus)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, entry.status.time.state)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, entry.status.vehiclePosition.featureVisibility)
        assertEquals("GTFS lokal · Muster-Verbund", entry.status.time.plannedProvenance?.source?.displayName)
        assertEquals(meta.validUntilInstant, entry.status.time.plannedProvenance?.validUntil)
        assertEquals("B", entry.platform)
        assertEquals(
            ZonedDateTime.of(2026, 12, 9, 10, 15, 0, 0, berlin).toInstant(),
            entry.status.time.plannedAt
        )
    }

    @Test
    fun `calendar_dates holiday exceptions suppress weekday trip and activate holiday trip`() = runBlocking {
        val store = LocalGtfsStore(File(tempRoot, "store-holiday"))
        val zipBytes = buildGtfsZip(
            "stops.txt" to "stop_id,stop_name\nstop:h1,Feiertags-Platz\nstop:h2,Feiertags-Endpunkt\n",
            "routes.txt" to "route_id,route_short_name\nR_WK,W10\nR_HOL,F99\n",
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nWK,1,1,1,1,1,0,0,20261201,20261231\n",
            // 2026-12-25 is a Friday (holiday): suppress WK (type 2), add HOL (type 1)
            "calendar_dates.txt" to "service_id,date,exception_type\nWK,20261225,2\nHOL,20261225,1\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nR_WK,WK,TRIP_WK,Werktags-Ziel\nR_HOL,HOL,TRIP_HOL,Feiertags-Ziel\n",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nTRIP_WK,09:30:00,09:30:00,stop:h1,1\nTRIP_WK,09:35:00,09:35:00,stop:h2,2\nTRIP_HOL,09:45:00,09:45:00,stop:h1,1\nTRIP_HOL,09:50:00,09:50:00,stop:h2,2\n"
        )
        store.importZip(ByteArrayInputStream(zipBytes), "holiday.zip")
        val adapter = GtfsLocalAdapter(store)

        val wednesdayMorning = ZonedDateTime.of(2026, 12, 23, 9, 0, 0, 0, berlin).toInstant()
        val weekdayBoard = adapter.stopDepartures("stop:h1", "Feiertags-Platz", wednesdayMorning)
        assertEquals(listOf("W10"), weekdayBoard.map { it.line })

        val christmasMorning = ZonedDateTime.of(2026, 12, 25, 9, 0, 0, 0, berlin).toInstant()
        val holidayBoard = adapter.stopDepartures("stop:h1", "Feiertags-Platz", christmasMorning)
        assertEquals(listOf("F99"), holidayBoard.map { it.line })
        assertEquals(listOf("Feiertags-Ziel"), holidayBoard.map { it.destination })
    }

    @Test
    fun `times past midnight resolve onto next calendar day from previous service date`() = runBlocking {
        val store = LocalGtfsStore(File(tempRoot, "store-midnight"))
        val zipBytes = buildGtfsZip(
            "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nNachtnetz,20261201,20261231\n",
            "stops.txt" to "stop_id,stop_name\nstop:night,Nacht-Stern\n",
            "routes.txt" to "route_id,route_short_name\nRN,NE1\n",
            // Active only on Tuesday 2026-12-08
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nTUE,0,1,0,0,0,0,0,20261208,20261208\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nRN,TUE,NIGHT_1,Nachtbus Ring\n",
            "stop_times.txt" to """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence
                NIGHT_1,24:35:00,24:35:00,stop:night,1
                NIGHT_1,25:10:00,25:10:00,stop:night,2
            """.trimIndent() + "\n"
        )
        store.importZip(ByteArrayInputStream(zipBytes), "night.zip")
        val adapter = GtfsLocalAdapter(store)

        val wednesdayAfterMidnight = ZonedDateTime.of(2026, 12, 9, 0, 20, 0, 0, berlin).toInstant()
        val deps = adapter.stopDepartures("stop:night", "Nacht-Stern", wednesdayAfterMidnight)
        // The 25:10 stop is the terminal (max sequence): retained in tripStops, not a departure.
        assertEquals(1, deps.size)
        assertEquals(
            ZonedDateTime.of(2026, 12, 9, 0, 35, 0, 0, berlin).toInstant(),
            deps.single().schedule?.departure
        )
        val fullStops = store.tripStops("NIGHT_1", LocalDate.of(2026, 12, 8))
        assertEquals(2, fullStops.size)
        assertEquals(
            ZonedDateTime.of(2026, 12, 9, 1, 10, 0, 0, berlin).toInstant(),
            fullStops[1].departureInstant
        )
    }

    @Test
    fun finalNightSurvivesReopeningWithoutAdmittingTheNextServiceDay() = runBlocking {
        val root = File(tempRoot, "last-night")
        val zipBytes = buildGtfsZip(
            "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nMusterstadt,20261208,20261208\n",
            "stops.txt" to "stop_id,stop_name\na,Nordplatz\nb,Südplatz\n",
            "routes.txt" to "route_id,route_short_name\nr,F10\n",
            "calendar_dates.txt" to "service_id,date,exception_type\ns,20261208,1\ns,20261209,1\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nr,s,night,Südplatz\nr,s,early,Südplatz\n",
            "stop_times.txt" to "trip_id,departure_time,stop_id,stop_sequence\n" +
                "night,24:35:00,a,1\nnight,25:10:00,b,2\nearly,00:30:00,a,1\nearly,00:40:00,b,2\n"
        )
        LocalGtfsStore(root).importZip(ByteArrayInputStream(zipBytes))
        val afterMidnight = ZonedDateTime.of(2026, 12, 9, 0, 20, 0, 0, berlin).toInstant()
        val reopened = LocalGtfsStore(root)
        val rows = GtfsLocalAdapter(reopened).stopDepartures("a", "Nordplatz", afterMidnight)
        assertEquals(afterMidnight.plusSeconds(900), rows.single().schedule?.departure)
        assertTrue(reopened.currentMetadata()!!.isExpired(afterMidnight.plusSeconds(3001)))
    }

    @Test
    fun `expired schedule refuses to emit stale departures as current`() = runBlocking {
        val store = LocalGtfsStore(File(tempRoot, "store-expired"))
        val zipBytes = buildGtfsZip(
            "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nAltfahrplan,20261101,20261130\n",
            "stops.txt" to "stop_id,stop_name\nstop:old,Alter Markt\nstop:old2,Alter Endpunkt\n",
            "routes.txt" to "route_id,route_short_name\nR1,S1\n",
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nALL,1,1,1,1,1,1,1,20261101,20261130\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nR1,ALL,OLD_TRIP,Altstadt\n",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nOLD_TRIP,10:15:00,10:15:00,stop:old,1\nOLD_TRIP,10:20:00,10:20:00,stop:old2,2\n"
        )
        val meta = store.importZip(ByteArrayInputStream(zipBytes), "expired.zip")
        val now = ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, berlin).toInstant()
        assertTrue(meta.isExpired(now))

        val service = StopBoardQueryService(BuiltInRegionProfiles.LOCAL_ONLY, listOf(GtfsLocalAdapter(store)))
        val board = service.queryStopBoard("stop:old", "Alter Markt", now)
        assertTrue(board.departures.isEmpty())
    }

    @Test
    fun `corrupted, missing-files, path-traversal, and oversized imports fail safely and keep existing GTFS intact`() {
        val store = LocalGtfsStore(
            rootDir = File(tempRoot, "store-safe"),
            limits = GtfsImportLimits(
                maxZipBytes = 4096,
                maxUnpackedBytes = 4096,
                maxEntryBytes = 4096,
                maxEntries = 20
            )
        )
        val validZip = buildGtfsZip(
            "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nStabil-Betrieb,20261201,20261231\n",
            "stops.txt" to "stop_id,stop_name\nstop:ok,Bleibende Haltestelle\nstop:ok2,Endpunkt Halt\n",
            "routes.txt" to "route_id,route_short_name\nR1,77\n",
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nALL,1,1,1,1,1,1,1,20261201,20261231\n",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nR1,ALL,OK_1,Endpunkt\n",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nOK_1,12:00:00,12:00:00,stop:ok,1\nOK_1,12:05:00,12:05:00,stop:ok2,2\n"
        )
        val baselineMeta = store.importZip(ByteArrayInputStream(validZip), "valid.zip")

        // 1. Non-ZIP garbage bytes
        expectImportFailure {
            store.importZip(ByteArrayInputStream("not a zip".toByteArray()), "broken.bin")
        }
        // 2. Incomplete GTFS missing stop_times.txt
        expectImportFailure {
            val incomplete = buildGtfsZip(
                "stops.txt" to "stop_id,stop_name\ns1,S1\n",
                "routes.txt" to "route_id,route_short_name\nr1,1\n",
                "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nc1,1,1,1,1,1,1,1,20261201,20261231\n",
                "trips.txt" to "route_id,service_id,trip_id\nr1,c1,t1\n"
            )
            store.importZip(ByteArrayInputStream(incomplete), "missing-stop-times.zip")
        }
        // 3. Zip Slip traversal entry
        expectImportFailure {
            val traversal = buildGtfsZip("../evil.txt" to "pwnd", "stops.txt" to "stop_id,stop_name\n")
            store.importZip(ByteArrayInputStream(traversal), "slip.zip")
        }
        // 4. Deep traversal entry
        expectImportFailure {
            val traversal = buildGtfsZip("gtfs/../../evil.txt" to "pwnd")
            store.importZip(ByteArrayInputStream(traversal), "slip2.zip")
        }
        // 5. ZIP exceeding compressed size limit
        expectImportFailure {
            val hugeRaw = ByteArray(5000) { (it % 251).toByte() }
            store.importZip(ByteArrayInputStream(hugeRaw), "oversized.zip")
        }
        // 6. ZIP bomb exceeding unpacked bytes limit (highly compressible repetitive text)
        expectImportFailure {
            val bombText = "stop_id,stop_name\n" + "s1,Sehr langer Name der komprimiert winzig ist\n".repeat(160)
            val bombZip = buildGtfsZip("stops.txt" to bombText)
            assertTrue(bombZip.size < 4096)
            store.importZip(ByteArrayInputStream(bombZip), "bomb.zip")
        }

        // Baseline valid GTFS feed must remain untouched and queryable.
        assertEquals(baselineMeta.feedId, store.currentMetadata()?.feedId)
        val stops = store.searchStops("Bleibende")
        assertEquals(listOf("stop:ok"), stops.map { it.stopId })
    }

    @Test
    fun `local mode performs zero VRR network calls during SAF import, stop search, and departure query`() {
        val vrrCalls = AtomicInteger(0)
        val countingVrr = VrrClient(
            isEnabled = { false },
            transport = { _, _ ->
                vrrCalls.incrementAndGet()
                org.json.JSONObject("""{"stopEvents":[]}""")
            }
        )
        app.stopBoardServiceOverride = { settings ->
            val profile = BuiltInRegionProfiles.LOCAL_ONLY
            StopBoardQueryService(
                profile = profile,
                adapters = listOf(
                    VrrStopBoardAdapter(countingVrr),
                    GtfsLocalAdapter(app.localGtfs, profile.id)
                ),
                policy = settings.toSourcePolicy()
            )
        }

        val nowBerlin = ZonedDateTime.now(berlin)
        val today = nowBerlin.toLocalDate()
        val tomorrow = today.plusDays(1)
        val depLocal = nowBerlin.plusMinutes(12).toLocalTime()
        val depStr = "%02d:%02d:00".format(depLocal.hour, depLocal.minute)
        val dateStr = "%04d%02d%02d".format(today.year, today.monthValue, today.dayOfMonth)
        val endDateStr = "%04d%02d%02d".format(tomorrow.year, tomorrow.monthValue, tomorrow.dayOfMonth)
        // Ensure service date covers today even if depLocal wrapped across midnight by shifting depStr to 24:xx if needed
        val (serviceDayStr, formattedDep) = if (depLocal.isBefore(nowBerlin.toLocalTime())) {
            val h = depLocal.hour + 24
            dateStr to "%02d:%02d:00".format(h, depLocal.minute)
        } else {
            dateStr to depStr
        }

        val zipFile = File(tempRoot, "saf-fictional.zip")
        zipFile.writeBytes(
            buildGtfsZip(
                "feed_info.txt" to "feed_publisher_name,feed_start_date,feed_end_date\nOffline-Testbetrieb,$serviceDayStr,$endDateStr\n",
                "stops.txt" to "stop_id,stop_name\nstop:saf1,SAF-Musterhalt\nstop:saf2,SAF-Endpunkt\n",
                "routes.txt" to "route_id,route_short_name\nRS1,L99\n",
                "calendar_dates.txt" to "service_id,date,exception_type\nSVC1,$serviceDayStr,1\n",
                "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nRS1,SVC1,SAF_T1,SAF-Ziel\n",
                "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nSAF_T1,$formattedDep,$formattedDep,stop:saf1,1\nSAF_T1,$formattedDep,$formattedDep,stop:saf2,2\n"
            )
        )

        val vm = RideViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()
        vm.settingsStore.set(TransitSources.SETTING_VRR_ENABLED, "true")
        assertEquals(BuiltInRegionProfiles.MOENCHENGLADBACH.id, vm.search.value.regionId)

        vm.importGtfs(Uri.fromFile(zipFile))
        awaitCondition { !vm.gtfsImportBusy.value && vm.gtfsImportPreview.value != null }
        assertEquals(listOf("SAF-Musterhalt", "SAF-Endpunkt"), vm.gtfsImportPreview.value?.stopExamples)
        assertEquals(listOf("L99"), vm.gtfsImportPreview.value?.routeExamples)
        assertNull(vm.localGtfs.value)
        vm.confirmGtfsImport()
        awaitCondition { !vm.gtfsImportBusy.value && vm.localGtfs.value != null }
        assertNull(vm.gtfsImportPreview.value)
        assertEquals(GtfsImportMessage.Imported(requireNotNull(vm.localGtfs.value)), vm.gtfsImportMessage.value)

        assertEquals(BuiltInRegionProfiles.MOENCHENGLADBACH.id, vm.search.value.regionId)
        vm.switchToLocalMode()
        awaitCondition { vm.search.value.regionId == BuiltInRegionProfiles.LOCAL_ONLY.id }

        vm.settingsStore.set("app_language", "en")
        vm.query("Musterhalt")
        vm.search()
        awaitCondition { !vm.search.value.loading && vm.search.value.searched }
        assertEquals(listOf("stop:saf1"), vm.search.value.stops.map { it.id })

        val stop = vm.search.value.stops.single()
        vm.selectStop(stop, recordVisit = false)
        awaitCondition { !vm.search.value.loading && vm.search.value.resolvedBoard != null }

        val board = vm.search.value.resolvedBoard!!
        assertFalse(board.liveMapVisible)
        assertEquals(1, board.departures.size)
        assertEquals("L99", board.departures.single().status.line)
        val notice = requireNotNull(vm.search.value.boardNotice)
        assertTrue(notice, notice.contains("Local GTFS · Offline-Testbetrieb"))
        assertTrue(notice, notice.contains("scheduled times only"))
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, board.departures.single().status.time.state)
        assertEquals("GTFS lokal · Offline-Testbetrieb", board.departures.single().status.time.plannedProvenance?.source?.displayName)
        assertNotNull(board.departures.single().status.time.plannedProvenance?.validUntil)

        assertEquals(0, vrrCalls.get())
    }

    @Test
    fun countLimitsUseLocalizedSingularAndPluralForms() {
        for ((language, singular, plural) in listOf(
            Triple("de", "1 Haltestelle.", "2 Haltestellen."),
            Triple("en", "1 stop.", "2 stops.")
        )) {
            val strings = de.luca.mitfahrt.data.AppLocale.resources(app, language)
            val limit = GtfsIssue.STOP_LIMIT.limitText
            assertTrue(strings.getQuantityString(limit, 1, 1).endsWith(singular))
            assertTrue(strings.getQuantityString(limit, 2, 2).endsWith(plural))
            assertTrue(strings.getQuantityString(de.luca.mitfahrt.R.plurals.search_limit, 1, 1)
                .contains(singular.dropLast(1)))
        }
    }

    @Test
    fun entryAndArchiveSizeErrorsDescribeTheCorrectLimitInBothLanguages() {
        val bytes = buildGtfsZip("stops.txt" to "a".repeat(1024 * 1024 + 1))
        val oneMb = 1024L * 1024
        for ((limits, issue) in listOf(
            GtfsImportLimits(maxEntryBytes = oneMb) to GtfsIssue.ENTRY_LIMIT,
            GtfsImportLimits(maxUnpackedBytes = oneMb) to GtfsIssue.UNPACKED
        )) {
            val store = LocalGtfsStore(tempRoot, limits)
            val ex = org.junit.Assert.assertThrows(GtfsImportException::class.java) {
                store.prepareZip(bytes.inputStream())
            }
            assertEquals(issue, ex.issue)
            assertEquals(listOf(oneMb / (1024 * 1024)), ex.details.toList())
            for (lang in listOf("de", "en")) {
                val strings = de.luca.mitfahrt.data.AppLocale.resources(app, lang)
                val message = strings.getString(ex.issue.text, *ex.details)
                assertTrue(message, message.contains("1 MB"))
                assertTrue(message, message.contains(if (lang == "de") "überschreit" else "exceeds"))
            }
            assertNull(store.currentMetadata())
        }
    }

    private fun expectImportFailure(block: () -> Unit) {
        try {
            block()
            fail("Expected GtfsImportException")
        } catch (_: GtfsImportException) {
            // Expected
        }
    }

    private fun buildGtfsZip(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun awaitCondition(timeoutMs: Long = 4_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(15)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Timed out waiting for GTFS condition", predicate())
    }
}

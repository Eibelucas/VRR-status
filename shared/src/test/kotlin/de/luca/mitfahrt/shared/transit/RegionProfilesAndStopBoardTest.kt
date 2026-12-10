package de.luca.mitfahrt.shared.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.Continuation
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class RegionProfilesAndStopBoardTest {

    private val now: Instant = Instant.parse("2026-06-15T10:00:00Z")
    private val serviceDate: LocalDate = LocalDate.of(2026, 6, 15)

    @Test
    fun moenchengladbach_allSourcesEnabled_keepsDepartureTimesAndVehiclePositionsSeparate() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrrDesc = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val newDesc = mg.entryFor(TransitSources.NEW_VEHICLES_ID)!!.descriptor
        val localDesc = mg.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor

        val tripVrr = ScopedTripId(mg.id, vrrDesc.id, "T01", "trip-mg-1", serviceDate)
        val tripNew = ScopedTripId(mg.id, newDesc.id, "T01", "trip-mg-1", serviceDate)
        val tripLocal = ScopedTripId(mg.id, localDesc.id, "T01", "trip-mg-1", serviceDate)

        val vrrAdapter = CountingAdapter(
            descriptor = vrrDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = tripVrr,
                    line = "T01",
                    destination = "Test-Campus MG",
                    stopId = "test:mg:100",
                    stopName = "Test-Platz MG",
                    platform = "2",
                    schedule = ScheduledStopTime(null, now.plusSeconds(300), "2", DataProvenance(vrrDesc, now, now)),
                    prediction = StopPrediction(
                        eventKind = StopEventKind.DEPARTURE,
                        predictedAt = now.plusSeconds(420),
                        platform = "2",
                        provenance = DataProvenance(vrrDesc, now.minusSeconds(10), now)
                    ),
                    originStatus = DataOriginStatus.LIVE_OPERATIONAL
                )
            )
        )
        val newAdapter = CountingAdapter(
            descriptor = newDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = tripNew,
                    line = "T01",
                    destination = "Test-Campus MG",
                    stopId = "test:mg:100",
                    stopName = "Test-Platz MG",
                    schedule = null,
                    vehicleObservation = VehicleObservation(
                        vehicleId = "veh-test-77",
                        latitude = 51.1901,
                        longitude = 6.4401,
                        matchConfidence = VehicleMatchConfidence.OPERATOR_CONFIRMED,
                        provenance = DataProvenance(newDesc, now.minusSeconds(8), now)
                    ),
                    originStatus = DataOriginStatus.LIVE_OPERATIONAL
                )
            )
        )
        val localAdapter = CountingAdapter(
            descriptor = localDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = tripLocal,
                    line = "T01",
                    destination = "Test-Campus MG",
                    stopId = "test:mg:100",
                    stopName = "Test-Platz MG",
                    platform = "2",
                    schedule = ScheduledStopTime(null, now.plusSeconds(300), "2", DataProvenance(localDesc, now.minusSeconds(3600), now)),
                    originStatus = DataOriginStatus.SCHEDULE_ONLY
                )
            )
        )

        val service = StopBoardQueryService(mg, listOf(vrrAdapter, newAdapter, localAdapter))
        val board = service.queryStopBoard("test:mg:100", "Test-Platz MG", now)

        assertTrue(board.liveMapVisible)
        assertEquals(CapabilityAvailability.AVAILABLE, board.liveCapability)
        assertEquals(1, vrrAdapter.departureCalls.get())
        assertEquals(1, newAdapter.departureCalls.get())
        assertEquals(2, board.departures.size)
        val bySource = board.departures.associateBy { it.status.tripKey.sourceId }
        val realTime = bySource.getValue(vrrDesc.id)
        assertEquals(DataOriginStatus.LIVE_OPERATIONAL, realTime.originStatus)
        assertFalse(realTime.isFictionalNotLive)
        assertEquals(ResolvedTimeState.LIVE, realTime.status.time.state)
        assertEquals(now.plusSeconds(420), realTime.status.time.liveAt)
        assertEquals(null, realTime.status.vehiclePosition.observation)
        val local = bySource.getValue(localDesc.id)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, local.status.time.state)
        assertEquals(null, local.status.time.liveAt)
        assertFalse(newDesc.id in bySource)
    }

    @Test
    fun moenchengladbach_vrrDisabled_skipsVrrAndFallsBackToLocalSchedule() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrrDesc = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val localDesc = mg.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor

        val vrrAdapter = CountingAdapter(descriptor = vrrDesc)
        val localAdapter = CountingAdapter(
            descriptor = localDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(mg.id, localDesc.id, "T01", "trip-mg-local", serviceDate),
                    line = "T01",
                    destination = "Test-Campus MG",
                    stopId = "test:mg:100",
                    stopName = "Test-Platz MG",
                    platform = "1",
                    schedule = ScheduledStopTime(null, now.plusSeconds(300), "1", DataProvenance(localDesc, now.minusSeconds(1800), now)),
                    originStatus = DataOriginStatus.SCHEDULE_ONLY
                )
            )
        )

        val policy = mg.toPolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID))
        val service = StopBoardQueryService(mg, listOf(vrrAdapter, localAdapter), policy)
        val board = service.queryStopBoard("test:mg:100", "Test-Platz MG", now)

        assertEquals(0, vrrAdapter.departureCalls.get())
        assertEquals(0, vrrAdapter.searchCalls.get())
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, board.liveCapability)
        assertEquals(1, board.departures.size)
        val entry = board.departures.single()
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, entry.status.time.state)
        assertEquals(DataOriginStatus.SCHEDULE_ONLY, entry.originStatus)
    }

    @Test
    fun moenchengladbach_newVehiclesDisabled_hidesLiveMapWhileKeepingVrrPredictions() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrrDesc = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val newDesc = mg.entryFor(TransitSources.NEW_VEHICLES_ID)!!.descriptor

        val vrrAdapter = CountingAdapter(
            descriptor = vrrDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(mg.id, vrrDesc.id, "T02", "trip-mg-2", serviceDate),
                    line = "T02",
                    destination = "Test-Hbf MG",
                    stopId = "test:mg:100",
                    stopName = "Test-Platz MG",
                    schedule = ScheduledStopTime(null, now.plusSeconds(240), null, DataProvenance(vrrDesc, now, now)),
                    prediction = StopPrediction(StopEventKind.DEPARTURE, now.plusSeconds(300), null, provenance = DataProvenance(vrrDesc, now, now)),
                    originStatus = DataOriginStatus.LIVE_OPERATIONAL
                )
            )
        )
        val newAdapter = CountingAdapter(descriptor = newDesc)

        val policy = mg.toPolicy(disabledSources = setOf(TransitSources.NEW_VEHICLES_ID))
        val service = StopBoardQueryService(mg, listOf(vrrAdapter, newAdapter), policy)
        val board = service.queryStopBoard("test:mg:100", "Test-Platz MG", now)

        assertFalse(board.liveMapVisible)
        assertEquals(0, newAdapter.departureCalls.get())
        val entry = board.departures.single()
        assertEquals(ResolvedTimeState.LIVE, entry.status.time.state)
        assertEquals(FeatureVisibility.HIDDEN_SOURCE_DISABLED, entry.status.vehiclePosition.featureVisibility)
    }

    @Test
    fun koeln_kvbAndVrs_usesFictionalPreviewMarksNotLiveAndHidesLiveMapWithoutVrrFallback() = runSuspend {
        val koeln = BuiltInRegionProfiles.KOELN
        val vrsDesc = koeln.entryFor(TransitSources.VRS_REALTIME_ID)!!.descriptor
        val mgVrrAdapter = CountingAdapter(descriptor = TransitSources.vrrEfa(BuiltInRegionProfiles.MOENCHENGLADBACH.id))
        val vrrKoelnImpostor = CountingAdapter(descriptor = TransitSources.vrrEfa(koeln.id))

        val vrsFictional = CountingAdapter(
            descriptor = vrsDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(koeln.id, vrsDesc.id, "T18", "trip-k-1", serviceDate),
                    line = "T18",
                    destination = "Test-Dom Köln",
                    stopId = "test:k:200",
                    stopName = "Test-Bahnhof Köln",
                    platform = "B",
                    schedule = ScheduledStopTime(null, now.plusSeconds(300), "B", DataProvenance(vrsDesc, now, now)),
                    prediction = StopPrediction(StopEventKind.DEPARTURE, now.plusSeconds(360), "B", provenance = DataProvenance(vrsDesc, now, now)),
                    originStatus = DataOriginStatus.FICTIONAL_NOT_LIVE
                )
            )
        )

        val service = StopBoardQueryService(koeln, listOf(vrsFictional, mgVrrAdapter, vrrKoelnImpostor))
        val board = service.queryStopBoard("test:k:200", "Test-Bahnhof Köln", now)

        assertEquals(0, mgVrrAdapter.departureCalls.get())
        assertEquals(0, vrrKoelnImpostor.departureCalls.get())
        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.AVAILABLE, board.liveCapability)
        assertEquals(1, board.departures.size)

        val entry = board.departures.single()
        assertTrue(entry.isFictionalNotLive)
        assertEquals(DataOriginStatus.FICTIONAL_NOT_LIVE, entry.originStatus)
        assertEquals(FeatureVisibility.HIDDEN_UNSUPPORTED, entry.status.vehiclePosition.featureVisibility)
    }

    @Test
    fun duesseldorf_rheinbahnAndVrr_disablesLiveMapAndFallsBackToLocalWithoutVrr() = runSuspend {
        val dd = BuiltInRegionProfiles.DUESSELDORF
        val vrrDesc = dd.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val localDesc = dd.entryFor(TransitSources.LOCAL_GTFS_DUESSELDORF_ID)!!.descriptor

        val vrrAdapter = CountingAdapter(
            descriptor = vrrDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(dd.id, vrrDesc.id, "U75-Test", "trip-d-1", serviceDate),
                    line = "U75-Test",
                    destination = "Test-Allee Düsseldorf",
                    stopId = "test:d:300",
                    stopName = "Test-Hbf Düsseldorf",
                    platform = "3",
                    schedule = ScheduledStopTime(null, now.plusSeconds(420), "3", DataProvenance(vrrDesc, now, now)),
                    prediction = StopPrediction(StopEventKind.DEPARTURE, now.plusSeconds(480), "3", provenance = DataProvenance(vrrDesc, now, now)),
                    originStatus = DataOriginStatus.LIVE_OPERATIONAL
                )
            )
        )
        val localAdapter = CountingAdapter(
            descriptor = localDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(dd.id, localDesc.id, "U75-Test", "trip-d-1-local", serviceDate),
                    line = "U75-Test",
                    destination = "Test-Allee Düsseldorf",
                    stopId = "test:d:300",
                    stopName = "Test-Hbf Düsseldorf",
                    schedule = ScheduledStopTime(null, now.plusSeconds(420), "3", DataProvenance(localDesc, now.minusSeconds(600), now)),
                    originStatus = DataOriginStatus.SCHEDULE_ONLY
                )
            )
        )

        val activeBoard = StopBoardQueryService(dd, listOf(vrrAdapter, localAdapter))
            .queryStopBoard("test:d:300", "Test-Hbf Düsseldorf", now)
        assertFalse(activeBoard.liveMapVisible)
        assertEquals(
            FeatureVisibility.HIDDEN_UNSUPPORTED,
            activeBoard.departures.first().status.vehiclePosition.featureVisibility
        )

        val vrrOffPolicy = dd.toPolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID))
        val offlineBoard = StopBoardQueryService(dd, listOf(vrrAdapter, localAdapter), vrrOffPolicy)
            .queryStopBoard("test:d:300", "Test-Hbf Düsseldorf", now)
        assertEquals(1, vrrAdapter.departureCalls.get()) // still 1 from activeBoard, 0 new calls when VRR off
        assertFalse(offlineBoard.liveMapVisible)
        assertEquals(CapabilityAvailability.DISABLED_BY_USER, offlineBoard.liveCapability)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, offlineBoard.departures.single().status.time.state)
    }

    @Test
    fun localOnly_neverQueriesVrrAndMarksLiveUnsupported() = runSuspend {
        val localOnly = BuiltInRegionProfiles.LOCAL_ONLY
        val localDesc = localOnly.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor
        val vrrAdapter = CountingAdapter(descriptor = TransitSources.vrrEfa(BuiltInRegionProfiles.MOENCHENGLADBACH.id))
        val localAdapter = CountingAdapter(
            descriptor = localDesc,
            departures = listOf(
                AdapterStopDeparture(
                    tripKey = ScopedTripId(localOnly.id, localDesc.id, "L99", "trip-local-1", serviceDate),
                    line = "L99",
                    destination = "Test-Schule Lokal",
                    stopId = "test:local:400",
                    stopName = "Test-Haltestelle Lokal",
                    schedule = ScheduledStopTime(null, now.plusSeconds(600), null, DataProvenance(localDesc, now.minusSeconds(1200), now)),
                    originStatus = DataOriginStatus.SCHEDULE_ONLY
                )
            )
        )

        val board = StopBoardQueryService(localOnly, listOf(vrrAdapter, localAdapter))
            .queryStopBoard("test:local:400", "Test-Haltestelle Lokal", now)

        assertEquals(0, vrrAdapter.departureCalls.get())
        assertEquals(0, vrrAdapter.searchCalls.get())
        assertFalse(board.liveMapVisible)
        assertEquals(CapabilityAvailability.UNSUPPORTED_BY_REGION, board.liveCapability)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, board.departures.single().status.time.state)
    }

    @Test
    fun stopBoardQueryService_discardsInFlightDisabledResponseAndIgnoresContractMismatch() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrrDesc = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        var vrrAllowed = true

        val racingVrrAdapter = object : TransitSourceAdapter {
            override val descriptor: SourceDescriptor = vrrDesc
            override suspend fun searchStops(query: String): List<TransitStop> = emptyList()
            override suspend fun stopDepartures(stopId: String, stopName: String, now: Instant): List<AdapterStopDeparture> {
                vrrAllowed = false // Simulate user disabling VRR while request is already in flight
                return listOf(
                    AdapterStopDeparture(
                        tripKey = ScopedTripId(mg.id, vrrDesc.id, "T01", "late-trip", serviceDate),
                        line = "T01",
                        destination = "Verspätete Antwort",
                        stopId = stopId,
                        stopName = stopName,
                        schedule = ScheduledStopTime(null, now.plusSeconds(120), null, DataProvenance(vrrDesc, now, now)),
                        originStatus = DataOriginStatus.LIVE_OPERATIONAL
                    )
                )
            }
        }
        val mismatchedAdapter = CountingAdapter(
            descriptor = mg.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor,
            version = TRANSIT_ADAPTER_CONTRACT_VERSION + 1
        )

        val service = StopBoardQueryService(
            profile = mg,
            adapters = listOf(racingVrrAdapter, mismatchedAdapter),
            isSourceEnabled = { sourceId -> sourceId != TransitSources.VRR_EFA_ID || vrrAllowed }
        )
        val board = service.queryStopBoard("test:mg:100", "Test-Platz MG", now)

        assertTrue(board.departures.isEmpty())
        assertFalse(TransitSources.VRR_EFA_ID in board.usedSourceIds)
        assertEquals(0, mismatchedAdapter.departureCalls.get())
    }

    @Test
    fun identicalTripIdsFromIndependentFeedsKeepTheirOwnTimesAndCancellation() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrr = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val local = mg.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor
        val vrrRow = departureFrom(vrr)
        val localRow = departureFrom(local).copy(originStatus = DataOriginStatus.SCHEDULE_ONLY)
        val cancelled = vrrRow.copy(
            cancellation = CancellationRecord(
                CancellationScope.TRIP_CANCELLED,
                provenance = DataProvenance(vrr, now, now)
            )
        )
        val board = StopBoardQueryService(
            mg,
            listOf(CountingAdapter(vrr, departures = listOf(cancelled)), CountingAdapter(local, departures = listOf(localRow)))
        ).queryStopBoard(vrrRow.stopId, now = now)

        val bySource = board.departures.associateBy { it.status.tripKey.sourceId }
        assertEquals(2, board.departures.size)
        assertTrue(bySource.getValue(vrr.id).status.cancellation.cancelled)
        assertFalse(bySource.getValue(local.id).status.cancellation.cancelled)
        assertEquals(ResolvedTimeState.SCHEDULE_ONLY, bySource.getValue(local.id).status.time.state)
    }

    @Test
    fun adapterCannotReturnAnotherRegionsStopsOrAnotherSourcesDeparture() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrr = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val local = mg.entryFor(TransitSources.LOCAL_OFFLINE_TIMETABLE_ID)!!.descriptor
        val own = departureFrom(local)
        val spoofed = own.copy(schedule = departureFrom(vrr).schedule)
        val stop = TransitStop(mg.id, local.id, own.stopId, own.stopName)
        val service = StopBoardQueryService(
            mg,
            listOf(CountingAdapter(
                descriptor = local,
                stops = listOf(stop, stop.copy(regionId = "de-d"), stop.copy(sourceId = vrr.id)),
                departures = listOf(own, own.copy(tripKey = own.tripKey.copy(regionId = "de-d")), departureFrom(vrr), spoofed)
            ))
        )
        assertEquals(listOf(stop), service.searchStops("Test"))
        val time = service.queryStopBoard(own.stopId, now = now).departures.single().status.time
        assertEquals(local.id, time.plannedProvenance?.source?.id)
    }

    @Test
    fun cancelledQueriesPropagateInsteadOfLookingLikeAnEmptyOrUnavailableBoard() = runSuspend {
        val mg = BuiltInRegionProfiles.MOENCHENGLADBACH
        val vrr = mg.entryFor(TransitSources.VRR_EFA_ID)!!.descriptor
        val cancelled = CancellationException("Test request cancelled")
        val adapter = object : TransitSourceAdapter {
            override val descriptor = vrr
            override suspend fun searchStops(query: String): List<TransitStop> = throw cancelled
            override suspend fun stopDepartures(stopId: String, stopName: String, now: Instant): List<AdapterStopDeparture> = throw cancelled
        }
        val service = StopBoardQueryService(mg, listOf(adapter))
        assertSame(cancelled, runCatching { service.searchStops("Test") }.exceptionOrNull())
        assertSame(cancelled, runCatching { service.queryStopBoard("test", now = now) }.exceptionOrNull())
    }

    private fun departureFrom(source: SourceDescriptor) = AdapterStopDeparture(
        tripKey = ScopedTripId(source.regionId, source.id, "015", "test-trip", serviceDate),
        line = "015",
        destination = "Test-Endstation",
        stopId = "test-stop",
        stopName = "Test-Haltestelle",
        schedule = ScheduledStopTime(null, now.plusSeconds(180), null, DataProvenance(source, now, now))
    )

    private class CountingAdapter(
        override val descriptor: SourceDescriptor,
        private val stops: List<TransitStop> = emptyList(),
        private val departures: List<AdapterStopDeparture> = emptyList(),
        private val version: Int = TRANSIT_ADAPTER_CONTRACT_VERSION
    ) : TransitSourceAdapter {
        val searchCalls = AtomicInteger(0)
        val departureCalls = AtomicInteger(0)
        override val contractVersion: Int get() = version

        override suspend fun searchStops(query: String): List<TransitStop> {
            searchCalls.incrementAndGet()
            return stops
        }

        override suspend fun stopDepartures(
            stopId: String,
            stopName: String,
            now: Instant
        ): List<AdapterStopDeparture> {
            departureCalls.incrementAndGet()
            return departures
        }
    }

    private fun runSuspend(block: suspend () -> Unit) {
        var failure: Throwable? = null
        var completed = false
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                completed = true
                failure = result.exceptionOrNull()
            }
        })
        check(completed) { "Suspend test block did not complete synchronously." }
        failure?.let { throw it }
    }
}

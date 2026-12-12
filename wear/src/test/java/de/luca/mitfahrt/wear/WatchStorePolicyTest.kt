package de.luca.mitfahrt.wear

import android.app.Application
import android.content.Context
import android.util.Base64
import de.luca.mitfahrt.shared.*
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WatchStorePolicyTest {
    private val now = Instant.parse("2026-12-10T09:00:00Z")
    private val context get() = RuntimeEnvironment.getApplication()
    private val on = mapOf(TransitSources.SETTING_VRR_ENABLED to "true", "journey_key" to "a")
    private val off = on + (TransitSources.SETTING_VRR_ENABLED to "false")
    private val ride = WatchRide(now, true, true, now, "F10", "Musterstadt Nord", "West",
        boardingAt = now.plusSeconds(60), sourceId = TransitSources.VRR_EFA_ID, timeState = "LIVE")
    private val map = WatchFaceMapSnapshot(now, true, true, ride.line, ride.destination, ride.nextStop,
        nextStopAt = ride.boardingAt, mapPng = byteArrayOf(1, 2, 3))
    private fun packet(at: Instant, settings: Map<String, String>, snapshot: WatchRide = ride) =
        WatchCompanion.encode(WatchLibrary(at, settings = settings, ride = snapshot.copy(sentAt = at),
            tile = WatchTile("stop", "s", "West", ride.line, ride.destination, ride.boardingAt, true, now)))

    @Test fun delayedPacketsAndRestartCannotUndoDisableOrReviveAnOldMapAfterReenable() {
        val store = WatchStore(context)
        store.receiveLibrary(packet(now, on))
        store.receive(WatchProtocol.encodeV2(ride))
        store.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map))
        assertEquals(ride, store.ride.value)
        assertEquals(map, store.watchFaceMap.value)
        val change = now.plusSeconds(1)
        store.receiveLibrary(packet(change, off))
        store.receiveLibrary(packet(now, on))
        store.receiveLibrary(packet(change, on))
        store.receiveLibrary(packet(change.plusSeconds(1), emptyMap()))
        store.receive(WatchProtocol.encodeV1(ride.copy(sentAt = change.plusSeconds(2))))
        store.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map.copy(sentAt = change.plusSeconds(2))))
        assertNull(store.ride.value)
        assertNull(store.library.value.tile)
        assertNull(store.watchFaceMap.value)
        assertFalse(DirectVrr.isAllowed(store.library.value.settings))
        val cold = WatchStore(context)
        assertFalse(DirectVrr.isAllowed(cold.library.value.settings))
        assertNull(cold.watchFaceMap.value)
        assertNull(selectActiveWatchRide(ride, cold.library.value)!!.boardingAt)
        val reenabled = change.plusSeconds(3)
        cold.receiveLibrary(packet(reenabled, on, WatchRide(reenabled)))
        val restarted = WatchStore(context)
        restarted.receive(WatchProtocol.encodeV2(ride))
        restarted.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map))
        assertNull(restarted.ride.value)
        assertNull(restarted.watchFaceMap.value)
        restarted.receive(WatchProtocol.encodeV2(ride.copy(sentAt = reenabled.plusSeconds(1))))
        assertEquals(ride.boardingAt, restarted.ride.value!!.boardingAt)
    }

    @Test fun upgradeScrubsExistingLegacyCacheButRetainsLanguageAndJourney() {
        val prefs = context.getSharedPreferences("watch_ride", Context.MODE_PRIVATE)
        fun text(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
        prefs.edit().putString("snapshot", text(WatchProtocol.encodeV1(ride)))
            .putString("library", text(packet(now, off + ("app_language" to "en")))).commit()
        File(context.filesDir, "watchface-map.bin").writeBytes(WatchFaceMapProtocol.encode(map))
        val cold = WatchStore(context)
        assertNull(cold.watchFaceMap.value)
        assertNull(cold.ride.value)
        assertFalse(prefs.contains("snapshot"))
        assertNull(cold.library.value.tile)
        assertEquals("en", cold.library.value.settings["app_language"])
        assertEquals("a", cold.library.value.settings["journey_key"])
        assertNull(cold.library.value.ride!!.boardingAt)
    }

    @Test fun onlyMatchingLocalMapsAreAcceptedWithoutVrr() {
        val store = WatchStore(context)
        val local = ride.copy(sourceId = TransitSources.LOCAL_GTFS_IMPORT_ID, plannedBoardingAt = now)
        store.receiveLibrary(packet(now, off, local))
        store.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map.copy(line = "F11")))
        assertNull(store.watchFaceMap.value)
        store.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map.copy(sentAt = now.plusSeconds(1))))
        assertNull(store.watchFaceMap.value)
        store.receiveWatchFaceMap(WatchFaceMapProtocol.encode(map))
        assertEquals(map, store.watchFaceMap.value)
        assertEquals(now, selectActiveWatchRide(null, store.library.value)!!.plannedBoardingAt)
        assertNull(map.forRide(local.copy(boarded = true)))
        assertNull(map.forRide(local.copy(active = false)))
    }

    @Test fun evenRapidReenableCannotAcceptAReplyFromTheOldRequest() {
        val store = WatchStore(context)
        val settings = on + mapOf("ride_stop_id" to "s", "ride_line_id" to "line", "ride_trip_code" to "trip",
            "ride_planned" to now.plusSeconds(60).toString())
        val identity = DepartureIdentity.from(settings)!!
        store.receiveLibrary(packet(now, settings))
        val before = store.sourceRevision
        assertTrue(store.isCurrentRequest(identity, before))
        store.receiveLibrary(packet(now.plusSeconds(1), off))
        assertFalse(store.isCurrentRequest(identity, before))
        store.receiveLibrary(packet(now.plusSeconds(2), settings))
        assertFalse(store.isCurrentRequest(identity, before))
        assertTrue(store.isCurrentRequest(identity, store.sourceRevision))
        store.receive(WatchProtocol.encodeV2(ride.copy(sentAt = now.plusSeconds(3), boarded = true)))
        assertFalse(store.isCurrentRequest(identity, store.sourceRevision))
    }
}

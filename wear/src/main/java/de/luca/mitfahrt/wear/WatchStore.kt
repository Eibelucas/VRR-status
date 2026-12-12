package de.luca.mitfahrt.wear

import android.app.Application
import android.content.Context
import android.util.Base64
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.HapticTestProtocol
import de.luca.mitfahrt.shared.WatchCompanion
import de.luca.mitfahrt.shared.WatchFaceMapProtocol
import de.luca.mitfahrt.shared.WatchFaceMapSnapshot
import de.luca.mitfahrt.shared.WatchLibrary
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.WatchUpdateProtocol
import de.luca.mitfahrt.shared.independentSchedule
import de.luca.mitfahrt.shared.restrictSources
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.shared.watchVrrAllowed
import com.google.android.gms.wearable.Wearable
import java.io.File
import java.util.concurrent.Executors
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class WatchApplication : Application() { val store by lazy { WatchStore(this) } }

class WatchStore(context: Context) {
    private val tileContext = context.applicationContext
    private val prefs = context.getSharedPreferences("watch_ride", Context.MODE_PRIVATE)
    private val watchFaceMapFile = File(tileContext.filesDir, "watchface-map.bin")
    private val libraryState = MutableStateFlow(runCatching {
        prefs.getString("library", null)?.let { WatchCompanion.decode(Base64.decode(it, Base64.NO_WRAP)) }
    }.getOrNull()?.restrictSources() ?: WatchLibrary(Instant.EPOCH, settings =
        if (prefs.getBoolean("vrr_off", false)) mapOf(TransitSources.SETTING_VRR_ENABLED to "false") else emptyMap()))
    val library = libraryState.asStateFlow()
    private var allowedSince = Instant.ofEpochMilli(prefs.getLong("allowed_since", 0))
    @Volatile var sourceRevision: Long = 0
        private set
    private val mutable = MutableStateFlow(runCatching {
        prefs.getString("snapshot", null)?.let { WatchProtocol.decode(Base64.decode(it, Base64.NO_WRAP)) }
            ?.takeIf { acceptsRide(it) }
    }.getOrNull())
    val ride = mutable.asStateFlow()
    private val watchFaceMapState = MutableStateFlow(runCatching {
        if (watchFaceMapFile.isFile && watchFaceMapFile.length() <= WatchFaceMapProtocol.MAX_BYTES)
            WatchFaceMapProtocol.decode(watchFaceMapFile.readBytes()).takeIf { acceptsMap(it) } else null
    }.getOrNull())
    val watchFaceMap = watchFaceMapState.asStateFlow()
    val syncMessage = MutableStateFlow<String?>(null)
    val commandFeedback = MutableStateFlow<String?>(null)
    val refreshing = MutableStateFlow(false)
    val commandBusy = MutableStateFlow(false)
    private val mapIoExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mitfahrt-watchface-map-io").apply { isDaemon = true }
    }

    init {
        // Migrate old cached data on cold start as well as when the opt-out is delivered.
        val current = library.value
        if (!watchVrrAllowed(current.settings)) {
            prefs.edit().remove("snapshot").putBoolean("vrr_off", true)
                .putString("library", Base64.encodeToString(WatchCompanion.encode(current), Base64.NO_WRAP)).apply()
            if (watchFaceMapState.value == null) clearMap()
        }
    }

    @Synchronized fun isCurrentRequest(identity: DepartureIdentity, revision: Long): Boolean {
        val current = library.value
        val selected = selectActiveWatchRide(ride.value, current)
        return revision == sourceRevision && identity == DepartureIdentity.from(current.settings) &&
            selected?.active == true && !selected.boarded && selected.sentAt <= current.sentAt
    }

    private fun acceptsRide(snapshot: WatchRide): Boolean =
        watchVrrAllowed(library.value.settings) && snapshot.sentAt >= allowedSince

    private fun acceptsMap(map: WatchFaceMapSnapshot): Boolean {
        if (map.sentAt < allowedSince) return false
        val current = library.value
        if (watchVrrAllowed(current.settings)) return true
        // Map v1 has no source field. Only a matching, independent companion frame can authorize it.
        val ride = current.ride ?: return false
        return ride.independentSchedule && map.sentAt == current.sentAt && map.forRide(ride) != null
    }

    private fun clearMap() {
        watchFaceMapState.value = null
        mapIoExecutor.execute {
            watchFaceMapFile.delete()
            File(tileContext.filesDir, "watchface-map.bin.tmp").delete()
        }
    }

    /** Apply permission changes before any raw ride or image in the same Wear data event batch. */
    fun receiveEvents(events: DataEventBuffer) {
        val updates = events.mapNotNull { event ->
            if (event.type == DataEvent.TYPE_CHANGED) event.dataItem.uri.path to event.dataItem.data else null
        }
        updates.filter { it.first == WatchCompanion.LIBRARY }.forEach { receiveLibrary(it.second) }
        for ((path, bytes) in updates) when (path) {
            WatchProtocol.PATH_V2, WatchProtocol.PATH -> receive(bytes)
            WatchFaceMapProtocol.PATH -> receiveWatchFaceMap(bytes)
        }
    }

    @Synchronized fun receiveLibrary(bytes: ByteArray?) {
        val decoded = runCatching { bytes?.let(WatchCompanion::decode) }.getOrNull() ?: return
        val previous = libraryState.value
        val wasAllowed = watchVrrAllowed(previous.settings)
        if (previous.sentAt > decoded.sentAt) return
        // A missing flag or a same-millisecond duplicate can never undo an opt-out.
        val snapshot = if (!wasAllowed && (previous.sentAt == decoded.sentAt ||
                TransitSources.SETTING_VRR_ENABLED !in decoded.settings)) {
            decoded.copy(settings = decoded.settings + (TransitSources.SETTING_VRR_ENABLED to "false")).restrictSources()
        } else decoded.restrictSources()
        if (previous == snapshot) return
        val allowed = watchVrrAllowed(snapshot.settings)
        val changed = wasAllowed != allowed
        val editor = prefs.edit().putBoolean("vrr_off", !allowed)
            .putString("library", Base64.encodeToString(WatchCompanion.encode(snapshot), Base64.NO_WRAP))
        if (changed || previous.settings["journey_key"] != snapshot.settings["journey_key"] ||
            DepartureIdentity.from(previous.settings) != DepartureIdentity.from(snapshot.settings)) sourceRevision++
        if (changed) {
            allowedSince = snapshot.sentAt
            editor.putLong("allowed_since", allowedSince.toEpochMilli())
            editor.remove("snapshot")
            mutable.value = null
            clearMap()
            commandFeedback.value = null
        }
        snapshot.settings.filterKeys { it.startsWith("vibration_") || it.startsWith("quiet_") || it == "alert_target" }
            .forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
        libraryState.value = snapshot
        if (!allowed && watchFaceMapState.value?.let { !acceptsMap(it) } == true) clearMap()
        syncMessage.value = null
        RideTileUpdates.request(tileContext, force = true)
        RideComplicationUpdates.request(tileContext)
    }

    @Synchronized fun receiveWatchFaceMap(bytes: ByteArray?) {
        val raw = bytes ?: return
        val snapshot = runCatching { WatchFaceMapProtocol.decode(raw) }.getOrNull() ?: return
        if (!acceptsMap(snapshot) || watchFaceMapState.value?.sentAt?.isAfter(snapshot.sentAt) == true) return
        mapIoExecutor.execute {
            runCatching {
                val tmp = File(tileContext.filesDir, "watchface-map.bin.tmp")
                tmp.writeBytes(raw)
                if (!tmp.renameTo(watchFaceMapFile)) {
                    watchFaceMapFile.writeBytes(raw)
                    tmp.delete()
                }
            }
        }
        watchFaceMapState.value = snapshot
        RideComplicationUpdates.request(tileContext)
    }

    @Synchronized fun receive(bytes: ByteArray?) {
        val snapshot = runCatching { bytes?.let(WatchProtocol::decode) }.getOrNull() ?: return
        val previous = mutable.value
        if (!acceptsRide(snapshot) || !shouldAcceptRideSnapshot(previous, snapshot)) return
        prefs.edit().putString("snapshot", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
        mutable.value = snapshot
        syncMessage.value = null
        if (previous?.copy(sentAt = Instant.EPOCH) != snapshot.copy(sentAt = Instant.EPOCH))
            RideTileUpdates.request(tileContext)
        RideComplicationUpdates.request(tileContext)
    }
}

/** Never paint a previous journey or boarding phase over the new one. */
internal fun WatchFaceMapSnapshot.forRide(ride: WatchRide?): WatchFaceMapSnapshot? = takeIf {
    active && (ride == null || (ride.active && boarded == ride.boarded &&
        line == ride.line.take(64) && destination == ride.destination.take(128)))
}

internal fun shouldAcceptRideSnapshot(previous: WatchRide?, incoming: WatchRide): Boolean {
    if (previous == null) return true
    if (previous.sentAt.isAfter(incoming.sentAt)) return false
    if (previous.sentAt == incoming.sentAt && previous.hasV2Metadata() && !incoming.hasV2Metadata()) return false
    return true
}

class WatchDataService : WearableListenerService() {
    private val channelExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mitfahrt-watch-channel").apply { isDaemon = true }
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        // APK transfers block for a long time; never stall the WearableListenerService thread.
        if (channel.path == WatchUpdateProtocol.WATCH_APK_CHANNEL_PATH) {
            val appContext = applicationContext
            channelExecutor.execute { WatchUpdateReceiver.receive(appContext, channel) }
        }
    }

    override fun onMessageReceived(event: com.google.android.gms.wearable.MessageEvent) {
        if (event.path == WatchUpdateProtocol.WATCH_INFO_REQUEST_PATH) {
            WatchVersionReporter.report(this, event.sourceNodeId)
            return
        }
        if (event.path == WatchCompanion.RESULT) {
            (application as WatchApplication).store.apply {
                commandBusy.value = false
                commandFeedback.value = event.data.take(512).toByteArray().toString(Charsets.UTF_8)
            }
            return
        }
        if (event.path == HapticTestProtocol.REQUEST) {
            val request = HapticTestProtocol.decode(event.data, Instant.now()) ?: return
            val triggered = de.luca.mitfahrt.alerts.ArrivalHaptics.testPulse(this)
            runCatching {
                Wearable.getMessageClient(this).sendMessage(event.sourceNodeId, HapticTestProtocol.ACK,
                    HapticTestProtocol.encodeAck(request, triggered))
            }
            return
        }
        if (event.path != de.luca.mitfahrt.shared.ArrivalAlert.PATH) return
        de.luca.mitfahrt.shared.ArrivalAlert.recentId(event.data, java.time.Instant.now())?.let {
            de.luca.mitfahrt.alerts.ArrivalHaptics.pulse(this, it)
        }
    }
    override fun onDataChanged(events: DataEventBuffer) {
        (application as WatchApplication).store.receiveEvents(events)
    }
}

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
    private val mutable = MutableStateFlow(runCatching {
        prefs.getString("snapshot", null)?.let { WatchProtocol.decode(Base64.decode(it, Base64.NO_WRAP)) }
    }.getOrNull())
    val ride = mutable.asStateFlow()
    private val watchFaceMapState = MutableStateFlow(runCatching {
        if (watchFaceMapFile.isFile) WatchFaceMapProtocol.decode(watchFaceMapFile.readBytes()) else null
    }.getOrNull())
    val watchFaceMap = watchFaceMapState.asStateFlow()
    private val libraryState = MutableStateFlow(runCatching {
        prefs.getString("library", null)?.let { WatchCompanion.decode(Base64.decode(it, Base64.NO_WRAP)) }
    }.getOrNull() ?: WatchLibrary(Instant.EPOCH))
    val library = libraryState.asStateFlow()
    val syncMessage = MutableStateFlow<String?>(null)
    val commandFeedback = MutableStateFlow<String?>(null)
    val refreshing = MutableStateFlow(false)
    val commandBusy = MutableStateFlow(false)
    private val mapIoExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mitfahrt-watchface-map-io").apply { isDaemon = true }
    }

    @Synchronized fun receiveLibrary(bytes: ByteArray?) {
        val snapshot = runCatching { bytes?.let(WatchCompanion::decode) }.getOrNull() ?: return
        if (libraryState.value.sentAt > snapshot.sentAt) return
        val editor = prefs.edit().putString("library", Base64.encodeToString(bytes, Base64.NO_WRAP))
        snapshot.settings.filterKeys { it.startsWith("vibration_") || it.startsWith("quiet_") || it == "alert_target" }
            .forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
        libraryState.value = snapshot
        RideTileUpdates.request(tileContext, force = true)
        RideComplicationUpdates.request(tileContext)
    }

    @Synchronized fun receiveWatchFaceMap(bytes: ByteArray?) {
        val raw = bytes ?: return
        val snapshot = runCatching { WatchFaceMapProtocol.decode(raw) }.getOrNull() ?: return
        if (watchFaceMapState.value?.sentAt?.isAfter(snapshot.sentAt) == true) return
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
        if (!shouldAcceptRideSnapshot(previous, snapshot)) return
        prefs.edit().putString("snapshot", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
        mutable.value = snapshot
        syncMessage.value = null
        if (previous?.copy(sentAt = Instant.EPOCH) != snapshot.copy(sentAt = Instant.EPOCH))
            RideTileUpdates.request(tileContext)
        RideComplicationUpdates.request(tileContext)
    }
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
        for (event in events) if (event.type == DataEvent.TYPE_CHANGED &&
            (event.dataItem.uri.path == WatchProtocol.PATH_V2 || event.dataItem.uri.path == WatchProtocol.PATH)
        )
            (application as WatchApplication).store.receive(event.dataItem.data)
        else if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WatchCompanion.LIBRARY)
            (application as WatchApplication).store.receiveLibrary(event.dataItem.data)
        else if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WatchFaceMapProtocol.PATH)
            (application as WatchApplication).store.receiveWatchFaceMap(event.dataItem.data)
    }
}

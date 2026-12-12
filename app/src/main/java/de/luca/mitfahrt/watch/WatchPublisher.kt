package de.luca.mitfahrt.watch

import android.content.Context
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import de.luca.mitfahrt.data.forVrrSetting
import de.luca.mitfahrt.data.vrrEnabled
import de.luca.mitfahrt.data.RideStore
import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.independentSchedule
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.time.Instant
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.data.AppSettings
import de.luca.mitfahrt.data.AppSettingsStore
import de.luca.mitfahrt.data.TrackingState
import de.luca.mitfahrt.data.RuntimeAlertOptions
import de.luca.mitfahrt.data.toSourcePolicy
import de.luca.mitfahrt.shared.WatchCompanion

class WatchPublisher(context: Context, private val store: RideStore) {
    private val contextRef = context.applicationContext
    private val client = Wearable.getDataClient(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val publishMutex = Mutex()
    private val companion by lazy { WatchCompanionPublisher(contextRef as MitfahrtApplication) }
    private val watchFaceMap by lazy { WatchFaceMapPublisher(contextRef) { requestPublish(forceMap = true) } }
    private val settings by lazy {
        (contextRef as? MitfahrtApplication)?.settingsStore ?: AppSettingsStore(contextRef)
    }
    @Volatile private var connectedAt = Instant.EPOCH
    @Volatile private var connected = false
    private var lastRideKey: String? = null
    private var lastRideSentAt: Instant = Instant.EPOCH

    fun hasConnectedWatch(): Boolean = connected && Instant.now().epochSecond - connectedAt.epochSecond in 0..60

    fun command(bytes: ByteArray, nodeId: String) {
        val command = runCatching { WatchCompanion.decodeCommand(bytes) }.getOrNull() ?: return
        scope.launch {
            val message = companion.command(command)
            runCatching { Wearable.getMessageClient(contextRef).sendMessage(nodeId, WatchCompanion.RESULT, message.toByteArray()).await() }
            publish(forceMap = command.action == "map_mode", urgent = true)
        }
    }

    fun start() {
        scope.launch { settings.state.collect { publish(urgent = true) } }
        scope.launch { (contextRef as MitfahrtApplication).routePlans.state.collect { publish(urgent = true) } }
        scope.launch { (contextRef as MitfahrtApplication).savedStops.state.collect { publish(urgent = true) } }
        scope.launch {
            store.state.map { state ->
                listOf(
                    state.snapshotForWatch(Instant.now(), settings.current()).copy(sentAt = Instant.EPOCH),
                    state.transferHandoff,
                    state.missedBusPrompt,
                    state.alternateBus?.vehicle?.id
                )
            }.distinctUntilChanged().collectLatest {
                val active = store.state.value.snapshotForWatch(Instant.now(), settings.current())
                publish(urgent = true)
                while (active.running && active.active) {
                    delay(60_000)
                    publish(urgent = false)
                }
            }
        }
    }

    fun requestPublish(forceMap: Boolean = false) { scope.launch { publish(forceMap = forceMap, urgent = true) } }

    fun arrivalAlert(id: String, boardingAt: Instant, kind: String? = null) {
        val bytes = de.luca.mitfahrt.shared.ArrivalAlert.encode(id, Instant.now(), boardingAt)
        scope.launch {
            try {
                val nodes = Wearable.getNodeClient(contextRef).connectedNodes.await()
                connected = nodes.isNotEmpty(); connectedAt = Instant.now()
                val config = settings.current()
                val options = RuntimeAlertOptions.from(config)
                val effectiveKind = kind ?: when {
                    id.startsWith("cancelled/") || id.startsWith("transfer_cancel/") -> "cancelled"
                    id.startsWith("delay/") || id.startsWith("platform/") ||
                        id.startsWith("transfer_missed/") || id.startsWith("transfer_tight/") ||
                        id.startsWith("transfer_platform/") -> "delay"
                    id.startsWith("walking/") -> "walking"
                    id.startsWith("exit/") || id.startsWith("exit_countdown/") -> "exit"
                    else -> "arrival"
                }
                if (!options.watch(connected) || !options.allowed(effectiveKind, Instant.now())) return@launch
                for (node in nodes) try {
                    Wearable.getMessageClient(contextRef).sendMessage(node.id, de.luca.mitfahrt.shared.ArrivalAlert.PATH, bytes).await()
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (_: Exception) { /* A disconnected watch receives no delayed replay. */ }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { /* No delayed replay when the watch reconnects. */ }
        }
    }

    private fun TrackingState.snapshotForWatch(now: Instant, config: AppSettings) = watchSnapshot(
        now, policy = config.toSourcePolicy(),
        positionEstimateEnabled = config.bool("gps_travel_time", true),
        gpsEnabled = config.bool("gps_next_stop", true)
    )

    private suspend fun publish(forceMap: Boolean = false, urgent: Boolean = true) = publishMutex.withLock {
        try {
            val now = Instant.now()
            if (now.epochSecond - connectedAt.epochSecond >= 30) {
                connected = Wearable.getNodeClient(contextRef).connectedNodes.await().isNotEmpty(); connectedAt = now
            }
            val currentSettings = settings.current()
            val enabled = currentSettings.vrrEnabled()
            val tracking = store.state.value.forVrrSetting(enabled)
            val snapshot = tracking.snapshotForWatch(now, currentSettings)
            // Opt-out must not wait behind image rendering or the two legacy ride channels.
            if (!enabled) {
                runCatching { companion.publish(tracking, currentSettings, snapshot, forceUrgent = urgent) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            if (enabled != settings.current().vrrEnabled()) return@withLock
            val normalizedKey = snapshot.copy(sentAt = Instant.EPOCH).toString()
            val rideChanged = normalizedKey != lastRideKey
            val heartbeatDue = now.epochSecond - lastRideSentAt.epochSecond >= 55
            if (rideChanged || heartbeatDue || forceMap) {
                val v1Request = PutDataRequest.create(WatchProtocol.PATH).setData(WatchProtocol.encodeV1(snapshot))
                val v2Request = PutDataRequest.create(WatchProtocol.PATH_V2).setData(WatchProtocol.encodeV2(snapshot))
                if (urgent && rideChanged) {
                    v1Request.setUrgent()
                    v2Request.setUrgent()
                }
                client.putDataItem(v1Request).await()
                if (enabled != settings.current().vrrEnabled()) return@withLock
                client.putDataItem(v2Request).await()
                lastRideKey = normalizedKey
                lastRideSentAt = now
            }
            val gpsEnabled = currentSettings.bool("gps_next_stop", true) && currentSettings.string("location_mode") != "off"
            val mapState = if (enabled || snapshot.independentSchedule) tracking else TrackingState()
            if (enabled != settings.current().vrrEnabled()) return@withLock
            runCatching {
                watchFaceMap.publish(mapState, gpsEnabled = gpsEnabled, now = now, force = forceMap,
                    stillAllowed = { enabled == settings.current().vrrEnabled() })
            }.onFailure { if (it is CancellationException) throw it }
            if (enabled) runCatching {
                companion.publish(tracking, currentSettings, snapshot, forceUrgent = urgent && (rideChanged || forceMap))
            }.onFailure { if (it is CancellationException) throw it }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { /* Optional companion must never interrupt the phone journey. */ }
    }

}

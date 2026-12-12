package de.luca.mitfahrt.wear

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.runtime.mutableIntStateOf
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.wearable.*
import de.luca.mitfahrt.shared.WatchProtocol
import de.luca.mitfahrt.shared.WatchCompanion
import de.luca.mitfahrt.shared.WatchCommand
import de.luca.mitfahrt.shared.WatchFaceMapProtocol
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

class WatchActivity : ComponentActivity(), DataClient.OnDataChangedListener {
    private val store get() = (application as WatchApplication).store
    private val labels get() = watchResources(store.library.value)
    private val client by lazy { Wearable.getDataClient(this) }
    private var refreshJob: Job? = null
    private var commandSequence = 0L
    private val requestedView = mutableStateOf<String?>(null)
    private val requestedViewToken = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyIntentView(intent)
        setContent {
            WatchScreen(
                store = store,
                onRefresh = ::refresh,
                onCommand = ::command,
                requestedView = requestedView.value,
                requestedViewToken = requestedViewToken.value
            )
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                client.addListener(this@WatchActivity)
                WatchUpdateReceiver.foreground = true
                WatchUpdateReceiver.launchPending(this@WatchActivity)
                launch(Dispatchers.IO) { WatchVersionReporter.report(this@WatchActivity) }
                refresh()
                try { awaitCancellation() } finally {
                    WatchUpdateReceiver.foreground = false
                    client.removeListener(this@WatchActivity)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentView(intent)
    }

    private fun applyIntentView(intent: Intent?) {
        val target = intent?.getStringExtra(EXTRA_VIEW)?.takeIf { it.isNotBlank() } ?: return
        requestedView.value = target
        requestedViewToken.value += 1
    }

    companion object {
        const val EXTRA_VIEW = "mitfahrt_watch_view"
        const val VIEW_MAP = "map"
        const val VIEW_ACTIVE = "active"
    }

    override fun onDataChanged(events: DataEventBuffer) {
        store.receiveEvents(events)
    }

    private fun command(command: WatchCommand) {
        if (store.commandBusy.value) return
        val sequence = ++commandSequence
        lifecycleScope.launch {
            store.commandBusy.value = true; store.commandFeedback.value = null
            try {
                val nodes = Wearable.getNodeClient(this@WatchActivity).connectedNodes.await()
                require(nodes.isNotEmpty()) { labels.getString(R.string.phone_offline) }
                Wearable.getMessageClient(this@WatchActivity).sendMessage(nodes.first().id, WatchCompanion.COMMAND,
                    WatchCompanion.encodeCommand(command)).await()
                delay(20_000)
                if (sequence == commandSequence && store.commandBusy.value) store.commandFeedback.value = labels.getString(R.string.phone_open_retry)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) { store.commandFeedback.value = error.message ?: labels.getString(R.string.phone_unreachable)
            } finally { if (sequence == commandSequence) store.commandBusy.value = false }
        }
    }

    private fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = lifecycleScope.launch {
            store.refreshing.value = true
            store.syncMessage.value = null
            try {
                val library = client.getDataItems("wear://*${WatchCompanion.LIBRARY}".toUri(), DataClient.FILTER_LITERAL).await()
                try { for (item in library) store.receiveLibrary(item.data) } finally { library.release() }
                for (path in listOf(WatchProtocol.PATH_V2, WatchProtocol.PATH)) {
                    val buffer = client.getDataItems("wear://*$path".toUri(), DataClient.FILTER_LITERAL).await()
                    try { for (item in buffer) store.receive(item.data) } finally { buffer.release() }
                }
                val mapItems = client.getDataItems("wear://*${WatchFaceMapProtocol.PATH}".toUri(), DataClient.FILTER_LITERAL).await()
                try { for (item in mapItems) store.receiveWatchFaceMap(item.data) } finally { mapItems.release() }
                val nodes = Wearable.getNodeClient(this@WatchActivity).connectedNodes.await()
                if (nodes.isEmpty()) store.syncMessage.value = labels.getString(R.string.phone_offline)
                for (node in nodes) Wearable.getMessageClient(this@WatchActivity)
                    .sendMessage(node.id, WatchProtocol.REQUEST, byteArrayOf()).await()
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { store.syncMessage.value = labels.getString(R.string.phone_open)
            } finally { store.refreshing.value = false }
        }
    }
}

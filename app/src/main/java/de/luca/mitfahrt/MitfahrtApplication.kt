package de.luca.mitfahrt

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import de.luca.mitfahrt.widgets.MitfahrtWidgets
import de.luca.mitfahrt.data.RideStore
import de.luca.mitfahrt.data.ArrivalStore
import de.luca.mitfahrt.data.LocalOfflineBoardAdapter
import de.luca.mitfahrt.data.VrrClient
import de.luca.mitfahrt.data.VrrStopBoardAdapter
import de.luca.mitfahrt.data.gtfs.GtfsLocalAdapter
import de.luca.mitfahrt.data.gtfs.LocalGtfsStore
import de.luca.mitfahrt.data.regionProfile
import de.luca.mitfahrt.data.stopKey
import de.luca.mitfahrt.data.toSourcePolicy
import de.luca.mitfahrt.data.vrrEnabled
import de.luca.mitfahrt.shared.transit.SourceKind
import de.luca.mitfahrt.shared.transit.StopBoardQueryService
import de.luca.mitfahrt.shared.transit.TransitSourceAdapter
import de.luca.mitfahrt.shared.transit.TransitSources
import de.luca.mitfahrt.reports.ReportFiles
import de.luca.mitfahrt.watch.WatchPublisher
import de.luca.mitfahrt.data.RouteHistoryStore

class MitfahrtApplication : Application() {
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settingsStore by lazy { de.luca.mitfahrt.data.AppSettingsStore(this) }
    private val settings get() = settingsStore
    val archive by lazy { de.luca.mitfahrt.data.JourneyArchiveStore(this).apply {
        setEnabled(settings.current().bool("history_enabled", true))
        setRetentionDays(settings.current().int("history_days", 0))
    } }
    val dayOverrides by lazy { de.luca.mitfahrt.data.RouteDayOverridesStore(this) }
    val schoolCalendar by lazy { de.luca.mitfahrt.data.SchoolCalendarStore(this).apply {
        setEnabled(settings.current().bool("calendar_enabled", true))
    } }
    val store by lazy { RideStore(this, onRideUpdated = archive::update) }
    val vrr by lazy { VrrClient(isEnabled = { settingsStore.current().vrrEnabled() }) }
    val newVehicles by lazy { de.luca.mitfahrt.data.NewVehicleClient() }
    val liveBusTracker by lazy { de.luca.mitfahrt.data.LiveBusTracker(newVehicles::fetch, newVehicles::vehicle) }
    /** Verified public line geometry; cached in the app's cache directory, no personal data. */
    val routeShapes by lazy { de.luca.mitfahrt.data.RouteShapeRepository(vrr::tripPath,
        de.luca.mitfahrt.data.RouteShapeCache(java.io.File(cacheDir, "route_shapes.json")),
        isVrrEnabled = { settingsStore.current().vrrEnabled() }) }
    val reports by lazy { ReportFiles(this) }
    val reportLayouts by lazy { de.luca.mitfahrt.reports.ReportLayoutStore(this) }
    /** One report per accompanied connection; stays on the device until exported by hand. */
    val journeyReports by lazy { de.luca.mitfahrt.reports.JourneyReportStore(this) }
    val arrivals by lazy { ArrivalStore(this) }
    val watch by lazy { WatchPublisher(this, store) }
    val routePlans by lazy { de.luca.mitfahrt.data.RoutePlansStore(this) }
    val routes by lazy { RouteHistoryStore(this, store.lastRide.value) }
    val offlineBoards by lazy { de.luca.mitfahrt.data.OfflineBoards(this) }
    val localGtfs by lazy { LocalGtfsStore(this) }
    /** User-added declarative region/source profiles (validated data only, no secrets). */
    val customSourceProfiles by lazy { de.luca.mitfahrt.data.CustomSourceProfilesStore(this) }
    val savedStops by lazy { de.luca.mitfahrt.data.SavedStopsStore(this) }
    val schoolTrips by lazy { de.luca.mitfahrt.data.SchoolTripStore(this) }
    /** Saved destinations and the optional search history of the journey planner; never own coordinates. */
    val tripPlaces by lazy { de.luca.mitfahrt.data.TripPlacesStore(this) }
    /** Journey with several legs that is accompanied leg by leg. */
    val companionNext = kotlinx.coroutines.flow.MutableStateFlow<de.luca.mitfahrt.data.Ride?>(null)
    val companion by lazy { de.luca.mitfahrt.data.JourneyCompanionStore(this) }

    internal var stopBoardServiceOverride: ((de.luca.mitfahrt.data.AppSettings) -> StopBoardQueryService)? = null

    private companion object {
        val GTFS_SOURCE_IDS = setOf(
            TransitSources.LOCAL_GTFS_IMPORT_ID,
            TransitSources.LOCAL_GTFS_KOELN_ID,
            TransitSources.LOCAL_GTFS_DUESSELDORF_ID
        )
    }

    /** Builds the region-scoped stop-board query service for the active [AppSettings] profile. */
    fun stopBoardService(activeSettings: de.luca.mitfahrt.data.AppSettings = settingsStore.current()): StopBoardQueryService {
        stopBoardServiceOverride?.let { return it(activeSettings) }
        // An enabled user-added declarative profile wins over the built-in profile of the same id.
        val regionId = activeSettings.string(TransitSources.SETTING_REGION_ID, "")
        val customStored = if (regionId.isNotBlank()) customSourceProfiles.storedFor(regionId) else null
        val profile = customStored?.takeIf { it.enabled }?.profile?.toRegionProfile()
            ?: activeSettings.regionProfile()
        val policy = profile.toPolicy(
            disabledSources = if (activeSettings.vrrEnabled()) emptySet() else setOf(TransitSources.VRR_EFA_ID)
        )
        val customBaseUrl = customStored?.takeIf { it.enabled }?.serverBaseUrl.orEmpty()
        val serverBacked = customBaseUrl.isNotBlank() && customStored?.profile?.id == profile.id
        val adapters = buildList<TransitSourceAdapter> {
            // Self-hosted Mitfahrt server adapters for enabled custom profiles with a base URL.
            if (serverBacked) {
                profile.sources.forEach { entry ->
                    add(de.luca.mitfahrt.data.MitfahrtServerAdapter(entry.descriptor, customBaseUrl))
                }
            }
            profile.entryFor(TransitSources.VRR_EFA_ID)?.let { entry ->
                add(VrrStopBoardAdapter(vrr, entry.descriptor))
            }
            if (!serverBacked) profile.sources
                .filter { it.descriptor.kind == SourceKind.LOCAL_SCHEDULE }
                .forEach { entry ->
                    if (entry.descriptor.id in GTFS_SOURCE_IDS) {
                        add(GtfsLocalAdapter(localGtfs, entry.descriptor.regionId, entry.descriptor))
                    } else {
                        add(
                            LocalOfflineBoardAdapter(offlineBoards, entry.descriptor) {
                                val saved = savedStops.state.value
                                (saved.favorites + saved.recent).distinctBy { stopKey(it.id) }
                            }
                        )
                    }
                }
        }
        return StopBoardQueryService(
            profile = profile,
            adapters = adapters,
            policy = policy,
            isSourceEnabled = { sourceId ->
                sourceId !in policy.disabledSources &&
                    (sourceId != TransitSources.VRR_EFA_ID || settingsStore.current().vrrEnabled())
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        runCatching { watch.start() }
        runCatching { de.luca.mitfahrt.updates.UpdateScheduler.schedule(this) }
        runCatching { de.luca.mitfahrt.tracking.MorningCheckScheduler.scheduleNext(this) }
        widgetScope.launch(Dispatchers.IO) {
            runCatching {
                de.luca.mitfahrt.data.OfflinePrefetcher.prefetchIfDue(
                    this@MitfahrtApplication,
                    settings.current(),
                    routePlans.current().routes,
                    offlineBoards,
                    vrr,
                    isVrrEnabled = { settings.current().vrrEnabled() }
                )
            }
        }
        widgetScope.launch { store.state.collect { runCatching { MitfahrtWidgets.trackingChanged(this@MitfahrtApplication) } } }
        widgetScope.launch { store.state.collect { runCatching { de.luca.mitfahrt.widgets.BusMapWidget.update(this@MitfahrtApplication) } } }
        // A leg counts as started only once its ride is really tracked, never by timetable time.
        widgetScope.launch { store.state.collect { state -> state.ride?.departure?.key?.let { runCatching { companion.markSeen(it) } } } }
        widgetScope.launch {
            kotlinx.coroutines.flow.combine(store.state, companion.state, arrivals.marks, companionNext) { state, journey, marks, next ->
                de.luca.mitfahrt.reports.ReportSnapshot.capture(state, journey, next, marks, java.time.Instant.now())
            }.collect { snapshot -> runCatching { journeyReports.sync(snapshot, settings.current().bool("report_auto", true)) } }
        }
        widgetScope.launch { runCatching { journeyReports.prune() } }
        widgetScope.launch {
            settings.state.drop(1).collect { current ->
                if (!current.vrrEnabled()) {
                    vrr.clearCaches()
                    routeShapes.clearMemoryCache()
                    de.luca.mitfahrt.widgets.WidgetStore(this@MitfahrtApplication).clearSnapshots()
                    companionNext.value = null
                    store.update {
                        it.copy(
                            routeShape = null,
                            forecastDivergence = null,
                            alternateBus = null,
                            candidates = emptyList()
                        )
                    }
                    runCatching { watch.requestPublish(forceMap = true) }
                }
                runCatching {
                    MitfahrtWidgets.settingsChanged(this@MitfahrtApplication)
                    de.luca.mitfahrt.widgets.BusMapWidget.update(this@MitfahrtApplication, force = true)
                }
            }
        }
        widgetScope.launch { routePlans.state.drop(1).collect { runCatching { de.luca.mitfahrt.tracking.MorningCheckScheduler.scheduleNext(this@MitfahrtApplication); MitfahrtWidgets.settingsChanged(this@MitfahrtApplication); de.luca.mitfahrt.widgets.BusMapWidget.update(this@MitfahrtApplication, force = true) } } }
        widgetScope.launch { savedStops.state.drop(1).collect { runCatching { MitfahrtWidgets.settingsChanged(this@MitfahrtApplication); de.luca.mitfahrt.widgets.BusMapWidget.update(this@MitfahrtApplication, force = true) } } }
        widgetScope.launch {
            kotlinx.coroutines.flow.combine(savedStops.state, settings.state) { _, _ -> Unit }.collect {
                runCatching { de.luca.mitfahrt.widgets.FavoriteStopsWidget.update(this@MitfahrtApplication) }
            }
        }
        widgetScope.launch { runCatching { MitfahrtWidgets.settingsChanged(this@MitfahrtApplication) } }
    }
}

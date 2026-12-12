package de.luca.mitfahrt.tracking

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import de.luca.mitfahrt.MainActivity
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.reports.DelayEvidence
import de.luca.mitfahrt.widgets.MapWidgetMode
import de.luca.mitfahrt.widgets.OsmCachedTileReader
import de.luca.mitfahrt.widgets.RouteSketch
import de.luca.mitfahrt.widgets.TileCoord
import de.luca.mitfahrt.widgets.WidgetTilePrefetcher
import android.net.Uri
import java.time.Instant
import java.util.concurrent.Executors

class RideNotifications(private val context: Context) {
    private fun resources(settings: AppSettings) =
        AppLocale.resources(context, settings.string(AppLocale.SETTING_KEY))

    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Single-threaded: map rendering and tile prefetches can never race or block the service thread. */
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mitfahrt-ride-notifications").apply { isDaemon = true }
    }

    private fun openAppIntent(): Intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

    /** Notification actions go through a broadcast receiver so stale taps never start a stopped service. */
    private fun serviceAction(action: String, requestCode: Int, handoffId: String? = null): PendingIntent {
        val intent = Intent(context, RideNotificationActionReceiver::class.java)
            .setAction(RideNotificationActionReceiver.ACTION)
            .putExtra(RideNotificationActionReceiver.EXTRA_ACTION, action)
            .putExtra(RideService.EXTRA_HANDOFF, handoffId)
            .setData(Uri.parse("mitfahrt://ride-notification/$requestCode").buildUpon().apply {
                if (handoffId != null) appendPath(handoffId)
            }.build())
        return PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    init {
        val res = resources(readSettings())
        manager.createNotificationChannel(NotificationChannel(CHANNEL, res.getString(R.string.ride_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = res.getString(R.string.ride_channel_desc)
            setSound(null, null)
            enableVibration(false)
        })
        manager.createNotificationChannel(NotificationChannel(MAP_CHANNEL, res.getString(R.string.map_channel), NotificationManager.IMPORTANCE_LOW).apply {
            description = res.getString(R.string.ride_map_desc)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        manager.createNotificationChannel(NotificationChannel(HINT_CHANNEL, res.getString(R.string.hints_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = res.getString(R.string.ride_hint_desc)
            setSound(null, null)
            enableVibration(false)
        })
    }

    fun build(state: TrackingState, now: Instant = Instant.now()): Notification =
        buildWithTiles(state, now).first

    private fun buildWithTiles(input: TrackingState, now: Instant, settings: AppSettings = readSettings()): Pair<Notification, List<TileCoord>> {
        val open = PendingIntent.getActivity(context, 0, openAppIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = serviceAction(RideService.STOP, 1)
        val res = resources(settings)
        val state = input.forVrrSetting(settings.vrrEnabled())
        val ride = state.ride
        val promoted = settings.bool("nowbar_enabled", true)
        val lockscreenDetails = settings.bool("lockscreen_details", true)
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bus).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(if (lockscreenDetails) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setCategory(if (ride != null) Notification.CATEGORY_NAVIGATION else Notification.CATEGORY_SERVICE)
            .setDeleteIntent(stop)
            .setColor(Color.rgb(180, 0, 85))
        if (!lockscreenDetails) builder.setPublicVersion(Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bus).setContentTitle("Mitfahrt").setContentText(res.getString(R.string.ride_active))
            .setVisibility(Notification.VISIBILITY_PUBLIC).build())
        val app = context.applicationContext as? de.luca.mitfahrt.MitfahrtApplication
        val cancelled = ride?.let { it.departure.cancelled ||
            (!it.boarded && it.stops.getOrNull(it.boardingIndex)?.cancelled == true) } == true
        val handoff = state.transferHandoff?.currentAt(now)
        if (ride == null && handoff != null) {
            val nextLegIntent = serviceAction(RideService.START_NEXT_LEG, 7, handoff.actionId)
            val platform = PlatformHubHelper.formatPlatform(handoff.nextPlatform)?.let(res::platformText)
            val dep = handoff.forecastAt?.let { res.getString(R.string.leg_live, clockTime(it)) }
                ?: handoff.nextDepartureAt?.let { res.getString(R.string.leg_plan, clockTime(it)) }
            val info = listOfNotNull(res.getString(R.string.leg_from, handoff.nextStopName), dep, platform).joinToString(" · ")
            val label = res.getString(R.string.leg_continue, handoff.nextLine)
            builder.addAction(Notification.Action.Builder(null, label, nextLegIntent).build())
            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.finish_action), stop).build())
            return builder.setContentTitle(res.getString(R.string.leg_transfer_title, handoff.nextLine, handoff.nextDestination))
                .setContentText(info)
                .setStyle(Notification.BigTextStyle().bigText("$info\n${res.getString(R.string.leg_follow_prompt, label)}"))
                .build() to emptyList()
        }
        var stopAdded = false
        if (ride != null && !ride.boarded && !ride.demo && !cancelled && state.missedBusPrompt) {
            val passed = serviceAction(RideService.MISSED_PASSED, 8)
            val full = serviceAction(RideService.MISSED_FULL, 9)
            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.passed_action), passed).build())
            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.full_action), full).build())
            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.finish_action), stop).build())
            stopAdded = true
        } else {
            settings.string("notification_actions", "board,arrival,stop").split(',').map(String::trim)
                .distinct().filter { it in setOf("board", "arrival", "map", "stop") }.take(3).forEach { action ->
                    when (action) {
                        "board" -> if (ride != null && !ride.boarded && !cancelled) {
                            val pending = serviceAction(RideService.BOARD, 2)
                            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.board_action), pending).build())
                        }
                        "arrival" -> if (ride != null && !ride.demo) {
                            val pending = serviceAction(RideService.MARK_ARRIVAL, 3)
                            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.mark_action), pending).build())
                        }
                        "map" -> if (ride != null && !ride.demo) {
                            val pending = PendingIntent.getActivity(context, 4, openAppIntent()
                                .putExtra("open_live_map", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.map_action), pending).build())
                        }
                        "stop" -> {
                            stopAdded = true
                            builder.addAction(Notification.Action.Builder(null, res.getString(R.string.finish_action), stop).build())
                        }
                    }
                }
        }
        if (ride == null && !stopAdded) builder.addAction(Notification.Action.Builder(null, res.getString(R.string.finish_action), stop).build())
        if (ride == null) {
            val title = when (state.wifi) {
                WifiSignal.CONNECTED -> res.getString(R.string.ride_hotspot)
                WifiSignal.NEARBY -> res.getString(R.string.ride_nearby)
                else -> res.getString(R.string.ride_ready)
            }
            return builder.setContentTitle(title)
                .setContentText(if (state.candidates.isNotEmpty()) res.getString(R.string.ride_matches) else res.getString(R.string.ride_detect))
                .setStyle(Notification.BigTextStyle().bigText(listOf(state.message?.takeIf { settings.vrrEnabled() && input.transferHandoff == null } ?: res.getString(R.string.ride_check),
                    res.getString(R.string.ride_stop_detection)).joinToString(" ")))
                .build() to emptyList()
        }
        val waiting = !ride.boarded
        val boardingTime = ride.boardingTime()
        val liveBoarding = if (state.running && !state.lastRefreshFailed) ride.liveBoardingTime(now) else null
        val waitingTime = if (cancelled) null else if (ride.demo) boardingTime else liveBoarding
        val nextInfo = NextStopResolver.resolve(state, now, settings.bool("gps_next_stop", true))
        val next = nextInfo?.stop
        val remaining = if (cancelled) null else if (waiting) waitingTime?.let { minutesUntil(it.at, now) }
            else if (!ride.isStale(now) && !state.lastRefreshFailed && state.running)
                ride.displayTarget().estimated?.let { minutesUntil(it, now) } else null
        val matchingPlan = if (waiting) app?.routePlans?.current()?.routes?.let { LeaveCountdown.matchingRoute(ride, it) } else null
        val freshLocation = state.location?.takeIf { state.locationAt?.let { at -> now.epochSecond - at.epochSecond in -30..90 } == true }
        val leaveGuidance = if (waiting && waitingTime != null && !cancelled) {
            LeaveCountdown.compute(
                boardingAt = waitingTime.at,
                cancelled = ride.departure.cancelled,
                now = now,
                plannedWalkMinutes = matchingPlan?.walkingMinutes ?: settings.int("routes_default_walk_minutes", 5),
                bufferMinutes = matchingPlan?.bufferMinutes ?: settings.int("routes_default_buffer_minutes", 2),
                liveLocation = freshLocation,
                stopPoint = ride.stops.getOrNull(ride.boardingIndex)?.point
            )?.takeIf { it.state != ReachabilityState.DEPARTED }
        } else null
        val delay = if (cancelled || !state.running || state.lastRefreshFailed || ride.isStale(now)) null else
            (DelayEvidence.timingFor(ride, if (waiting) ride.boardingIndex else ride.nextIndex(now).coerceAtMost(ride.stops.lastIndex))
                ?: DelayEvidence.timingFor(ride, ride.boardingIndex))?.takeIf {
                it.observedAt?.let { at -> now.epochSecond - at.epochSecond in -30..120 } == true
            }?.let(res::delayText)
        val stale = ride.isStale(now) || state.lastRefreshFailed || !state.running
        val timeSource = when {
            cancelled -> res.getString(R.string.status_cancelled)
            ride.demo -> "Demo"
            stale -> res.getString(R.string.status_stale)
            waiting -> if (liveBoarding != null) "Live" else res.getString(R.string.no_live)
            ride.displayTarget().estimated != null -> "Live"
            ride.departure.estimated != null -> res.getString(R.string.time_estimated)
            else -> res.getString(R.string.nav_schedule)
        }
        val headline = if (waiting) {
            val boarding = ride.stops.getOrNull(ride.boardingIndex)
            val base = when {
                cancelled -> res.getString(R.string.ride_cancelled)
                waitingTime == null -> res.getString(R.string.no_live) + " · " +
                    res.getString(R.string.nav_schedule) + " " + clockTime(boarding?.departure ?: boarding?.arrival ?: ride.departure.planned)
                !waitingTime.at.isAfter(now) -> res.getString(R.string.ride_expected)
                else -> res.getString(if (waitingTime.isArrival) R.string.ride_arrives else R.string.ride_departs,
                    countdownUntil(waitingTime.at, now))
            }
            val leaveChip = leaveGuidance?.let { res.leaveText(it) }
            if (leaveChip != null && waitingTime != null && waitingTime.at.isAfter(now)) "$leaveChip · $base" else base
        } else when {
            nextInfo?.source == NextStopSource.UNCERTAIN -> res.getString(R.string.ride_uncertain)
            next == null -> res.getString(R.string.ride_at_target)
            nextInfo?.source == NextStopSource.GPS -> res.getString(R.string.ride_next_stop, shortName(next.name)) + " · " + res.getString(R.string.ride_gps)
            else -> res.getString(R.string.ride_next_stop, shortName(next.name))
        }
        val hubPlatform = ride.departure.let { dep ->
            if (waiting && (dep.platformCount > 2 || PlatformHubHelper.isMultiPlatformHub(dep.stopId, dep.stopName)))
                PlatformHubHelper.departurePlatformLabel(dep.platform, dep.stopId, dep.stopName, dep.platformCount)?.let(res::platformText)
            else null
        }
        val fullTitle = listOfNotNull(
            if (ride.demo) "Demo" else null,
            hubPlatform,
            "${ride.departure.line} -> ${shortName(ride.displayTarget().name)}"
        ).joinToString(" · ")
        val mode = settings.string("nowbar_content", "full")
        val line = res.getString(R.string.ride_line, ride.departure.line)
        val minutes = remaining?.let { res.getString(R.string.departure_minutes, it) }
        val untilTarget = minutes?.let { res.getString(R.string.ride_until, it) }
        val builtInTitle = when (mode) {
            "time" -> minutes?.let { "$it · $line" } ?: "$line · $timeSource"
            "next" -> if (waiting) fullTitle else "${ride.departure.line} · ${shortName(next?.name.orEmpty())}"
            else -> fullTitle
        }
        // Leg of an accompanied journey: prefer fresh live forecast, fall back to clearly labelled plan time.
        val companion = app?.companion?.state?.value?.takeIf { settings.vrrEnabled() && it.trackedKey == ride.departure.key }
        val transfer = companion?.let { res.connectionText(it, ride, app.companionNext.value, now, settings.vrrEnabled()) }
        val fullText = listOfNotNull(headline, delay, transfer).joinToString(" · ")
        val builtInText = when (mode) {
            "line" -> if (cancelled) res.getString(R.string.ride_cancelled) else timeSource
            "time" -> if (waiting) headline else untilTarget ?: res.getString(R.string.no_live)
            "next" -> headline
            else -> fullText
        }
        // Own texts from placeholders replace the built-in wording where the user wrote one.
        // The wording already worked out above stays the source for these four, so own texts match the built-in ones.
        val values = TextTemplates.values(state, companion,
            now, settings.bool("gps_next_stop", true) && settings.string("location_mode") != "off", settings.bool("gps_travel_time", true)) + mapOf("status" to headline, "quelle" to timeSource,
            "minuten" to remaining?.toString().orEmpty(), "umstieg" to transfer.orEmpty())
        val customTitle = TextTemplates.custom(settings, if (waiting) "tpl_nowbar_title_wait" else "tpl_nowbar_title_ride", values)
        val customText = TextTemplates.custom(settings, if (waiting) "tpl_nowbar_text_wait" else "tpl_nowbar_text_ride", values)
        val customChip = TextTemplates.custom(settings, "tpl_nowbar_chip", values)
        val usesCalculation = TextTemplates.hasCalculation(settings,
            listOf(if (waiting) "tpl_nowbar_title_wait" else "tpl_nowbar_title_ride",
                if (waiting) "tpl_nowbar_text_wait" else "tpl_nowbar_text_ride", "tpl_nowbar_chip"), values)
        val displaySource = if (usesCalculation) "$timeSource · ${res.getString(R.string.ride_calculated)}" else timeSource
        val title = customTitle ?: builtInTitle
        val text = customText ?: builtInText
        builder.setContentTitle(title)
            .setContentText(text)
            .setSubText(PositionHint.text(state, now, res)?.takeIf { settings.bool("notification_position", true) }
                ?: if (waiting) "$displaySource · ${shortName(ride.departure.stopName)}" else "$displaySource · ${untilTarget ?: res.getString(R.string.ride_unknown)}")
        if (waiting && mode in setOf("full", "time") && !cancelled && waitingTime?.at?.isAfter(now) == true) {
            builder.setWhen(waitingTime.at.toEpochMilli()).setShowWhen(true)
                .setUsesChronometer(true).setChronometerCountDown(true)
        }
        // Attach a live bus-focus map thumbnail directly onto the expanded Now Bar notification
        // (setLargeIcon stays 100% compatible with Android 16 ProgressStyle / hasPromotableCharacteristics).
        var missingTiles: List<TileCoord> = emptyList()
        if (!ride.demo && lockscreenDetails && settings.bool("notification_map", true)) {
            val rendered = renderMapBitmap(state, settings, now, width = 256, height = 256, mode = mapMode(context))
            if (rendered != null) {
                builder.setLargeIcon(rendered.first)
                missingTiles = rendered.second
            }
        }
        if (Build.VERSION.SDK_INT >= 36 && promoted) {
            val leavePill = leaveGuidance?.let { res.leaveText(it, compact = true) }
            val defaultChip = if (mode == "line") ride.departure.line
                else if (waiting && leavePill != null) "${ride.departure.line} · $leavePill"
                else "${ride.departure.line} · ${minutes ?: "Mitfahrt"}"
            val criticalChip = customChip?.takeIf { it.isNotBlank() }
                ?: if (mode == "line") ride.departure.line
                else if (waiting && leavePill != null) leavePill
                else minutes ?: ride.departure.line
            builder.setStyle(Notification.ProgressStyle()
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(Color.rgb(180, 0, 85))))
                .setProgress(if (waiting) 0 else (ride.progressToTarget(now) * 100).toInt())
                .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_bus)))
            builder.addExtras(NowBarSupport.extras(context, title, if (mode == "line") "Mitfahrt · $displaySource" else "$text · $displaySource",
                customChip ?: defaultChip,
                if (waiting) 0 else (ride.progressToTarget(now) * 100).toInt()))
            builder.setShortCriticalText(criticalChip)
        } else {
            builder.addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", false) })
            builder.setStyle(Notification.BigTextStyle().bigText(
                "$headline\n" +
                    (if (waiting) "${shortName(ride.departure.stopName)} · $timeSource" else res.getString(R.string.ride_to, minutes ?: "–", shortName(ride.displayTarget().name)) + " · $timeSource") +
                    (delay?.let { "\n$it" } ?: "") +
                    (transfer?.let { "\n$it" } ?: "")))
                .setProgress(100, if (waiting) 0 else (ride.progressToTarget(now) * 100).toInt(), false)
        }
        val notification = builder.build()
        if (Build.VERSION.SDK_INT >= 36 && promoted && !notification.hasPromotableCharacteristics()) {
            // Initial Android 16 required EXTRA_COLORIZED; later releases changed the
            // promotion contract. Ask the actual framework instead of guessing from SDK.
            val legacy = builder.setColorized(true).build()
            if (legacy.hasPromotableCharacteristics()) return legacy to missingTiles
        }
        return notification to missingTiles
    }

    /**
     * Full-width live bus map card for the Lockscreen and expanded Notification Shade.
     * Kept separate from the promoted Now Bar notification because Android 16 forbids BigPictureStyle
     * on promoted Live Updates, so this preserves Now Bar promotion while still showing the full street map.
     */
    fun buildMapNotification(state: TrackingState, now: Instant = Instant.now()): Notification? =
        buildMapNotificationWithTiles(state, now)?.first

    private fun buildMapNotificationWithTiles(input: TrackingState, now: Instant, settings: AppSettings = readSettings()): Pair<Notification, List<TileCoord>>? {
        if (!input.running) return null
        val res = resources(settings)
        val state = input.forVrrSetting(settings.vrrEnabled())
        val ride = state.ride?.takeUnless { it.demo } ?: return null
        if (!settings.bool("notification_map", true) || !settings.bool("lockscreen_details", true)) return null
        val activeMode = mapMode(context)
        val rendered = renderMapBitmap(state, settings, now, width = 900, height = 460, mode = activeMode) ?: return null
        val (bitmap, missing) = rendered

        val openMap = PendingIntent.getActivity(
            context,
            5,
            openAppIntent().putExtra("open_live_map", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleMode = serviceAction(RideService.TOGGLE_NOTIFICATION_MAP_MODE, 6)
        val modeLabel = if (activeMode == MapWidgetMode.BUS_FOCUS) res.getString(R.string.ride_focus) else res.getString(R.string.ride_overview)
        val toggleLabel = if (activeMode == MapWidgetMode.BUS_FOCUS) res.getString(R.string.ride_route) else res.getString(R.string.ride_focus_bus)
        val positionHint = PositionHint.text(state, now, res)
        val summary = listOfNotNull(modeLabel, positionHint ?: res.getString(R.string.ride_map)).joinToString(" · ")
        val style = Notification.BigPictureStyle()
            .bigPicture(bitmap)
            .bigLargeIcon(null as Bitmap?)
            .setSummaryText(summary)
        if (Build.VERSION.SDK_INT >= 31) {
            style.showBigPictureWhenCollapsed(true)
        }
        val notification = Notification.Builder(context, MAP_CHANNEL)
            .setSmallIcon(R.drawable.ic_bus)
            .setContentTitle("${ride.departure.line} · ${shortName(ride.displayTarget().name)}")
            .setContentText(summary)
            .setContentIntent(openMap)
            .setLargeIcon(bitmap)
            .setStyle(style)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(Color.rgb(180, 0, 85))
            .addAction(Notification.Action.Builder(null, toggleLabel, toggleMode).build())
            .addAction(Notification.Action.Builder(null, res.getString(R.string.ride_fullscreen), openMap).build())
            .build()
        return notification to missing
    }

    private fun renderMapBitmap(
        state: TrackingState,
        settings: AppSettings,
        now: Instant,
        width: Int,
        height: Int,
        mode: MapWidgetMode
    ): Pair<Bitmap, List<TileCoord>>? {
        val gps = settings.bool("gps_next_stop", true) && settings.string("location_mode") != "off"
        val model = RouteSketch.model(state, now, gpsEnabled = gps) ?: return null
        val dark = isDarkTheme(settings)
        val result = OsmCachedTileReader.forContext(context).use { reader ->
            RouteSketch.renderDetailed(
                model = model,
                width = width,
                height = height,
                dark = dark,
                tileReader = reader,
                cornerRadiusPx = 0f,
                mode = mode,
                fullBleed = true
            )
        }
        return result.bitmap to result.missingTiles
    }

    private fun isDarkTheme(settings: AppSettings): Boolean {
        val theme = settings.string("map_theme").takeUnless { it == "system" } ?: settings.string("theme")
        return when (theme) {
            "dark" -> true
            "light" -> false
            else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
    }

    private fun sameSession(original: TrackingState, current: TrackingState): Boolean =
        current.running && original.ride?.departure?.key == current.ride?.departure?.key &&
            original.transferHandoff?.actionId == current.transferHandoff?.actionId

    fun post(state: TrackingState) {
        ioExecutor.execute {
            val app = context.applicationContext as? de.luca.mitfahrt.MitfahrtApplication
            val latest = app?.store?.state?.value
            val effective = latest ?: state
            if (!effective.running) return@execute
            val config = readSettings()
            val now = Instant.now()
            val (primary, primaryMissing) = buildWithTiles(effective, now, config)
            val beforeNotify = app?.store?.state?.value
            if (beforeNotify != null && !sameSession(effective, beforeNotify)) return@execute
            // Settings changes enqueue a fresh render. Never publish a superseded one.
            if (config != readSettings()) return@execute
            manager.notify(ID, primary)
            val mapResult = buildMapNotificationWithTiles(effective, now, config)
            val beforeMapNotify = app?.store?.state?.value
            if (beforeMapNotify != null && !sameSession(effective, beforeMapNotify)) return@execute
            if (config != readSettings()) return@execute
            if (mapResult != null) {
                manager.notify(MAP_ID, mapResult.first)
            } else {
                manager.cancel(MAP_ID)
            }
            val missing = (primaryMissing + mapResult?.second.orEmpty()).distinct()
            if (missing.isNotEmpty()) {
                WidgetTilePrefetcher.prefetch(context, missing) {
                    val appLatest = context.applicationContext as? de.luca.mitfahrt.MitfahrtApplication ?: return@prefetch
                    val fresh = appLatest.store.state.value
                    if (fresh.running && fresh.ride != null) post(fresh)
                }
            }
        }
    }

    fun cancelAlternateBusHint(vehicleId: String) {
        manager.cancel(100 + ("alt/$vehicleId".hashCode() and 0x7fff))
    }

    fun cancelMap() {
        manager.cancel(MAP_ID)
    }

    fun toggleMapMode(): MapWidgetMode = toggleMapMode(context)

    fun hint(eventId: String, title: String, text: String, requiresVrr: Boolean = true) {
        if (requiresVrr && !readSettings().vrrEnabled()) return
        val open = PendingIntent.getActivity(context, 0, openAppIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val details = readSettings().bool("lockscreen_details", true)
        val notification = Notification.Builder(context, HINT_CHANNEL).setSmallIcon(R.drawable.ic_bus)
            .setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true)
            .setTimeoutAfter(120_000).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(if (details) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setColor(Color.rgb(180, 0, 85)).build()
        val id = 100 + (eventId.hashCode() and 0x7fff)
        if (requiresVrr) {
            manager.notify(VRR_HINT_TAG, id, notification)
            if (!readSettings().vrrEnabled()) manager.cancel(VRR_HINT_TAG, id)
        } else manager.notify(id, notification)
    }

    fun hintAlternateBus(suggestion: AlternateBusSuggestion) {
        val open = PendingIntent.getActivity(context, 0, openAppIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val switchIntent = serviceAction(RideService.SWITCH_ALTERNATE, 10)
        val dismissIntent = serviceAction(RideService.DISMISS_ALTERNATE, 11)
        val details = readSettings().bool("lockscreen_details", true)
        val res = resources(readSettings())
        val targetHint = suggestion.exitTargetName?.let { res.getString(R.string.ride_unchanged, shortName(it)) }
        val notification = Notification.Builder(context, HINT_CHANNEL).setSmallIcon(R.drawable.ic_bus)
            .setContentTitle(res.getString(R.string.ride_other, suggestion.departure.line))
            .setContentText(listOfNotNull(res.getString(R.string.direction_name, shortName(suggestion.departure.destination)), targetHint).joinToString(" · "))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(if (details) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setColor(Color.rgb(180, 0, 85))
            .addAction(Notification.Action.Builder(null, res.getString(R.string.ride_switch), switchIntent).build())
            .addAction(Notification.Action.Builder(null, res.getString(R.string.ride_no), dismissIntent).build())
            .build()
        manager.notify(100 + ("alt/${suggestion.vehicle.id}".hashCode() and 0x7fff), notification)
    }

    private fun readSettings(): AppSettings {
        val shared = (context.applicationContext as? de.luca.mitfahrt.MitfahrtApplication)?.settingsStore
        if (shared != null) return shared.current()
        val store = AppSettingsStore(context)
        return try { store.current() } finally { store.close() }
    }

    companion object {
        const val ID = 7
        const val MAP_ID = 8
        const val CHANNEL = "ride_status"
        const val MAP_CHANNEL = "ride_map"
        const val HINT_CHANNEL = "journey_hints"
        private const val VRR_HINT_TAG = "mitfahrt.vrr.hint"

        internal fun clearVrrHints(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.activeNotifications.filter { it.tag == VRR_HINT_TAG }.forEach { manager.cancel(it.tag, it.id) }
        }
        private const val PREFS = "mitfahrt_notification_map"

        fun mapMode(context: Context): MapWidgetMode {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("mode", null)
            return if (raw == MapWidgetMode.OVERVIEW.name) MapWidgetMode.OVERVIEW else MapWidgetMode.BUS_FOCUS
        }

        fun setMapMode(context: Context, mode: MapWidgetMode) {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("mode", mode.name)
                .apply()
        }

        fun toggleMapMode(context: Context): MapWidgetMode {
            val next = if (mapMode(context) == MapWidgetMode.BUS_FOCUS) MapWidgetMode.OVERVIEW else MapWidgetMode.BUS_FOCUS
            setMapMode(context, next)
            return next
        }

        fun openSettings(context: Context) {
            NowBarSupport.openSettings(context)
        }
    }
}

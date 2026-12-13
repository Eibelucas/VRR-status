package de.luca.mitfahrt.tracking

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.provider.Settings
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de", sdk = [36])
class RideNotificationsTest {
    private val now = Instant.parse("2026-11-06T08:00:00Z")
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun `active ride satisfies the actual Android live update contract`() {
        val notification = RideNotifications(context).build(TrackingState(ride = DemoRide.create(now), running = true), now)
        assertTrue(notification.hasPromotableCharacteristics())
        assertTrue(notification.extras.getBoolean("android.requestPromotedOngoing"))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertFalse(notification.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        assertNull(notification.contentView)
        assertEquals(Notification.CATEGORY_NAVIGATION, notification.category)
    }
    @Test fun `waiting notification carries a real countdown to the reported boarding time`() {
        val r = DemoRide.create(now).copy(demo = false, boarded = false, departure = DemoRide.create(now).departure.copy(
            estimated = now.plusSeconds(180), observedAt = now))
        val notification = RideNotifications(context).build(TrackingState(ride = r, running = true), now)
        assertEquals(now.plusSeconds(180).toEpochMilli(), notification.`when`)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue(notification.hasPromotableCharacteristics())
        assertTrue(notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("3:00"))
    }
    @Test fun `ambient wifi monitoring is not promoted as a fake journey`() {
        val notification = RideNotifications(context).build(TrackingState(running = true, monitoring = true), now)
        assertFalse(notification.extras.getBoolean("android.requestPromotedOngoing"))
    }
    @Test fun `Samsung compatibility preserves the standard style and uses only own package`() {
        val extras = NowBarSupport.notificationExtras(context.packageName, "samsung", 37, true, true)
        assertTrue(extras.getBoolean("android.requestPromotedOngoing"))
        assertTrue(extras.getBoolean("android.ongoingActivityNoti.automation"))
        assertEquals(context.packageName, extras.getString("android.ongoingActivityNoti.automationPackage"))
        assertFalse(extras.containsKey("android.ongoingActivityNoti.style"))
    }
    @Test fun `Samsung hint respects permission and the user's compatibility switch`() {
        assertFalse(NowBarSupport.notificationExtras(context.packageName, "samsung", 37, false, true).containsKey("android.ongoingActivityNoti.automation"))
        assertFalse(NowBarSupport.notificationExtras(context.packageName, "samsung", 37, true, false).containsKey("android.ongoingActivityNoti.automation"))
        assertFalse(NowBarSupport.notificationExtras(context.packageName, "google", 37, true, true).containsKey("android.ongoingActivityNoti.automation"))
    }
    @Test fun `Samsung own title provides journey text on Android 17 only`() {
        val extras = NowBarSupport.notificationExtras(context.packageName, "samsung", 37, true, true,
            true, "006 → Rheydt Hbf", "Nächster Halt: Marienplatz", "006 · 3 Min", 30)
        assertEquals(1, extras.getInt("android.ongoingActivityNoti.style"))
        assertEquals("Mitfahrt · 006 → Rheydt Hbf", extras.getString("android.ongoingActivityNoti.primaryInfo"))
        assertEquals("Mitfahrt · 006 → Rheydt Hbf", extras.getString("android.ongoingActivityNoti.nowbarPrimaryInfo"))
        assertEquals("Nächster Halt: Marienplatz", extras.getString("android.ongoingActivityNoti.secondaryInfo"))
        assertEquals("006 · 3 Min", extras.getString("android.ongoingActivityNoti.chipExpandedText"))
        assertEquals(30, extras.getInt("android.ongoingActivityNoti.progress"))
        assertEquals(context.packageName, extras.getString("android.ongoingActivityNoti.automationPackage"))
        // Never switch the working Android-16 / One-UI-8.5 notification into the card lane.
        assertFalse(NowBarSupport.notificationExtras(context.packageName, "samsung", 36, true, true, true)
            .containsKey("android.ongoingActivityNoti.style"))
    }
    @Test fun `own title respects permission vendor and both switches`() {
        listOf(
            NowBarSupport.notificationExtras(context.packageName, "samsung", 37, false, true, true),
            NowBarSupport.notificationExtras(context.packageName, "samsung", 37, true, false, true),
            NowBarSupport.notificationExtras(context.packageName, "samsung", 37, true, true, false),
            NowBarSupport.notificationExtras(context.packageName, "google", 37, true, true, true)
        ).forEach { assertFalse(it.containsKey("android.ongoingActivityNoti.style")) }
    }
    @Test fun `live update settings use the actual Android action`() {
        assertEquals(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS, NowBarSupport.PROMOTION_SETTINGS)
    }
    @Test fun `ride channel is suitable for promoted notifications`() {
        RideNotifications(context)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(RideNotifications.CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }
    @Test fun `waiting timetable keeps promotion but has no synthetic countdown`() {
        val r = DemoRide.create(now).copy(demo = false, boarded = false)
        val notification = RideNotifications(context).build(TrackingState(r, running = true), now)
        assertTrue(notification.hasPromotableCharacteristics())
        assertTrue(notification.extras.getBoolean("android.requestPromotedOngoing"))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text.contains("Keine Live-Zeit"))
        assertTrue(text.contains("Fahrplan"))
        assertFalse(text.contains("Bus wird erwartet"))
    }

    @Test fun `unreliable forecast is removed from waiting notification countdown`() {
        val base = DemoRide.create(now)
        val r = base.copy(demo = false, boarded = false, departure = base.departure.copy(
            estimated = now.plusSeconds(180), observedAt = now))
        val cases = listOf(TrackingState(r, running = false),
            TrackingState(r, running = true, lastRefreshFailed = true),
            TrackingState(r.copy(fetchedAt = now.minusSeconds(121)), running = true),
            TrackingState(r.copy(departure = r.departure.copy(observedAt = now.minusSeconds(121))), running = true),
            TrackingState(r.copy(departure = r.departure.copy(observedAt = now.plusSeconds(31))), running = true))
        cases.forEach { state ->
            val notification = RideNotifications(context).build(state, now)
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            assertTrue(text.contains("Keine Live-Zeit"))
            assertFalse(text.contains("3:00"))
        }
    }

    @Test fun `cancelled boarding never gets a waiting chronometer`() {
        val base = DemoRide.create(now)
        val r = base.copy(demo = false, boarded = false, stops = base.stops.mapIndexed { i, stop ->
            if (i == 0) stop.copy(estimatedArrival = now.plusSeconds(180), cancelled = true) else stop })
        val notification = RideNotifications(context).build(TrackingState(r, running = true), now)
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Bus fällt aus"))
        assertFalse(notification.actions.any { it.title == "Bin im Bus" })
    }

    @Test fun alertDelayUsesTheMatchingEventAndRejectsAnUnpairedArrival() {
        val dep = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip",
            now.plusSeconds(300), null, "")
        val stop = RideStop("a", "Westplatz", null, now, dep.planned, estimatedDeparture = dep.planned.plusSeconds(60))
        val ride = Ride(dep, listOf(stop), 0, now, boarded = false)
        assertEquals(1, ride.alertDelayMinutes(now))
        assertEquals(1, ride.copy(boarded = true).alertDelayMinutes(now))
        assertNull(ride.alertDelayMinutes(now.plusSeconds(121)))
        assertNull(ride.copy(stops = listOf(stop.copy(arrival = null, estimatedArrival = now.plusSeconds(120)))).alertDelayMinutes(now))
        assertNull(ride.copy(stops = listOf(stop.copy(cancelled = true))).alertDelayMinutes(now))
    }

    @Test fun disablingVrrClearsOnlySourceHintsAndRejectsLateAlerts() {
        val settings = AppSettingsStore(context)
        try {
            settings.set(TransitSources.SETTING_VRR_ENABLED, "true")
            val notifications = RideNotifications(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            fun titles() = manager.activeNotifications.filter { it.notification.channelId == RideNotifications.HINT_CHANNEL }
                .map { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }.toSet()
            notifications.hint("1", "Transfer", "F10")
            notifications.hint("2", "GPS", "Exit", requiresVrr = false)
            assertEquals(setOf("Transfer", "GPS"), titles())
            settings.set(TransitSources.SETTING_VRR_ENABLED, "false")
            RideNotifications.clearVrrHints(context)
            notifications.hint("3", "Delayed", "F11")
            assertEquals(setOf("GPS"), titles())
        } finally { settings.close() }
    }

    @Test fun englishBoardingUsesTheDepartureAndNeverRepeatsAnOldDelay() {
        val settings = AppSettingsStore(context)
        try {
            settings.set("app_language", "en")
            settings.set("notification_map", "false")
            val notifications = RideNotifications(context)
            val dep = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip",
                now.plusSeconds(240), now.plusSeconds(360), "Bstg.7", observedAt = now, platformCount = 4)
            val stop = RideStop("a", "Westplatz", null, now.plusSeconds(180), dep.planned)
            val ride = Ride(dep, listOf(stop, RideStop("b", "Nordplatz", null, now.plusSeconds(600), null)), 0, now, boarded = false)
            val state = TrackingState(ride, running = true)
            val live = notifications.build(state, now)
            assertTrue(live.extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith("Platform 7"))
            assertTrue(live.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Departs in 6:00"))
            assertTrue(live.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("+2 min at boarding"))
            val stale = notifications.build(state.copy(ride = ride.copy(departure = dep.copy(observedAt = now.minusSeconds(121)))), now)
            assertEquals("No live time · Schedule 09:04", stale.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(stale.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            val cancelled = notifications.build(state.copy(ride = ride.copy(stops = listOf(stop.copy(cancelled = true), ride.terminal))), now)
            assertEquals("Bus cancelled", cancelled.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(cancelled.actions.any { it.title == "On board" })
            settings.set("app_language", "de")
            assertTrue(notifications.build(state, now).extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith("Steig 7"))
        } finally { settings.close() }
    }

    @Test fun staleTransferButtonsCannotRestartTrackingOrReplaceAnotherRide() {
        val handoff = TransferHandoff("F11", "Nordplatz", "Westplatz", "", now.plusSeconds(600), now.plusSeconds(300))
        val state = TrackingState(running = true, transferHandoff = handoff)
        assertTrue(state.acceptsHandoff(handoff.actionId, now, true))
        assertFalse(state.acceptsHandoff(handoff.actionId, handoff.expiresAt, true))
        assertFalse(state.acceptsHandoff(handoff.actionId, now, false))
        assertFalse(state.acceptsHandoff(null, now, true))
        assertFalse(state.copy(running = false).acceptsHandoff(handoff.actionId, now, true))
        assertFalse(state.copy(ride = DemoRide.create(now)).acceptsHandoff(handoff.actionId, now, true))
        val other = state.copy(transferHandoff = handoff.copy(expiresAt = handoff.expiresAt.plusSeconds(1)))
        assertFalse(other.acceptsHandoff(handoff.actionId, now, true))
        val notifications = RideNotifications(context)
        val first = notifications.build(state, now).actions.first().actionIntent
        val second = notifications.build(other, now).actions.first().actionIntent
        assertNotEquals(first, second)
        assertEquals(handoff.actionId, org.robolectric.Shadows.shadowOf(first).savedIntent.getStringExtra(RideService.EXTRA_HANDOFF))
    }

    @Test fun transferForecastExpiresDuringHandoffAndOptOutHidesEverything() {
        val settings = AppSettingsStore(context)
        try {
            settings.set("app_language", "en")
            settings.set(TransitSources.SETTING_VRR_ENABLED, "true")
            val handoff = TransferHandoff("F11", "Nordplatz", "Westplatz", "Gleis 7", now.plusSeconds(240),
                now.plusSeconds(300), now.plusSeconds(360), now, "Gleis 2")
            val state = TrackingState(running = true, transferHandoff = handoff, message = "F11 Westplatz")
            val notifications = RideNotifications(context)
            val fresh = notifications.build(state, now.plusSeconds(120))
            assertEquals("from Westplatz · 09:06 live · Track 7", fresh.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals("Continue on F11", fresh.actions.first().title)
            val old = notifications.build(state, now.plusSeconds(121))
            assertEquals("from Westplatz · 09:04 scheduled · Track 2", old.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertNull(handoff.currentAt(now.plusSeconds(300)))
            settings.set(TransitSources.SETTING_VRR_ENABLED, "false")
            val off = notifications.build(state, now)
            for (key in listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)) {
                val value = off.extras.getCharSequence(key).toString()
                assertFalse(value.contains("F11") || value.contains("Westplatz") || value.contains("Track 7"))
            }
            assertEquals(listOf("End"), off.actions.map { it.title.toString() })
        } finally { settings.close() }
    }

    @Test fun transferNotificationDistinguishesForecastFromTimetable() {
        val en = AppLocale.resources(context, "en")
        val at = TripFixtures.T0
        val journey = TripParser.journeys(TripFixtures.root(TripFixtures.busAndTrain()), at).single()
        val comp = JourneyCompanions.start(journey, at)!!
        val dep = comp.nextLeg!!.asDeparture(at)!!
        val stop = RideStop(dep.stopId, dep.stopName, null, null, dep.planned)
        val plain = Ride(dep, listOf(stop), 0, at)
        val live = plain.copy(stops = listOf(stop.copy(estimatedDeparture = at.plusSeconds(1320))))
        assertTrue(en.connectionText(comp, null, plain, at, true)!!.contains("08:20 scheduled"))
        assertTrue(en.connectionText(comp, null, live, at, true)!!.contains("08:22 live"))
        assertTrue(en.connectionText(comp, null, live, at.plusSeconds(121), true)!!.contains("08:20 scheduled"))
        assertNull(en.connectionText(comp, null, live, at, false))
    }

    @Test fun `disabling Now Bar retains foreground notification without requesting promotion`() {
        val settings = AppSettingsStore(context)
        settings.set("nowbar_enabled", "false")
        val notification = RideNotifications(context).build(TrackingState(DemoRide.create(now), running = true), now)
        assertFalse(notification.extras.getBoolean("android.requestPromotedOngoing"))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(notification.contentIntent)
        settings.close()
    }

    @Test fun `private lockscreen hides the route and selected actions replace defaults`() {
        val settings = AppSettingsStore(context)
        settings.set("lockscreen_details", "false")
        settings.set("notification_actions", "map,stop")
        val ride = DemoRide.create(now).copy(demo = false, boarded = false)
        val notification = RideNotifications(context).build(TrackingState(ride, running = true), now)
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertNotNull(notification.publicVersion)
        assertEquals("Mitfahrt", notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(listOf("Karte", "Beenden"), notification.actions.map { it.title.toString() })
        settings.close()
    }

}

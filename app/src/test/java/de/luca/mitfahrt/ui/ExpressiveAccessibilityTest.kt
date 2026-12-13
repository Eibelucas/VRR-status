package de.luca.mitfahrt.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import de.luca.mitfahrt.PlannerForm
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import de.luca.mitfahrt.data.gtfs.LocalGtfsStore
import de.luca.mitfahrt.data.gtfs.GtfsFeedMetadata
import de.luca.mitfahrt.shared.transit.*
import de.luca.mitfahrt.widgets.WidgetPresenter
import de.luca.mitfahrt.widgets.WidgetSnapshot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "de-w360dp-h900dp-xhdpi")
class ExpressiveAccessibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val now = Instant.parse("2026-12-10T08:00:00Z")

    private fun capture(name: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val folder = File("build/reports/expressive").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test fun largeTypeAndLanguageSwitchKeepAreaAndAccessibleTimeAction() {
        val store = AppSettingsStore(compose.activity)
        try {
            assertTrue(store.set("font_scale", "150"))
            assertTrue(store.set("reduce_motion", "true"))
            assertTrue(store.set("high_contrast", "true"))
            assertTrue(store.set("app_language", "de"))
            assertTrue(store.set(TransitSources.SETTING_REGION_ID, BuiltInRegionProfiles.LOCAL_ONLY.id))
            assertTrue(store.set(TransitSources.SETTING_VRR_ENABLED, "false"))
            val departure = Departure("route", "F10", "Musterstadt Nordbahnhof", "origin", "West",
                "trip", now.plusSeconds(600), null, "7", bookingRequired = true, platformCount = 5)
            compose.setContent {
                MitfahrtTheme {
                    check(LocalDensity.current.fontScale >= 1.49f)
                    check(MaterialTheme.motionScheme === StillMotion)
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Header(stringResource(R.string.today), "", Icons.Outlined.Home)
                        WhereToCard(PlannerForm(), emptyList(), {}, {}, {}, {})
                        DepartureRow(departure, now, false, true) {}
                        AppCircularProgressIndicator()
                    }
                }
            }
            compose.onNodeWithText("Heute").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            compose.onNodeWithContentDescription("Wird geladen").assertExists()
            compose.onNodeWithText("Steig 7").assertIsDisplayed()
            capture("de-150")
            compose.runOnIdle { store.set("app_language", "en") }
            compose.waitForIdle()
            compose.onNodeWithText("Today").assertIsDisplayed()
            compose.onNodeWithText("Where to?").assertHasClickAction()
            compose.onNodeWithText("Platform 7").assertIsDisplayed()
            compose.onNodeWithText("On-demand").assertExists()
            val source = compose.onNodeWithContentDescription("Time source Schedule")
            source.assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText("From", useUnmergedTree = true)
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(1, layouts.single().lineCount)
            capture("en-150")
            assertEquals("From".length, layouts.single().getLineEnd(0, visibleEnd = true))
            assertFalse(layouts.single().hasVisualOverflow)
            source.performClick()
            compose.onNodeWithText("Where does this time come from?").assertIsDisplayed()
            compose.onNodeWithText("Scheduled time", useUnmergedTree = true).assertExists()
            compose.onNodeWithText("Close").performClick()
            assertFalse(store.current().vrrEnabled())
            assertEquals(BuiltInRegionProfiles.LOCAL_ONLY.id, store.current().regionProfile().id)
        } finally { store.close() }
    }

    @Config(qualifiers = "de-w320dp-h640dp-xhdpi")
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test fun narrowBoardHonoursSystemMotionAndKeepsEnglishTimeControlsReachable() {
        val store = AppSettingsStore(compose.activity)
        store.set("font_scale", "150")
        store.set("app_language", "en")
        store.set("reduce_motion", "false")
        store.close()
        val animator = android.animation.ValueAnimator::class.java
        val scale = animator.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        val before = android.animation.ValueAnimator.getDurationScale()
        try {
            scale.invoke(null, 0f)
            assertFalse(android.animation.ValueAnimator.areAnimatorsEnabled())
            val departure = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip",
                now.plusSeconds(180), now.plusSeconds(300), "", observedAt = now, platformCount = 4)
            compose.setContent {
                MitfahrtTheme {
                    check(MaterialTheme.motionScheme === StillMotion)
                    check(LocalDensity.current.fontScale >= 1.49f)
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        AppCircularProgressIndicator()
                        DepartureRow(departure, now, false, true) {}
                        DepartureRow(departure.copy(cancelled = true), now, false, true) {}
                    }
                }
            }
            compose.onRoot().assertWidthIsEqualTo(320.dp)
            compose.onNodeWithContentDescription("Loading").assertIsDisplayed()
            val board = compose.onNodeWithText("Platform not specified")
            board.assertIsDisplayed().assertHasClickAction()
            assertEquals("Join trip", board.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].label)
            compose.onNodeWithText("+2 min").assertIsDisplayed()
            compose.onNodeWithText("5 min").assertIsDisplayed()
            compose.onNode(hasText("Cancelled") and isNotEnabled()).performScrollTo().assertIsDisplayed()
            val source = compose.onNodeWithContentDescription("Time source Cancelled")
            source.assertIsEnabled().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            capture("compact-150")
            source.performClick()
            compose.onNodeWithText("Where does this time come from?").assertIsDisplayed()
            compose.onNodeWithText("Close").performClick()
        } finally {
            scale.invoke(null, before)
        }
    }

    @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun transferActionsFollowTheMatchedDepartureAndSourceSwitch() {
        val store = AppSettingsStore(compose.activity)
        try {
            store.set("font_scale", "150")
            store.set("app_language", "en")
            store.set(TransitSources.SETTING_VRR_ENABLED, "true")
            val start = TripStopTime("a", "Westplatz", plannedDeparture = now)
            val exit = TripStopTime("b", "Nordplatz", plannedArrival = now.plusSeconds(300))
            val origin = exit.copy(platform = "Gleis 2", plannedDeparture = now.plusSeconds(600))
            val end = TripStopTime("c", "Musterstadt Zentralbahnhof", plannedArrival = now.plusSeconds(1500))
            val first = TripLeg(LegKind.TRANSIT, start, exit, "route1", "F10", tripCode = "first")
            val second = TripLeg(LegKind.TRANSIT, origin, end, "route2", "F11", tripCode = "second")
            val companion = JourneyCompanions.start(TripJourney(listOf(first, second), 1, now), now)!!
            val stop = RideStop("b", origin.name, null, null, origin.plannedDeparture, cancelled = true)
            val cancelled = Ride(second.asDeparture(now)!!.copy(platform = "Gleis 9"), listOf(stop), 0, now)
            val current = androidx.compose.runtime.mutableStateOf(cancelled)
            var continued = 0
            compose.setContent {
                MitfahrtTheme {
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        CompanionCard(companion, CompanionPhase.TRANSFER, null, current.value, now,
                            false, { continued++ }, {}, {}, {})
                    }
                }
            }
            compose.onNodeWithText("VRR reports the connection is cancelled.").assertIsDisplayed()
            compose.onNodeWithText("Track 9", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Track next leg").assertIsNotEnabled()
            compose.onNodeWithText("Find alternatives").assertHasClickAction()
            capture("transfer-150")
            compose.runOnIdle { current.value = cancelled.copy(fetchedAt = now.minusSeconds(121)) }
            compose.onNodeWithText("Find alternatives").assertDoesNotExist()
            compose.onNodeWithText("scheduled · Track 2", substring = true).assertExists()
            compose.onNodeWithText("Track next leg").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(1, continued)
            compose.runOnIdle { store.set(TransitSources.SETTING_VRR_ENABLED, "false") }
            compose.onNodeWithText("Track next leg").assertDoesNotExist()
            compose.onNodeWithText("Track 2", substring = true).assertDoesNotExist()
            compose.runOnIdle { store.set(TransitSources.SETTING_VRR_ENABLED, "true") }
            compose.onNodeWithText("Track next leg").assertIsEnabled()
        } finally { store.close() }
    }

    @Test fun selectedPlatformShowsAllLinesAtLargeType() {
        val store = AppSettingsStore(compose.activity)
        store.set("font_scale", "150")
        store.set("app_language", "de")
        store.close()
        val platform = PlatformInfo("p", "17", PlatformKind.BUS, null,
            (10..15).map { "F$it" }, listOf("Musterstadt Nordbahnhof", "Südplatz"), now.plusSeconds(120))
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Header("Steige", "Musterstadt Nordbahnhof", Icons.Outlined.Home)
                    PlatformRow(platform, true) {}
                    PlatformRow(platform.copy(id = "r", kind = PlatformKind.RAIL, name = "2",
                        lines = listOf("F20"), directions = listOf("Südplatz")), false) {}
                }
            }
        }
        compose.onNodeWithText("Steig 17").assertIsSelected().assertHasClickAction()
        compose.onNodeWithText("Gleis 2").assertIsNotSelected()
        platform.lines.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed() }
        capture("platforms-150")
    }

    @Config(sdk = [35])
    @Test fun importPreviewProtectsThePreviousTimetableAtLargeType() {
        val settings = AppSettingsStore(compose.activity)
        settings.set("font_scale", "150")
        settings.set("app_language", "en")
        settings.set(TransitSources.SETTING_VRR_ENABLED, "false")
        settings.close()
        val root = File(compose.activity.cacheDir, "preview-test")
        val store = LocalGtfsStore(root, clock = { now })
        fun zip(name: String) = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.ZipOutputStream(bytes).use { zip ->
                mapOf(
                    "agency.txt" to "agency_name,agency_timezone\nMusterstadt,Europe/Berlin",
                    "stops.txt" to "stop_id,stop_name\na,$name\nb,Südplatz",
                    "routes.txt" to "route_id,route_short_name\nr,F10",
                    "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nr,s,t,Südplatz",
                    "stop_times.txt" to "trip_id,departure_time,stop_id,stop_sequence\nt,09:10:00,a,1\nt,09:20:00,b,2",
                    "calendar_dates.txt" to "service_id,date,exception_type\ns,20261210,1"
                ).forEach { (entry, csv) ->
                    zip.putNextEntry(java.util.zip.ZipEntry(entry))
                    zip.write(csv.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray().inputStream()
        val previous = store.importZip(zip("Westplatz"), "old.zip")
        val preview = androidx.compose.runtime.mutableStateOf(store.prepareZip(zip("Nordplatz"), "local.zip"))
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    GtfsPreviewCard(preview.value, previous, now, false,
                        onConfirm = { store.activatePreview(preview.value) }, onCancel = { store.discardPreview() })
                }
            }
        }
        compose.onNodeWithText("Preview").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Nordplatz", substring = true).assertIsDisplayed()
        capture("gtfs-api35-150")
        compose.onNodeWithText("Cancel").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(previous, LocalGtfsStore(root, clock = { now }).currentMetadata())
        compose.runOnIdle { preview.value = store.prepareZip(zip("Nordplatz"), "local.zip") }
        compose.onNodeWithText("Replace timetable").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("Nordplatz", LocalGtfsStore(root, clock = { now }).nextDepartures("a").single().stopName)
    }

    @Test fun iconSettingsHaveSelectablePreviewsAndLanguageChoice() {
        val settings = AppSettingsStore(compose.activity)
        settings.set("font_scale", "150")
        settings.set("app_language", "en")
        settings.close()
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    AppIconPickerRow()
                    AppLanguageCard()
                }
            }
        }
        compose.onNodeWithText("Default").assertIsSelected()
        compose.onNodeWithText("Dark").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Default").assertIsNotSelected()
        compose.onNodeWithText("Dark").assertIsSelected()
        compose.onNodeWithText("English").assertIsSelected()
        capture("settings-150")
    }

    @Test fun activeRideExposesScheduledTimeDetailsAtLargeType() {
        val settings = AppSettingsStore(compose.activity)
        settings.set("font_scale", "150")
        settings.set("app_language", "en")
        settings.set("reduce_motion", "true")
        settings.close()
        val departure = Departure("offline:F10", "F10", "Nordplatz", "a", "Westplatz", "trip", now, null, "")
        val ride = Ride(departure, listOf(RideStop("a", "Westplatz", null, now, now),
            RideStop("b", "Nordplatz", null, now.plusSeconds(600), null)), 0, now, boarded = true)
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    RideHero(ride, now, liveAllowed = false)
                }
            }
        }
        compose.onNodeWithText("to Nordplatz").assertIsDisplayed()
        val source = compose.onNodeWithText("Schedule")
        source.assertHasClickAction().assertHeightIsAtLeast(48.dp)
        capture("ride-150")
        source.performClick()
        compose.onNodeWithText("Where does this time come from?").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
    }

    @Test fun simulatedRideUsesTranslatedRolesWithoutAnOperatorLineOrPlatform() {
        val en = simulatedRide(AppLocale.resources(compose.activity, "en"), now)
        val de = simulatedRide(AppLocale.resources(compose.activity, "de"), now)
        assertTrue(en.demo && de.demo)
        assertFalse(en.departure.newOperated)
        assertEquals("Demo", en.departure.line)
        assertTrue(en.departure.platform.isEmpty())
        assertEquals("Boarding", en.departure.stopName)
        assertEquals("Einstieg", de.departure.stopName)
        assertEquals("Stop 1 of 5", en.stops[1].name)
        assertEquals(de.stops.map { it.planned }, en.stops.map { it.planned })
        assertEquals("Destination", en.terminal.name)
        assertTrue(en.stops.all { it.point == null })
    }

    @Test fun widgetAndSystemReset() {
        val context = compose.activity
        val english = AppLocale.resources(context, "en")
        assertEquals("Tap to configure", WidgetPresenter.present(null, WidgetSnapshot(), now, resources = english).message)
        AppLocale.apply(context, "en")
        val manager = context.getSystemService(android.app.LocaleManager::class.java)
        assertEquals("en", manager.applicationLocales.toLanguageTags())
        AppLocale.apply(context, "system")
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Config(sdk = [35], qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun integrationControlsMaskSavedEndpointsAndRetainOnlySelectedEvents() {
        val store = AppSettingsStore(compose.activity)
        try {
            val url = "https://home.invalid/private"
            store.set("font_scale", "150")
            store.set("app_language", "en")
            store.set("reduce_motion", "true")
            store.set(TransitSources.SETTING_VRR_ENABLED, "false")
            store.set("ha_webhook_url", url)
            store.set("ha_webhook_events", "ride_started")
            compose.setContent {
                MitfahrtTheme {
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HomeAssistantCard()
                        PrivacyAnalyticsCard()
                    }
                }
            }
            compose.onNodeWithText("Home Assistant").assertHasClickAction().assertIsOff().assertHeightIsAtLeast(48.dp)
            val field = compose.onAllNodes(hasSetTextAction())[0]
            val password = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)
            field.assert(password)
            compose.onNodeWithText("Trip started").assertIsOn()
            compose.onNodeWithText("Approaching exit stop").assertIsOff().assertHeightIsAtLeast(48.dp)
                .performScrollTo().performClick()
            compose.onNodeWithText("Trip ended").assertIsOff()
            assertEquals("ride_started,exit_approaching", store.current().string("ha_webhook_events"))
            capture("en-integrations-api35-150")
            compose.onNodeWithContentDescription("Show address").performScrollTo().performClick()
            field.assertTextContains(url)
            compose.onNodeWithContentDescription("Hide address").performClick()
            field.assert(password).performTextReplacement("https://user@home.invalid/")
            compose.onNodeWithText("Save webhook URL").assertIsNotEnabled()
            assertEquals(url, store.current().string("ha_webhook_url"))
            field.performTextClearance()
            compose.onNodeWithText("Remove address").performScrollTo().performClick()
            assertEquals("", store.current().string("ha_webhook_url"))
            compose.onNodeWithText("Home Assistant").performScrollTo().performClick()
            compose.onNodeWithText("Save a webhook URL first.").assertExists()
            compose.onNodeWithText("Optional usage statistics").performScrollTo().assertIsOff().performClick()
            assertTrue(store.current().bool("analytics_opt_in"))
            compose.onNodeWithText("Clear and turn off").performScrollTo().performClick()
            assertFalse(store.current().bool("analytics_opt_in"))
            assertFalse(store.current().vrrEnabled())
        } finally { store.close() }
    }

    @Test fun advancedSettingsHideBothUrlsAndInvalidProfilesNeverBecomeActive() {
        val store = AppSettingsStore(compose.activity)
        try {
            store.set("app_language", "en")
            val url = "https://home.invalid/private"
            store.set("analytics_endpoint", url)
            store.set("ha_webhook_url", url)
            store.set(TransitSources.SETTING_REGION_ID, BuiltInRegionProfiles.LOCAL_ONLY.id)
            val settings = store.current()
            compose.setContent {
                MitfahrtTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        for (key in listOf("analytics_endpoint", "ha_webhook_url")) {
                            androidx.compose.material3.Text(settingSummary(SettingsCatalog.byKey.getValue(key), settings))
                        }
                        CustomSourcesCard()
                    }
                }
            }
            compose.onAllNodesWithText("Address saved").assertCountEquals(2)
            compose.onNodeWithText(url, substring = true).assertDoesNotExist()
            compose.onNode(hasSetTextAction()).performTextInput("invalid profile")
            compose.onNodeWithText("Review preview").performScrollTo().performClick()
            compose.onNodeWithText("Invalid profile.", substring = true).assertExists()
            compose.onNodeWithText("No custom sources installed.").assertExists()
            assertEquals(BuiltInRegionProfiles.LOCAL_ONLY.id, store.current().regionProfile().id)
        } finally { store.close() }
    }

    @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun appearanceKeepsSwatchesAndDefaultSpacingReachableAtLargeType() {
        val store = AppSettingsStore(compose.activity)
        try {
            store.set("font_scale", "150")
            store.set("app_language", "en")
            store.set("density", "compact")
            store.set("theme", "light")
            compose.setContent {
                MitfahrtTheme {
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        AppearanceCard()
                    }
                }
            }
            compose.onNodeWithText("Appearance").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            compose.onNodeWithText("Compact").assertIsSelected()
            compose.onNodeWithText("Roomy").performScrollTo().performClick()
            assertEquals("comfortable", store.current().string("density"))
            compose.onNodeWithText("Standard").performScrollTo().performClick().assertIsSelected()
            assertEquals("normal", store.current().string("density"))
            listOf("NEW berry", "Fir green", "Cobalt", "Plum", "Amber", "Graphite").forEach { label ->
                compose.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            }
            compose.onNodeWithContentDescription("Graphite").performClick().assertIsSelected()
            assertEquals("#333333", store.current().string("accent_hex"))
            compose.onNodeWithContentDescription("Text size").performScrollTo().assertExists()
            capture("appearance-150")
            compose.onNodeWithText("High contrast").performScrollTo().performClick().assertIsOn()
            compose.onNodeWithText("Reduce motion").performScrollTo().performClick().assertIsOn()
            assertTrue(store.current().bool("high_contrast"))
            assertTrue(store.current().bool("reduce_motion"))
        } finally { store.close() }
    }

    @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun activeRideExplainsExpiredPredictionsAndPhoneEstimatesInEnglish() {
        val store = AppSettingsStore(compose.activity)
        store.set("font_scale", "150")
        store.set("app_language", "en")
        store.set("reduce_motion", "true")
        store.close()
        val departure = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip", now.plusSeconds(120),
            now.plusSeconds(240), "", observedAt = now)
        val ride = Ride(departure, listOf(RideStop("a", "Westplatz", null, null, departure.planned),
            RideStop("b", "Nordplatz", null, now.plusSeconds(600), null)), 0, now, boarded = false)
        val elapsed = androidx.compose.runtime.mutableLongStateOf(120L)
        val gps = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    val at = now.plusSeconds(elapsed.longValue)
                    RideHero(ride.copy(boarded = gps.value), at, liveAllowed = true,
                        estimate = if (gps.value) TravelEstimate(300, null, "gps", at.minusSeconds(8)) else null)
                }
            }
        }
        compose.onNodeWithText("2 min").assertIsDisplayed()
        compose.onNodeWithText("+2 min at boarding").assertIsDisplayed()
        compose.runOnIdle { elapsed.longValue = 121 }
        compose.onNodeWithText("+2 min at boarding").assertDoesNotExist()
        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Outdated forecast", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { gps.value = true }
        compose.onNodeWithText("Estimated").performClick()
        compose.onNodeWithText("Estimated from phone GPS", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Phone GPS", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Close").performClick()
    }

    @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun activeTripBarAndBoardingCorrectionsStayAccessibleAtLargeType() {
        val store = AppSettingsStore(compose.activity)
        store.set("font_scale", "150")
        store.set("app_language", "en")
        store.set("reduce_motion", "true")
        store.close()
        val departure = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip", now.plusSeconds(60),
            now.plusSeconds(180), "", observedAt = now)
        val trip = Ride(departure, listOf(RideStop("a", "Westplatz", null, null, departure.planned),
            RideStop("b", "Nordplatz", null, now.plusSeconds(600), null)), 0, now, boarded = false)
        val aboard = androidx.compose.runtime.mutableStateOf(false)
        val off = androidx.compose.runtime.mutableStateOf(false)
        var opened = false
        var ended = false
        compose.setContent {
            MitfahrtTheme {
                val ride = trip.copy(boarded = aboard.value).forVrrSetting(!off.value)
                val state = TrackingState(ride, running = true)
                val policy = if (off.value) SourcePolicy(disabledSources = setOf(TransitSources.VRR_EFA_ID)) else SourcePolicy()
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActiveRideBar(ride, state, now, null, policy) { opened = true }
                    BoardingControls(ride, BoardingState(phase = BoardingPhase.ENDED), true,
                        { aboard.value = true }, {}, { aboard.value = false }, { ended = true })
                    TimelineStop(ride.terminal, ride, !off.value, true, false, true, false)
                    androidx.compose.material3.Text(sourceText(ride, now, state, policy))
                }
            }
        }
        compose.onNodeWithContentDescription("Open active trip · Line F10 · Nordplatz · Departs in 3 min")
            .assertHeightIsAtLeast(48.dp).performClick()
        assertTrue(opened)
        compose.onNodeWithText("On board").performClick()
        compose.onNodeWithText("Did you get off?").assertIsDisplayed()
        compose.onNodeWithText("Still on board").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(275.dp)
        compose.onNodeWithText("End trip").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(275.dp)
        compose.onNodeWithText("About 12 min").assertIsDisplayed()
        compose.onNodeWithText("to Nordplatz", substring = true).assertDoesNotExist()
        capture("boarding-150")
        compose.onNodeWithText("Still on board").performClick()
        compose.onNodeWithText("On board").performClick()
        compose.runOnIdle { off.value = true }
        compose.onNodeWithText(clockTime(trip.terminal.planned)).assertDoesNotExist()
        compose.onNodeWithText("VRR off · No VRR data").assertExists()
        compose.onNodeWithText("End trip").performClick()
        assertTrue(ended)
    }

    @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun nearbyControlsUseCurrentPermissionsEvenWithPreviouslyLoadedRows() {
        val store = AppSettingsStore(compose.activity)
        store.set("font_scale", "150")
        store.set("app_language", "en")
        store.set("reduce_motion", "true")
        store.close()
        val stop = Stop("a", "Westplatz", distance = 90)
        val trip = Departure("route", "F10", "Nordplatz", stop.id, stop.name, "trip", now.plusSeconds(180), null, "")
        val home = HomeState(status = NearbyStatus.READY, stops = listOf(stop), departures = listOf(trip),
            updatedAt = now, approximate = true)
        val prefs = androidx.compose.runtime.mutableStateOf(AppSettings())
        var favourite = false
        var opened = false
        compose.setContent {
            MitfahrtTheme {
                Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    NearbyOverview(home, now, prefs.value, SavedStopsState(), null, false,
                        {}, {}, { _, _ -> }, { opened = true }, { favourite = true }, {})
                }
            }
        }
        compose.onNodeWithText("Nearby stops").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Radius: 500 m").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("on foot", substring = true).assertExists()
        capture("nearby-150")
        compose.onNodeWithContentDescription("Save Westplatz as a favourite").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Westplatz").performClick()
        assertTrue(opened && favourite)
        compose.runOnIdle { prefs.value = AppSettings(mapOf("location_mode" to "off")) }
        compose.onNodeWithText("Location is disabled in Mitfahrt").assertExists()
        compose.onNodeWithText("Westplatz").assertDoesNotExist()
        compose.runOnIdle { prefs.value = AppSettings(mapOf(TransitSources.SETTING_VRR_ENABLED to "false")) }
        compose.onNodeWithText("Nearby stops").assertDoesNotExist()
        compose.onNodeWithText("NEW departures from VRR", substring = true).assertDoesNotExist()
    }

    @Config(sdk = [35], qualifiers = "de-w320dp-h760dp-xhdpi")
    @Test fun localSearchSeparatesFutureCurrentAndExpiredFeedsAcrossLanguages() {
        val store = AppSettingsStore(compose.activity)
        try {
            store.set("font_scale", "150")
            store.set("app_language", "en")
            store.set(TransitSources.SETTING_REGION_ID, BuiltInRegionProfiles.LOCAL_ONLY.id)
            store.set(TransitSources.SETTING_VRR_ENABLED, "false")
            val date = java.time.LocalDate.of(2026, 12, 10)
            val feed = GtfsFeedMetadata("id", "sample.zip", "Musterstadt", "", "", "Europe/Berlin",
                date, date, "", now, 1, 1, 1, 1)
            var managed = false
            val clock = androidx.compose.runtime.mutableStateOf(now.minusSeconds(86400))
            compose.setContent {
                MitfahrtTheme {
                    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        androidx.compose.material3.Text(LocalAppSettings.current.regionProfile().uiName())
                        LocalTimetableSummary(feed, clock.value) { managed = true }
                    }
                }
            }
            compose.onNodeWithText("Local timetable only").assertExists()
            compose.onNodeWithText("Local GTFS · Musterstadt").assertIsDisplayed()
            compose.onNodeWithText("Departures start on 10.12.2026.").assertIsDisplayed()
            compose.runOnIdle { clock.value = now }
            compose.onNodeWithText("1 stop ·", substring = true).assertExists()
            compose.onNodeWithText("Manage GTFS timetable").assertHeightIsAtLeast(48.dp).performClick()
            assertTrue(managed)
            compose.runOnIdle { clock.value = feed.validUntilInstant.plusSeconds(1) }
            compose.onNodeWithText("Expired on 10.12.2026.", substring = true).assertExists()
            compose.runOnIdle { store.set("app_language", "de") }
            compose.onNodeWithText("Nur lokaler Fahrplan").assertExists()
            compose.onNodeWithText("Abgelaufen", substring = true).assertExists()
            assertFalse(store.current().vrrEnabled())
            assertEquals(BuiltInRegionProfiles.LOCAL_ONLY.id, store.current().regionProfile().id)
        } finally { store.close() }
    }
}

package de.luca.mitfahrt.wear

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.wear.compose.foundation.LocalReduceMotion
import androidx.wear.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import de.luca.mitfahrt.shared.*
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "de-w225dp-h225dp-round-watch-xhdpi")
class WatchScreenAccessibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val now = Instant.parse("2026-12-10T08:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val settings = mapOf("app_language" to "de", "journey_key" to "journey",
        "watch_detail" to "large", "hub_platform" to "Steig 7",
        TransitSources.SETTING_VRR_ENABLED to "true")
    private val ride = WatchRide(now, true, true, now, "F10", "Nord", "West",
        boardingAt = now.plusSeconds(375), plannedBoardingAt = now.plusSeconds(300),
        liveObservedAt = now.minusSeconds(12), sourceId = TransitSources.VRR_EFA_ID, source = "VRR live",
        timeState = "LIVE", dataAgeSeconds = 12)

    private fun capture(file: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val folder = File("build/reports/expressive").apply { mkdirs() }
            File(folder, file + ".png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    private fun show(store: WatchStore, scale: Float) {
        compose.setContent {
            check(LocalConfiguration.current.isScreenRound)
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                WatchScreen(store, onRefresh = {}, clock = clock)
            }
        }
        compose.waitForIdle()
    }

    private fun reveal(text: String): SemanticsNodeInteraction {
        repeat(10) {
            val node = compose.onNodeWithText(text, substring = true)
            if (node.isDisplayed()) return node
            compose.onRoot().performTouchInput {
                swipe(start = Offset(center.x, height * .71f), end = Offset(center.x, height * .36f), durationMillis = 450)
            }
            compose.waitForIdle()
        }
        return compose.onNodeWithText(text, substring = true).assertIsDisplayed()
    }

    @Test fun liveTimeAndSourceAreReachableInBothLanguagesOnARoundWatch() {
        val store = WatchStore(compose.activity)
        store.receiveLibrary(WatchCompanion.encode(WatchLibrary(now, settings = settings, ride = ride)))
        show(store, 1.5f)
        capture("wear-de-150")
        compose.onNodeWithText("Steig 7", substring = true).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("6:15").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zeit 6:15", substring = true).assertExists()
        compose.runOnIdle { store.receiveLibrary(WatchCompanion.encode(WatchLibrary(now.plusMillis(1),
            settings = settings + ("app_language" to "en"), ride = ride))) }
        capture("wear-en-150")
        compose.onNodeWithText("Platform 7", substring = true).assertIsDisplayed()
        compose.onNodeWithText("until departure").assertIsDisplayed()
        compose.onNodeWithText("bis zur Abfahrt").assertDoesNotExist()
        compose.onNodeWithContentDescription("Time 6:15", substring = true).assertExists()
        val button = reveal("Where does this time come from?")
        button.assertHasClickAction().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Time details hidden"))
            .performClick()
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Time details shown"))
        reveal("Schedule · 09:05")
        reveal("Displayed · 09:06")
        capture("wear-en-source-150")
        assertTrue(DirectVrr.isAllowed(store.library.value.settings))
    }

    @Config(sdk = [36], qualifiers = "en-w192dp-h192dp-round-watch-xhdpi")
    @Test fun disablingTheSourceClearsLiveContentImmediatelyOnSmallWatches() {
        val store = WatchStore(compose.activity)
        store.receiveLibrary(WatchCompanion.encode(WatchLibrary(now, settings = settings, ride = ride)))
        show(store, 1f)
        compose.onNodeWithText("6:15").assertIsDisplayed()
        capture("wear-de-small")
        compose.runOnIdle { store.receiveLibrary(WatchCompanion.encode(WatchLibrary(now.plusMillis(1),
            settings = settings + (TransitSources.SETTING_VRR_ENABLED to "false"), ride = ride))) }
        compose.waitForIdle()
        compose.onNodeWithText("6:15").assertDoesNotExist()
        compose.onNodeWithText("Steig 7", substring = true).assertDoesNotExist()
        assertFalse(DirectVrr.isAllowed(store.library.value.settings))
        compose.onNodeWithText("VRR ist deaktiviert").assertIsDisplayed()
        compose.onNodeWithText("Daten veraltet").assertDoesNotExist()
        capture("wear-de-off")
    }

    @Test fun eitherPhonePreferenceOrWatchAccessibilityCanStopMotion() {
        val system = mutableStateOf(false)
        val phone = mutableStateOf(true)
        var reduced = false
        var still = false
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides system.value) {
                WatchTheme(phone.value) {
                    reduced = LocalReduceMotion.current
                    still = MaterialTheme.motionScheme === WatchStillMotion
                }
            }
        }
        compose.runOnIdle {
            assertTrue(reduced && still)
            system.value = true
            phone.value = false
        }
        compose.runOnIdle {
            assertTrue(reduced && still)
            system.value = false
        }
        compose.runOnIdle {
            assertEquals(!android.animation.ValueAnimator.areAnimatorsEnabled(), reduced)
            assertEquals(reduced, still)
        }
    }

    @Test fun primaryAndSecondaryTextMeetNormalTextContrast() {
        for ((foreground, background) in listOf(
            Color.White to WatchBerry, Ink to Lime, Soft to Panel, Color.White to Panel,
            Lime to Color.Black, Amber to Color.Black, Amber to Panel, Soft to Color.Black
        )) assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(foreground.toArgb(), background.toArgb()) >= 4.5)
    }
}

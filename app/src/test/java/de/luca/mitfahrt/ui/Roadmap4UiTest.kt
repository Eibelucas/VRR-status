package de.luca.mitfahrt.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.luca.mitfahrt.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "de", sdk = [36], application = Application::class)
class Roadmap4UiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `first time setup location step continues instead of finishing`() {
        var finished = 0
        compose.setContent {
            MitfahrtTheme {
                FirstTimeSetup(locationAllowed = true, notificationsAllowed = true, {}, {}, { finished++ })
            }
        }
        compose.onNodeWithText("Weiter").performClick()
        // Step 1 with location already allowed: secondary action continues to step 2.
        compose.onNodeWithText("Weiter ohne Änderung").assertIsDisplayed().performClick()
        assertEquals(0, finished)
        compose.onNodeWithText("App öffnen").assertIsDisplayed().performClick()
        assertEquals(1, finished)
    }

    @Test fun `provenance dialog shows phone arrival and basis`() {
        val planned = Instant.parse("2026-11-10T06:00:00Z")
        val info = TimeProvenance(
            planned = planned, displayed = planned.plusSeconds(180),
            basis = "Betreiberprognose (Live)", sourceName = "NEW", sourceId = "test:1",
            observedAt = planned.plusSeconds(30), phoneArrivedAt = planned.plusSeconds(45)
        )
        compose.setContent { MitfahrtTheme { TimeProvenanceDialog(info, planned.plusSeconds(60)) {} } }
        compose.onNodeWithText("Woher kommt diese Zeit?").assertIsDisplayed()
        compose.onNodeWithText("Betreiberprognose (Live)").assertIsDisplayed()
        compose.onNodeWithText("Vom Handy: 07:00 Uhr").assertExists()
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("Live", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun `template editor accepts uppercase placeholders`() {
        val settings = AppSettings(mapOf("templates_enabled" to "true", "tpl_nowbar_title_wait" to "{LINIE}"))
        compose.setContent { MitfahrtTheme { TemplateEditorScreen(settings, { _, _ -> }) {} } }
        compose.onNodeWithText("Unbekannt: {LINIE}").assertDoesNotExist()
        compose.onNodeWithText("Vorschau: ‹Linie›", substring = true).assertIsDisplayed()
    }
}

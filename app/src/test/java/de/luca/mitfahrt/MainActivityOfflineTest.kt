package de.luca.mitfahrt

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import de.luca.mitfahrt.data.AppIconManager
import de.luca.mitfahrt.data.Stop
import de.luca.mitfahrt.data.gtfs.LocalGtfsStore
import de.luca.mitfahrt.data.gtfs.sampleTimetable
import de.luca.mitfahrt.data.regionProfile
import de.luca.mitfahrt.data.vrrEnabled
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.TransitSources
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Exercise the real activity, application stores and navigation together without external services. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = MitfahrtApplication::class, qualifiers = "de-w360dp-h800dp-xhdpi")
class MainActivityOfflineTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun offlineLaunchNavigationAndRecreationPreserveIconSourceAndFavourite() {
        val app = RuntimeEnvironment.getApplication() as MitfahrtApplication
        val store = app.settingsStore
        val local = BuiltInRegionProfiles.LOCAL_ONLY.id
        val favourite = Stop("local-a", "Westplatz")
        mapOf(
            "update_check" to "manual", "location_mode" to "off", "manual_only" to "true",
            "app_language" to "en", "font_scale" to "150", "reduce_motion" to "true",
            TransitSources.SETTING_REGION_ID to local, TransitSources.SETTING_VRR_ENABLED to "false"
        ).forEach { (key, value) -> assertTrue(key, store.set(key, value)) }
        app.savedStops.toggleFavorite(favourite)
        fun enabledIcons() = AppIconManager.ICONS.filter { icon ->
            val name = ComponentName(app.packageName, app.packageName + "." + AppIconManager.ALIASES.getValue(icon))
            app.packageManager.getComponentEnabledSetting(name) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithText("Skip introduction").performClick()
            compose.onNodeWithText("Today").assertIsDisplayed()
            compose.onNodeWithText("Where to?").assertHasClickAction()
            compose.onNodeWithContentDescription("Settings").assertHeightIsAtLeast(48.dp).performClick()
            compose.onNodeWithText("Appearance").assertIsDisplayed()
            compose.onNodeWithText("Retro").performScrollTo().performClick().assertIsSelected()
            compose.waitForIdle()
            assertEquals(listOf("retro"), enabledIcons())
            compose.onNodeWithContentDescription("Departures").performClick()
            compose.onAllNodesWithText("Local timetable only").onFirst().assertExists()
            compose.onNodeWithText("Import GTFS ZIP").assertHasClickAction()
            compose.onNodeWithText("Nearby stops").assertDoesNotExist()
            compose.onNodeWithText("Westplatz").performScrollTo().assertIsDisplayed()
            scenario.recreate()
            compose.onNodeWithContentDescription("Departures").assertIsSelected()
            compose.onNodeWithText("Skip introduction").assertDoesNotExist()
            compose.onNodeWithText("Westplatz").performScrollTo().assertIsDisplayed()
            assertEquals(listOf("retro"), enabledIcons())
            assertEquals(local, store.current().regionProfile().id)
            assertFalse(store.current().vrrEnabled())
            assertTrue(app.savedStops.state.value.isFavorite(favourite))
            compose.onNodeWithText("Import GTFS ZIP").performScrollTo().performClick()
            compose.onNodeWithText("Local timetable (GTFS)").assertIsDisplayed()
            compose.onNodeWithText("Choose GTFS ZIP").performScrollTo().assertHasClickAction()
            val out = File("build/reports/expressive").apply { mkdirs() }
            compose.waitForIdle()
            scenario.onActivity { activity ->
                val view = activity.window.decorView
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                File(out, "activity-api35-150.png").outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                bitmap.recycle()
            }

            // Exercise the real OpenDocument launcher and result callback with a synthetic provider.
            fun chooseDocument(data: ByteArray?) {
                compose.onNodeWithText("Choose GTFS ZIP").performScrollTo().assertIsEnabled().performClick()
                scenario.onActivity { activity ->
                    val shadow = shadowOf(activity)
                    val request = shadow.nextStartedActivityForResult.intent
                    assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.action)
                    assertTrue(request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.contains("application/zip"))
                    val uri = Uri.parse("content://timetable.test/document/archive.zip")
                    if (data == null) shadow.receiveResult(request, Activity.RESULT_CANCELED, Intent())
                    else {
                        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { data.inputStream() }
                        shadow.receiveResult(request, Activity.RESULT_OK, Intent().setData(uri))
                    }
                }
            }
            fun waitForText(label: String) {
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            }
            chooseDocument(null)
            compose.onNodeWithText("Preview").assertDoesNotExist()
            chooseDocument(sampleTimetable("Nordplatz"))
            waitForText("Preview")
            compose.onNodeWithText("Nordplatz", substring = true).performScrollTo().assertIsDisplayed()
            assertNull(app.localGtfs.currentMetadata())
            compose.onNodeWithText("Use timetable").performScrollTo().assertIsEnabled().performClick()
            waitForText("Remove imported timetable")
            compose.onNodeWithText("Imported Local GTFS · Musterstadt", substring = true).assertExists()
            val imported = requireNotNull(LocalGtfsStore(app).currentMetadata())
            assertEquals(2, imported.stopCount)
            assertEquals(1, imported.tripCount)
            assertEquals("Musterstadt", imported.agencyName)
            compose.onNodeWithText("Preview").assertDoesNotExist()
            chooseDocument("invalid".toByteArray())
            waitForText("not a valid ZIP")
            compose.onNodeWithText("existing data was left unchanged", substring = true).assertExists()
            compose.runOnIdle { store.set("app_language", "de") }
            waitForText("kein gültiges ZIP-Archiv")
            compose.onNodeWithText("not a valid ZIP", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Vorschau").assertDoesNotExist()
            compose.runOnIdle { store.set("app_language", "en") }
            waitForText("not a valid ZIP")
            compose.onNodeWithText("Preview").assertDoesNotExist()
            assertEquals(imported, LocalGtfsStore(app).currentMetadata())
            assertFalse(store.current().vrrEnabled())
        }
    }
}

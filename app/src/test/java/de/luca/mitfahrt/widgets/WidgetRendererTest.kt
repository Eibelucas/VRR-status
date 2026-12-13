package de.luca.mitfahrt.widgets

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.widget.Chronometer
import android.widget.TextView
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetRendererTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before fun clear() { app.getSharedPreferences("app_customization", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun `small widget keeps forecast clock and independently advancing source age visible`() {
        val now = Instant.now()
        val source = now.minusSeconds(90)
        val departure = Departure("line", "015", "Hbf", "de:05116:1", "Hehn", "trip", now.plusSeconds(300),
            now.plusSeconds(360), "1", observedAt = source)
        val config = WidgetConfig(WidgetKind.STOP, "de:05116:1", "Hehn")
        val model = WidgetPresenter.present(config, WidgetSnapshot(now, listOf(departure)), now)
        val options = Bundle().apply {
            putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 70)
        }
        val view = WidgetRenderer.build(app, 42, config, model, options).apply(app, null)
        val age = view.findViewById<Chronometer>(R.id.mitfahrt_widget_row_label)
        assertNotNull(age)
        assertEquals(android.view.View.VISIBLE, age.visibility)
        assertTrue(age.format.contains("Prognose")); assertTrue(age.format.contains("%s"))
        assertTrue(SystemClock.elapsedRealtime() - age.base in 90_000..92_000)
        val clock = view.findViewById<TextView>(R.id.mitfahrt_widget_row_time).text.toString()
        assertEquals(model.rows.single().time, clock)
        assertFalse(clock.contains("min")); assertFalse(clock.contains("jetzt"))
    }

    @Test fun englishWidgetAnnouncesPlatformAndUsesLocalizedAgeInRemoteViews() {
        val now = Instant.now()
        val settings = AppSettingsStore(app)
        settings.set("app_language", "en")
        settings.close()
        val en = AppLocale.resources(app, "en")
        val departure = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip",
            now.plusSeconds(360), now.plusSeconds(420), "Bst.13", observedAt = now.minusSeconds(10), platformCount = 4)
        val config = WidgetConfig(WidgetKind.STOP, "a", "Westplatz")
        val model = WidgetPresenter.present(config, WidgetSnapshot(now, listOf(departure)), now, resources = en)
        val view = WidgetRenderer.build(app, 42, config, model, null).apply(app, null)
        val row = model.rows.single()
        assertEquals("Platform 13 · Nordplatz", row.title)
        assertTrue(row.description.startsWith("Line F10 to Nordplatz, Platform 13, forecast for "))
        assertEquals(row.description, view.findViewById<android.view.View>(R.id.mitfahrt_widget_row).contentDescription)
        assertEquals("Forecast +1 · %s ago", view.findViewById<Chronometer>(R.id.mitfahrt_widget_row_label).format)
        assertTrue(model.statusLine!!.startsWith("As of "))
        val schedule = WidgetPresenter.present(config, WidgetSnapshot(now, listOf(
            departure.copy(platform = "Gleis 3", estimated = null))), now, resources = en).rows.single()
        assertTrue(schedule.description.contains("Track 3, scheduled for"))
        val missing = WidgetPresenter.present(config, WidgetSnapshot(now, listOf(
            departure.copy(platform = ""))), now, resources = en).rows.single()
        assertTrue(missing.description.contains("Platform not specified"))
        for (reason in listOf("Heute keine geplante Fahrt", "no_plan")) {
            val empty = WidgetPresenter.present(WidgetConfig(WidgetKind.SMART_ROUTE),
                WidgetSnapshot(now, smartEmptyReason = reason), now, resources = en)
            assertEquals("No trip planned today", empty.message)
        }
    }

    @Test fun englishActiveRideRespectsVrrOptOutAndTranslatedBoardingActions() {
        val now = Instant.now()
        val en = AppLocale.resources(app, "en")
        val dep = Departure("route", "F10", "Nordplatz", "a", "Westplatz", "trip",
            now.plusSeconds(300), now.plusSeconds(360), "Bst.2", notices = listOf("Old notice"), observedAt = now)
        val ride = Ride(dep, listOf(RideStop("a", "Westplatz", null, null, dep.planned),
            RideStop("b", "Nordplatz", null, now.plusSeconds(900), null)), 0, now, boarded = false)
        val config = WidgetConfig(WidgetKind.ACTIVE, action = "ride", info = InfoLevel.DETAILED)
        val model = WidgetPresenter.present(config, WidgetSnapshot(), now,
            active = ActiveRideInput(ride, true, false, false), resources = en)
        assertEquals("Current trip", model.title)
        assertEquals(listOf("Board at Westplatz", "Destination Nordplatz"), model.rows.map { it.title })
        assertTrue(model.rows.first().description.startsWith("Line F10, board at Westplatz, scheduled for"))
        assertTrue(model.statusLine!!.startsWith("VRR disabled · Schedule · As of"))
    }
}

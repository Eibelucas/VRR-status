package de.luca.mitfahrt.ui

import de.luca.mitfahrt.data.Departure
import de.luca.mitfahrt.data.HomeSections
import de.luca.mitfahrt.data.RoutePlan
import de.luca.mitfahrt.data.RoutePlans
import de.luca.mitfahrt.data.AppSettings
import de.luca.mitfahrt.data.SchoolCalendar
import de.luca.mitfahrt.data.SchoolCalendarSettings
import de.luca.mitfahrt.data.SettingsCatalog
import de.luca.mitfahrt.data.Stop
import de.luca.mitfahrt.data.TextTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class TimeProvenanceSheetTest {
    private val planned = Instant.parse("2026-11-10T06:00:00Z")
    private fun departure(
        estimated: Instant? = null, observedAt: Instant? = null, cancelled: Boolean = false,
        operator: String = "NEW"
    ) = Departure(
        lineId = "test:1", line = "017", destination = "Richtung", stopId = "s:1", stopName = "Start",
        tripCode = "t1", planned = planned, estimated = estimated, platform = "Steig 4",
        cancelled = cancelled, observedAt = observedAt, operator = operator
    )

    @Test fun `fresh live estimate is Live with operator basis`() {
        val now = planned.plusSeconds(60)
        val info = TimeProvenance.fromDeparture(
            departure(estimated = planned.plusSeconds(180), observedAt = planned.plusSeconds(30)), now)
        assertEquals("Live", info.badge(now))
        assertTrue(info.isLive(now))
        assertTrue(info.basis.contains("Betreiberprognose"))
        assertEquals("NEW", info.sourceName)
        assertEquals(30L, info.ageSeconds(now))
    }

    @Test fun `planned only is Fahrplan without live observation`() {
        val now = planned.plusSeconds(60)
        val info = TimeProvenance.fromDeparture(departure(), now)
        assertEquals("Fahrplan", info.badge(now))
        assertNull(info.observedAt)
        assertEquals("keine Live-Beobachtung", TimeProvenance.ageLabel(info.ageSeconds(now)))
    }

    @Test fun `old estimate is Veraltet and cancelled is Ausfall`() {
        val now = planned.plusSeconds(3600)
        val stale = TimeProvenance.fromDeparture(
            departure(estimated = planned.plusSeconds(180), observedAt = planned), now)
        assertEquals("Veraltet", stale.badge(now))
        assertEquals(planned, stale.displayed)
        val fetchedSchedule = TimeProvenance.fromDeparture(departure(observedAt = now), now)
        assertFalse(fetchedSchedule.isLive(now))
        assertEquals("Fahrplan", fetchedSchedule.badge(now))
        val cancelled = TimeProvenance.fromDeparture(departure(cancelled = true), planned)
        assertEquals("Ausfall", cancelled.badge(planned))
    }

    @Test fun `uppercase placeholders are recognised and rendered`() {
        assertEquals(emptyList<String>(), TextTemplates.unknown("{LINIE} {Ziel}"))
        assertEquals(listOf("UNBEKANNT"), TextTemplates.unknown("{UNBEKANNT}"))
        assertEquals("017", TextTemplates.render("{LINIE}", mapOf("linie" to "017")))
    }

    @Test fun `template settings keep trailing spaces and walking speed accepts step 1 values`() {
        val tpl = SettingsCatalog.byKey.getValue("tpl_nowbar_title_wait")
        assertEquals("Hallo ", tpl.clean("Hallo "))
        val speed = SettingsCatalog.byKey.getValue("trip_walking_speed")
        assertEquals("7", speed.clean("7"))
        assertEquals("5", speed.clean("5"))
        assertEquals("14", speed.clean("14"))
        assertNull(speed.clean("999"))
    }

    @Test fun `route plans prune past excluded dates instead of failing the cap`() {
        // More than 365 dates: past ones are pruned and the nearest future ones kept,
        // so the cap never rejects the plan. A small set stays untouched.
        val future = (0 until 400).map { LocalDate.of(2099, 1, 1).plusDays(it.toLong()).toString() }
        val plan = RoutePlan(
            name = "Richtung", origin = Stop("a:1", "Start"), destination = Stop("b:2", "Ziel"),
            excludedDates = (future + "2020-01-01").toSet()
        )
        val clean = RoutePlans.clean(plan)
        assertNotNull(clean)
        assertFalse(clean!!.excludedDates.contains("2020-01-01"))
        assertEquals(365, clean.excludedDates.size)
        assertTrue(clean.excludedDates.contains("2099-01-01"))
    }

    @Test fun `home sections respect routes_free_dates unless marked as school day`() {
        val now = Instant.parse("2026-11-10T06:30:00Z") // Tuesday, Berlin 07:30
        val today = LocalDate.of(2026, 11, 10)
        val settings = AppSettings(mapOf("routes_free_dates" to today.toString()))
        val plainCalendar = SchoolCalendarSettings(schoolDays = emptySet())
        assertFalse("school" in HomeSections.visible(listOf("school"), settings, emptyList(), now, plainCalendar, 1, 0, false))
        val schoolDayCalendar = SchoolCalendarSettings(schoolDays = setOf(today))
        assertTrue("school" in HomeSections.visible(listOf("school"), settings, emptyList(), now, schoolDayCalendar, 1, 0, false))
    }

    @Test fun `school calendar merges a holiday period across an internal public holiday`() {
        // Osterferien 2027 contain Karfreitag (public holiday) inside the same free stretch.
        val periods = SchoolCalendar.freePeriods(LocalDate.of(2027, 3, 22), 20, SchoolCalendarSettings())
        assertEquals(1, periods.size)
        assertEquals(LocalDate.of(2027, 3, 22), periods.single().start)
        assertEquals(LocalDate.of(2027, 4, 3), periods.single().end)
    }

    @Test fun `median formatting never shows minus zero`() {
        assertEquals("Median 0 Min", medianMinutesLabel(-30))
        assertEquals("Median 0 Min", medianMinutesLabel(30))
        assertEquals("Median −1 Min", medianMinutesLabel(-90))
        assertEquals("Median +3 Min", medianMinutesLabel(180))
    }
}

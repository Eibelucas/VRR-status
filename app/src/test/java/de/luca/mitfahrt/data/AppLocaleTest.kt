package de.luca.mitfahrt.data

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** App language is independent of the operating region and always falls back to German. */
class AppLocaleTest {
    @Test fun `explicit de and en are honoured`() {
        assertEquals("de", AppLocale.resolveTag("de", "fr"))
        assertEquals("en", AppLocale.resolveTag("en", "de"))
        assertEquals(Locale.ENGLISH, AppLocale.resolveLocale("en", "de"))
        assertEquals(Locale.GERMAN, AppLocale.resolveLocale("DE", "en"))
    }

    @Test fun `system follows a supported system language only`() {
        assertEquals("en", AppLocale.resolveTag("system", "en"))
        assertEquals("de", AppLocale.resolveTag("system", "de"))
        assertEquals("de", AppLocale.resolveTag(null, "fr"))
        assertEquals(Locale.GERMAN, AppLocale.resolveLocale("system", "fr"))
    }

    @Test fun `unknown values fall back to German`() {
        assertEquals("de", AppLocale.resolveTag("xx", "en"))
        assertEquals("de", AppLocale.resolveTag("", "en"))
        assertEquals(Locale.GERMAN, AppLocale.resolveLocale("klingon", "en"))
    }

    @Test fun `language setting is independent of the region setting`() {
        val settings = AppSettings(values = mapOf(
            "app_language" to "en",
            "region_id" to "some-other-region"
        ))
        assertEquals(Locale.ENGLISH, AppLocale.localeFromSettings(settings))
        val german = AppSettings(values = mapOf(
            "app_language" to "system",
            "region_id" to "some-other-region"
        ))
        assertTrue(AppLocale.localeFromSettings(german).language in setOf("de", "en"))
    }
}

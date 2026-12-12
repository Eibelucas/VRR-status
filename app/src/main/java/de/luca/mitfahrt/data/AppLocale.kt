package de.luca.mitfahrt.data

import android.content.Context
import android.content.res.Resources
import de.luca.mitfahrt.R
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Per-app language (Roadmap 2), independent of the operating region profile.
 *
 * Setting `app_language`: `"system"` (default), `"de"` or `"en"`. German is always the
 * fallback: an unknown value, or a system language that is not supported yet, resolves to
 * German instead of leaking an arbitrary locale into the UI. On API 33+ the per-app locale
 * is applied through [android.app.LocaleManager]; on API 29–32 a configuration-context
 * wrapper is provided. This object only picks the language — it never changes region,
 * timezone or operating-area settings.
 */
object AppLocale {
    const val SETTING_KEY = "app_language"
    const val TAG_SYSTEM = "system"
    const val TAG_GERMAN = "de"
    const val TAG_ENGLISH = "en"

    val SUPPORTED: Set<String> = setOf(TAG_GERMAN, TAG_ENGLISH)

    fun german(): Locale = Locale.GERMAN

    /** Effective language tag for a setting value; falls back to German for anything unknown. */
    fun resolveTag(settingValue: String?, systemLanguage: String = Locale.getDefault().language): String {
        val value = settingValue?.trim()?.lowercase() ?: TAG_SYSTEM
        return when {
            value == TAG_GERMAN || value == TAG_ENGLISH -> value
            value == TAG_SYSTEM -> systemLanguage.lowercase().takeIf { it in SUPPORTED } ?: TAG_GERMAN
            else -> TAG_GERMAN
        }
    }

    fun resolveLocale(settingValue: String?, systemLanguage: String = Locale.getDefault().language): Locale =
        if (resolveTag(settingValue, systemLanguage) == TAG_ENGLISH) Locale.ENGLISH else Locale.GERMAN

    fun localeFromSettings(settings: AppSettings): Locale =
        resolveLocale(settings.string(SETTING_KEY, TAG_SYSTEM))

    /** Applies the per-app locale on API 33+; on older versions callers use [wrap] instead. */
    fun apply(context: Context, settingValue: String?) {
        if (Build.VERSION.SDK_INT < 33) return
        val locales = if (settingValue == null || settingValue == TAG_SYSTEM) LocaleList.getEmptyLocaleList()
            else LocaleList(resolveLocale(settingValue))
        runCatching {
            val manager = context.getSystemService(android.app.LocaleManager::class.java) ?: return
            if (manager.applicationLocales != locales) manager.applicationLocales = locales
        }
    }

    fun resources(context: Context, settingValue: String?): android.content.res.Resources {
        val system = android.content.res.Resources.getSystem().configuration.locales[0].language
        val language = resolveTag(settingValue, system)
        if (context.resources.configuration.locales[0].language == language) return context.resources
        return wrap(context, language).resources
    }

    /** Configuration-context wrapper for API 29–32 (and a safe fallback everywhere below 33). */
    fun wrap(context: Context, settingValue: String?): Context {
        val locale = resolveLocale(settingValue)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }
}

/** Preserve the platform code while translating the label used by the board and alerts. */
internal fun Resources.platformText(label: String): String = when {
    label == "Steig nicht angegeben" -> getString(R.string.missing_platform)
    label.startsWith("Gleis ") -> getString(R.string.stop_track) + label.removePrefix("Gleis")
    label.startsWith("Steig ") -> getString(R.string.stop_platform) + label.removePrefix("Steig")
    else -> label
}

internal fun Resources.walkDuration(seconds: Long): String {
    val minutes = (seconds + 59) / 60
    return if (minutes < 60) getString(R.string.departure_minutes, minutes)
        else getString(R.string.leg_hours, minutes / 60, minutes % 60)
}

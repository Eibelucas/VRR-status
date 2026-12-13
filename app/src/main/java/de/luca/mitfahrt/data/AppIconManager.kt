package de.luca.mitfahrt.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Selectable launcher icons via `<activity-alias>` components.
 *
 * After a successful switch exactly one alias is enabled. [apply] enables the chosen alias and
 * disables the other three with [PackageManager.DONT_KILL_APP] so the running app is never
 * killed, and the choice is persisted in the `app_icon` setting (independent of the theme).
 * Reverting to `"default"` is always possible from the picker.
 */
object AppIconManager {
    const val SETTING_KEY = "app_icon"
    const val ICON_DEFAULT = "default"
    const val ICON_DARK = "dark"
    const val ICON_MINIMAL = "minimal"
    const val ICON_RETRO = "retro"

    /** All selectable icon keys in display order; index 0 is the fallback default. */
    val ICONS: List<String> = listOf(ICON_DEFAULT, ICON_DARK, ICON_MINIMAL, ICON_RETRO)

    /** Alias class names (without package) per icon key, as declared in the manifest. */
    val ALIASES: Map<String, String> = mapOf(
        ICON_DEFAULT to "MainActivityDefault",
        ICON_DARK to "MainActivityDark",
        ICON_MINIMAL to "MainActivityMinimal",
        ICON_RETRO to "MainActivityRetro"
    )

    /** Normalises any stored value to a known icon key; unknown values fall back to default. */
    fun normalize(value: String?): String =
        value?.trim()?.lowercase()?.takeIf { it in ALIASES } ?: ICON_DEFAULT

    /**
     * Pure enable/disable plan: for every alias whether it should be enabled.
     * Exactly one entry is `true` — the chosen icon.
     */
    fun plan(icon: String?): Map<String, Boolean> {
        val chosen = normalize(icon)
        return ALIASES.mapValues { (_, alias) -> alias == ALIASES.getValue(chosen) }
    }

    /** Applies [plan] through the package manager; returns the normalised icon that was applied. */
    @Synchronized
    fun apply(context: Context, icon: String?): String {
        val chosen = normalize(icon)
        val pm = context.packageManager
        val pkg = context.packageName
        val changes = plan(chosen).entries.sortedByDescending { it.value }.mapNotNull { (key, enabled) ->
            val component = ComponentName(pkg, "$pkg.${ALIASES.getValue(key)}")
            val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(component) == state) null else component to state
        }
        if (changes.isEmpty()) return chosen
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            // On older launchers enable the new entry before disabling the old one.
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
        return chosen
    }

    /** Currently enabled alias icon according to the package manager, or the stored choice if unknown. */
    fun currentEnabled(context: Context, stored: String?): String {
        val pm = context.packageManager
        val pkg = context.packageName
        for (key in ICONS) {
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, "$pkg.${ALIASES.getValue(key)}"))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return key
        }
        return normalize(stored)
    }
}

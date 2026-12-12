package de.luca.mitfahrt.data

import android.content.ComponentName
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppIconManagerTest {

    @Test fun `plan enables exactly one alias for every choice`() {
        for (icon in AppIconManager.ICONS) {
            val plan = AppIconManager.plan(icon)
            assertEquals(4, plan.size)
            assertEquals("exactly one enabled for $icon", 1, plan.values.count { it })
            assertTrue(AppIconManager.ALIASES[icon]!!, plan[icon] == true)
        }
    }

    @Test fun `unknown and empty values fall back to default`() {
        assertEquals("default", AppIconManager.normalize(null))
        assertEquals("default", AppIconManager.normalize(""))
        assertEquals("default", AppIconManager.normalize("gibts-nicht"))
        assertEquals("dark", AppIconManager.normalize(" DARK "))
        assertEquals(mapOf("default" to true, "dark" to false, "minimal" to false, "retro" to false),
            AppIconManager.plan("nope"))
    }

    @Config(sdk = [35, 36])
    @Test fun `apply switches aliases cleanly and reverts to default`() {
        val context = RuntimeEnvironment.getApplication()
        val pkg = context.packageName
        fun state(icon: String) = context.packageManager.getComponentEnabledSetting(
            ComponentName(pkg, "$pkg.${AppIconManager.ALIASES.getValue(icon)}"))

        AppIconManager.apply(context, "dark")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state("dark"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("default"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("minimal"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("retro"))
        assertEquals("dark", AppIconManager.currentEnabled(context, "default"))

        for (target in listOf("minimal", "retro", "retro", "default")) {
            AppIconManager.apply(context, target)
            assertEquals(listOf(target), AppIconManager.ICONS.filter {
                state(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            })
        }
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state("default"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("dark"))
        assertEquals("default", AppIconManager.currentEnabled(context, "dark"))
    }

    @Test fun `setting definition defaults to default and is independent of theme`() {
        val definition = SettingsCatalog.byKey["app_icon"]
        assertEquals("default", definition?.default)
        assertEquals(listOf("default", "dark", "minimal", "retro"), definition?.choices?.map { it.value })
        assertFalse(SettingsCatalog.byKey.containsKey("wifi_confirm"))
    }

    @Test fun `manifest aliases are declared with exactly one enabled by default`() {
        val source = java.io.File("src/main/AndroidManifest.xml").readText()
        assertEquals(4, Regex("activity-alias").findAll(source).count() / 2)
        listOf("MainActivityDefault", "MainActivityDark", "MainActivityMinimal", "MainActivityRetro")
            .forEach { assertTrue(it, source.contains(it)) }
        // MainActivity itself must not carry the LAUNCHER filter any more (self-closing tag).
        assertTrue(source.contains("<activity android:name=\".MainActivity\" android:exported=\"true\" android:launchMode=\"singleTop\" />"))
    }
}

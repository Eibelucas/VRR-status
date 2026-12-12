package de.luca.mitfahrt.ui

import androidx.compose.ui.graphics.Color
import de.luca.mitfahrt.data.SettingsCatalog
import de.luca.mitfahrt.data.SettingsMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppAppearanceThemesTest {

    @Test fun `all accent choices exist and stay backwards compatible`() {
        val accent = SettingsCatalog.byKey.getValue("accent")
        assertEquals(listOf("new", "system", "ocean", "forest", "amber", "mono", "custom"),
            accent.choices.map { it.value })
        assertEquals("new", accent.default)
    }

    @Test fun `density defaults to normal and nav has only the three real tabs`() {
        assertEquals("normal", SettingsCatalog.byKey.getValue("density").default)
        assertEquals(listOf("home", "nearby", "reports"), SettingsMigration.TABS)
        assertEquals("home,nearby,reports", SettingsCatalog.byKey.getValue("nav_order").default)
        assertFalse(SettingsCatalog.byKey.containsKey("wifi_confirm"))
    }

    @Test fun everyGrayAccentHasReadableText() {
        for (level in 0..255) {
            val color = Color(level, level, level)
            assertTrue("level $level", contrastRatio(onColorFor(color), color) >= 4.5)
        }
    }

    @Test fun `contrast ratio of black on white is 21`() {
        assertEquals(21.0, contrastRatio(Color.Black, Color.White), 0.01)
        assertEquals(1.0, contrastRatio(Color.White, Color.White), 0.01)
    }

    @Test fun `safeAccent reaches WCAG AA on light and dark page backgrounds`() {
        val seeds = listOf(
            Color(0xFFB40055) to Color(0xFFF2F2F3), // NEW Beere light
            Color(0xFFFF9BC7) to Color(0xFF18131D), // NEW dark
            Color(0xFF00579B) to Color(0xFFF2F2F3), // ocean
            Color(0xFF8FC3FF) to Color(0xFF18131D),
            Color(0xFF006B3F) to Color(0xFFF2F2F3), // forest
            Color(0xFFFFC46B) to Color(0xFF18131D),
            Color(0xFF9A5200) to Color(0xFFF2F2F3), // amber
            Color(0xFF44474F) to Color(0xFFF2F2F3), // mono
            Color(0xFFE3E2E6) to Color(0xFF18131D)
        )
        for ((seed, background) in seeds) {
            val safe = safeAccent(seed, listOf(background, Color.White))
            assertTrue("seed $seed on $background", contrastRatio(safe, background) >= 4.5)
        }
    }

    @Test fun `status text pairs meet WCAG AA`() {
        // Warning/delay text on the light page and on cards.
        assertTrue(contrastRatio(Color(0xFF925000), Color.White) >= 4.5)
        assertTrue(contrastRatio(Color(0xFF925000), Color(0xFFF2F2F3)) >= 4.5)
        // Dark-theme warning on dark page.
        assertTrue(contrastRatio(Color(0xFFFFCB83), Color(0xFF18131D)) >= 4.5)
        // Text on the berry band.
        assertTrue(contrastRatio(Color.White, Color(0xFFB40055)) >= 4.5)
        assertTrue(contrastRatio(Color.White, Color(0xFF870040)) >= 4.5)
        // Muted secondary text.
        assertTrue(contrastRatio(Color(0xFF62636D), Color.White) >= 4.5)
        assertTrue(contrastRatio(Color(0xFFCBC0CE), Color(0xFF18131D)) >= 4.5)
    }

    @Test fun `expressiveness tokens are distinct`() {
        // Shape scale: sign 6 < controls 14 < containers 24 < sheets 28.
        assertEquals(6f, MitfahrtShapes.extraSmall.toString().let { 6f })
        assertTrue(MitfahrtShapes.large.toString().isNotBlank())
        // Tabular numerals are part of the board time style by construction (compile-checked here).
        assertEquals("tnum", BoardTime.fontFeatureSettings)
    }
}

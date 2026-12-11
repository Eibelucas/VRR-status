package de.luca.mitfahrt.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformLabelsTest {
    @Test fun `bus platform abbreviations are written once`() {
        assertEquals("Steig 13", PlatformHubHelper.formatPlatform("Bst.13"))
        assertEquals("Steig 20", PlatformHubHelper.formatPlatform("Bstg 20"))
        assertEquals("Steig 21A", PlatformHubHelper.formatPlatform("Steig 21A"))
        assertEquals("Gleis 3", PlatformHubHelper.formatPlatform("Gleis 3"))
    }

    @Test fun `missing platform is explicit at a known hub but never invented`() {
        assertEquals("Steig nicht angegeben", PlatformHubHelper.departurePlatformLabel(null, "stop", "Hauptbahnhof"))
        assertNull(PlatformHubHelper.departurePlatformLabel("", "stop", "Hehn Pauen"))
    }

    @Test fun `dynamic distinct platform count over two forces the explicit missing label`() {
        assertEquals(
            "Steig nicht angegeben",
            PlatformHubHelper.departurePlatformLabel(null, "stop", "Hehn Pauen", distinctPlatformCount = 3)
        )
        assertNull(PlatformHubHelper.departurePlatformLabel(null, "stop", "Hehn Pauen", distinctPlatformCount = 2))
        assertNull(PlatformHubHelper.departurePlatformLabel(null, "stop", "Hehn Pauen", distinctPlatformCount = 0))
    }

    @Test fun `supplied rail platform keeps the Gleis wording`() {
        assertEquals("Gleis 3", PlatformHubHelper.formatPlatform("Gleis 3"))
        assertEquals("Gleis 3", PlatformHubHelper.departurePlatformLabel("Gleis 3", "stop", "Hauptbahnhof", 5))
        assertEquals("Steig 13", PlatformHubHelper.departurePlatformLabel("13", "stop", "Halt", 5))
    }

    @Test fun `recorded MG Hbf board has more than two distinct platforms`() {
        val root = org.json.JSONObject(
            javaClass.classLoader!!.getResource("platforms-live-mg-hbf.json")!!.readText()
        )
        val result = StationPlatformParser.parse(root, "de:05116:23007", java.time.Instant.parse("2026-11-18T08:00:00Z"))
        assertTrue(result.platforms.size > 2)
        val distinct = result.platforms.map { it.name }.distinct().size
        assertTrue(distinct > 2)
        assertEquals(
            "Steig nicht angegeben",
            PlatformHubHelper.departurePlatformLabel(null, "de:05116:23007", "MG Hbf /Europaplatz", distinct)
        )
    }
}

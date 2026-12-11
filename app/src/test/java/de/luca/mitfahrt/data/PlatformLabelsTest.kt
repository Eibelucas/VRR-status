package de.luca.mitfahrt.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}

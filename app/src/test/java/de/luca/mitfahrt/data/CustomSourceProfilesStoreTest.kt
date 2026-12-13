package de.luca.mitfahrt.data

import android.app.Application
import android.content.Context
import de.luca.mitfahrt.shared.transit.DeclarativeSourceProfile
import de.luca.mitfahrt.shared.transit.SourceCapability
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Persistence and export-safety tests for user-added declarative source profiles (test data only). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CustomSourceProfilesStoreTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var store: CustomSourceProfilesStore

    private fun profile(id: String = "test-region") = DeclarativeSourceProfile.fromMap(
        mapOf(
            "id" to id,
            "displayName" to "Testregion",
            "cityLabel" to "Teststadt",
            "capabilities" to listOf("STOPS_AND_SCHEDULE", "PREDICTIONS"),
            "attribution" to "Testlizenz"
        )
    )

    @Test fun previewPreservesTargetAndDisabledRegionNeverFallsBackToVrr() {
        val json = JSONObject().put("schemaVersion", 1).put("serverBaseUrl", "https://server.invalid/")
            .put("profiles", org.json.JSONArray().put(JSONObject().put("id", "sample")
                .put("capabilities", org.json.JSONArray().put("STOPS_AND_SCHEDULE"))))
        val preview = CustomSourceProfilesStore.preview(json)
        assertFalse(preview.enabled)
        assertEquals("https://server.invalid", preview.serverBaseUrl)
        store.upsert(preview.profile, serverBaseUrl = preview.serverBaseUrl)
        val settings = AppSettingsStore(app)
        val key = de.luca.mitfahrt.shared.transit.TransitSources.SETTING_REGION_ID
        assertTrue(settings.set(key, "custom:sample"))
        assertEquals("sample", settings.current().regionProfile().id)
        store.setEnabled("sample", false)
        assertEquals("local-only", settings.current().regionProfile().id)
        settings.close()
        json.put("serverBaseUrl", "https://user:pw@server.invalid")
        assertTrue(runCatching { CustomSourceProfilesStore.preview(json) }.isFailure)
    }

    @Before
    fun setUp() {
        app.getSharedPreferences(CustomSourceProfilesStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        store = CustomSourceProfilesStore(app)
    }

    @Test fun `upsert persists across store instances and enables by default`() {
        store.upsert(profile(), serverBaseUrl = "https://server.invalid")
        val reopened = CustomSourceProfilesStore(app)
        val stored = reopened.storedFor("test-region")
        assertNotNull(stored)
        assertTrue(stored!!.enabled)
        assertEquals("https://server.invalid", stored.serverBaseUrl)
        assertEquals(SourceCapability.PREDICTIONS, stored.profile.sources.single().capabilities.let {
            if (SourceCapability.PREDICTIONS in it) SourceCapability.PREDICTIONS else null
        })
        val region = reopened.regionProfileFor("test-region")
        assertNotNull(region)
        assertEquals("test-region", region!!.id)
        assertTrue(region.sources.any { it.descriptor.id == "test-region" })
    }

    @Test fun `disable hides the region profile and delete removes it`() {
        store.upsert(profile())
        assertTrue(store.setEnabled("test-region", false))
        assertNull(store.regionProfileFor("test-region"))
        assertTrue(store.enabledProfiles().isEmpty())
        assertNotNull(store.storedFor("test-region"))

        assertTrue(store.setEnabled("test-region", true))
        assertNotNull(store.regionProfileFor("test-region"))

        assertTrue(store.delete("test-region"))
        assertNull(store.storedFor("test-region"))
        assertFalse(store.delete("test-region"))
    }

    @Test fun `export never contains secret looking keys`() {
        store.upsert(profile(), serverBaseUrl = "https://server.invalid")
        val export = store.exportJson()
        val parsed = JSONObject(export)
        assertEquals(1, parsed.getJSONArray("profiles").length())
        for (forbidden in listOf("secret", "token", "password", "credential", "api_key")) {
            assertFalse("export must not contain '$forbidden'", export.contains(forbidden, ignoreCase = true))
        }
        val stripped = CustomSourceProfilesStore.stripSecrets(
            JSONObject("""{"id":"x","api_key":"nope","nested":{"password":"nope","name":"ok"}}""")
        )
        assertFalse(stripped.has("api_key"))
        assertFalse(stripped.getJSONObject("nested").has("password"))
        assertEquals("ok", stripped.getJSONObject("nested").getString("name"))
    }

    @Test fun `validation rejects unknown capabilities and blank ids`() {
        try {
            DeclarativeSourceProfile.fromMap(
                mapOf("id" to "x", "capabilities" to listOf("EXECUTE_CODE"))
            )
            org.junit.Assert.fail("expected unknown capability to be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            DeclarativeSourceProfile.fromMap(mapOf("id" to ""))
            org.junit.Assert.fail("expected blank id to be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

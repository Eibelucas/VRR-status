package de.luca.mitfahrt.data

import android.content.Context
import de.luca.mitfahrt.shared.transit.DeclarativeSourceEntry
import de.luca.mitfahrt.shared.transit.DeclarativeSourceProfile
import de.luca.mitfahrt.shared.transit.ProfileConnectionMode
import de.luca.mitfahrt.shared.transit.RegionProfile
import de.luca.mitfahrt.shared.transit.SourceCapability
import de.luca.mitfahrt.shared.transit.SourceKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Persists user-added declarative region/source profiles (validated
 * [DeclarativeSourceProfile] data, never executable code) in SharedPreferences.
 *
 * Supports enable/disable/delete per profile. The optional server base URL is plain
 * configuration (no credentials): exports strip every key that looks like a secret,
 * token, password or API key, and the profile format itself carries no secret fields.
 */
class CustomSourceProfilesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /** One stored profile with its enabled flag and optional self-hosted server base URL. */
    data class StoredProfile(
        val profile: DeclarativeSourceProfile,
        val enabled: Boolean = true,
        val serverBaseUrl: String = ""
    )

    @Synchronized
    fun all(): List<StoredProfile> = load()

    @Synchronized
    fun enabledProfiles(): List<DeclarativeSourceProfile> =
        load().filter { it.enabled }.map { it.profile }

    /** Enabled custom region profile for [regionId], if one is stored. */
    @Synchronized
    fun regionProfileFor(regionId: String): RegionProfile? =
        load().firstOrNull { it.enabled && it.profile.id.equals(regionId.trim(), true) }?.profile?.toRegionProfile()

    /** Stored entry matching [regionId] (enabled or not); `null` when unknown. */
    @Synchronized
    fun storedFor(regionId: String): StoredProfile? =
        load().firstOrNull { it.profile.id.equals(regionId.trim(), true) }

    @Synchronized
    fun upsert(profile: DeclarativeSourceProfile, enabled: Boolean = true, serverBaseUrl: String = "") {
        val cleanBaseUrl = serverBaseUrl.trim().trimEnd('/')
        require(cleanBaseUrl.isEmpty() || MitfahrtServerAdapter.validServerUrl(cleanBaseUrl)) {
            "Ungültige Serveradresse. HTTPS ohne Zugangsdaten verwenden."
        }
        val next = StoredProfile(profile, enabled, cleanBaseUrl)
        persist(load().filterNot { it.profile.id.equals(profile.id, true) } + next)
    }

    @Synchronized
    fun setEnabled(profileId: String, enabled: Boolean): Boolean {
        val current = load()
        if (current.none { it.profile.id == profileId }) return false
        persist(current.map { if (it.profile.id == profileId) it.copy(enabled = enabled) else it })
        return true
    }

    @Synchronized
    fun delete(profileId: String): Boolean {
        val current = load()
        if (current.none { it.profile.id == profileId }) return false
        persist(current.filterNot { it.profile.id == profileId })
        return true
    }

    /** JSON export of all stored profiles. Secret-looking keys are stripped unconditionally. */
    @Synchronized
    fun exportJson(): String {
        val array = JSONArray()
        load().forEach { stored ->
            array.put(
                JSONObject()
                    .put("enabled", stored.enabled)
                    .put("serverBaseUrl", stored.serverBaseUrl)
                    .put("profile", stripSecrets(profileToJson(stored.profile)))
            )
        }
        return JSONObject().put("profiles", array).toString()
    }

    private fun load(): List<StoredProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching { storedFromJson(JSONObject(raw)) }.getOrDefault(emptyList())
    }

    private fun persist(profiles: List<StoredProfile>) {
        prefs.edit().putString(KEY_PROFILES, storedToJson(profiles).toString()).apply()
    }

    companion object {
        const val PREFERENCES = "custom_source_profiles_v1"
        private const val KEY_PROFILES = "profiles_json"

        private val SECRET_KEY_HINTS = listOf("secret", "token", "password", "passwd", "credential", "api_key", "apikey", "private_key")

        fun storedToJson(profiles: List<StoredProfile>): JSONObject {
            val array = JSONArray()
            profiles.forEach { stored ->
                array.put(
                    JSONObject()
                        .put("enabled", stored.enabled)
                        .put("serverBaseUrl", stored.serverBaseUrl)
                        .put("profile", profileToJson(stored.profile))
                )
            }
            return JSONObject().put("profiles", array)
        }

        fun storedFromJson(root: JSONObject): List<StoredProfile> {
            val array = root.optJSONArray("profiles") ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val profileObj = obj.optJSONObject("profile") ?: return@mapNotNull null
                runCatching {
                    StoredProfile(
                        profile = DeclarativeSourceProfile.fromMap(jsonToMap(profileObj)),
                        enabled = obj.optBoolean("enabled", true),
                        serverBaseUrl = obj.str("serverBaseUrl").trim().takeIf(MitfahrtServerAdapter::validServerUrl).orEmpty()
                    )
                }.getOrNull()
            }
        }

        fun profileToJson(profile: DeclarativeSourceProfile): JSONObject {
            val sources = JSONArray()
            profile.sources.forEach { entry ->
                sources.put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("displayName", entry.displayName)
                        .put("kind", entry.kind.name)
                        .put("capabilities", JSONArray(entry.capabilities.map { it.name }))
                        .put("connectionMode", entry.connectionMode.name)
                        .put("operatorId", entry.operatorId ?: "")
                        .put("enabledByDefault", entry.enabledByDefault)
                        .put("notes", entry.notes)
                )
            }
            return JSONObject()
                .put("id", profile.id)
                .put("displayName", profile.displayName)
                .put("cityLabel", profile.cityLabel)
                .put("schemaVersion", profile.schemaVersion)
                .put("sources", sources)
                .put("predictionPriority", JSONArray(profile.predictionPriority))
                .put("schedulePriority", JSONArray(profile.schedulePriority))
                .put("vehiclePositionPriority", JSONArray(profile.vehiclePositionPriority))
        }

        fun preview(root: JSONObject): StoredProfile {
            val list = root.optJSONArray("profiles")
            require(list == null || list.length() == 1) { "Bitte ein einzelnes Profil auswählen." }
            val entry = list?.getJSONObject(0) ?: root
            val obj = entry.optJSONObject("profile") ?: entry
            require((root.opt("schemaVersion") ?: obj.opt("schemaVersion")) == 1 &&
                (!obj.has("schemaVersion") || obj.opt("schemaVersion") == 1)) { "Schema-Version 1 erforderlich." }
            val urls = listOf(root, entry, obj).map { it.str("serverBaseUrl").trim().trimEnd('/') }
                .filter { it.isNotBlank() }.distinct()
            require(urls.size <= 1 && urls.all { it.startsWith("https://", true) && MitfahrtServerAdapter.validServerUrl(it) }) {
                "Eine eindeutige HTTPS-Adresse ohne Zugangsdaten angeben."
            }
            val profile = profileFromJson(obj)
            require(validId(profile.id)) { "Ungültige oder reservierte Regionskennung." }
            require(profile.sources.none { it.id == de.luca.mitfahrt.shared.transit.TransitSources.VRR_EFA_ID })
            return StoredProfile(profile, false, urls.singleOrNull().orEmpty())
        }

        fun validId(id: String) = Regex("[A-Za-z0-9._-]{1,128}").matches(id) &&
            de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles.all.none { it.id.equals(id, true) }

        fun profileFromJson(obj: JSONObject): DeclarativeSourceProfile =
            DeclarativeSourceProfile.fromMap(jsonToMap(obj))

        /** Deep copy dropping every key that looks secret-bearing (defense in depth for exports). */
        fun stripSecrets(obj: JSONObject): JSONObject {
            val out = JSONObject()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (SECRET_KEY_HINTS.any { key.lowercase(Locale.ROOT).contains(it) }) continue
                when (val value = obj.opt(key)) {
                    is JSONObject -> out.put(key, stripSecrets(value))
                    is JSONArray -> out.put(key, stripSecrets(value))
                    else -> out.put(key, value)
                }
            }
            return out
        }

        private fun stripSecrets(array: JSONArray): JSONArray {
            val out = JSONArray()
            for (i in 0 until array.length()) {
                when (val value = array.opt(i)) {
                    is JSONObject -> out.put(stripSecrets(value))
                    is JSONArray -> out.put(stripSecrets(value))
                    else -> out.put(value)
                }
            }
            return out
        }

        fun jsonToMap(obj: JSONObject): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                out[key] = jsonValueToAny(obj.opt(key))
            }
            return out
        }

        private fun jsonValueToAny(value: Any?): Any? = when (value) {
            is JSONObject -> jsonToMap(value)
            is JSONArray -> (0 until value.length()).map { jsonValueToAny(value.opt(it)) }
            JSONObject.NULL -> null
            else -> value
        }
    }
}

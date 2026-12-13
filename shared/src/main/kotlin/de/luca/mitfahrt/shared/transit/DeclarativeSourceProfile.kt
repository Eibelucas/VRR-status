package de.luca.mitfahrt.shared.transit

import java.util.Locale

/** Schema version of the declarative, code-free region/source profile format. */
const val DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION = 1

/** Declarative description of one data source inside a [DeclarativeSourceProfile]. */
data class DeclarativeSourceEntry(
    val id: String,
    val displayName: String,
    val kind: SourceKind = SourceKind.LOCAL_SCHEDULE,
    val capabilities: Set<SourceCapability> = setOf(SourceCapability.STOPS_AND_SCHEDULE),
    val connectionMode: ProfileConnectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
    val operatorId: String? = null,
    val enabledByDefault: Boolean = true,
    val notes: String = ""
) {
    fun descriptor(regionId: String): SourceDescriptor = SourceDescriptor(
        id = id,
        displayName = displayName,
        regionId = regionId,
        operatorId = operatorId,
        kind = kind,
        capabilities = capabilities
    )

    fun toProfileEntry(regionId: String): SourceProfileEntry = SourceProfileEntry(
        descriptor = descriptor(regionId),
        connectionMode = connectionMode,
        enabledByDefault = enabledByDefault,
        notes = notes
    )
}

/**
 * Declarative, schema-versioned region profile that adds a region or source purely through data.
 *
 * No executable code is accepted: every field maps onto an existing [RegionProfile] concept, and
 * unknown capabilities/connectivity modes are rejected rather than silently ignored. The shared
 * [MitfahrtServerAdapter][de.luca.mitfahrt.data.MitfahrtServerAdapter] and the in-app profile store
 * both consume this format.
 */
data class DeclarativeSourceProfile(
    val id: String,
    val displayName: String,
    val cityLabel: String,
    val sources: List<DeclarativeSourceEntry>,
    val predictionPriority: List<String> = emptyList(),
    val schedulePriority: List<String> = emptyList(),
    val vehiclePositionPriority: List<String> = emptyList(),
    val schemaVersion: Int = DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION
) {
    init {
        require(id.isNotBlank()) { "DeclarativeSourceProfile.id must not be blank" }
        require(schemaVersion == DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION) {
            "Unsupported declarative profile schemaVersion: $schemaVersion"
        }
        require(sources.isNotEmpty()) { "DeclarativeSourceProfile.sources must not be empty" }
        require(sources.map { it.id }.toSet().size == sources.size) {
            "Duplicate source id in declarative profile $id"
        }
    }

    fun toRegionProfile(): RegionProfile = RegionProfile(
        id = id,
        displayName = displayName.ifBlank { id },
        cityLabel = cityLabel.ifBlank { displayName.ifBlank { id } },
        schemaVersion = REGION_PROFILE_SCHEMA_VERSION,
        sources = sources.map { it.toProfileEntry(id) },
        predictionPriority = predictionPriority,
        schedulePriority = schedulePriority.ifEmpty {
            sources.filter { SourceCapability.STOPS_AND_SCHEDULE in it.capabilities }.map { it.id }
        },
        vehiclePositionPriority = vehiclePositionPriority
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): DeclarativeSourceProfile {
            val schema = (map["schemaVersion"] as? Number)?.toInt()
                ?: DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION
            require(schema == DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION) {
                "Unsupported declarative profile schemaVersion: $schema"
            }
            val id = map.str("id", "regionId", "region_id")
            require(id.isNotBlank()) { "Declarative profile requires a non-blank 'id'" }

            val rawSources = map["sources"] as? List<*>
            val sources = if (rawSources != null) {
                rawSources.mapIndexed { index, raw ->
                    @Suppress("UNCHECKED_CAST")
                    val entry = raw as? Map<String, Any?>
                        ?: throw IllegalArgumentException("profile $id: sources[$index] must be an object")
                    entryFromMap(entry, profileId = id, index = index)
                }
            } else {
                // Compact form: a self-describing single-source profile (as returned by
                // `/api/v1/profiles`, where the region id doubles as the source id).
                listOf(
                    DeclarativeSourceEntry(
                        id = id,
                        displayName = map.str("displayName", "display_name").ifBlank { id },
                        kind = defaultKind(map.stringList("capabilities")),
                        capabilities = parseCapabilities(map.stringList("capabilities"), id),
                        connectionMode = defaultConnectionMode(map.stringList("capabilities")),
                        notes = map.str("attribution")
                    )
                )
            }

            return DeclarativeSourceProfile(
                id = id,
                displayName = map.str("displayName", "display_name").ifBlank { id },
                cityLabel = map.str("cityLabel", "city_label"),
                sources = sources,
                predictionPriority = map.stringList("predictionPriority"),
                schedulePriority = map.stringList("schedulePriority"),
                vehiclePositionPriority = map.stringList("vehiclePositionPriority"),
                schemaVersion = schema
            )
        }

        fun fromMaps(maps: List<Map<String, Any?>>): List<DeclarativeSourceProfile> =
            maps.map(::fromMap)

        private fun entryFromMap(
            map: Map<String, Any?>,
            profileId: String,
            index: Int
        ): DeclarativeSourceEntry {
            val id = map.str("id", "sourceId", "source_id")
            require(id.isNotBlank()) { "profile $profileId: sources[$index] requires a non-blank 'id'" }
            val capabilities = parseCapabilities(map.stringList("capabilities"), id)
            val kind = parseKind(map.str("kind", "sourceKind"), capabilities, id)
            val connectionMode = parseConnectionMode(
                map.str("connectionMode", "connection_mode"), capabilities, id
            )
            return DeclarativeSourceEntry(
                id = id,
                displayName = map.str("displayName", "display_name").ifBlank { id },
                kind = kind,
                capabilities = capabilities,
                connectionMode = connectionMode,
                operatorId = map.str("operatorId", "operator_id").ifBlank { null },
                enabledByDefault = map.bool("enabledByDefault", default = true),
                notes = map.str("notes", "license", "attribution")
            )
        }

        private fun parseCapabilities(raw: List<String>, id: String): Set<SourceCapability> {
            if (raw.isEmpty()) return setOf(SourceCapability.STOPS_AND_SCHEDULE)
            return raw.map { value ->
                SourceCapability.entries.firstOrNull { it.name.equals(value.trim(), true) }
                    ?: throw IllegalArgumentException("source $id: unknown capability '$value'")
            }.toSet()
        }

        private fun parseKind(
            raw: String,
            capabilities: Set<SourceCapability>,
            id: String
        ): SourceKind {
            if (raw.isBlank()) return defaultKind(capabilities.map { it.name })
            return SourceKind.entries.firstOrNull { it.name.equals(raw.trim(), true) }
                ?: throw IllegalArgumentException("source $id: unknown kind '$raw'")
        }

        private fun parseConnectionMode(
            raw: String,
            capabilities: Set<SourceCapability>,
            id: String
        ): ProfileConnectionMode {
            if (raw.isBlank()) return defaultConnectionMode(capabilities.map { it.name })
            val normalized = raw.trim().replace('-', '_').replace(' ', '_')
            return ProfileConnectionMode.entries.firstOrNull { it.name.equals(normalized, true) }
                ?: throw IllegalArgumentException("source $id: unknown connectionMode '$raw'")
        }

        private fun defaultKind(capabilityNames: List<String>): SourceKind {
            val caps = capabilityNames.map { it.trim().uppercase(Locale.ROOT) }.toSet()
            return when {
                SourceCapability.VEHICLE_POSITIONS.name in caps -> SourceKind.OPERATOR_REALTIME
                SourceCapability.PREDICTIONS.name in caps -> SourceKind.FEDERATION_REALTIME
                else -> SourceKind.LOCAL_SCHEDULE
            }
        }

        private fun defaultConnectionMode(capabilityNames: List<String>): ProfileConnectionMode {
            val caps = capabilityNames.map { it.trim().uppercase(Locale.ROOT) }.toSet()
            return if (SourceCapability.PREDICTIONS.name in caps || SourceCapability.VEHICLE_POSITIONS.name in caps) {
                ProfileConnectionMode.LIVE_ADAPTER
            } else {
                ProfileConnectionMode.LOCAL_SCHEDULE_ONLY
            }
        }

        private fun Map<String, Any?>.str(vararg keys: String): String {
            for (key in keys) {
                val value = this[key] ?: continue
                val text = value.toString().trim()
                if (text.isNotEmpty() && text != "null") return text
            }
            return ""
        }

        private fun Map<String, Any?>.bool(key: String, default: Boolean): Boolean {
            val value = this[key] ?: return default
            return when (value) {
                is Boolean -> value
                is String -> value.equals("true", true)
                else -> default
            }
        }

        private fun Map<String, Any?>.stringList(key: String): List<String> {
            val value = this[key] ?: return emptyList()
            return when (value) {
                is List<*> -> value.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                is String -> value.split(',').map { it.trim() }.filter(String::isNotEmpty)
                else -> emptyList()
            }
        }
    }
}

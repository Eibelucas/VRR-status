package de.luca.mitfahrt.shared.transit

const val REGION_PROFILE_SCHEMA_VERSION = 1

/** Describes how a source entry in a [RegionProfile] obtains its data. */
enum class ProfileConnectionMode {
    LIVE_ADAPTER,
    LOCAL_SCHEDULE_ONLY,
    FICTIONAL_PREVIEW_NOT_LIVE
}

/** Declarative source configuration inside a [RegionProfile] (no executable code). */
data class SourceProfileEntry(
    val descriptor: SourceDescriptor,
    val connectionMode: ProfileConnectionMode,
    val enabledByDefault: Boolean = true,
    val notes: String = ""
)

/**
 * Declarative, schema-versioned profile describing an operating region and its allowed data sources.
 *
 * Regions declare capabilities explicitly so unsupported features (such as live vehicle maps in
 * regions without verified vehicle telemetry) are hidden consistently.
 */
data class RegionProfile(
    val id: String,
    val displayName: String,
    val cityLabel: String,
    val schemaVersion: Int = REGION_PROFILE_SCHEMA_VERSION,
    val sources: List<SourceProfileEntry>,
    val predictionPriority: List<String> = emptyList(),
    val schedulePriority: List<String> = emptyList(),
    val vehiclePositionPriority: List<String> = emptyList()
) {
    fun descriptors(): List<SourceDescriptor> = sources.map { it.descriptor }

    fun entryFor(sourceId: String): SourceProfileEntry? =
        sources.firstOrNull { it.descriptor.id == sourceId }

    fun toPolicy(disabledSources: Set<String> = emptySet()): SourcePolicy {
        val defaultDisabled = sources
            .filterNot { it.enabledByDefault }
            .map { it.descriptor.id }
            .toSet()
        return SourcePolicy(
            disabledSources = defaultDisabled + disabledSources,
            predictionPriority = predictionPriority,
            schedulePriority = schedulePriority,
            vehiclePositionPriority = vehiclePositionPriority
        )
    }

    fun supportsVehiclePositions(policy: SourcePolicy = toPolicy()): Boolean =
        sources.any { entry ->
            entry.descriptor.id !in policy.disabledSources &&
                SourceCapability.VEHICLE_POSITIONS in entry.descriptor.capabilities
        }

    fun liveMapAllowed(policy: SourcePolicy = toPolicy()): Boolean =
        supportsVehiclePositions(policy)
}

/** Built-in declarative region profiles for Mönchengladbach, Köln, Düsseldorf, and local schedules. */
object BuiltInRegionProfiles {
    val MOENCHENGLADBACH = RegionProfile(
        id = "de-mg",
        displayName = "Mönchengladbach (NEW & VRR)",
        cityLabel = "Mönchengladbach",
        sources = listOf(
            SourceProfileEntry(
                descriptor = TransitSources.vrrEfa(regionId = "de-mg"),
                connectionMode = ProfileConnectionMode.LIVE_ADAPTER,
                notes = "VRR EFA für Haltestellen, Planzeiten, Prognosen, Ausfälle und Linienwege."
            ),
            SourceProfileEntry(
                descriptor = TransitSources.newVehicles(regionId = "de-mg"),
                connectionMode = ProfileConnectionMode.LIVE_ADAPTER,
                notes = "NEW-Fahrzeugpositionen für Livekarte und Bus-Ortung."
            ),
            SourceProfileEntry(
                descriptor = TransitSources.localOfflineTimetable(regionId = "de-mg"),
                connectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
                notes = "Lokale Offline-/GTFS-Planzeiten ohne Live-Prognose."
            )
        ),
        predictionPriority = listOf(TransitSources.VRR_EFA_ID),
        schedulePriority = listOf(TransitSources.VRR_EFA_ID, TransitSources.LOCAL_OFFLINE_TIMETABLE_ID),
        vehiclePositionPriority = listOf(TransitSources.NEW_VEHICLES_ID)
    )

    val KOELN = RegionProfile(
        id = "de-k",
        displayName = "Köln (KVB & VRS)",
        cityLabel = "Köln",
        sources = listOf(
            SourceProfileEntry(
                descriptor = SourceDescriptor(
                    id = TransitSources.VRS_REALTIME_ID,
                    displayName = "VRS Soll/Ist (Testdaten)",
                    regionId = "de-k",
                    operatorId = null,
                    kind = SourceKind.FEDERATION_REALTIME,
                    capabilities = setOf(
                        SourceCapability.STOPS_AND_SCHEDULE,
                        SourceCapability.PREDICTIONS,
                        SourceCapability.CANCELLATIONS
                    )
                ),
                connectionMode = ProfileConnectionMode.FICTIONAL_PREVIEW_NOT_LIVE,
                notes = "VRS noch nicht produktiv angebunden; keine Fahrzeugpositionen."
            ),
            SourceProfileEntry(
                descriptor = SourceDescriptor(
                    id = TransitSources.KVB_INFRASTRUCTURE_ID,
                    displayName = "KVB Hinweise (Nutzungsrechte offen)",
                    regionId = "de-k",
                    operatorId = "kvb",
                    kind = SourceKind.OPERATOR_REALTIME,
                    capabilities = emptySet()
                ),
                connectionMode = ProfileConnectionMode.FICTIONAL_PREVIEW_NOT_LIVE,
                notes = "KVB-Livefeed und Nutzungsrechte offen."
            ),
            SourceProfileEntry(
                descriptor = SourceDescriptor(
                    id = TransitSources.LOCAL_GTFS_KOELN_ID,
                    displayName = "Lokaler Fahrplan Köln (GTFS/Offline)",
                    regionId = "de-k",
                    operatorId = null,
                    kind = SourceKind.LOCAL_SCHEDULE,
                    capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
                ),
                connectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
                notes = "Lokale Fahrplandaten ohne VRR-Rückfall."
            )
        ),
        predictionPriority = listOf(TransitSources.VRS_REALTIME_ID),
        schedulePriority = listOf(TransitSources.VRS_REALTIME_ID, TransitSources.LOCAL_GTFS_KOELN_ID),
        vehiclePositionPriority = emptyList()
    )

    val DUESSELDORF = RegionProfile(
        id = "de-d",
        displayName = "Düsseldorf (Rheinbahn & VRR)",
        cityLabel = "Düsseldorf",
        sources = listOf(
            SourceProfileEntry(
                descriptor = TransitSources.vrrEfa(regionId = "de-d"),
                connectionMode = ProfileConnectionMode.LIVE_ADAPTER,
                notes = "VRR EFA für Rheinbahn/Düsseldorf ohne Fahrzeugpositionen."
            ),
            SourceProfileEntry(
                descriptor = SourceDescriptor(
                    id = TransitSources.RHEINBAHN_OPERATOR_ID,
                    displayName = "Rheinbahn Direktdaten (offen)",
                    regionId = "de-d",
                    operatorId = "rheinbahn",
                    kind = SourceKind.OPERATOR_REALTIME,
                    capabilities = emptySet()
                ),
                connectionMode = ProfileConnectionMode.FICTIONAL_PREVIEW_NOT_LIVE,
                notes = "Direktfeed und Rechte noch offen; keine Fahrzeugpositionen."
            ),
            SourceProfileEntry(
                descriptor = SourceDescriptor(
                    id = TransitSources.LOCAL_GTFS_DUESSELDORF_ID,
                    displayName = "Lokaler Fahrplan Düsseldorf (GTFS/Offline)",
                    regionId = "de-d",
                    operatorId = null,
                    kind = SourceKind.LOCAL_SCHEDULE,
                    capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
                ),
                connectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
                notes = "Lokale Fahrplandaten als Fallback ohne VRR."
            )
        ),
        predictionPriority = listOf(TransitSources.VRR_EFA_ID),
        schedulePriority = listOf(TransitSources.VRR_EFA_ID, TransitSources.LOCAL_GTFS_DUESSELDORF_ID),
        vehiclePositionPriority = emptyList()
    )

    val LOCAL_ONLY = RegionProfile(
        id = "local-only",
        displayName = "Nur lokaler Fahrplan",
        cityLabel = "Lokal / Offline",
        sources = listOf(
            SourceProfileEntry(
                descriptor = TransitSources.localGtfsImport(regionId = "local-only"),
                connectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
                notes = "Importierter lokaler GTFS-Fahrplan (nur Planzeiten, offline)."
            ),
            SourceProfileEntry(
                descriptor = TransitSources.localOfflineTimetable(regionId = "local-only"),
                connectionMode = ProfileConnectionMode.LOCAL_SCHEDULE_ONLY,
                notes = "Rein lokaler Fahrplan ohne VRR- oder Live-Abfragen."
            )
        ),
        predictionPriority = emptyList(),
        schedulePriority = listOf(
            TransitSources.LOCAL_GTFS_IMPORT_ID,
            TransitSources.LOCAL_OFFLINE_TIMETABLE_ID
        ),
        vehiclePositionPriority = emptyList()
    )

    val all: List<RegionProfile> = listOf(
        MOENCHENGLADBACH,
        KOELN,
        DUESSELDORF,
        LOCAL_ONLY
    )

    fun byId(id: String?): RegionProfile {
        val normalized = id?.trim()?.lowercase().orEmpty()
        if (normalized.isBlank()) return MOENCHENGLADBACH
        return all.firstOrNull { it.id == normalized } ?: MOENCHENGLADBACH
    }
}

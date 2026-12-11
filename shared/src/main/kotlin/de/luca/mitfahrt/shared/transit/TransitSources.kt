package de.luca.mitfahrt.shared.transit

/** Exception thrown by a gated source client when its source is disabled by user policy. */
class SourceDisabledException(
    val sourceId: String,
    message: String = "Datenquelle $sourceId ist deaktiviert."
) : IllegalStateException(message)

/** Canonical source IDs, setting keys, and descriptors shared across phone and watch. */
object TransitSources {
    const val VRR_EFA_ID = "vrr-efa"
    const val NEW_VEHICLES_ID = "new-vehicles"
    const val LOCAL_OFFLINE_TIMETABLE_ID = "local-offline-timetable"
    const val LOCAL_GTFS_IMPORT_ID = "local-gtfs-import"
    const val LOCAL_GTFS_KOELN_ID = "local-gtfs-koeln"
    const val LOCAL_GTFS_DUESSELDORF_ID = "local-gtfs-duesseldorf"
    const val RHEINBAHN_OPERATOR_ID = "rheinbahn-operator"
    const val DEVICE_LOCATION_ID = "device-location"
    const val DEMO_ID = "demo"

    const val SETTING_VRR_ENABLED = "source_vrr_enabled"
    const val SETTING_REGION_ID = "region_profile_id"

    fun vrrEfa(regionId: String = "de-mg"): SourceDescriptor = SourceDescriptor(
        id = VRR_EFA_ID,
        displayName = "VRR live",
        regionId = regionId,
        operatorId = null,
        kind = SourceKind.FEDERATION_REALTIME,
        capabilities = setOf(
            SourceCapability.STOPS_AND_SCHEDULE,
            SourceCapability.PREDICTIONS,
            SourceCapability.CANCELLATIONS,
            SourceCapability.ROUTE_GEOMETRY
        )
    )

    fun newVehicles(regionId: String = "de-mg"): SourceDescriptor = SourceDescriptor(
        id = NEW_VEHICLES_ID,
        displayName = "NEW-Fahrzeugdaten",
        regionId = regionId,
        operatorId = "new",
        kind = SourceKind.OPERATOR_REALTIME,
        capabilities = setOf(SourceCapability.VEHICLE_POSITIONS)
    )

    fun localOfflineTimetable(regionId: String = "de-mg"): SourceDescriptor = SourceDescriptor(
        id = LOCAL_OFFLINE_TIMETABLE_ID,
        displayName = "Lokaler Fahrplan",
        regionId = regionId,
        operatorId = null,
        kind = SourceKind.LOCAL_SCHEDULE,
        capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
    )

    fun localGtfs(
        sourceId: String = LOCAL_GTFS_IMPORT_ID,
        regionId: String = "local-only",
        displayName: String = "Lokaler GTFS-Fahrplan"
    ): SourceDescriptor = SourceDescriptor(
        id = sourceId,
        displayName = displayName,
        regionId = regionId,
        operatorId = null,
        kind = SourceKind.LOCAL_SCHEDULE,
        capabilities = setOf(SourceCapability.STOPS_AND_SCHEDULE)
    )

    fun localGtfsImport(
        regionId: String = "local-only",
        displayName: String = "Lokaler GTFS-Fahrplan"
    ): SourceDescriptor = localGtfs(LOCAL_GTFS_IMPORT_ID, regionId, displayName)

    fun deviceLocation(regionId: String = "de-mg"): SourceDescriptor = SourceDescriptor(
        id = DEVICE_LOCATION_ID,
        displayName = "Handy-Standort",
        regionId = regionId,
        operatorId = null,
        kind = SourceKind.DEVICE_LOCATION,
        capabilities = emptySet()
    )

    fun demo(regionId: String = "demo"): SourceDescriptor = SourceDescriptor(
        id = DEMO_ID,
        displayName = "Demo",
        regionId = regionId,
        operatorId = null,
        kind = SourceKind.DEMO,
        capabilities = setOf(
            SourceCapability.STOPS_AND_SCHEDULE,
            SourceCapability.PREDICTIONS
        )
    )
}

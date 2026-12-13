package de.luca.mitfahrt.data.gtfs

/** Only for UI tests. Contains one route, two stops and a single fixed service date. */
internal fun sampleTimetable(name: String) = java.io.ByteArrayOutputStream().also { bytes ->
    java.util.zip.ZipOutputStream(bytes).use { zip ->
        mapOf(
            "agency.txt" to "agency_name,agency_timezone\nMusterstadt,Europe/Berlin",
            "stops.txt" to "stop_id,stop_name\na,$name\nb,Südplatz",
            "routes.txt" to "route_id,route_short_name\nr,F10",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\nr,s,t,Südplatz",
            "stop_times.txt" to "trip_id,departure_time,stop_id,stop_sequence\nt,09:10:00,a,1\nt,09:20:00,b,2",
            "calendar_dates.txt" to "service_id,date,exception_type\ns,20261210,1"
        ).forEach { (entry, csv) ->
            zip.putNextEntry(java.util.zip.ZipEntry(entry))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
    }
}.toByteArray()

package de.luca.mitfahrt.data

import android.content.Context
import android.content.SharedPreferences
import de.luca.mitfahrt.shared.transit.BuiltInRegionProfiles
import de.luca.mitfahrt.shared.transit.RegionProfile
import de.luca.mitfahrt.shared.transit.SourcePolicy
import de.luca.mitfahrt.shared.transit.TransitSources
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

enum class SettingKind { BOOLEAN, CHOICE, NUMBER, TEXT }
data class SettingChoice(val value: String, val label: String)
data class SettingDefinition(
    val key: String, val title: String, val group: String, val default: String,
    val kind: SettingKind, val choices: List<SettingChoice> = emptyList(),
    val range: IntRange = 0..100, val advanced: Boolean = false, val hint: String = ""
) {
    fun clean(value: String): String? {
        // Template texts keep trailing spaces while typing; other values are trimmed as before.
        val text = if (key.startsWith("tpl_")) value else value.trim()
        if (text.length > 4096 || text.any { it == '\u0000' }) return null
        if (key == TransitSources.SETTING_REGION_ID && text.startsWith("custom:"))
            return text.takeIf { CustomSourceProfilesStore.validId(it.removePrefix("custom:")) }
        return when (kind) {
            SettingKind.BOOLEAN -> text.takeIf { it == "true" || it == "false" }
            SettingKind.CHOICE -> (SettingsMigration.choice(key, text) ?: text).takeIf { v -> choices.any { it.value == v } }
            SettingKind.NUMBER -> text.toIntOrNull()?.takeIf { it in range }?.toString()
            SettingKind.TEXT -> when (key) {
                "quiet_start", "quiet_end" -> runCatching { LocalTime.parse(text).toString() }.getOrNull()
                "routes_free_dates" -> runCatching {
                    text.split(',').map(String::trim).filter(String::isNotEmpty).distinct().take(365)
                        .map { LocalDate.parse(it).toString() }.joinToString(",")
                }.getOrNull()
                "alert_leads" -> text.split(',').mapNotNull { it.trim().toIntOrNull() }
                    .filter { it in listOf(60, 120, 180, 300) }.distinct().sortedDescending()
                    .takeIf { it.isNotEmpty() }?.joinToString(",")
                "trip_excluded_stops" -> ExcludedTripStops.encode(ExcludedTripStops.decode(text))
                "trip_preferred_lines" -> TripResultPreferences.lines(text).joinToString(", ")
                "line_route_colors" -> TransitColors.encode(TransitColors.decode(text))
                "accent_hex" -> text.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }
                // "nearby" and "favorites" moved to the "In der Nähe" tab; they are dropped from the start page.
                "home_cards" -> text.split(',').map(String::trim)
                    .filter { it in SettingsMigration.HOME_CARDS }
                    .distinct().joinToString(",")
                "nav_order" -> text.split(',').map(String::trim).map { SettingsMigration.TAB_ALIASES[it] ?: it }
                    .filter { it in SettingsMigration.TABS }
                    .distinct().let { (it + SettingsMigration.TABS).distinct().joinToString(",") }
                "trip_modes" -> text.split(',').map(String::trim).filter { it in TripSettings.MODES }
                    .distinct().takeIf { it.isNotEmpty() }?.joinToString(",")
                "notification_actions" -> text.split(',').map(String::trim).filter { it in listOf("board", "arrival", "stop", "map") }
                    .distinct().take(3).joinToString(",")
                "watch_actions" -> text.split(',').map(String::trim).filter { it in listOf("board", "arrival", "target", "stop") }
                    .distinct().joinToString(",")
                "report_fields" -> (text.split(',').map(String::trim).filter { it in listOf("line", "route", "date", "operator_times", "own_arrival", "sources") } + "sources")
                    .distinct().joinToString(",")
                "ha_webhook_events" -> text.split(',').map(String::trim)
                    .filter { it in listOf("ride_started", "exit_approaching", "ride_ended") }
                    .distinct().joinToString(",")
                "analytics_endpoint", "ha_webhook_url" -> text.takeIf { v -> v.none { it.isISOControl() } }
                else -> if (key.startsWith("tpl_")) TextTemplates.clean(text, TextTemplates.slots.firstOrNull { it.key == key }?.maxLength ?: 120) else text
            }
        }
    }
}

/** Values of earlier versions that are mapped instead of being dropped. */
object SettingsMigration {
    /** Bottom navigation since the journey planner: "Fahrt" became "Start", "Haltestellen" became "In der Nähe". */
    val TABS = listOf("home", "nearby", "reports")
    val TAB_ALIASES = mapOf("ride" to "home", "stops" to "nearby")
    val HOME_CARDS = listOf("planned", "school", "suggestions", "last", "map")
    private val CHOICES = mapOf("start_page" to mapOf("ride" to "home", "stops" to "nearby"))
    fun choice(key: String, value: String): String? = CHOICES[key]?.get(value)
}

/** One catalog is used for validation, search, reset and the controls themselves. */
object SettingsCatalog {
    val groups = linkedMapOf(
        "home" to "Startseite", "trip" to "Verbindungssuche", "nearby" to "In der Nähe", "routes" to "Routen & Alltag", "live" to "Abfahrten & Live-Daten",
        "map" to "Buskarte", "alerts" to "Hinweise & Vibration", "nowbar" to "Now Bar & Widgets",
        "watch" to "Watch", "reports" to "Ankunft & Belege", "automation" to "Erkennung & Vorschläge",
        "appearance" to "Darstellung", "privacy" to "Daten & Datenschutz", "updates" to "Updates"
    )
    private fun b(key: String, title: String, group: String, default: Boolean, advanced: Boolean = false, hint: String = "") =
        SettingDefinition(key, title, group, default.toString(), SettingKind.BOOLEAN, advanced = advanced, hint = hint)
    private fun c(key: String, title: String, group: String, default: String, vararg choices: Pair<String, String>, advanced: Boolean = false) =
        SettingDefinition(key, title, group, default, SettingKind.CHOICE, choices.map { SettingChoice(it.first, it.second) }, advanced = advanced)
    private fun n(key: String, title: String, group: String, default: Int, range: IntRange, advanced: Boolean = false, hint: String = "") =
        SettingDefinition(key, title, group, default.toString(), SettingKind.NUMBER, range = range, advanced = advanced, hint = hint)
    private fun t(key: String, title: String, group: String, default: String = "", advanced: Boolean = true, hint: String = "") =
        SettingDefinition(key, title, group, default, SettingKind.TEXT, advanced = advanced, hint = hint)

    val definitions: List<SettingDefinition> = listOf(
        c("start_page", "Beim Öffnen anzeigen", "home", "home", "home" to "Start", "nearby" to "In der Nähe", "routes" to "Eigene Routen", "map" to "Karte"),
        t("home_cards", "Unter der Suche & Reihenfolge", "home", "planned,school,suggestions", false, "Ein Bereich erscheint nur, wenn es etwas anzuzeigen gibt."),
        b("manual_only", "Nur eigene Haltestellen & Routen", "home", false),
        b("trip_my_location", "„Mein Standort“ als Start", "trip", true, hint = "Nur wenn der Standort freigegeben ist."),
        c("trip_route_type", "Verbindungen bevorzugen", "trip", "leasttime", "leasttime" to "Schnellste", "leastinterchange" to "Wenig Umstiege", "leastwalking" to "Wenig Fußweg"),
        c("trip_max_changes", "Umstiege höchstens", "trip", "any", "any" to "Beliebig", "0" to "Nur direkt", "1" to "1", "2" to "2", "3" to "3"),
        c("trip_walk_speed", "Gehgeschwindigkeit", "trip", "normal", "slow" to "Langsam", "normal" to "Normal", "fast" to "Schnell"),
        n("trip_walking_speed", "Eigene Gehgeschwindigkeit in cm/s", "trip", 0, 0..220, true, "0 verwendet die Stufe oben. Jeder Wert im Bereich ist frei einstellbar."),
        n("trip_transfer_buffer", "Extra Zeit beim Umsteigen", "trip", 0, 0..20, hint = "Minuten zusätzlich zum Fußweg."),
        t("trip_preferred_lines", "Wunschlinien", "trip", hint = "Liniennummern durch Kommas getrennt eintragen."),
        t("trip_excluded_stops", "Haltestellen bei der Suche meiden", "trip"),
        t("line_route_colors", "Eigene Linienfarben", "appearance"),
        c("trip_max_walk", "Fußweg zur Haltestelle höchstens", "trip", "default", "default" to "Wie VRR", "5" to "5 Min", "10" to "10 Min", "15" to "15 Min", "20" to "20 Min", "30" to "30 Min"),
        t("trip_modes", "Verkehrsmittel", "trip", "train,light_rail,bus,on_demand,other", false, "Mindestens ein Verkehrsmittel."),
        b("trip_no_stairs", "Ohne Treppen", "trip", false),
        b("trip_no_escalators", "Ohne Rolltreppen", "trip", false),
        b("trip_low_floor", "Niederflurfahrzeuge", "trip", false),
        b("trip_wheelchair", "Für Rollstuhl geeignet", "trip", false),
        n("nearby_radius", "Suchradius in Metern", "nearby", 500, 100..3000),
        b("nearby_expand", "Suchradius bei Bedarf erweitern", "nearby", true),
        n("departure_count", "Abfahrten pro Haltestelle", "nearby", 5, 1..15),
        c("stop_sort", "Haltestellen sortieren", "nearby", "distance", "distance" to "Entfernung", "departure" to "Nächste Abfahrt", "manual" to "Eigene Reihenfolge"),
        c("nearby_view", "Ansicht", "nearby", "list", "list" to "Liste", "map" to "Karte"),
        t("excluded_stops", "Ausgeblendete Haltestellen", "nearby", hint = "Haltestellenkennungen, durch Kommas getrennt."),
        t("preferred_stops", "Bevorzugte Haltestellen", "nearby", hint = "Haltestellenkennungen in der gewünschten Reihenfolge."),
        b("calendar_enabled", "NRW-Schulkalender berücksichtigen", "routes", true),
        b("routes_school_paused", "Schulrouten pausieren", "routes", false),
        t("routes_free_dates", "Eigene freie Tage", "routes", hint = "Datum als JJJJ-MM-TT, mehrere Tage durch Kommas getrennt."),
        n("routes_default_walk_minutes", "Fußweg in Minuten", "routes", 5, 0..60),
        n("routes_default_buffer_minutes", "Zeitpuffer in Minuten", "routes", 2, 0..30),
        n("routes_visible_count", "Routen auf der Startseite", "routes", 3, 1..24, true),
        c("refresh_mode", "Aktualisierung", "live", "balanced", "frequent" to "Häufig", "balanced" to "Ausgewogen", "saving" to "Sparsam"),
        c("refresh_waiting", "Beim Warten aktualisieren", "live", "15", "15" to "Alle 15 Sekunden", "30" to "Alle 30 Sekunden", "60" to "Jede Minute", "120" to "Alle 2 Minuten", advanced = true),
        c("refresh_riding", "Unterwegs aktualisieren", "live", "30", "15" to "Alle 15 Sekunden", "30" to "Alle 30 Sekunden", "60" to "Jede Minute", "120" to "Alle 2 Minuten", advanced = true),
        c("time_display", "Abfahrtszeit anzeigen", "live", "both", "minutes" to "Restminuten", "clock" to "Uhrzeit", "both" to "Beides"),
        c("delay_display", "Verspätung anzeigen", "live", "minutes", "minutes" to "+ Minuten", "times" to "Plan & Prognose"),
        b("live_only", "Abfahrten ohne Live-Zeit ausblenden", "live", false),
        b("show_cancelled", "Ausgefallene Fahrten anzeigen", "live", true),
        t("line_allow", "Erlaubte Linien", "live", hint = "Liniennummern durch Kommas trennen."),
        t("line_block", "Ausgeblendete Linien", "live", hint = "Linien durch Kommas trennen."),
        c("transport_filter", "Verkehrsmittel", "live", "all", "all" to "Alle", "bus" to "Bus", "rail" to "Bahn"),
        c("data_detail", "Quellenanzeige", "live", "compact", "compact" to "Kompakt", "full" to "Ausführlich", advanced = true),
        b("map_waiting", "Karte beim Warten", "map", true),
        b("map_onboard", "Karte während der Fahrt", "map", true),
        b("map_home", "Karte auf der Startseite", "map", false),
        c("map_camera", "Kartenausschnitt", "map", "bus", "bus" to "Bus folgen", "boarding" to "Einstieg", "route" to "Strecke"),
        n("map_zoom", "Standardzoom", "map", 15, 10..19, true),
        c("map_follow_resume", "Bus nach Verschieben wieder folgen", "map", "30", "0" to "Nur manuell", "15" to "Nach 15 Sekunden", "30" to "Nach 30 Sekunden", "60" to "Nach einer Minute", advanced = true),
        b("map_stops", "Haltestellen auf der Karte", "map", true),
        b("map_route", "Verfügbaren Linienverlauf anzeigen", "map", true),
        b("map_other_buses", "Andere passende Busse anzeigen", "map", false, true),
        b("vehicle_auto", "Fahrzeug automatisch erkennen", "map", true,
            hint = "Vergleicht Linie, Richtung und Bewegung lokal auf dem Handy. Standortdaten verlassen das Gerät nicht."),
        c("vehicle_auto_mode", "Erkanntes Fahrzeug", "map", "assign", "assign" to "Direkt anzeigen", "ask" to "Erst nachfragen", advanced = true),
        b("boarding_auto", "Einstieg und Ausstieg selbst erkennen", "automation", true,
            hint = "Wechselt bei einer begleiteten Fahrt von Warten zu Im Bus, wenn Handy und Bus sich mehrfach gemeinsam bewegen. Du kannst jederzeit korrigieren."),
        c("auto_switch_bus", "Anderen Bus erkennen", "automation", "ask",
            "ask" to "Nachfragen", "auto" to "Automatisch wechseln", "off" to "Aus"),
        b("gps_travel_time", "Restzeit aus Position berechnen", "map", true,
            hint = "Nutzt den gewählten oder zugeordneten Bus, im Bus auch dein GPS, und die Fahrzeiten des Fahrplans. Als berechnet gekennzeichnet."),
        b("gps_next_stop", "Nächsten Halt auch per GPS erkennen", "map", true, true,
            "Erst wenn du im Bus bist. Berechnete Restzeiten lassen sich separat einschalten."),
        c("map_theme", "Kartendarstellung", "map", "system", "system" to "Wie App", "light" to "Hell", "dark" to "Dunkel"),
        c("map_external", "Externe Karten-App", "map", "chooser", "chooser" to "Jedes Mal wählen", "google" to "Google Maps", "osm" to "OpenStreetMap"),
        c("map_cache_mb", "Kartenspeicher", "map", "64", "16" to "16 MB", "32" to "32 MB", "64" to "64 MB", "128" to "128 MB", advanced = true),
        c("map_size", "Kartenhöhe", "map", "normal", "normal" to "Normal", "large" to "Groß"),
        b("alert_arrival", "Bus kommt", "alerts", true),
        t("alert_leads", "Vorwarnungen in Sekunden", "alerts", "60", false, "60, 120, 180 oder 300; mehrere Werte durch Kommas trennen."),
        b("alert_walking", "Ans Losgehen erinnern", "alerts", false),
        b("alert_delay", "Neue Verspätungen melden", "alerts", false),
        n("delay_threshold", "Verspätung melden ab Minuten", "alerts", 5, 1..60),
        n("delay_change", "Erneut melden bei Änderung um Minuten", "alerts", 3, 1..30, true),
        b("alert_cancelled", "Ausfall melden", "alerts", true),
        b("alert_exit", "Ans Aussteigen erinnern", "alerts", true),
        b("exit_countdown_haptics", "Halte-Countdown vibrieren (3-2-1 Halte vorher)", "alerts", true,
            hint = "Vibriert 3 und 2 Halte vor dem Ausstieg nur bei sicherem GPS oder frischer Prognose."),
        b("forecast_fusion", "VRR- mit NEW-Fahrzeugverspätung abgleichen", "live", true,
            hint = "Zeigt einen Hinweis, wenn der bestätigte NEW-Bus mindestens 3 Minuten von der VRR-Prognose abweicht."),
        b("offline_prefetch", "Stammhaltestellen im WLAN offline vorladen", "live", true,
            hint = "Lädt einmal täglich im WLAN die Fahrpläne deiner aktiven Routen für Funklöcher vor."),
        b(TransitSources.SETTING_VRR_ENABLED, "VRR als Datenquelle verwenden", "live", true,
            hint = "Wenn ausgeschaltet, gehen keine Abfragen an den VRR und alte VRR-Cachewerte werden ausgeblendet. Lokale Fahrpläne und zulässige NEW-Fahrzeugdaten bleiben nutzbar."),
        c(
            TransitSources.SETTING_REGION_ID,
            "Betriebsgebiet",
            "live",
            BuiltInRegionProfiles.MOENCHENGLADBACH.id,
            *BuiltInRegionProfiles.all.map { it.id to it.displayName }.toTypedArray()
        ),
        c("alert_target", "Vibration auf", "alerts", "both", "phone" to "Handy", "watch" to "Watch", "both" to "Beiden Geräten", "auto" to "Watch, wenn verbunden"),
        c("vibration_arrival", "Vibration: Bus kommt", "alerts", "double", "short" to "Kurz", "double" to "Zweimal", "long" to "Lang", "off" to "Aus", advanced = true),
        c("vibration_exit", "Vibration: Aussteigen", "alerts", "long", "short" to "Kurz", "double" to "Zweimal", "long" to "Lang", "off" to "Aus", advanced = true),
        c("vibration_walking", "Vibration: Losgehen", "alerts", "short", "short" to "Kurz", "double" to "Zweimal", "long" to "Lang", "off" to "Aus", advanced = true),
        c("vibration_delay", "Vibration: Verspätung", "alerts", "double", "short" to "Kurz", "double" to "Zweimal", "long" to "Lang", "off" to "Aus", advanced = true),
        c("vibration_cancelled", "Vibration: Ausfall", "alerts", "long", "short" to "Kurz", "double" to "Zweimal", "long" to "Lang", "off" to "Aus", advanced = true),
        b("quiet_enabled", "Ruhezeiten", "alerts", false),
        t("quiet_start", "Ruhezeit ab", "alerts", "22:00", false, "Stunden:Minuten"),
        t("quiet_end", "Ruhezeit bis", "alerts", "07:00", false, "Stunden:Minuten"),
        b("quiet_critical", "Wichtige Störungen in Ruhezeiten melden", "alerts", false, true),
        b("nowbar_enabled", "Now Bar verwenden", "nowbar", true),
        c("nowbar_content", "Now-Bar-Anzeige", "nowbar", "full", "full" to "Alle Fahrtdetails", "line" to "Linie & Ziel", "time" to "Zeit", "next" to "Nächster Halt"),
        t("notification_actions", "Aktionen in der Benachrichtigung", "nowbar", "board,arrival,stop", hint = "board, arrival, map, stop; maximal drei Aktionen."),
        b("lockscreen_details", "Fahrtdetails auf dem Sperrbildschirm", "nowbar", true),
        b("notification_map", "Buskarte auf Sperrbildschirm & Now Bar", "nowbar", true,
            hint = "Zeigt die Live-Buskarte in der erweiterten Now Bar und als Karte auf dem Sperrbildschirm."),
        c("battery_saver", "Akku sparen bei langen Fahrten", "live", "off", "off" to "Aus", "long" to "Bei Fahrten über 20 Minuten", "always" to "Immer"),
        c("announce_stops", "Nächsten Halt ansagen", "alerts", "off", "off" to "Aus", "headphones" to "Nur über Kopfhörer", "always" to "Immer"),
        c("exit_audio", "Ausstieg zusätzlich ansagen", "alerts", "off", "off" to "Aus", "headphones" to "Nur über Kopfhörer", "always" to "Immer"),
        b("notification_position", "Busposition in der Benachrichtigung", "nowbar", true,
            hint = "Kurz, wie weit dein zugeordneter Bus entfernt ist. Nur frische NEW-Positionen."),
        b("templates_enabled", "Eigene Texte verwenden", "nowbar", false,
            hint = "Texte für Now Bar, Benachrichtigung und Buskarten-Widget aus Platzhaltern wie {linie}. Bearbeiten unter Einstellungen, Eigene Texte."),
        t("tpl_nowbar_title_wait", "Eigener Text: Titel beim Warten", "nowbar"),
        t("tpl_nowbar_text_wait", "Eigener Text: Text beim Warten", "nowbar"),
        t("tpl_nowbar_title_ride", "Eigener Text: Titel im Bus", "nowbar"),
        t("tpl_nowbar_text_ride", "Eigener Text: Text im Bus", "nowbar"),
        t("tpl_nowbar_chip", "Eigener Text: Kurztext Now Bar", "nowbar"),
        t("tpl_mapwidget_title", "Eigener Text: Buskarten-Widget Titel", "nowbar"),
        t("tpl_mapwidget_status", "Eigener Text: Buskarten-Widget Zeile", "nowbar"),
        c("widget_kind", "Widget-Inhalt", "nowbar", "active", "stop" to "Haltestelle", "route" to "Eigene Route", "smart_route" to "Nächste Route", "active" to "Aktive Fahrt"),
        t("widget_stop_id", "Widget-Haltestelle", "nowbar", hint = "Kennung einer gespeicherten Haltestelle."),
        t("widget_route_id", "Widget-Route", "nowbar", hint = "Kennung einer eigenen Route."),
        c("widget_action", "Beim Antippen des Widgets", "nowbar", "preview", "preview" to "Vorschau", "departures" to "Haltestellen", "ride" to "Aktive Fahrt", "map" to "Karte"),
        c("widget_theme", "Widget-Darstellung", "nowbar", "system", "system" to "Wie App", "dark" to "Dunkel", "light" to "Hell"),
        n("widget_opacity", "Widget-Deckkraft in Prozent", "nowbar", 100, 20..100, true),
        n("widget_count", "Abfahrten im Widget", "nowbar", 3, 1..5, true),
        c("watch_start", "Watch-Startansicht", "watch", "active", "active" to "Aktive Fahrt", "map" to "Live-Karte", "routes" to "Eigene Routen", "favorites" to "Favoriten"),
        c("watch_detail", "Watch-Anzeige", "watch", "detail", "large" to "Große Zeit", "detail" to "Ausführlich"),
        c("watch_tile", "Watch-Kachel", "watch", "active", "active" to "Aktive Fahrt", "route" to "Nächste Route", "stop" to "Haltestelle"),
        t("watch_tile_id", "Route oder Haltestelle für Watch-Kachel", "watch"),
        t("watch_actions", "Watch-Schnellaktionen", "watch", "board,arrival,stop", hint = "board, arrival, target, stop"),
        b("watch_show_connection", "Verbindungsstatus anzeigen", "watch", true),
        b("watch_avoid_duplicates", "Doppelte Erinnerungen vermeiden", "watch", false),
        b("arrival_auto", "Eigene Ankunft erkennen", "reports", false),
        n("arrival_radius", "Ankunftsradius in Metern", "reports", 100, 25..500),
        b("arrival_confirm", "Erkannte Ankunft bestätigen", "reports", true),
        b("arrival_store", "Eigene Ankunft speichern", "reports", true),
        b("report_auto", "Fahrtbericht automatisch vorbereiten", "reports", true,
            hint = "Zu jeder begleiteten Verbindung entsteht ein Bericht auf dem Gerät. Geteilt wird nur, wenn du es auslöst."),
        b("report_offer", "Bericht bei Verspätung vorschlagen", "reports", true),
        n("report_offer_threshold", "Beleg vorschlagen ab Minuten", "reports", 5, 1..60),
        b("report_personal", "Name & Klasse in Belegen", "reports", false),
        t("report_name", "Name im Beleg", "reports", advanced = false),
        t("report_class", "Klasse im Beleg", "reports", advanced = false),
        c("report_style", "PDF-Darstellung", "reports", "full", "full" to "Alle Halte", "compact" to "Nur Einstieg und Ausstieg"),
        t("report_note", "Zusatznotiz im Beleg", "reports"),
        t("report_fields", "Inhalte des Belegs", "reports", "line,route,date,operator_times,own_arrival,sources", hint = "line, route, date, operator_times, own_arrival, sources"),
        t("report_filename", "Beleg-Dateiname", "reports", "Mitfahrt", hint = "Dateinamen beginnen mit diesem Text."),
        n("report_retention_days", "Belege nach Tagen löschen", "reports", 0, 0..365, true, "0 = behalten"),
        n("arrival_retention_days", "Eigene Ankunft nach Tagen löschen", "reports", 0, 0..365, true, "0 = behalten"),
        b("wifi_detection", "NEW-Hotspot erkennen", "automation", true),
        t("wifi_names", "Bekannte Bus-WLANs", "automation", "NEW-Hotspot", hint = "Namen durch Kommas trennen."),
        b("learn_stops", "Haltestellen vorschlagen", "automation", true),
        b("learn_routes", "Strecken vorschlagen", "automation", true),
        c("suggestion_threshold", "Vorschläge nach Aufrufen", "automation", "3", "3" to "3 Aufrufe", "5" to "5 Aufrufe", "10" to "10 Aufrufe"),
        c("theme", "Helligkeit", "appearance", "system", "system" to "Wie Android", "light" to "Hell", "dark" to "Dunkel"),
        c("accent", "Farben", "appearance", "new", "new" to "NEW Beere", "system" to "Android Systemfarben", "ocean" to "Ozeanblau", "forest" to "Signalgrün", "amber" to "Bernstein", "mono" to "Monochrom", "custom" to "Eigene Akzentfarbe"),
        c("app_icon", "App-Symbol", "appearance", "default", "default" to "Standard (Beere)", "dark" to "Dunkel", "minimal" to "Minimal", "retro" to "Retro"),
        t("accent_hex", "Eigene Akzentfarbe", "appearance", "#B40055", false, "Hex-Farbe, z. B. #B40055"),
        b("oled", "Schwarzer Hintergrund", "appearance", false),
        c("density", "Informationsdichte", "appearance", "normal", "compact" to "Kompakt", "normal" to "Normal", "comfortable" to "Großzügig"),
        n("font_scale", "Schriftgröße in Prozent", "appearance", 100, 85..150),
        b("high_contrast", "Hoher Kontrast", "appearance", false),
        b("reduce_motion", "Weniger Animationen", "appearance", false),
        c("surface_style", "Kartenstil", "appearance", "flat", "flat" to "Flächen", "outlined" to "Umrandungen"),
        t("nav_order", "Navigation & Reihenfolge", "appearance", "home,nearby,reports", hint = "home, nearby, reports"),
        c("location_mode", "Standort verwenden", "privacy", "active", "off" to "Aus", "foreground" to "Bei geöffneter App", "active" to "Auch während aktiver Fahrten"),
        b("history_enabled", "Fahrthistorie speichern", "privacy", true),
        n("history_days", "Fahrthistorie nach Tagen löschen", "privacy", 0, 0..365, true, "0 = behalten"),
        b("trip_history", "Suchverlauf der Verbindungssuche speichern", "privacy", true,
            hint = "Nur Start und Ziel, nie dein Standort. Einträge einzeln löschbar."),
        b("export_personal", "Persönliche Angaben in Sicherungen", "privacy", false, true),
        c("app_language", "App-Sprache", "appearance", "system", "system" to "Wie System", "de" to "Deutsch", "en" to "English"),
        b("analytics_opt_in", "Nutzungs- & Fehlerstatistik (freiwillig)", "privacy", false,
            hint = "Standardmäßig aus. Es werden nur grobe, vorgegebene Zähler ohne Standorte, Haltestellen, Routen, Suchanfragen oder Gerätekennungen gespeichert."),
        t("analytics_endpoint", "Statistik-Endpunkt (eigenes Ziel)", "privacy", advanced = true,
            hint = "Optional, nur HTTPS oder lokale Adresse. Ohne Endpunkt bleibt alles lokal. Wird nie exportiert."),
        b("ha_webhook_enabled", "Home Assistant Webhook (freiwillig)", "privacy", false,
            hint = "Sendet nur Ereignisname, Linie und Zeitpunkt an dein eigenes Zuhause. Keine Standorte, keine Hintergrund-Ortung."),
        t("ha_webhook_url", "Home Assistant Webhook-Adresse", "privacy", advanced = true,
            hint = "Nur HTTPS oder lokale/LAN-Adresse. Wird nie exportiert."),
        t("ha_webhook_events", "Home Assistant Ereignisse", "privacy", hint = "ride_started, exit_approaching, ride_ended (durch Kommas getrennt)."),
        c("update_check", "Nach Updates suchen", "updates", "open", "manual" to "Nur manuell", "open" to "Beim Öffnen", "daily" to "Täglich", "weekly" to "Wöchentlich"),
        b("update_wifi_only", "APK nur über WLAN herunterladen", "updates", false),
        b("update_show_changes", "Änderungen vor dem Update anzeigen", "updates", true)
    )
    val byKey = definitions.associateBy { it.key }
    fun clean(values: Map<String, String>): Map<String, String> = values.entries.mapNotNull { (key, value) ->
        byKey[key]?.clean(value)?.let { key to it }
    }.toMap()
}

data class SettingsProfile(
    val id: String, val name: String, val values: Map<String, String> = emptyMap(),
    val scheduled: Boolean = false, val days: Set<Int> = (1..5).toSet(),
    val startMinute: Int = 420, val endMinute: Int = 900
) {
    fun active(now: Instant): Boolean = scheduled && RouteWindow(days, startMinute, endMinute).active(now)
}

data class AppSettings(
    val values: Map<String, String> = emptyMap(),
    val profiles: List<SettingsProfile> = emptyList(),
    val manualProfileId: String = "base", val activeProfileId: String? = null,
    val recentKeys: List<String> = emptyList(), val advanced: Boolean = false,
    val customRegion: RegionProfile? = null
) {
    fun string(key: String, default: String = ""): String = values[key] ?: SettingsCatalog.byKey[key]?.default ?: default
    fun bool(key: String, default: Boolean = false): Boolean = string(key, default.toString()).toBooleanStrictOrNull() ?: default
    fun int(key: String, default: Int = 0): Int = string(key, default.toString()).toIntOrNull() ?: default
    fun csv(key: String): List<String> = string(key).split(',').map(String::trim).filter(String::isNotEmpty)
    val activeProfileName: String get() = profiles.firstOrNull { it.id == activeProfileId }?.name ?: "Standard"
}

object AppSettingsCodec {
    const val MAX_PROFILES = 12
    const val MAX_BYTES = 1_048_576
    fun encode(base: Map<String, String>, profiles: List<SettingsProfile>, manual: String, recent: List<String>, advanced: Boolean): String = JSONObject().apply {
        put("version", 1); put("values", JSONObject(SettingsCatalog.clean(base)))
        put("manual", manual); put("recent", JSONArray(recent.filter { it in SettingsCatalog.byKey }.distinct().take(12)))
        put("advanced", advanced)
        put("profiles", JSONArray(profiles.take(MAX_PROFILES).map { profile -> JSONObject().apply {
            put("id", profile.id); put("name", profile.name.take(40)); put("values", JSONObject(SettingsCatalog.clean(profile.values)))
            put("scheduled", profile.scheduled); put("days", JSONArray(profile.days.sorted()))
            put("start", profile.startMinute); put("end", profile.endMinute)
        } }))
    }.toString()

    fun decode(value: String, now: Instant = Instant.now()): AppSettings {
        require(value.toByteArray().size <= MAX_BYTES)
        val json = JSONObject(value)
        require(json.optInt("version", 1) == 1)
        fun values(obj: JSONObject?): Map<String, String> = if (obj == null) emptyMap() else
            SettingsCatalog.clean(obj.keys().asSequence().associateWith { obj.optString(it) })
        val base = values(json.optJSONObject("values"))
        val array = json.optJSONArray("profiles") ?: JSONArray()
        val profiles = (0 until minOf(array.length(), MAX_PROFILES)).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("id").takeIf { Regex("[a-zA-Z0-9_-]{1,80}").matches(it) } ?: return@mapNotNull null
            val name = obj.optString("name").trim().take(40).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val weekdays = obj.optJSONArray("days") ?: JSONArray((1..5).toList())
            val days = (0 until weekdays.length()).map { weekdays.optInt(it) }.filter { it in 1..7 }.toSet()
            val start = obj.optInt("start", 420).coerceIn(0, 1439)
            val end = obj.optInt("end", 900).coerceIn(0, 1439)
            SettingsProfile(id, name, values(obj.optJSONObject("values")), obj.optBoolean("scheduled", false), days, start, end)
        }.distinctBy { it.id }
        val manual = json.optString("manual", "base").takeIf { it == "base" || it == "auto" || profiles.any { p -> p.id == it } } ?: "base"
        val active = when (manual) { "base" -> null; "auto" -> profiles.firstOrNull { it.active(now) }?.id; else -> manual }
        val recent = json.optJSONArray("recent") ?: JSONArray()
        return AppSettings(base + profiles.firstOrNull { it.id == active }?.values.orEmpty(), profiles, manual, active,
            (0 until recent.length()).map { recent.optString(it) }.filter { it in SettingsCatalog.byKey }.distinct().take(12),
            json.optBoolean("advanced", false))
    }
    internal fun base(json: String): Map<String, String> = JSONObject(json).optJSONObject("values")?.let { obj ->
        SettingsCatalog.clean(obj.keys().asSequence().associateWith { obj.optString(it) })
    }.orEmpty()
}

class AppSettingsStore(context: Context, private val clock: () -> Instant = Instant::now) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val state = mutable.asStateFlow()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    init {
        migrateLegacy()
        mutable.value = read()
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }
    fun current(): AppSettings = read().also { mutable.value = it }
    fun refresh() { mutable.value = read() }
    fun close() { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    @Synchronized fun set(key: String, value: String): Boolean {
        val clean = SettingsCatalog.byKey[key]?.clean(value) ?: return false
        val old = read(); val base = rawBase()
        val active = old.activeProfileId
        val profiles = old.profiles.map { if (it.id == active) it.copy(values = it.values + (key to clean)) else it }
        persist(if (active == null) base + (key to clean) else base, profiles, old.manualProfileId,
            (listOf(key) + old.recentKeys).distinct().take(12), old.advanced)
        return true
    }
    @Synchronized fun setAdvanced(enabled: Boolean) { val old = read(); persist(rawBase(), old.profiles, old.manualProfileId, old.recentKeys, enabled) }
    @Synchronized fun selectProfile(id: String) {
        val old = read()
        if (id != "base" && id != "auto" && old.profiles.none { it.id == id }) return
        persist(rawBase(), old.profiles, id, old.recentKeys, old.advanced)
    }
    @Synchronized fun addProfile(name: String): String? {
        val old = read(); val clean = name.trim().take(40)
        if (clean.isEmpty() || old.profiles.size >= AppSettingsCodec.MAX_PROFILES) return null
        val id = UUID.randomUUID().toString()
        persist(rawBase(), old.profiles + SettingsProfile(id, clean), id, old.recentKeys, old.advanced)
        return id
    }
    @Synchronized fun updateProfile(profile: SettingsProfile): Boolean {
        val old = read()
        if (profile.name.isBlank() || profile.name.length > 40 || !RouteWindow(profile.days, profile.startMinute, profile.endMinute).valid() ||
            old.profiles.none { it.id == profile.id }) return false
        persist(rawBase(), old.profiles.map { if (it.id == profile.id) profile.copy(values = SettingsCatalog.clean(profile.values)) else it },
            old.manualProfileId, old.recentKeys, old.advanced)
        return true
    }
    @Synchronized fun deleteProfile(id: String) {
        val old = read()
        persist(rawBase(), old.profiles.filterNot { it.id == id }, if (old.manualProfileId == id) "base" else old.manualProfileId,
            old.recentKeys, old.advanced)
    }
    @Synchronized fun resetGroup(group: String) {
        val old = read(); val keys = SettingsCatalog.definitions.filter { it.group == group }.map { it.key }.toSet()
        if (old.activeProfileId == null) persist(rawBase() - keys, old.profiles, old.manualProfileId, old.recentKeys - keys, old.advanced)
        else persist(rawBase(), old.profiles.map { if (it.id == old.activeProfileId) it.copy(values = it.values - keys) else it },
            old.manualProfileId, old.recentKeys - keys, old.advanced)
    }
    fun exportSettings(includePersonal: Boolean = false): String {
        val old = read()
        // Legacy credential keys are always stripped, even if an older install still carries them.
        val credentialKeys = privateIntegrationKeys + setOf("vrs_requestor_ref", "vrs_trias_endpoint")
        val excluded = credentialKeys + if (includePersonal) emptySet() else setOf(
            "report_name", "report_class", "report_note", "ha_webhook_url", "analytics_endpoint"
        )
        return AppSettingsCodec.encode(rawBase() - excluded, old.profiles.map { it.copy(values = it.values - excluded) },
            "base", emptyList(), old.advanced)
    }
    @Synchronized fun importSettings(value: String): Boolean = runCatching {
        val parsed = AppSettingsCodec.decode(value, clock())
        // A backup cannot opt in, replace a local target or broaden the selected outbound events.
        // Never promote temporary profile permissions to the base profile on import.
        val local = rawBase().filterKeys { it in privateIntegrationKeys }.toMutableMap()
        val current = read()
        if (!current.bool("analytics_opt_in") || current.string("analytics_endpoint") != local["analytics_endpoint"].orEmpty())
            local.remove("analytics_opt_in")
        if (!current.bool("ha_webhook_enabled") || current.string("ha_webhook_url") != local["ha_webhook_url"].orEmpty() ||
            current.string("ha_webhook_events") != local["ha_webhook_events"].orEmpty())
            local.remove("ha_webhook_enabled")
        val base = (AppSettingsCodec.base(value) - privateIntegrationKeys) + local
        persist(base, parsed.profiles.map { it.copy(values = it.values - privateIntegrationKeys) }, "base", emptyList(), parsed.advanced)
        true
    }.getOrDefault(false)
    private fun raw(): String = runCatching { prefs.getString("state", null) }.getOrNull() ?: "{\"version\":1}"
    private fun rawBase(): Map<String, String> = runCatching { AppSettingsCodec.base(raw()) }.getOrDefault(emptyMap())
    private fun read(): AppSettings {
        val settings = runCatching { AppSettingsCodec.decode(raw(), clock()) }.getOrDefault(AppSettings())
        val key = settings.string(TransitSources.SETTING_REGION_ID)
        if (!key.startsWith("custom:")) return settings
        return settings.copy(customRegion = CustomSourceProfilesStore(app).regionProfileFor(key.removePrefix("custom:")))
    }
    private fun persist(base: Map<String, String>, profiles: List<SettingsProfile>, manual: String, recent: List<String>, advanced: Boolean) {
        prefs.edit().putString("state", AppSettingsCodec.encode(base, profiles, manual, recent, advanced)).apply()
        mutable.value = read()
    }
    private fun migrateLegacy() {
        if (prefs.contains("state")) return
        val legacy = app.getSharedPreferences("journey_alert_options", Context.MODE_PRIVATE)
        val values = mutableMapOf<String, String>()
        listOf("arrival" to "alert_arrival", "exit" to "alert_exit").forEach { (old, new) ->
            if (legacy.contains(old)) runCatching { legacy.getBoolean(old, true) }.getOrNull()?.let { values[new] = it.toString() }
        }
        if (legacy.contains("lead_seconds")) runCatching { legacy.getInt("lead_seconds", 60) }.getOrNull()
            ?.takeIf { it in listOf(60, 120, 180, 300) }?.let { values["alert_leads"] = it.toString() }
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).let { appearance ->
            if (appearance.contains("mode")) runCatching { appearance.getString("mode", null) }.getOrNull()
                ?.takeIf { it in listOf("system", "dark", "light") }?.let { values["theme"] = it }
        }
        prefs.edit().putString("state", AppSettingsCodec.encode(values, emptyList(), "base", emptyList(), false)).apply()
    }
    companion object {
        const val PREFERENCES = "app_customization"
        private val privateIntegrationKeys = setOf("ha_webhook_url", "ha_webhook_events", "analytics_endpoint", "ha_webhook_enabled", "analytics_opt_in")
    }
}

/** True when VRR EFA requests and cached VRR display data are allowed. */
fun AppSettings.vrrEnabled(): Boolean = bool(TransitSources.SETTING_VRR_ENABLED, true)

/** Active declarative region profile selected in settings. */
fun AppSettings.regionProfile(): RegionProfile {
    val key = string(TransitSources.SETTING_REGION_ID)
    return if (key.startsWith("custom:"))
        customRegion?.takeIf { it.id == key.removePrefix("custom:") } ?: BuiltInRegionProfiles.LOCAL_ONLY
    else BuiltInRegionProfiles.byId(key)
}

/** Maps user settings and active region profile to the shared [SourcePolicy]. */
fun AppSettings.toSourcePolicy(): SourcePolicy = regionProfile().toPolicy(
    disabledSources = if (vrrEnabled()) emptySet() else setOf(TransitSources.VRR_EFA_ID)
)

/** True only if the active region profile and user settings include an enabled vehicle-position source. */
fun AppSettings.liveMapAllowed(): Boolean = regionProfile().liveMapAllowed(toSourcePolicy())

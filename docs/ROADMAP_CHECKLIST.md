# Roadmap-Checkliste (Mitfahrt 26.12.1 – Roadmap 1–5, Issues #5 & #6, Audit-Fixes)

Einheitliche Master-Checkliste für Zweig `test/android-next-261210` (Version `26.12.1`).
`[x]` = umgesetzt und durch Code, automatisierte Tests, Lint/Builds oder Emulatorlauf belegt.
`[ ]` = offen (Hardware-, Produktivdaten- oder Freigabe-gebunden – Grund jeweils explizit genannt).

---

## 1. Fahrplan, Steige und Einstieg

- [x] Offline-GTFS-Fahrpläne für beliebige (auch unbekannte) Betreiber lokal importierbar (`LocalGtfsStore`, `LocalGtfsScreen`)
- [x] Vorschau mit Linien, Haltestellen, Fahrten, Gültigkeit, Lizenz/Attribution sowie On-Demand-/No-Pickup-Zählern; Import & Aktivierung strikt getrennt; Altbestand bleibt bei Abbruch/Fehler erhalten; Bestätigungsdialog vor Entfernen
- [x] Dynamische Knoten-Erkennung (`> 2` Steige) + bekannte Hubs (`PlatformHubHelper`): Steig direkt neben der Abfahrtszeit, „Gleis“ bei Zügen/Bahnen bewahrt, fehlende Angabe ausdrücklich als „Steig nicht angegeben“ (kein Raten); geprüft u. a. mit MG-Hbf-Fixture (`platforms-live-mg-hbf.json`)
- [x] Fahrten ohne Einstieg (`pickup_type=1`, Endhaltestellen, EFA `disembarkOnly`/`noPickup`) aus der Abfahrtstafel entfernt, Halt im Fahrtverlauf (`tripStops`, `EfaParser.ride`) erhalten
- [x] Rufbusse & Fahrten mit Anmeldung in GTFS (`pickup_type=2/3`, `route_type` 715 / 1500–1599, Bezeichner) und EFA sichtbar als „Anmeldung / Rufbus“ markiert (nie nur über Farbe)
- [x] GTFS-`translations.txt` geparst und ohne Raten (Fallback auf Original) angewendet
- [x] Automatisierte Tests mit realistischer NEW-Linie-015-/Hehn-Pauen-/MG-Hbf-GTFS-Struktur (strikt in `src/test/**`, als Fahrplan gekennzeichnet, nie als Live-Daten)
- [ ] **Manueller Praxistest mit vollständigem aktuellem NRW-Soll-GTFS-Download:** lokaler Import eines selbst erstellten `scripts/gtfs_subset.py`-NEW-Archivs im Alltag am Handy (erfordert aktuellen NRW-GTFS-Download vom Nutzer)

## 2. Betreiber, Regionen und eigene Daten

- [x] Gemeinsame Datenschnittstelle (`:shared/transit`: `TransitModel`, `RegionProfiles`, `StopBoardQueryService`, `RideStatusResolver`, `DeclarativeSourceProfile`) vor dem UI-Umbau abgeschlossen
- [x] VRR vollständig abschaltbar über App, `RideService`, `NetworkScreens`, `CustomizationScreen`, Widgets, `OfflinePrefetcher`, `MorningCheckReceiver`, Uhr (`DirectVrr`) – inklusive In-Flight-Verwerfen und Tests mit 0 ausgehenden VRR-Aufrufen
- [x] VRS-Livezugriff gestrichen (`VrsKoelnAdapter`, `SETTING_VRS_*`, fiktive Köln-Vorschau aus `src/main` entfernt); Köln nutzt lokales Fahrplanprofil, Düsseldorf Rheinbahn & VRR + lokales GTFS ohne Livekarte
- [x] Offene, dokumentierte, deklarative Adapter-Schnittstelle ohne ausführbaren Code (`DeclarativeSourceProfile`, `CustomSourceProfilesStore`, `MitfahrtServerAdapter`, `docs/ADAPTER_CONTRACT.md`) inkl. Ziel- & Lizenz-Vorschau vor Aktivierung
- [x] Selbst hostbarer lokaler Mitfahrt-Dienst (`server/mitfahrt_server/`, `/api/v1/*`, Dockerfile/Compose, 24/24 Tests, ohne persönliche Daten/Bewegungshistorien/Credential-Leak)
- [x] Offene i18n-Schnittstelle (`app_language` unabhängig vom Betriebsgebiet, `AppLocale`, `values/` Deutsch + `values-en/` Englisch für App & Wear, `docs/TRANSLATIONS.md`)
- [x] Keine persönlichen Daten oder hartcodierten Realbeispiele in Produktivcode (`src/main/**`, `server/mitfahrt_server`, `homeassistant/custom_components`)
- [ ] **Weitere Regionen/Feeds:** Aktivierung erst nach einzelner Lizenzprüfung (`docs/OPEN_SOURCES_GUIDE.md`)

## 3. Livezeit, Handy und Uhr

- [x] Dynamische Restzeit-Neuberechnung bei ausgewähltem Bus erhalten (`TravelEstimator`, `WatchPositionEstimate`), nie durch starre Fahrplanzeit ersetzt; klare Unterscheidung Betreiberprognose / Schätzung (Busposition/GPS) / Fahrplan
- [x] Einheitliche Auflösung auf Handy & Uhr; `/mitfahrt/ride/v2` auf der Uhr in Manifest & `WatchActivity` aktiviert; alle 3 Wear-Komplikations-Intent-Filter korrigiert (`android.support.wearable.complications.ACTION_COMPLICATION_UPDATE_REQUEST`)
- [x] Komplikationen & Tile respektieren Ausfall, Pause und Veraltung inkl. `setValidTimeRange`, `TimeDifferenceComplicationText` und v2-Planzeit-Fallback im Tile
- [x] „Woher kommt diese Zeit?“-Aufschlüsselung auf Handy (`TimeProvenance.kt`) und Uhr (`WatchProvenance.kt` inkl. `Vom Handy: HH:mm`)
- [x] Automatisierte Paritäts-, Veraltungs-, Trennungs-/Wiederverbindungs-, VRR-Aus- und Widget-/Service-Tests (`PhoneWatchLiveParityTest`, `WatchParityAndComplicationsTest`, `WatchCompanionBoundsTest` etc.)
- [ ] **Hardware-Abnahme (Galaxy Watch 5 Pro):** Kein Wear-OS-Systemimage lokal installiert und keine physische Galaxy Watch 5 Pro angeschlossen. Echte Bluetooth-/DataLayer-Kopplung, Runddisplay, Kachel, Watchface-Komplikationen, Haptik und Watch-APK-Transfer müssen auf echter Uhr geprüft werden (siehe `docs/TESTANLEITUNG_NEXT.md`).

## 4. App neu aufbauen (Material 3 Expressive, Themes, App-Icons, Opt-in-Analyse)

- [x] Vereinfachte Alltagsoberfläche mit Fokus auf Suche, nächste Abfahrten, Richtung, Steig/Gleis und Zeit-Herkunft; bestehende Funktionen, Einstellungen, Favoriten, Routen und Offline-GTFS bleiben erhalten
- [x] Material 3 Expressive Token-System (`surfaceContainerLowest..Highest`, Expressive-Shapes, `tnum`, `expressiveSpring` mit `reduce_motion`, WCAG-AA-Kontraste, `>= 48dp` Touch-Ziele, große Schrift, TalkBack-Semantik) auf Handy und Wear OS; Prüfstand ehrlich in `docs/MATERIAL3_EXPRESSIVE_CHECKLIST.md` dokumentiert
- [x] 7 Themes (NEW Beere, Android Systemfarben/Material You, Ozeanblau, Signalgrün, Bernstein, Monochrom, Eigene Farbe) + Hell/Dunkel/OLED/Hoher Kontrast mit Live-`ThemePreviewCard`
- [x] 4 wählbare adaptive App-Icons (`Standard`, `Dunkel`, `Minimal`, `Retro`) über `<activity-alias>` + `AppIconManager` (immer genau 1 aktives Launcher-Symbol; im Android-35-Emulator verifiziert)
- [x] Freiwillige Nutzungsanalyse (`OptInAnalytics` + Datenschutz-UI): standardmäßig aus, ausdrückliches Opt-in, jederzeit widerrufbar mit sofortigem Löschen, nur 4 grobe nicht-personenbezogene Zähler, 0 Netzwerkanfragen ohne Einwilligung/nach Widerruf, keine Monetarisierung
- [x] **Emulator-Upgrade-Test (`v26.12.0 → 26.12.1`):** im Headless-Android-35-Emulator erfolgreich bestanden (In-Place-Upgrade, 0 Crashes im `logcat`, genau 1 Launcher-Alias `MainActivityDefault`, 100 % Erhalt von Einstellungen, Favoriten, Routenplänen und aktivem Offline-GTFS)
- [ ] **Samsung One UI & TalkBack-Praxislauf:** App-Icon-Wechsel auf Samsung One UI + zweitem Launcher sowie vollständiger TalkBack-Durchlauf am echten Gerät

## 5. Home Assistant und weitere Erweiterungen

- [x] Lokale Home-Assistant-Integration (`homeassistant/custom_components/mitfahrt/`): Config Flow (Server-URL, Profil, Haltestelle, Richtung/Linien), Abfahrts-/Verspätungs-/Datenalter-/Quellenstatus-Sensoren, veraltungssichere Störungs-/Ausfall-/Steigwechsel-Binary-Sensoren, fähigkeitsgesteuerter `device_tracker` (nur bei freigegebenen Fahrzeugpositionen), `de`/`en`-Übersetzungen, **55/55 Tests grün**
- [x] Dashboards & Blueprints (`homeassistant/dashboards/`, `homeassistant/blueprints/`): Standard-Abfahrtstafel, Kiosk-Wandtablet, kompakte Karte, entdoppelter Störungs-Blueprint mit Veraltungsschutz, lokaler Ride-Status-Webhook-Blueprint (nur fiktive Beispiele)
- [x] Optionaler lokaler Home-Assistant-Webhook in der Handy-App (`HomeAssistantWebhook` + Einstellungs-UI, Standard aus, nur ausgewählte Fahrtstatus-Events, keine Hintergrund-Ortung)
- [x] Leitfaden für weitere offene Quellen (`docs/OPEN_SOURCES_GUIDE.md`: GTFS.de, DB FaSta, VBB, Mobility Database mit Lizenzregeln)

## Audit-Fixes & Gesamtverifikation (`26.12.1`)

- [x] Alle kritischen und mittleren Audit-Befunde behoben (Tracking/FGS/3s-GPS/Location-Subscription, Wear-Komplikationen & `/mitfahrt/ride/v2`, Widget-ANR/`PendingIntent`/Dark-Mode, PDF-Lifecycle/Layout/Mobilitätsgarantie/Backup-Merge, Watch-APK-Verifizierung/UpdateScheduler/CI, 1s-Settings-Recomposition & Compose-UI-Fixes, Python-Skripte)
- [x] Automatisierte Tests: **1.074 Tests grün** (869 `:app` + 71 `:shared` + 36 `:wear` + 19 `scripts` + 24 `server` + 55 `homeassistant`)
- [x] Android Lint (`:app:lintDebug`, `:wear:lintDebug`, `:watchface:lintDebug`): **0 Errors**
- [x] Debug- & R8-Release-Builds (`:app`, `:wear`, `:watchface`): **alle grün**
- [ ] **Merge / Release:** bewusst zurückgehalten bis zur ausdrücklichen Freigabe des Projektinhabers

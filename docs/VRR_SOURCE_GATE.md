# VRR-Quellensperre: Verhalten, In-Flight-Schutz und Watch-Grenzen

Dieses Dokument beschreibt den technischen Stand der Sperre für `VRR` (`source_vrr_enabled`) auf Handy und Wear OS.

## 1. Handy, Hintergrunddienst, Suche und Widgets

- **Vor dem Abruf:** `VrrClient`, `RouteShapeRepository`, `OfflinePrefetcher`, `MorningCheckReceiver`, `RideService`, `TripSearchEngine`, `WidgetRepository`, `RideViewModel` und `WatchCompanionPublisher` prüfen `vrrEnabled()` bevor ein Request startet. Bei `source_vrr_enabled = false` wird `SourceDisabledException` geworfen bzw. sofort abgebrochen (0 ausgehende VRR-Anfragen).
- **Mitten im laufenden Abruf (In-Flight-Abschaltung):** Wird `source_vrr_enabled` während eines laufenden Netzabrufs auf `false` gestellt, prüfen die genannten Komponenten **nach Rückkehr des Abrufs erneut**, bevor Anzeige-Zustände oder lokale Caches (`tripCoords`, `RouteShapeCache`, `OfflineBoards`, `TripSearchEngine`-Cache, `WidgetRepository.boards`, `WidgetStore`) beschrieben werden. Verspätete Antworten werden verworfen.
- **Unabhängige Quellen:** `NewVehicleClient` (NEW-Fahrzeugpositionen), lokale `OfflineBoards` und OpenStreetMap-Photon-Ortsgeocoding bleiben nutzbar, sofern das aktive Regionsprofil sie vorsieht.

## 2. Wear OS: getrennte oder ältere Uhr (ehrliche Abgrenzung)

Auf der Uhr existiert die optionale manuelle Funktion **„Beim VRR prüfen“** (`DirectVrr.fetch` in `wear/src/main/java/de/luca/mitfahrt/wear/WatchOffline.kt`), wenn die Uhr ohne Handyverbindung eine gespeicherte `DepartureIdentity` im letzten `WatchLibrary`-Stand hat.

| Zustand der Uhr | Verhalten bei „VRR aus“ am Handy | Grenze |
| :--- | :--- | :--- |
| **Verbundene aktuelle Uhr (v2)** | Erhält sofort `source_vrr_enabled = "false"` sowie ein `WatchLibrary` ohne `ride_stop_id`/`ride_line_id`/`ride_trip_code`/`ride_planned`. „Beim VRR prüfen“ verschwindet, laufende `DirectVrr`-Antworten werden nach Rückkehr verworfen und bisherige VRR-Direktergebnisse gelöscht. | Keine, sobald die Data-Layer-Nachricht auf der Uhr eingetroffen ist. |
| **Getrennte Uhr (offline / ohne Handyverbindung)** | Bis zur Wiederverbindung kennt die Uhr die Einstellungsänderung am Handy nicht. | Solange die Uhr getrennt ist, eigenes WLAN/LTE hat und noch eine nicht abgelaufene `DepartureIdentity` aus der vorherigen Synchronisation besitzt, kann ein ausdrücklicher Tipp auf „Beim VRR prüfen“ weiterhin eine einzelne VRR-Abfrage auslösen. Nach Wiederverbindung überschreibt das Handy den Stand sofort. |
| **Ältere, nicht aktualisierte v1-Watch-APK** | Kennt `source_vrr_enabled` und `/mitfahrt/ride/v2` noch nicht. **Sobald verbunden**, entfernt das aktualisierte Handy jedoch die Schlüssel `ride_stop_id`, `ride_line_id`, `ride_trip_code` und `ride_planned` aus `WatchLibrary.settings`; `DepartureIdentity.from(...)` liefert damit auch auf einer v1-Uhr `null`, sodass „Beim VRR prüfen“ ausgeblendet wird. | Solange eine ältere v1-Uhr **getrennt** ist, bleibt ihr lokal zwischengespeichertes `WatchLibrary` bis zum nächsten Sync unverändert; außerdem fehlen ihr der v2-Planzeit-Fallback und die In-Flight-Prüfung in `DirectVrr`. |

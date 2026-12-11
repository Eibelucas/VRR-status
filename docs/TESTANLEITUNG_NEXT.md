# Testanleitung: Mitfahrt 26.12.1 (`test/android-next-261210`)

Diese kurze Anleitung beschreibt die praktischen Prüfschritte vor einer Freigabe oder einem Merge nach `main`. Alle automatisierten Tests, Android Lint, Debug-/Release-Builds (`:app`, `:wear`, `:watchface`) sowie der Headless-Upgrade-Test (`26.12.0 → 26.12.1`) im Android-35-Emulator sind bereits grün.

---

## 1. Handy-Upgrade & Datenerhalt (empfohlen auf deinem Alltagshandy)

1. Vor dem Update kurz prüfen: gespeicherte Einstellungen, Lieblingshaltestellen, eigene Routen und (falls vorhanden) importierter lokaler GTFS-Fahrplan.
2. Neue APK `Mitfahrt-26.12.1` über die bestehende `26.12.0` installieren (`install -r` / direktes APK-Update).
3. Prüfen:
   - Es erscheint genau **ein** Mitfahrt-App-Symbol auf dem Startbildschirm.
   - Einstellungen, Favoriten, Routenpläne und der Offline-Fahrplan sind unverändert vorhanden.
   - Unter **Einstellungen → Darstellung → App-Icon** testweise auf „Dunkel“/„Minimal“/„Retro“ wechseln und wieder auf „Standard“ zurückstellen (auf **Samsung One UI** und ggf. zweitem Launcher prüfen, dass stets genau ein Symbol sichtbar bleibt und startet).

## 2. Fahrplan, Steige, Einstieg & NEW-Daten

1. **Hauptbahnhof Mönchengladbach (mehrere echte Steige):** Abfahrtstafel öffnen und prüfen, dass der Steig (bzw. „Gleis“ bei Zügen) direkt neben der Abfahrtszeit steht. Fehlt eine Quellenangabe, steht ausdrücklich „Steig nicht angegeben“.
2. **Echter NEW-Offline-Fahrplan (z. B. Linie 015, Hehn Pauen & Hauptbahnhof):**
   - Aus einem offiziellen NRW-GTFS-Archiv bei Bedarf mit `python scripts/gtfs_subset.py NRW.zip NEW.zip --agency-id new-80` ein kompaktes Archiv erzeugen.
   - Unter **Einstellungen → Lokaler Fahrplan (GTFS)** auswählen → Vorschau mit Linien, Haltestellen, Fahrten, Gültigkeit, Lizenz sowie On-Demand-/No-Pickup-Hinweisen prüfen → erst **Abbrechen** (alter Plan bleibt erhalten), dann erneut öffnen und **Fahrplan übernehmen** bestätigen.
   - Prüfen, dass Fahrten ohne Einstieg (`pickup_type=1` / Endhalt) nicht in der Abfahrtstafel stehen, Rufbusse sichtbar als „Anmeldung / Rufbus“ markiert sind und Planzeiten klar als **Fahrplan** (nie als Live) gekennzeichnet sind.
3. **VRR vollständig abschalten:** Unter **Einstellungen → Datenquellen** VRR ausschalten → prüfen, dass weder Suche, Fahrtaktualisierung, Widgets, Netzansichten noch die Uhr alte VRR-Werte als live anzeigen oder VRR anfragen; im Profil „Nur lokaler Fahrplan“ bzw. mit lokalem GTFS arbeiten die Abfahrten offline weiter.

## 3. Livezeit, „Woher kommt diese Zeit?“ & Galaxy Watch 5 Pro (Hardware-Pflichtteil)

> **Hinweis:** Ein Wear-OS-Emulator und eine physische Galaxy Watch 5 Pro waren in der Entwicklungsumgebung nicht angeschlossen. Alle Protokoll-, Komplikations-, Tile- und Paritätstests sind als Unit-Tests und Builds grün, müssen aber auf echter Watch-Hardware praktisch abgenommen werden.

1. Handy- und Watch-APK (`26.12.1`) auf demselben Stand installieren.
2. Auf dem Handy eine reale Fahrt (z. B. Linie 015) starten und **einen konkreten Bus zuordnen**:
   - Prüfen, dass sich die Restzeit bei neuen Fahrzeugpositionen dynamisch neu berechnet (nicht auf starrer Planzeit einfriert) und klar als Betreiberprognose, Schätzung (Busposition/GPS) oder Fahrplan markiert ist.
   - Auf Zeit/Quelle tippen → **„Woher kommt diese Zeit?“** öffnet sich auf Handy und Uhr (auf der Uhr inkl. `Vom Handy: HH:mm`).
   - Dieselbe Fahrt auf Handy, Watch-App, Kachel und Zifferblatt-Komplikationen vergleichen (gleiche Zeit, gleiche Basis, gleiches Datenalter).
3. **Trennung, Veraltung & VRR aus mitten in der Fahrt:**
   - Bluetooth/Verbindung zur Uhr kurz trennen → nach Ablauf der Frische wechselt die Uhr sauber auf Planzeit („Stand veraltet“) oder „Keine Live-Zeit“ (nie weiterlaufender Live-Countdown).
   - Wiederverbinden nach Buswechsel → alte Schätzung kehrt nicht zurück.
   - Auf dem Watchface prüfen, dass alle 3 Komplikationen (`Busstatus`, `Live-Buskarte`, `Halt und Ankunft`) in der Komplikationsauswahl erscheinen und sauber aktualisieren.

## 4. Themen, Barrierefreiheit, Datenschutz & Erweiterungen

1. **Themes & Barrierefreiheit:** Unter **Darstellung** neue Farbthemes + Live-Vorschau, Hell/Dunkel, Hohen Kontrast, Schriftgröße 150 %, TalkBack und „Weniger Animationen“ prüfen.
2. **Freiwillige Analyse & Home Assistant:**
   - Prüfen, dass **Freiwillige Nutzungsanalyse** und **Home-Assistant-Webhook** standardmäßig **aus** sind.
   - Optional lokalen Server starten (`python -m mitfahrt_server --config server/config.example.json` unter `server/`), in der App als eigenes deklaratives Quellenprofil importieren (Vorschau zeigt Ziel-URL, Fähigkeiten und Lizenz vor Aktivierung) und in Home Assistant (`homeassistant/custom_components/mitfahrt/`) als lokale Integration einrichten.

# Testanleitung: Mitfahrt 26.12.1 (`test/android-next-261210`)

Der dokumentierte Android-35-Upgrade-Test gilt nur für `74fce72`. Beim aktuellen
Stand schlug der WHPX-Zugriff mit `0x80070005` fehl. Die Softwareemulation blieb
in ADB offline. Ein erneuter Start- und Upgrade-Nachweis steht aus. Die Ergebnisse
der automatisierten Prüfungen stehen in `docs/ROADMAP_CHECKLIST.md`.

## Automatische Prüfungen im Projektstamm

Android SDK 36 mit Build Tools 36.0.0, Projekt-JDK und Python ab 3.10 verwenden.
Die Python-Pakete in einer getrennten Umgebung installieren. Unter Windows läuft
der Gradle-Wrapper als `.\gradlew.bat`.

```powershell
python -m pip install aiohttp PyYAML tzdata
python -m unittest discover -s scripts -p "test_*.py"
python -m unittest discover -s server/tests
python -m unittest discover -s homeassistant/tests
python app/src/test/python/server_integration.py
.\gradlew.bat :app:testDebugUnitTest :shared:test :wear:testDebugUnitTest
.\gradlew.bat :app:lintDebug :wear:lintDebug :watchface:lintDebug
.\gradlew.bat :app:assembleDebug :wear:assembleDebug :watchface:assembleDebug
.\gradlew.bat :app:assembleRelease :wear:assembleRelease :watchface:assembleRelease
python scripts/check_release_components.py
```

Der separate Integrationstest bindet den Produktionsserver an `127.0.0.1:0`.
Der echte API-Client der Home-Assistant-Komponente und der Android-Adapter auf der
JVM rufen dieselbe fiktive Tafel ab. Das Skript startet den gefilterten Gradle-Test
selbst. In dessen XML muss ein Test ohne Skip stehen. Beim anschließenden allgemeinen
Testlauf ist genau dieser Test ohne Server übersprungen. Nur einmal zählen.
Der Ablauf umfasst weder einen HA-Core-Start noch den TLS-Betrieb auf Android.

`ExpressiveAccessibilityTest` erzeugt unter `app/build/reports/expressive/` PNGs
bei 360 dp und 150 % Schrift. Bei fehlenden Bildern den Test mit
`.\gradlew.bat :app:testDebugUnitTest --tests "*ExpressiveAccessibilityTest" --rerun`
ausführen. Die Alias- und Komponentenprüfung liest Manifest und DEX der erzeugten
Release-APKs sowie die WFF-Ressource. Zusätzlich jede APK mit `apksigner verify` prüfen.
Die drei lokal geprüften Release-APKs tragen die Android-Debugsignatur (v2).
Der Test belegt die Signaturintegrität. Für ein veröffentlichtes Update ist der passende
private Signaturschlüssel erforderlich.

## Ausstehender Android-35-Lauf

1. Nur einen gesonderten Test-AVD mit `-no-window -no-audio -gpu swiftshader_indirect -no-snapshot`
   starten. ADB-Befehle mit der expliziten Seriennummer des Test-AVD ausführen.
   Erst nach `sys.boot_completed=1` fortfahren.
2. Einen gleich signierten Vorgänger mit fiktiven Daten und anschließend die Release-APK
   per `adb -s <AVD> install -r <APK>` installieren. Bei Signaturkonflikt den Bestand bewahren.
   Vorher und nachher Einstellungen, Favoriten, Routenpläne und Offline-GTFS vergleichen.
3. Über den jeweils aktiven Launcher-Eintrag starten. Alle vier Symbole wechseln,
   nach jedem Wechsel Launcher-Zahl, Kaltstart und Crash-Log prüfen. Die Alias-Ziele
   im Manifest ersetzen diesen Test nicht.
4. Bei laufender Fahrt VRR abschalten, Anfragen zählen und alte Prognosen, Ausfälle,
   Steige und Hinweise auf Handy, in Widgets, Netzansichten und nach Neustart prüfen.
   Ein lokales Test-GTFS über den Dateiauswahldialog öffnen, abbrechen und bestätigen.
5. Mit 150 % Schrift, Deutsch und Englisch, hohem Kontrast sowie reduzierter Bewegung
   Start, Steigliste, Suche, aktive Fahrt und Einstellungen prüfen. Die Quellenangabe
   öffnen, bei Alterung mit der Hauptanzeige vergleichen und wieder schließen.
   Nur fiktive Daten auf Screenshots festhalten.

---

## 1. Handy-Upgrade und Datenerhalt auf einem Testgerät

1. Vor dem Update kurz prüfen: gespeicherte Einstellungen, Lieblingshaltestellen, eigene Routen und (falls vorhanden) importierter lokaler GTFS-Fahrplan.
2. Neue APK `Mitfahrt-26.12.1` über die bestehende `26.12.0` installieren (`install -r` / direktes APK-Update).
3. Prüfen:
   - Es erscheint genau **ein** Mitfahrt-App-Symbol auf dem Startbildschirm.
   - Einstellungen, Favoriten, Routenpläne und der Offline-Fahrplan sind unverändert vorhanden.
   - Unter **Einstellungen → Darstellung → App-Icon** testweise auf „Dunkel“/„Minimal“/„Retro“ wechseln und wieder auf „Standard“ zurückstellen (auf **Samsung One UI** und ggf. zweitem Launcher prüfen, dass stets genau ein Symbol sichtbar bleibt und startet).

## 2. Fahrplan, Steige, Einstieg & NEW-Daten

1. **Hauptbahnhof Mönchengladbach (mehrere echte Steige):** Abfahrtstafel öffnen und prüfen, dass der Steig (bzw. „Gleis“ bei Zügen) direkt neben der Abfahrtszeit steht. Fehlt eine Quellenangabe, steht ausdrücklich „Steig nicht angegeben“.
2. **Ausstehende Realdatenprüfung für NEW, Linie 015, Hehn Pauen und MG Hbf**
   - Zuerst die aktuelle Betreiberkennung aus `agency.txt` im offiziellen Archiv ermitteln. Mit `python scripts/gtfs_subset.py NRW.zip NEW.zip --agency-id <Kennung>` außerhalb des Git-Verzeichnisses ein kompaktes Archiv erzeugen. Verkehrstag, Steig, Fahrtfolge und Einstiegsrechte mit dem Original vergleichen. Es lag kein solches Archiv vor.
   - Unter **Einstellungen → Lokaler Fahrplan (GTFS)** auswählen → Vorschau mit Linien, Haltestellen, Fahrten, Gültigkeit, Lizenz sowie On-Demand-/No-Pickup-Hinweisen prüfen → erst **Abbrechen** (alter Plan bleibt erhalten), dann erneut öffnen und **Fahrplan übernehmen** bestätigen.
   - Prüfen, dass Fahrten ohne Einstieg (`pickup_type=1` / Endhalt) nicht in der Abfahrtstafel stehen, Rufbusse sichtbar als „Anmeldung / Rufbus“ markiert sind und Planzeiten klar als **Fahrplan** (nie als Live) gekennzeichnet sind.
3. **VRR vollständig abschalten:** Unter **Einstellungen → Datenquellen** VRR ausschalten → prüfen, dass weder Suche, Fahrtaktualisierung, Widgets, Netzansichten noch die Uhr alte VRR-Werte als live anzeigen oder VRR anfragen; im Profil „Nur lokaler Fahrplan“ bzw. mit lokalem GTFS arbeiten die Abfahrten offline weiter.

## 3. Livezeit, „Woher kommt diese Zeit?“ & Galaxy Watch 5 Pro (Hardware-Pflichtteil)

> **Hinweis:** Ein Wear-OS-Emulator und eine physische Galaxy Watch 5 Pro waren in der Entwicklungsumgebung nicht angeschlossen. Alle Protokoll-, Komplikations-, Tile- und Paritätstests sind als Unit-Tests und Builds grün, müssen aber auf echter Watch-Hardware praktisch abgenommen werden.

1. Handy- und Watch-APK (`26.12.1`) auf demselben Stand installieren.
2. Auf dem Handy eine reale Fahrt starten und **einen konkreten Bus zuordnen**:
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
   - Für den Praxistest unter `server/` eine lokale Kopie der Beispielkonfiguration mit gültigem GTFS-Pfad einrichten und `python -m mitfahrt_server --config config.json` starten. Ein erreichbares HTTPS-Ziel nach `docs/ADAPTER_CONTRACT.md` als eigenes Quellenprofil importieren (Vorschau zeigt Ziel-URL, Fähigkeiten und Lizenz vor Aktivierung) und in Home Assistant (`homeassistant/custom_components/mitfahrt/`) als lokale Integration einrichten.

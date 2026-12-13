# Testanleitung: Mitfahrt 26.12.1 (`test/android-next-261210`)

Der [Android-15-Test](https://github.com/Eibelucas/VRR-status/actions/runs/49141555631/job/151168494655) hat die veröffentlichten Handy-APKs
von 26.12.0 auf 26.12.1 aktualisiert. Der Lauf fand auf GitHub Actions statt.
Lokal scheiterte WHPX mit `0x80070005`. Weitere Ergebnisse stehen in der
[Roadmap](ROADMAP_CHECKLIST.md).

## Automatische Prüfungen im Projektstamm

Android SDK 36 mit Build Tools 36.0.0, Projekt-JDK und Python ab 3.10 verwenden.
Die Python-Pakete in einer getrennten Umgebung installieren. Unter Windows läuft
der Gradle-Wrapper als `.\gradlew.bat`.

```powershell
python -m pip install aiohttp PyYAML Jinja2 tzdata
python -m unittest discover -s scripts -p "test_*.py"
python -m unittest discover -s app/src/test/python -p test_release_upgrade.py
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
selbst. In dessen XML muss ein Test ohne Skip stehen. Im allgemeinen Testlauf
werden der HTTP- und der externe GTFS-Vergleich ohne Eingaben übersprungen.
Beide separat ausführen und ihre XML-Ergebnisse vor dem nächsten Gradle-Lauf
sichern. Jeden erfolgreichen Test genau einmal zählen.
Der Ablauf umfasst weder einen HA-Core-Start noch den TLS-Betrieb auf Android.

`ExpressiveAccessibilityTest` erzeugt unter `app/build/reports/expressive/` PNGs
bei 320 und 360 dp Breite und 150 % Schrift. Bei 320 dp simuliert der Test eine
Animator-Skala von null und prüft, dass der Einstieg bei Ausfall gesperrt bleibt,
während die Zeitquelle weiterhin die Erklärung öffnet. Bei fehlenden Bildern den Test mit
`.\gradlew.bat :app:testDebugUnitTest --tests "*ExpressiveAccessibilityTest" --rerun`
ausführen. Die Alias- und Komponentenprüfung liest Manifest und DEX der erzeugten
Release-APKs sowie die WFF-Ressource. Zusätzlich jede APK mit `apksigner verify` prüfen.
Die drei lokal geprüften Release-APKs tragen die Android-Debugsignatur (v2).
Die Fingerabdrücke entsprechen `release-signing.sha256` und den drei GitHub-Paketen
der Version 26.12.0. Dieser Abgleich allein belegt noch kein installiertes Upgrade.

### Release-Paket kontrollieren

Die folgenden Schritte benötigen zwei neue leere Verzeichnisse außerhalb des
Repositorys. Die Variablen `$staging` und `$output` zeigen auf diese Verzeichnisse.

```powershell
python scripts/create_update_manifest.py --apk app/build/outputs/apk/release/app-release.apk --tag v26.12.1 --output $staging
python scripts/create_update_manifest.py --wear --apk wear/build/outputs/apk/release/wear-release.apk --tag v26.12.1 --output $staging
Copy-Item -LiteralPath watchface/build/outputs/apk/release/watchface-release.apk -Destination (Join-Path $staging 'Mitfahrt-WatchFace-26.12.1.apk')
python scripts/verify_prebuilt.py $staging $output
```

Jeder Befehl muss erfolgreich enden. Der vollständige Satz enthält die drei
APKs, drei SHA-256-Dateien sowie `update.json` und `watch-update.json`.
Die Prüfung verlangt genau einen passenden Signierer pro Paket. Sie
vergleicht Paket, Version und Gerätetyp und prüft beim Zifferblatt die
Watch-Face-Format-Eigenschaft. Vor Veröffentlichung die acht Dateinamen,
Größen und SHA-256-Werte im Entwurf mit der lokalen Ausgabe abgleichen.

### Oberfläche und Datenübernahme unter Robolectric

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*MainActivityOfflineTest" --tests "*ExpressiveAccessibilityTest" --tests "*GtfsLocalImportTest" --rerun
.\gradlew.bat :wear:testDebugUnitTest --tests "*WatchScreenAccessibilityTest" --tests "*WatchStorePolicyTest" --rerun
```

Den gefilterten Lauf vor der Gesamtprüfung oder mit bereits gesicherten
XML-Ergebnissen ausführen. Gradle ersetzt den Ergebnisordner des jeweiligen Tasks.

- `MainActivityOfflineTest` startet `MitfahrtApplication` und `MainActivity` auf
  API 35 mit deutschem System, englischer App, 150 % Schrift und lokalem Betrieb.
  Der Test schließt die Einführung, wählt das Retro-Symbol und öffnet die Abfahrten.
  Nach `ActivityScenario.recreate()` bleiben Zielseite, ein Favorit, exklusiver Alias,
  lokales Gebiet und abgeschaltetes VRR erhalten. Das ist ein Neuaufbau der Activity
  innerhalb desselben Prozesses.
- Der Test prüft `ACTION_OPEN_DOCUMENT` und den ZIP-Typ. Der simulierte Anbieter
  liefert zuerst einen Abbruch, dann ein fiktives Archiv. Erst nach Bestätigung
  muss der erneut geöffnete Speicher zwei Haltestellen und eine Fahrt enthalten.
  Bei einer anschließenden ungültigen Datei bleibt der Bestand gleich. Die Meldung
  wechselt ohne erneuten Import von Englisch nach Deutsch und zurück.
- Die Dateigrenzen für einen einzelnen ZIP-Eintrag und die entpackte Gesamtdatenmenge
  haben getrennte Fehlermeldungen. `GtfsLocalImportTest` prüft beide Sprachen
  und die lokale Planzeitauskunft mit einem VRR-Anfragezähler von null.
- `WatchScreenAccessibilityTest` zeichnet die runde Konfiguration bei 225 dp
  auf API 35 und bei 192 dp auf API 36 auf. Die PNGs entstehen unter
  `wear/build/reports/expressive/`. `WatchStorePolicyTest` prüft die gespeicherte
  Sperre, verspätete Nachrichten, Karten und direktes Wiedereinschalten.
- `scripts/test_scripts.py` vergleicht deutsche und englische Ressourcen,
  nummerierte Formatargumente und Pluralformen. Für den Paketvergleich
  `aapt2 dump resources <APK>` auf Debug und Release ausführen und die deutschen
  Standardwerte und die Einträge unter `(en)` mit den XML-Quellen vergleichen.

### Home Assistant

Die vier Vorlagentests laden beide YAML-Dateien, ersetzen `!input` und rendern die
Bedingungen und Aktionen mit Jinja2 und simulierten Sensorwerten. Bei fehlendem
PyYAML oder Jinja2 können Tests übersprungen werden. Für die Zählung muss das
Ergebnis ohne Überspringen enden. Der Modelltest prüft u. a. die Zeilengültigkeit
bei 120 und 121 Sekunden, einen fehlgeschlagenen Abruf, fehlende Beobachtungszeiten
und gleichzeitig aktuelle und veraltete Fahrten. Beim späteren Test in Home
Assistant Core Benachrichtigung, Sprachausgabe und Kiosk separat einschalten
und zwei aufeinanderfolgende Störungen bei dauerhaft aktivem Sensor auslösen.
Die ankommenden Ereignisse und die tatsächliche Ausgabe getrennt prüfen.

## Automatischer Upgrade-Test auf Android 15

Der PR-Job `published-upgrade-api35` prüft die Dateien des öffentlichen
Releases mit `python scripts/check_published_release.py Eibelucas/VRR-status v26.12.1`.
Dafür benötigt er GitHub-Lesezugriff, die GitHub CLI und Build Tools 36.0.0.
Bei einem vorhandenen Tag müssen Download, Signatur, Metadaten und Prüfsummen
stimmen. Übertragungsfehler brechen die Prüfung ab. Der PR veröffentlicht nichts.

Der Gerätetest läuft ausschließlich auf einem frisch erstellten AOSP-Test-AVD
(API 35, x86_64, userdebug, keine vorhandene Mitfahrt-Installation). Er verwendet
`adb root` für die fiktiven Testeinstellungen und den Vergleich der lokalen Daten.
Die beiden APKs werden zuerst gegen ihre festen SHA-256-Werte geprüft.
Die Seriennummer im Befehl muss zum gesonderten Test-AVD gehören.

```powershell
python app/src/test/python/release_upgrade.py --serial emulator-5554
```

Der Test setzt die Bildschirmgröße auf 900 × 2100 Pixel bei 320 dpi. Er importiert
in 26.12.0 ein fiktives Archiv über den Systemdialog und installiert 26.12.1 mit
`adb install -r`. Die Benutzerkennung, die Inhalte der drei JSON-Speicher in
SharedPreferences und die fünf aktiven Fahrplandateien müssen erhalten bleiben.
Der Test startet die App mit jedem Alias neu und kontrolliert die exklusive Auswahl.
Bei Abbruch bleibt der erste Fahrplan aktiv. Nach Bestätigung und Prozessneustart
müssen die Daten des zweiten Fahrplans erscheinen. Der Dialog muss identische Plan- und Anzeigezeit, den neuen Fahrplan und eine fehlende Livebeobachtung ausweisen.

VRR bleibt ausgeschaltet. Die App startet mit dem lokalen Gebiet und manueller
Updatesuche. Nach der Prüfung des lokalen Fahrplans setzt der Test bei gestoppter
App das mit VRR ausgestattete Profil ein. Der VRR-Schalter bleibt aus. Bei drei
Kaltstarts wird dieselbe fiktive Abfahrt mit wechselnder Herkunft bereitgestellt.
Nur bei einer ausdrücklich lokalen Quelle muss die Fahrt erscheinen. Bei
VRR-Herkunft und bei fehlender Herkunft muss auch nach erneuter Abfrage der
Hinweis auf den abgeschalteten Dienst erscheinen. Der Inhalt der vorbereiteten
Datei wird nach jedem Versuch erneut gelesen. Zum Schluss stellt der Test das
lokale Profil wieder her.

Der Test liest vor der Updateprüfung die Netzwerkstatistik der
App mit `dumpsys netstats`. Erst danach löst er in den Einstellungen die
GitHub-Updateprüfung aus. Android muss nun für dieselbe Benutzerkennung
empfangene und gesendete Bytes melden. Ein fehlender Zähler in beiden Phasen
gilt als Fehler. Der Test installiert kein weiteres Update. Die Statistik
zählt den von Android erfassten Verkehr der gesamten App. Sie enthält keine
einzelnen Zieladressen oder Daten anderer Apps.

Für einen aktiven Wechsel der Quelle und die gekoppelte Uhr bleibt die
zusätzliche Geräteprüfung erforderlich.

Die Dateien unter `app/build/reports/release-upgrade/` enthalten die
Prüfschritte, die Netzwerkstatistik und Aufnahmen mit fiktiven Daten.
GitHub bewahrt das Artefakt `published-upgrade-api35` 14 Tage auf.

## Ergänzende Geräteprüfung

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
6. Ein Haltestellenwidget und ein Widget für die aktive Fahrt auf dem Testgerät
   einrichten. Sprache ohne Regionswechsel ändern, nach Aktualisierung Steig,
   Gleis, fehlende Angabe, Alter und Ziel mit TalkBack prüfen. Ein erneuter Abruf
   darf eine ältere Einstiegsprognose nicht verjüngen. Ohne Beobachtungszeit
   oder nach mehr als 15 Minuten muss die Planzeit erscheinen.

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
2. **NEW, Linie 015, Hehn Pauen und MG Hbf auf dem Gerät**
   - Der automatisierte Vergleich ist unten dokumentiert. Für den Praxistest einen aktuellen Auszug erzeugen und nur den gefilterten Fahrplan auf das Testgerät übertragen.
   - Unter **Einstellungen → Lokaler Fahrplan (GTFS)** auswählen → Vorschau mit Linien, Haltestellen, Fahrten, Gültigkeit, Lizenz sowie On-Demand-/No-Pickup-Hinweisen prüfen → erst **Abbrechen** (alter Plan bleibt erhalten), dann erneut öffnen und **Fahrplan übernehmen** bestätigen.
   - Prüfen, dass Fahrten ohne Einstieg (`pickup_type=1` / Endhalt) nicht in der Abfahrtstafel stehen, Rufbusse sichtbar als „Anmeldung / Rufbus“ markiert sind und Planzeiten klar als **Fahrplan** (nie als Live) gekennzeichnet sind.
3. **VRR vollständig abschalten:** Unter **Einstellungen → Datenquellen** VRR ausschalten → prüfen, dass weder Suche, Fahrtaktualisierung, Widgets, Netzansichten noch die Uhr alte VRR-Werte als live anzeigen oder VRR anfragen; im Profil „Nur lokaler Fahrplan“ bzw. mit lokalem GTFS arbeiten die Abfahrten offline weiter.

### Externer GTFS-Abgleich auf dem Rechner

Original und Auszug außerhalb des Repositorys speichern. Zuerst Betreiberkennung aus
`agency.txt`, Linienbezeichnung aus `routes.txt` und die gewünschten Stations- oder
Steigkennungen aus `stops.txt` ermitteln. Die Parameter in spitzen Klammern ersetzen.
Der Vergleich setzt explizite Haltezeiten und strukturierte Steigangaben voraus.

```powershell
python scripts/gtfs_subset.py "<Original.zip>" "<Auszug.zip>" --agency-id "<Betreiberkennung>" --large-feed
python app/src/test/python/gtfs_integration.py "<Original.zip>" "<Auszug.zip>" --agency-id "<Betreiberkennung>" --line "<Linie>" --date "<JJJJ-MM-TT>" --stop-id "<Station>" --stop-id "<Steig A>" --stop-id "<Steig B>"
```

Nur für große regionale Quelldateien `--large-feed` setzen. Die normale Grenze
für die eingelesenen Tabellen beträgt 1 GiB. Nur `stop_times.txt` darf das
Gesamtbudget um bis zu 1 GiB erhöhen. Die Importgrenzen auf dem Handy bleiben
unverändert. Der zweite Befehl vergleicht die Haltezeitzeilen der ausgewählten Linie
und ermittelt die Sollwerte einschließlich Verkehrskalender, Ausnahmen und
Einstiegsverboten. `GtfsArchiveComparisonTest` lädt den Auszug im temporären
Speicher, aktiviert die Vorschau und öffnet den Index erneut. Er prüft pro Abfahrt
Fahrtkennung, Halt, Reihenfolge, Zeit, Steig, Steiganzahl und Ziel, zusätzlich
je Abfragepunkt einen Fahrtverlauf inklusive Endhalt und die Planzeit im Adapter.

**Messprotokoll vom 13.12.2026** auf Basis des [NRW-Oktoberarchivs](OPEN_SOURCES_GUIDE.md#datenquelle-des-offline-tests)
mit SHA-256 `514fe204181045b476ba7af3a39c8ab4094fdf39fe0569c72ece7eea86014a12`.
Der NEW-Auszug enthält 46 Linienkennungen, 6.993 Fahrten, 1.797 Haltestelleneinträge
und 221.827 Haltezeitzeilen. Für die Linie 015 stimmen 170 Fahrten und 7.795
Haltezeitzeilen über den Archivzeitraum überein. Am Verkehrstag 12.12.2026
stimmen alle 84 Einträge an den drei Abfragepunkten mit der Referenz überein.

| Abfrage | Abfahrten der Linie 015 |
|---|---:|
| MG Hbf / Europaplatz, Gesamtstation | 42, davon je 21 an den Steigen 13 und 20 |
| Hehn Pauen, Steig 1 | 21 |
| Hehn Pauen, Steig 2 | 21 |

Eine Fahrt kann an mehreren Halten gezählt werden. Die Prüfung umfasst den
statischen Sollfahrplan. Der tatsächliche Betrieb und die Dateiauswahl auf
Android sind damit weiterhin ungeprüft.

### Umstieg und Fahrtmeldungen

Der automatische Lauf umfasst `JourneyCompanionTest`, `MissedBusDetectorTest`,
`RideNotificationsTest`, `ExpressiveAccessibilityTest` und `WatchHandoffTest`.
Die Tests prüfen den Zustand der Schaltflächen und den Inhalt von Android-Meldungen
mit Robolectric sowie den zeitlichen Ablauf anhand von Daten aus dem Wear-Protokoll.
Die folgenden Schritte sind bei der Geräteabnahme noch offen.

1. Eine fiktive Verbindung mit Umstieg vorbereiten. Eine abweichende Linie, eine
   andere Einstiegsstation und einen ungültigen Halteindex einspeisen. Keine dieser
   Meldungen darf den Anschluss der gewählten Fahrt ändern.
2. Mit Deutsch und Englisch prüfen, dass der neue Steig und die Prognose im gültigen
   Zeitfenster erscheinen. Bei fehlender Abfahrtsprognose muss die Uhrzeit als
   Fahrplan erkennbar sein. Bei Ausfall am Einstieg bleiben Alternativen erreichbar.
3. Die Verbindung zur Uhr während des fünfminütigen Umstiegsangebots trennen.
   Nach mehr als 120 Sekunden ab Beobachtung muss der geänderte Steig wieder
   dem geplanten weichen. Ab Ablauf des Angebots darf die Uhr keine Aktion mehr
   zeigen. Eine verzögerte Aktion mit alter Kennung darf keinen anderen Abschnitt
   starten. Beim gleichen Versuch mit deaktiviertem VRR bleibt der Abruf gesperrt.
4. Eine VRR-Meldung und einen unabhängigen GPS-Hinweis anzeigen. VRR deaktivieren.
   Der GPS-Hinweis bleibt erhalten, die gekennzeichnete VRR-Meldung verschwindet.
   Den Fokus mit TalkBack, die Aktion in der Now Bar und die Texte im Sperrbildschirm
   mit und ohne freigegebene Details prüfen.
5. Mit einer frühen Ankunft und späterer Abfahrt prüfen, dass die Standzeit keine
   zusätzliche Verspätung und keine vorzeitige Meldung über einen verpassten Bus erzeugt.

**Kompatibilitätsgrenze.** Ältere Uhren senden keine Umstiegskennung. Das Handy
ordnet einen solchen Befehl nur einem aktuell offenen Angebot zu. Zwei aufeinander
folgende Angebote lassen sich ohne Kennung nicht sicher unterscheiden. Bei einem
älteren Handy ohne Ablaufzeit begrenzt die neue Uhr das Angebot auf 120 Sekunden
ab Versand. Die tatsächliche Kopplung mit alten Versionen steht aus.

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
   - Testadressen für Analyse und Webhook in beiden Einstellungsansichten prüfen.
     Einblenden, die App in den Hintergrund schicken und zurückkehren. Die Adressen
     müssen wieder verdeckt sein. Eine gespeicherte Adresse vollständig löschen,
     die App erneut öffnen und das leere Feld bestätigen.
   - Für die Webhook-Prüfung ein lokales HTTPS-Ziel verwenden. Jedes Ereignis
     einzeln ein- und ausschalten. Beim Widerruf dürfen neu eingereihte Ereignisse
     keine Anfrage auslösen. In der Sicherung dürfen weder Ziele noch übertragbare
     Einwilligungen stehen. Die [Hinweise zu Home Assistant](SELF_HOSTED_AND_HOME_ASSISTANT.md)
     beschreiben die vier Felder der Nutzlast und die offene Geräteprüfung.

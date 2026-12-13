# Roadmap-Checkliste (Mitfahrt 26.12.1 – Roadmap 1–5, Issues #5 & #6, Audit-Fixes)

Stand 13. Dezember 2026 für `test/android-next-261210`. In den Abschnitten 1 bis 5 sind 37 von 41 Punkten abgehakt. Die zusätzlichen Prüfungen sind separat ausgewiesen.
`[x]` kennzeichnet die jeweilige Implementierung bzw. den ausdrücklich genannten Nachweis.
`[ ]` = offen (Hardware-, Produktivdaten- oder Freigabe-gebunden – Grund jeweils explizit genannt).

---

## 1. Fahrplan, Steige und Einstieg

- [x] Neu importierte Feeds berücksichtigen Nachtfahrten nach Mitternacht am letzten gültigen Betriebstag. Die Zusatzangabe im Index ist optional. Bestehende Fahrpläne bleiben lesbar und behalten bis zum nächsten Import die bisherige Gültigkeitsgrenze. Widersprüchliche Zeitzonen führen zum Abbruch der Vorschau.
- [x] Offline-GTFS-Fahrpläne für beliebige (auch unbekannte) Betreiber lokal importierbar (`LocalGtfsStore`, `LocalGtfsScreen`)
- [x] Vorschau mit Linien, Haltestellen, Fahrten, Gültigkeit, Lizenz/Attribution sowie On-Demand-/No-Pickup-Zählern; Import & Aktivierung strikt getrennt; Altbestand bleibt bei Abbruch/Fehler erhalten; Bestätigungsdialog vor Entfernen
- [x] Dynamische Knoten-Erkennung (`> 2` Steige) + bekannte Hubs (`PlatformHubHelper`): Steig direkt neben der Abfahrtszeit, „Gleis“ bei Zügen/Bahnen bewahrt, fehlende Angabe ausdrücklich als „Steig nicht angegeben“ (kein Raten); geprüft u. a. mit MG-Hbf-Fixture (`platforms-live-mg-hbf.json`)
- [x] Fahrten ohne Einstieg (`pickup_type=1`, Endhaltestellen, EFA `disembarkOnly`/`noPickup`) aus der Abfahrtstafel entfernt, Halt im Fahrtverlauf (`tripStops`, `EfaParser.ride`) erhalten
- [x] Rufbusse & Fahrten mit Anmeldung in GTFS (`pickup_type=2/3`, `route_type` 715 / 1500–1599, Bezeichner) und EFA sichtbar als „Anmeldung / Rufbus“ markiert (nie nur über Farbe)
- [x] GTFS-`translations.txt` geparst und ohne Raten (Fallback auf Original) angewendet
- [x] Das Skript `gtfs_subset.py` kann mit `--large-feed` große Haltezeittabellen verarbeiten. Die normalen Grenzen und die Importgrenzen auf dem Handy bleiben erhalten.
- [x] [Abgleich des offiziellen NRW-Oktoberarchivs](TESTANLEITUNG_NEXT.md#externer-gtfs-abgleich-auf-dem-rechner) mit dem NEW-Auszug und dem erneut geöffneten Android-Index. Bei der Linie 015 stimmen 170 Fahrten und 7.795 Haltezeitzeilen im Auszug mit dem Original überein. Für den 12.12.2026 stimmen alle 84 Abfahrtseinträge an den drei Abfragepunkten MG Hbf und den beiden Steigen von Hehn Pauen.
- [ ] Manueller Praxistest mit einem aktuellen Auszug auf dem Handy, einschließlich Dateiauswahl, Auskunft und Steigdarstellung vor Ort.

## 2. Betreiber, Regionen und eigene Daten

- [x] Gemeinsame Datenschnittstelle (`:shared/transit`: `TransitModel`, `RegionProfiles`, `StopBoardQueryService`, `RideStatusResolver`, `DeclarativeSourceProfile`) vor dem UI-Umbau abgeschlossen
- [x] VRR-Sperren in App, Dienst, Hintergrundabrufen, Widgets, Netzansichten und Uhr. Anfragenzähler in den automatisierten Tests bleiben bei null. Alte VRR- und nicht zuordenbare Tafeln werden ausgeblendet. Gespeicherte Fahrten behalten die Auswahl und lokalen GPS-Fortschritt. Veraltete Prognosen, Ausfälle und Steigangaben werden beim Abschalten herausgefiltert.
- [x] VRS-Livezugriff gestrichen (`VrsKoelnAdapter`, `SETTING_VRS_*`, fiktive Köln-Vorschau aus `src/main` entfernt); Köln nutzt lokales Fahrplanprofil, Düsseldorf Rheinbahn & VRR + lokales GTFS ohne Livekarte
- [x] Offene, dokumentierte, deklarative Adapter-Schnittstelle ohne ausführbaren Code (`DeclarativeSourceProfile`, `CustomSourceProfilesStore`, `MitfahrtServerAdapter`, `docs/ADAPTER_CONTRACT.md`) inkl. Ziel- & Lizenz-Vorschau vor Aktivierung
- [x] Selbst hostbarer lokaler Mitfahrt-Dienst (`server/mitfahrt_server/`, `/api/v1/*`, Dockerfile/Compose, 25/25 Tests, lokaler HTTP-Test mit fiktiven Daten)
- [x] Offene i18n-Schnittstelle mit Sprachwahl unabhängig vom Gebiet. Der [Ressourcenabgleich](TRANSLATIONS.md) umfasst 950 deutsche und englische Schlüsselpaare einschließlich Widgets und Uhr.
- [x] Gezielte Suche in den sechs Produktionsbereichen. Feste Werte wurden aus Vorlagen, Routenfeldern, Widget- und Komplikationsvorschauen sowie der Integration entfernt. Die Demofunktion erzeugt übersetzte Rollen ohne echte Liniennummer, Steig oder Koordinaten. Die frühere Testfahrt liegt unter `app/src/test`. Die Skripttests prüfen die konkret gefundenen Muster. Technische Paketnamen und für echte Betriebsgebiete erforderliche Kennungen bleiben bestehen. Die Suche ist keine Garantie für das Fehlen sämtlicher personenbezogener Daten.
- [ ] **Weitere Regionen/Feeds:** Aktivierung erst nach einzelner Lizenzprüfung (`docs/OPEN_SOURCES_GUIDE.md`)

## 3. Livezeit, Handy und Uhr

- [x] Dynamische Restzeit-Neuberechnung bei ausgewähltem Bus erhalten (`TravelEstimator`, `WatchPositionEstimate`), nie durch starre Fahrplanzeit ersetzt; klare Unterscheidung Betreiberprognose / Schätzung (Busposition/GPS) / Fahrplan
- [x] Einheitliche Auflösung auf Handy & Uhr; `/mitfahrt/ride/v2` auf der Uhr in Manifest & `WatchActivity` aktiviert; alle 3 Wear-Komplikations-Intent-Filter korrigiert (`android.support.wearable.complications.ACTION_COMPLICATION_UPDATE_REQUEST`)
- [x] Komplikationen & Tile respektieren Ausfall, Pause und Veraltung inkl. `setValidTimeRange`, `TimeDifferenceComplicationText` und v2-Planzeit-Fallback im Tile
- [x] „Woher kommt diese Zeit?“-Aufschlüsselung auf Handy (`TimeProvenance.kt`) und Uhr (`WatchProvenance.kt` inkl. `Vom Handy: HH:mm`)
- [x] Das Widget der aktiven Fahrt verwendet den ursprünglichen Beobachtungszeitpunkt der Einstiegsprognose. Nach mehr als zwei Minuten wird sie als älter markiert. Nach mehr als 15 Minuten oder ohne Beobachtungszeit gilt die Planzeit. Steig, Gleis, Alter und Einstiegsaktion berücksichtigen die Sprachwahl.
- [x] Bei Umstiegen müssen Fahrtkennung und Einstiegsstation übereinstimmen. Für die Anschlussbewertung sind frische Prognosen beider Fahrten erforderlich. Ein gemeldeter Ausfall am Einstiegsstopp genügt auch ohne Zeitprognose. Nach mehr als 120 Sekunden entfallen die Prognose und der geänderte Steig.
- [x] Schaltflächen für den nächsten Abschnitt laufen nach fünf Minuten ab. Die Uhr prüft die Frist auch ohne Verbindung. Aktuelle Uhren und Benachrichtigungen senden eine Kennung. Ältere Uhren ohne Kennung können nur bei einem gerade offenen Umstieg fortfahren. Details und Grenzen stehen in der [Testanleitung](TESTANLEITUNG_NEXT.md#umstieg-und-fahrtmeldungen).
- [x] Bei Verspätungen werden Ankunft und Abfahrt getrennt verglichen. Eine frühe Ankunft allein löst keine Meldung über einen verpassten Bus aus. Beim Abschalten von VRR werden die dafür gekennzeichneten Fahrtmeldungen entfernt. Verspätete Updates werden auch nach erneutem Aktivieren gegen den Zeitpunkt der Freigabe geprüft. Der Test erhält dabei einen unabhängigen GPS-Hinweis.
- [x] Automatisierte Paritäts-, Veraltungs-, Trennungs-/Wiederverbindungs-, VRR-Aus- und Widget-/Service-Tests (`PhoneWatchLiveParityTest`, `WatchParityAndComplicationsTest`, `WatchCompanionBoundsTest` etc.)
- [ ] **Hardware-Abnahme (Galaxy Watch 5 Pro):** Kein Wear-OS-Systemimage lokal installiert und keine physische Galaxy Watch 5 Pro angeschlossen. Echte Bluetooth-/DataLayer-Kopplung, Runddisplay, Kachel, Watchface-Komplikationen, Haptik und Watch-APK-Transfer müssen auf echter Uhr geprüft werden (siehe `docs/TESTANLEITUNG_NEXT.md`).

## 4. App neu aufbauen (Material 3 Expressive, Themes, App-Icons, Opt-in-Analyse)

- [x] Vereinfachte Alltagsoberfläche mit Fokus auf Suche, nächste Abfahrten, Richtung, Steig/Gleis und Zeit-Herkunft; bestehende Funktionen, Einstellungen, Favoriten, Routen und Offline-GTFS bleiben erhalten
- [x] MaterialExpressiveTheme, MotionScheme und LoadingIndicator auf dem Handy, TransformingLazyColumn und EdgeButton auf der Uhr. Komponenten- und Kontrasttests mit begrenzter Abdeckung sind in der [Material-Checkliste](MATERIAL3_EXPRESSIVE_CHECKLIST.md) dokumentiert.
- [x] Abfahrtstafel mit 320 dp Breite, 150 % Schrift und simulierter Animator-Skala null. Bei Ausfall ist die Fahrt gesperrt und die Erklärung der Zeitquelle weiterhin bedienbar.
- [x] 7 Themes (NEW Beere, Android Systemfarben/Material You, Ozeanblau, Signalgrün, Bernstein, Monochrom, Eigene Farbe) + Hell/Dunkel/OLED/Hoher Kontrast mit Live-`ThemePreviewCard`
- [x] Vier adaptive App-Symbole mit Vorschau und exklusiver Auswahl. `AppIconManagerTest` prüft die Übergänge und wiederholte Auswahl auf Robolectric API 35 und 36.
- [x] Freiwillige Nutzungsanalyse (`OptInAnalytics` + Datenschutz-UI): standardmäßig aus, ausdrückliches Opt-in, jederzeit widerrufbar mit sofortigem Löschen, nur 4 grobe nicht-personenbezogene Zähler, 0 Netzwerkanfragen ohne Einwilligung/nach Widerruf, keine Monetarisierung
- [x] [Upgrade der beiden veröffentlichten Handy-APKs](https://github.com/Eibelucas/VRR-status/actions/runs/49141555631/job/151168494655) von 26.12.0 auf 26.12.1 im Android-15-Emulator. Die App startet nach dem Wechsel auf jedes der vier Symbole. Android meldet jeweils genau einen Launcher-Eintrag. Der Test vergleicht Einstellungen, Favoriten, Routenpläne und die SHA-256-Werte aller fünf aktiven GTFS-Dateien.
- [ ] **Samsung One UI & TalkBack-Praxislauf:** App-Icon-Wechsel auf Samsung One UI + zweitem Launcher sowie vollständiger TalkBack-Durchlauf am echten Gerät

## 5. Home Assistant und weitere Erweiterungen

- [x] Lokale Home-Assistant-Integration (`homeassistant/custom_components/mitfahrt/`): Config Flow (Server-URL, Profil, Haltestelle, Richtung/Linien), Abfahrts-/Verspätungs-/Datenalter-/Quellenstatus-Sensoren, veraltungssichere Störungs-/Ausfall-/Steigwechsel-Binary-Sensoren, fähigkeitsgesteuerter `device_tracker` (nur bei freigegebenen Fahrzeugpositionen), `de`/`en`-Übersetzungen, **67/67 Tests grün**. Veraltete Echtzeitwerte einzelner Fahrten fallen nach 120 Sekunden auf Planzeit zurück. Aktuelle Nachbarzeilen bleiben erhalten.
- [x] Dashboards & Blueprints (`homeassistant/dashboards/`, `homeassistant/blueprints/`): Standard-Abfahrtstafel, Kiosk-Wandtablet, kompakte Karte, entdoppelter Störungs-Blueprint mit Veraltungsschutz, lokaler Ride-Status-Webhook-Blueprint (nur fiktive Beispiele). Jinja2-Tests prüfen die Schalter für Benachrichtigung und Sprachausgabe sowie Folgeereignisse bei bereits aktivem Störungssensor.
- [x] Optionaler lokaler Home-Assistant-Webhook in der Handy-App (`HomeAssistantWebhook` + Einstellungs-UI, Standard aus, nur ausgewählte Fahrtstatus-Events, keine Hintergrund-Ortung). Beide Einstellungsansichten verdecken private Adressen beim Verlassen und erlauben, sie zu löschen.
- [x] Leitfaden für weitere offene Quellen (`docs/OPEN_SOURCES_GUIDE.md`: GTFS.de, DB FaSta, VBB, Mobility Database mit Lizenzregeln)
- [x] Vergleich über einen laufenden lokalen HTTP-Server mit fiktivem Feed, dem JVM-Adapter und dem API-Client der Home-Assistant-Komponente. Abgeglichen werden Haltestelle, Fahrtkennung, Linie, Ziel, Steig, Buchung und Zeit. Ein vollständiger Home-Assistant-Core wurde nicht gestartet.

## Audit-Fixes & Gesamtverifikation (`26.12.1`)

- [x] Review der 16 Ausgangscommits von 0991d47 bis 74fce72. Nacharbeiten betreffen insbesondere Quellenprofile, Einwilligung und Backup, Nebenläufigkeit, Zeitauflösung, GTFS, VRR-Sperren und Komponenten im Release-Paket.
- [x] Historischer Stand 74fce72 mit 1.074 bestandenen Tests.
- [x] **1.177 bestandene Prüfungen** am Release-Commit `5b96b73`. 926 App-Tests, 77 Shared-Tests, 54 Wear-Tests, 26 Skripttests, 25 Servertests, 67 Tests der Home-Assistant-Komponente sowie je ein HTTP- und GTFS-Integrationstest. Die zwei im regulären App-Lauf übersprungenen Vergleiche liefen separat erfolgreich und sind jeweils einmal gezählt.
- [x] 18 Robolectric-Aufnahmen auf API 35 und 36. 13 Handyansichten bei 150 % Schrift einschließlich der gestarteten MainActivity. Fünf Wear-Ansichten bei 192 und 225 dp, davon drei mit 150 % Schrift. Auf dem Handy umfasst die Prüfung auch einen Activity-Neuaufbau, den Symbolwechsel und simulierte Ergebnisse der Android-Dateiauswahl. Der separate Android-15-Lauf nutzt den Systemdialog des Emulators.
- [x] Android Lint meldet lokal **0 Fehler**, 166 Warnungen und vier Hinweise. Die Aufteilung beträgt 122 Warnungen für das Handy, 33 für Wear und 11 für das Zifferblatt. Dazu zählen Pluralhinweise für die Abkürzung „Min“ und für Abschnittsnummern. Der Tag-Lauf auf GitHub meldete beim Handy zusätzlich die Zielversion und die Gradle-Version.
- [x] Debug und Release für alle drei Module, R8 für App und Wear. Das Zifferblatt ist ein WFF-Ressourcenpaket. Alle drei Release-APKs tragen dasselbe Android-Debugzertifikat wie die veröffentlichten APKs der Version 26.12.0. Der Pakettest prüft den hinterlegten Zertifikatfingerabdruck, Paketnamen, Versionen, Gerätetypen, WFF-Eigenschaft und Prüfsummen.
- [x] `scripts/check_release_components.py` prüft das erzeugte Manifest und DEX-Klassendefinitionen. 11 App- und 8 Wear-Komponenten sind vorhanden. Vier exportierte Aliase haben unterschiedliche Icons, jeweils MAIN/LAUNCHER und ein gemeinsames Ziel. Standardmäßig ist nur der Standard-Alias aktiv. Zusätzliche pauschale Keep-Regeln waren dafür nicht erforderlich.
- [x] [Android 15 auf GitHub](https://github.com/Eibelucas/VRR-status/actions/runs/49141555631/job/151168494655) mit den veröffentlichten APKs. Die echte Dateiauswahl, Vorschau, Abbruch und Übernahme, der lokale Favorit und die Zeitdetails funktionieren mit 150 % Schrift, hohem Kontrast und reduzierter Bewegung. Das Absturzprotokoll enthält keinen Eintrag der App. Im Profil mit VRR-Unterstützung bleibt eine fiktive Abfahrt aus dem lokalen Speicher sichtbar. Beim Kennzeichen für VRR und bei unbekannter Herkunft wird dieselbe Abfahrt auch nach Aktualisierung ausgeblendet. In beiden Profilen meldete Android vor der Kontrollmessung keinen Verkehr für die App. Nach einer getrennten, manuellen GitHub-Updateprüfung verzeichnete dieselbe App gesendete und empfangene Bytes.
- [x] Nach dem Release bestehen 35 Skripttests und 10 Tests für die Emulatorsteuerung. Der neue Prüfschritt verifiziert die acht öffentlichen Dateien mit Lesezugriff. Der [ursprüngliche Tag-Lauf](https://github.com/Eibelucas/VRR-status/actions/runs/49113553311) scheiterte beim erneuten Signieren. Auf dem Testzweig darf die automatische Veröffentlichung nur noch bei einem fehlenden Release starten. Die ursprüngliche Tag-Version blieb unverändert.
- [ ] Während einer aktiven Fahrt VRR abschalten und auch Hintergrunddienst, Widgets, Netzansichten und gekoppelte Uhr mit Messung prüfen. Der Emulator startete im lokalen Modus mit bereits abgeschaltetem VRR.
- [ ] Vollständige englische Oberfläche, vollständige WCAG-/TalkBack-Abnahme und Systemanimationen auf Geräten.
- [ ] Ein Merge nach `main` ist weiterhin offen. Der [GitHub-Release v26.12.1](https://github.com/Eibelucas/VRR-status/releases/tag/v26.12.1) ist veröffentlicht. Die nachfolgenden Teständerungen gehören zu PR 8.

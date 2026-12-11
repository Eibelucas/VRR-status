## Mitfahrt 26.12.1

- **Fahrplan, Steige & Einstieg:** Fahrten ohne Einstieg (`pickup_type=1` sowie Endhaltestellen) erscheinen nicht mehr als Phantom-Abfahrten in der Tafel, bleiben aber im Fahrtverlauf erhalten. Rufbusse und Fahrten mit Anmeldung werden in GTFS und EFA sichtbar als „Anmeldung / Rufbus“ markiert. An Haltestellen mit mehr als zwei Steigen wird der tatsächliche Steig (bzw. „Gleis“ bei Bahnen) direkt neben der Abfahrtszeit angezeigt; fehlende Angaben werden offen ausgewiesen und nicht geraten. GTFS-Importe unterstützen nun auch `translations.txt`, beliebige Betreiber sowie getrennte Vorschau und Bestätigung mit Schutz des Altbestands.
- **Regionen, VRR-Sperre & offene Schnittstelle:** VRS-Livezugriff und fiktive Testdaten wurden aus dem Produktivcode entfernt. VRR lässt sich vollständig über App, Hintergrunddienst, Widgets, Uhr und Netzansichten abschalten. Neu hinzu kommen das versionierte, deklarative Quellenprofil (`DeclarativeSourceProfile`) ohne ausführbaren Code, ein Adapter (`MitfahrtServerAdapter`) für den neuen, selbst hostbaren Mitfahrt-Dienst (`server/`), ein offener i18n-Unterbau (`de`/`en`, unabhängig vom Betriebsgebiet) sowie die lokale Home-Assistant-Integration samt Beispiel-Dashboards und Automations-Blueprints (`homeassistant/`).
- **Livezeit-Parität Handy & Uhr:** Dynamische Restzeit-Neuberechnung bei ausgewähltem Bus bleibt erhalten und wird auf Handy, Uhr, Kachel und Zifferblatt konsistent mit Herkunft und Datenalter angezeigt; veraltete Daten erscheinen nie als live. Wear-OS-Komplikationen nutzen wieder den korrekten System-Intent-Filter, die Uhr empfängt `/mitfahrt/ride/v2`, Komplikationen und Kachel respektieren Ausfall/Pause/Veraltung inklusive `ValidTimeRange` und Planzeit-Fallback.
- **Material 3 Expressive, Themes & wählbare App-Icons:** Tonal gestufte Flächenhierarchie, Expressive-Formen, Tabular-Zahlen, „Woher kommt diese Zeit?“-Aufschlüsselung auf Handy und Uhr, 7 Farbthemes mit Live-Vorschau (Status nie nur über Farbe) und 4 wählbare adaptive App-Icons (Standard, Dunkel, Minimal, Retro).
- **Datenschutz & Zuverlässigkeit:** Freiwillige Nutzungsanalyse (standardmäßig aus, Opt-in, jederzeit widerrufbar mit sofortigem Löschen, nur grobe Zähler ohne Standort/Haltestellen/Geräte-IDs), optionaler lokaler Home-Assistant-Webhook (ohne Hintergrund-Ortung), keine persönlichen Daten oder Beispiele im Produktivcode. Außerdem umfassende Stabilitätsfixes in `RideService` (Android 14–16 FGS, 3s-GPS-Kadenz, Standort-Subscription), `MorningCheckScheduler`, Widgets (ohne Main-Thread-ANRs und ohne `PendingIntent`-Kollisionen), PDF-Export/Mobilitätsgarantie, Backup-Merge und Watch-APK-Signaturprüfung.

## Mitfahrt 26.12.0

- **Gemeinsamer Fahrtstatus für Handy & Uhr:** Einheitliche Auflösung von Planzeit, echter Live-Prognose, Quelle und Datenalter über `:shared` sowie abwärtskompatibles Watch-Protokoll v2. Fehlen aktuelle Live-Daten, zeigt die Uhr ehrlich dieselbe Planzeit wie das Handy statt veralteter Live-Werte.
- **Vollständige VRR-Abschaltung:** Zentrale Quellensperre über alle Abrufpunkte inklusive Schutz gegen verspätete Antworten nach dem Abschalten – bei „VRR aus“ gehen keine Abfragen an den VRR und alte VRR-Cachewerte werden ausgeblendet; lokale Fahrpläne bleiben nutzbar.
- **Lokaler GTFS-Fahrplanimport (offline):** Eigene GTFS-ZIP-Dateien über die Android-Dateiauswahl importieren – ohne Upload, ohne automatisches Nachladen und mit null Netzaufrufen im Modus „Nur lokaler Fahrplan“. Unterstützt Feiertagsausnahmen (`calendar_dates.txt`), Fahrten nach Mitternacht (`>= 24:00`), Gültigkeits- und Ablaufprüfung, Pfad-/Größenlimits sowie sicheren Austausch bei Erhalt des Altbestands im Fehlerfall.
- **Betriebsgebiete & ehrliche Fähigkeiten:** Versionierte Adapter-Schnittstelle mit auswählbarem Betriebsgebiet; ohne echte Live-Fahrzeugpositionen bleibt die Livekarte verborgen. VRS-Livezugang ist nicht enthalten und es werden keine fiktiven Abfahrten angezeigt.

## Mitfahrt 26.11.2

- **Losgehzeit & Morgen-Check:** Vor dem Einsteigen zeigen App, Now Bar, Uhr und Widget „Los in 4 Min“ / „Jetzt los“ / „Knapp“. Pro Route lässt sich ein Morgen-Check einschalten, der vor dem Zeitfenster still prüft und mit einem Tipp die Fahrt oder die Ausweichroute startet.
- **Bus verpasst, durchgefahren oder zu voll:** Ein Tipp hält es im Fahrtbericht fest und wechselt direkt auf den nächsten Bus zu deinem Ziel – in der App, auf der Now Bar und auf der Uhr.
- **Steig zuerst an Knotenpunkten:** An MG Hbf, Rheydt Hbf & Co. steht der Steig vorne, bei einem Steigwechsel vibriert es sofort (auch für den Anschluss).
- **Funkloch-Schutz:** Sofortiges Neuladen, wenn das Netz zurückkommt, sanftes Zurückfahren bei Fehlern, Offline-Fahrplan im Widget und vorgeladene Kartenkacheln entlang der Strecke.
- **Anschlusswächter:** Prüft den Anschluss auch bei gesperrtem Handy und bietet nach dem Ausstieg „Weiter mit …“ an.
- **Ehrliche Prognose:** Hinweis, wenn VRR „pünktlich“ meldet, der Bus selbst aber deutlich später unterwegs ist.
- **Verspätungsbeleg 2.0:** Kurztext zum Teilen und ein vorsichtiger Hinweis auf die Mobilitätsgarantie NRW ab 20 Min Verspätung oder Ausfall.
- **Halte-Countdown zum Fühlen:** Vibration 3 und 2 Halte vor dem Ausstieg (nur bei sicheren Daten).

## Mitfahrt 26.11.1

- **Neues Design & Einstellungen:** Klares, kontrastreiches Layout ohne Lila-Stich, 3 Tabs (Start, Abfahrten, Fahrten) und komplett überarbeitete Einstellungen mit Live-Vorschau, Farb-Swatches, Schriftgrößen-Slider und direktem Vibrationstest.
- **Karten-Widget mit 2 Modi:** Reine Vollbild-Straßenkarte ohne Bedienleisten, mit einem kompakten Umschalt-Chip zwischen **Zoom Out (Strecke)** und **Zoom In (Bus-Fokus)**.
- **Now Bar & Sperrbildschirm mit Live-Buskarte:** Die erweiterte Now Bar zeigt direkt ein Live-Kartenbild im Bus-Fokus (weiterhin voll Android-16-promotable), zusätzlich erscheint auf dem Sperrbildschirm eine große Live-Buskarte mit direktem Umschalten zwischen Bus-Fokus und Gesamtstrecke.
- **Wear OS & Zifferblatt mit Vollbild-Karte:** Sowohl die Watch-App als auch das Zifferblatt **Mitfahrt Live** zeigen die volle OpenStreetMap-Live-Buskarte randlos im Kreis, inkl. automatischem Kachel-Abruf, Ein-Tipp-HUD-Ausblenden und Bus-Fokus/Strecke-Umschalter direkt auf der Uhr.
- **Suche wie in Google Maps:** Neben Haltestellen findet die Suche jetzt Unternehmen, Geschäfte, POIs und exakte Hausnummern per OpenStreetMap-Geocoder mit lokalem Fokus und Tür-zu-Tür-Routing über VRR.
- **Direkte Bus-Erkennung über Live-Daten:** Verknüpft NEW-Haltestellen-IDs (`stationid`) und Fahrziel (`LIDNAME`) direkt mit den VRR-Livezeiten, sodass der eigene Bus auch ohne laufendes Handy-GPS zugeordnet wird.


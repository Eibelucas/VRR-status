## Mitfahrt 26.12.1

- **Abfahrten und Steige.** Die Tafel zeigt, wo der Einstieg möglich ist und ob du die Fahrt anmelden musst. Endhalte und Halte ohne Einstieg bleiben im Fahrtverlauf sichtbar. Linien und Aktionen umbrechen bei großer Schrift.
- **Aktive Fahrt und Umstieg.** Tippe auf die Zeit, um zwischen Fahrplan, Betreiberprognose, GPS und Fahrzeugposition zu unterscheiden. Die App vergleicht Ankunft und Abfahrt getrennt. Nur Meldungen zur passenden Fahrt und Einstiegsstation beeinflussen den Anschluss. Die Uhr blendet veraltete Umstiegsangebote auch ohne Verbindung aus.
- **Erscheinungsbild.** Auf dem Handy gibt es sieben Akzentoptionen und vier App-Symbole mit Vorschau. Die Farbauswahl und die Korrekturen beim Einstieg bleiben bei großer Schrift bedienbar. Handy und Uhr berücksichtigen reduzierte Bewegung.
- **Sprachen und Widgets.** Die Sprachwahl ist vom Betriebsgebiet unabhängig. Deutsch und Englisch gelten jetzt auch für Favoriten, die Suche in der Nähe, GTFS-Fehler, Umstiege und weitere Meldungen auf der Uhr und im Kartenwidget. Einige Detailtexte bleiben deutsch. Das Fahrtwidget prüft den ursprünglichen Beobachtungszeitpunkt und zeigt bei fehlenden Angaben die Planzeit.
- **Offline-Fahrpläne.** Eine Vorschau geht dem Ersetzen des Fahrplans voraus. Abbruch und ungültige Archive lassen den bisherigen Bestand bestehen. Bei neuen Importen bleiben Fahrten nach Mitternacht am letzten Betriebstag verfügbar. Das lokale Skript verarbeitet mit `--large-feed` größere Haltezeittabellen. Die Grenzen auf dem Handy bleiben gleich.
- **Datenquellen.** Bei ausgeschaltetem VRR blendet Mitfahrt gespeicherte Tafeln und alte VRR-Prognosen, Ausfälle und Steigwechsel aus. Die Uhr verwirft auch verspätete Nachrichten aus einem früheren Freigabezeitraum. Der VRS-Livezugriff bleibt entfernt.
- **Eigener Server und Home Assistant.** Der Server berücksichtigt die Zeitzone des Betriebs und liefert Betriebstag und Steiganzahl. Home Assistant prüft jede Fahrt einzeln auf Aktualität. Die Vorlagen berücksichtigen aufeinanderfolgende Störungen und die Schalter für Benachrichtigung und Sprachausgabe.
- **Datenschutz und Zuverlässigkeit.** Freiwillige Analyse und Webhook sind standardmäßig aus. Zieladressen werden beim Verlassen der Einstellungen wieder verdeckt. Sicherungen übertragen weder Webhook-Ziele noch Einwilligungen. Weitere Korrekturen betreffen Fahrtdienst, Standortabfragen, PDF-Export, Updateplanung und die Prüfung der Wear-APK.

### Installation

| Gerät | Datei |
|---|---|
| Android-Handy ab Android 10 | `Mitfahrt-26.12.1.apk` |
| Wear OS | `Mitfahrt-Wear-26.12.1.apk` |
| Optionales Zifferblatt für kompatible Uhren | `Mitfahrt-WatchFace-26.12.1.apk` |

Alle drei Pakete verwenden dasselbe Android-Debugzertifikat wie die GitHub-Version 26.12.0. Die beiden Update-Dateien und die SHA-256-Prüfsummen sind für die Updateprüfung bestimmt.

### Prüfstand

1.177 automatisierte Prüfungen und sechs Builds sind erfolgreich. Der lokale Abgleich mit dem NRW-Sollfahrplan vom 29.10.2026 ergab 84 von 84 übereinstimmenden Abfahrtseinträgen. Der erneute Installations- und Upgradetest auf Android 15 ist wegen eines Emulatorproblems offen. Galaxy Watch 5 Pro, One UI, ein zweiter Launcher und die vollständige TalkBack-Bedienung stehen noch zur Geräteprüfung aus. Einzelheiten stehen in der [Roadmap](docs/ROADMAP_CHECKLIST.md) und der [Testanleitung](docs/TESTANLEITUNG_NEXT.md).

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


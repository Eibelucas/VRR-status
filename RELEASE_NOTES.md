## Mitfahrt 26.12.1 – lokaler Teststand, unveröffentlicht

- **Abfahrten und Steige.** Abfahrten ohne Einstieg und Endhalte bleiben aus der Tafel heraus. Der Fahrtverlauf enthält sie weiterhin. Die Tafel zeigt Buchungspflichten und die gemeldeten Steige oder Gleise. Bei großer Schrift verteilen sich die Linien auf mehrere Reihen.
- **Umstieg.** Die App prüft die Fahrt und die Einstiegsstation, bevor sie eine Anschlussmeldung übernimmt. Die Uhr blendet ein abgelaufenes Umstiegsangebot auch ohne Verbindung aus. Bei großer Schrift kann das Ziel in eine eigene Zeile umbrechen.
- **Fahrtmeldungen.** Eine frühe Ankunft reicht für die Meldung „Bus verpasst“ allein nicht aus. Die Verspätung wird mit der passenden Ankunft oder Abfahrt verglichen. Beim Abschalten von VRR entfernt die App die gekennzeichneten VRR-Hinweise. Die englische Sprachwahl gilt jetzt auch für Umstiege und weitere Meldungen auf Handy und Uhr.
- **Widgets und Abfahrtstafel.** Widgets berücksichtigen bei Einstiegsprognosen das Alter der ursprünglichen Meldung. Fehlt der Beobachtungszeitpunkt, erscheint die Planzeit. Die englische Sprachwahl gilt auch für Steig- und Gleisansagen, das Prognosealter und die Einstiegsaktion. Bei Ausfall bleibt die Zeitquelle erreichbar.
- **Große Regionalfahrpläne.** Mit `--large-feed` kann das lokale Skript jetzt größere Haltezeittabellen verarbeiten. Die Importgrenzen auf dem Handy bleiben gleich.
- **Start und aktive Fahrt.** Die Zielsuche ist hervorgehoben. Die Zeitquelle öffnet eine Erklärung der angezeigten Zeit. Veraltete Prognosen werden bei der Aufschlüsselung auf Handy und Uhr berücksichtigt. Die Uhr begrenzt die Aktualität auch anhand des Beobachtungszeitpunkts.
- **Darstellung.** Das Handy verwendet experimentelle Material-3-Expressive-Komponenten, sieben Akzentoptionen und eine statische Ladeanzeige bei reduzierter Bewegung. Die Symbolauswahl zeigt die vier tatsächlichen Launcher-Grafiken. Ab Android 13 wechseln die Aliase gemeinsam. Auf der Uhr sitzt die Aktualisierung am unteren Rand.
- **Sprache.** Deutsch und Englisch sind unabhängig vom Betriebsgebiet wählbar. Einrichtung, Suche, Fahrplandetails, Symbolauswahl, Teile der Meldungen, Widgets und Uhr berücksichtigen die Sprachwahl. Die Demofahrt verwendet übersetzte Bezeichnungen ohne feste Liniennummer. Widgets und Komplikationen zeigen in ihren Vorschauen Feldnamen. Einige Ansichten und Detailtexte bleiben deutsch.
- **Fahrplandaten.** Der lokale Import zeigt vor dem Ersetzen eine Vorschau und unterstützt Übersetzungen aus dem Feed. Bei neuen Importen bleiben Nachtfahrten am letzten Betriebstag nach Mitternacht sichtbar. Widersprüchliche Betreiberzeitzonen brechen den Import ab. Der bisherige Fahrplan bleibt in diesem Fall erhalten. Der eigene Server berücksichtigt die Zeitzone des Betriebs und liefert Betriebstag und Steiganzahl. Importierte Serverprofile übernehmen das in der Vorschau gezeigte HTTPS-Ziel. Die Home-Assistant-Integration kann dieselbe Abfahrtstafel lesen.
- **Datenquellen.** Der VRS-Livezugriff bleibt entfernt. Die VRR-Sperre erfasst auch gespeicherte Tafeln, verspätete Aktualisierungen und alte Prognosen, Ausfälle und Hinweise in gespeicherten Fahrten. Bei der Übertragung an die Uhr hat der Schalter Vorrang.
- **Datenschutz und Zuverlässigkeit.** Einwilligungen und Webhook-Ziele werden vom Backup getrennt. Die freiwillige Analyse ist standardmäßig aus. Der Widerruf ist gegen gleichzeitige Zählerzugriffe abgesichert. Weitere Korrekturen betreffen Fahrtdienst, Standortabfragen, Widgets, PDF-Export, Updateplanung und Watch-APK-Prüfung.

Der Offline-Vergleich mit dem offiziellen NRW-Archiv vom 29.10.2026 ist bestanden. Die Geräteabnahme und die Freigabe zur Veröffentlichung stehen aus. Die Prüfstände sind in [Roadmap](docs/ROADMAP_CHECKLIST.md) und [Testanleitung](docs/TESTANLEITUNG_NEXT.md) getrennt dokumentiert.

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


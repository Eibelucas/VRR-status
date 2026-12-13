# Regionale Fähigkeiten- und Nutzungsrechts-Matrix (Phase 2-Grundlage)

> **Hinweis zur Verifikation:** Alle Angaben basieren auf öffentlich recherchierbaren, offiziellen Dokumentationen. Nicht eindeutig öffentlich dokumentierte Fähigkeiten, Endpunkte, Quotas oder Vertragsklauseln sind ausdrücklich als **`OFFEN (zu prüfen)`** markiert. Diese Übersicht ersetzt keine Rechtsberatung. Es sind weder Zugangsdaten noch persönliche Daten oder NEW-Rohdaten enthalten.

---

## 1. Vergleichsmatrix (Pflichtregionen + lokaler GTFS-Import)

| Region / Quelle | Protokolle / Formate | Soll-Daten & Haltestellen | Routing / Umstiege | Live-Prognosen | Ausfälle / Störungen | Live-Fahrzeugpositionen | Routengeometrie | Extras (Aufzüge etc.) | Lizenz / Zugang (Kurzfassung) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Mönchengladbach – NEW (`livebus.new.de`)** | Proprietäre Web-App (`OFFEN (zu prüfen)`) | Web-UI (keine offizielle Open-Data-API) | Nein (über VRR) | Web-UI (keine Open-Data-API) | `OFFEN (zu prüfen)` | Web-Karte (keine offizielle Open-Data-API) | `OFFEN (zu prüfen)` | Nein | Keine Open-Data-Freigabe verifiziert – sämtliche API-Rechte **`OFFEN (zu prüfen)`** |
| **Mönchengladbach & Düsseldorf – VRR (`opendata-oepnv.de`, `openservice.vrr.de`, `mip.vrr.de`)** | GTFS, CSV, EFA (XML/JSON/RapidJSON), TRIAS, REST/JSON (MIP) | Ja (GTFS, CSV, EFA) | Ja (EFA / TRIAS) | Ja (EFA / TRIAS) | Ja (EFA / Störungsmeldungen) | `OFFEN (zu prüfen)` (kein offizieller VRR-Direkt-Feed verifiziert) | EFA-Koordinaten / GTFS-`shapes.txt` `OFFEN (zu prüfen)` | Ja: **VRR MIP** (Aufzüge, Fahrtreppen, P&R, B&R, Bikesharing) | Statisch & MIP: **CC BY 4.0** (Einzeldatensätze prüfen); OpenService Produktiv: **Nutzungsvereinbarung API** & Freischaltung |
| **Köln – KVB (`kvb.koeln/service/open_data.html`)** | JSON, CSV, XML (`data.webservice-kvb.koeln`, EPSG:4326) | Teilweise (Haltestellen-/Infrastrukturlisten, kein GTFS) | Nein (über VRS) | Nein (über VRS) | Nur Anlagenstörungen (Linienbetrieb nur Website/VRS) | Nein | Nein | Ja: Aufzüge, Aufzugstörungen, Fahrtreppen, Fahrtreppenstörungen (~15 Min.), Verkaufsstellen | **Datenlizenz Deutschland – Zero – Version 2.0** (Marken/Logos ausgenommen) |
| **Köln – VRS (`vrs.de/fuer-unternehmen/open-data-service`)** | GTFS (SOLL), ASS, TRIAS, GTFS-RT (OpenService) | Ja (GTFS täglich 0–1 Uhr, Global-IDs/mastscharf) | Ja (ASS / TRIAS; offline via GTFS) | Ja (ASS / TRIAS / GTFS-RT) | GTFS-RT-Umfang (*TripUpdates* / *ServiceAlerts*) `OFFEN (zu prüfen)` | GTFS-RT *VehiclePositions* `OFFEN (zu prüfen)` | GTFS-`shapes.txt` / ASS-Geometrie `OFFEN (zu prüfen)` | Über KVB Open Data & DB FaSta | GTFS-SOLL: **Datenlizenz Deutschland – Zero – Version 2.0**; OpenService/GTFS-RT: **Registrierung + Nutzungsvereinbarung** (`api@vrs.de`) |
| **Düsseldorf – Rheinbahn (`rheinbahn.de`, `opendata.duesseldorf.de`)** | Keine eigene Open-Data-ÖPNV-API verifiziert → **über VRR** | Über VRR (+ städtische Geodaten `opendata.duesseldorf.de`) | Über VRR | Über VRR | Über VRR | `OFFEN (zu prüfen)` | Über VRR (`OFFEN (zu prüfen)`) | Über **VRR MIP** (Aufzüge/Fahrtreppen) & **DB FaSta** | Eigene Rheinbahn-API: **`OFFEN (zu prüfen)`**; sonst VRR-Bedingungen |
| **Lokaler GTFS-Import (`gtfs.org`)** | GTFS Schedule (ZIP mit UTF-8 CSV-`.txt`) | Ja (vollständig offline) | Ja (Soll-Routing via `stop_times`, `transfers`, `calendar*`) | Nein (nur Soll) | Nein (nur Soll) | Nein | Ja, sofern `shapes.txt` im Feed vorhanden | Statisch (`wheelchair_boarding`, `pathways.txt`), kein Live-Status | **Abhängig vom jeweiligen Quell-Feed** (`licenses.txt` / `attributions.txt` / Portal) |

---

## 2. Detailbewertung je Region und Quelle

### 2.1 Mönchengladbach: NEW (`livebus.new.de`)

- **Offizielle Quellen:** <https://www.new.de/oepnv>, <https://livebus.new.de>
- **Fähigkeiten:**
  - *Soll/Haltestellen, Routing:* Nicht als offizielle NEW-Open-Data-API dokumentiert (offizieller Verbundweg über VRR).
  - *Live-Fahrzeugpositionen:* Auf der öffentlichen Webkarte `livebus.new.de` sichtbar; eine dokumentierte Drittclient-Open-Data-API ist nicht verifiziert (`OFFEN (zu prüfen)`).
  - *Live-Prognosen / Ausfälle / Routengeometrie:* Über eigene NEW-API nicht dokumentiert (`OFFEN (zu prüfen)`).
- **Nutzungsrechte (`livebus.new.de`):**
  - *Direktabruf durch Client:* **`OFFEN (zu prüfen)`** (keine veröffentlichte Open-Data-Lizenz oder Drittclient-Freigabe verifiziert).
  - *Lokales Caching / Speicherung:* **`OFFEN (zu prüfen)`**.
  - *Weiterverteilung / Spiegelung:* **`OFFEN (zu prüfen)`** (ohne Lizenz/Vertrag nicht zulässig; keine NEW-Rohdaten ins öffentliche Repository aufnehmen).
  - *Quellenangabe / API-Key / Rate Limits:* **`OFFEN (zu prüfen)`**.
- **Konsequenz für das Adapter-Design:** Fahrzeugpositionen der NEW werden strikt getrennt von Ankunftsprognosen modelliert (`SourceCapability.VEHICLE_POSITIONS` ohne `PREDICTIONS`). Ist keine zulässige Fahrzeugquelle konfiguriert oder aktiv, werden Live-Fahrzeug-Funktionen ausgeblendet (`FeatureVisibility.HIDDEN_UNSUPPORTED` bzw. `HIDDEN_SOURCE_DISABLED`).

### 2.2 Mönchengladbach & Düsseldorf: VRR

- **Offizielle Quellen:**
  - OpenData ÖPNV: <https://www.opendata-oepnv.de>
  - VRR OpenService (Produktiv & Test): <https://openservice.vrr.de>, <https://openservice-test.vrr.de>
  - VRR Mobilitäts- und Infrastruktur-Plattform (MIP): <https://mip.vrr.de>
- **Protokolle & Fähigkeiten:**
  - *Statisch:* GTFS-Soll-Fahrpläne, Haltestellen-/Linien-CSV.
  - *Dynamisch (OpenService):* EFA (`XML_STOPFINDER_REQUEST`, `XML_COORD_REQUEST`, `XML_DM_REQUEST`, `XML_TRIPSTOPTIMES_REQUEST`, `XML_STOPSEQCOORD_REQUEST`, `XML_TRIP_REQUEST2`, `XML_ADDINFO_REQUEST`), TRIAS.
  - *Prognosen & Ausfälle:* Über EFA / TRIAS verfügbar; exakte vollständige Abdeckung je Störungstyp und möglicher direkter GTFS-RT-/SIRI-Feed des VRR: **`OFFEN (zu prüfen)`**.
  - *Live-Fahrzeugpositionen:* Kein offiziell dokumentierter VRR-Direkt-Feed verifiziert → **`OFFEN (zu prüfen)`**.
  - *Routengeometrie:* EFA liefert streckenbezogene `coords` für ausgewählte Fahrten; vollständige Abdeckung im statischen VRR-GTFS (`shapes.txt`): **`OFFEN (zu prüfen)`**.
  - *Extras:* VRR MIP liefert Aufzug-/Fahrtreppenstatus, P&R, B&R und Bikesharing per REST/JSON.
- **Nutzungsrechte:**
  - *Statische Daten & VRR MIP:* **CC BY 4.0** (einzelne Datensätze auf `opendata-oepnv.de` teils abweichend prüfen). Direktabruf, lokales Caching und Weiterverteilung unter CC BY 4.0 mit Namensnennung (**VRR AöR**) grundsätzlich zulässig; MIP-Produktivbetrieb nach Absprache (`opendata-oepnv@vrr.de`). Numerische Rate Limits: **`OFFEN (zu prüfen)`**.
  - *VRR OpenService (`openservice.vrr.de`):*
    - *Direktabruf:* Testsystem für Entwicklung/Test frei; Produktivbetrieb erfordert Kontaktaufnahme (`openvrr@vrr.de` / `opendata-oepnv@vrr.de`) und **Nutzungsvereinbarung API**.
    - *Lokales Caching / Speicherung:* Kurzzeitiges Caching technisch sinnvoll; genaue vertragliche Speicherfristen: **`OFFEN (zu prüfen)`**.
    - *Weiterverteilung / Spiegelung:* Weiterbetrieb als eigener Proxy oder Weiterverteilung an Dritte laut typischer API-Vereinbarung einschränkungspflichtig → exakter Vertragstext **`OFFEN (zu prüfen)`**.
    - *Quellenangabe / API-Key / Limits:* Konkrete Pflichtformulierung, Authentifizierung und Anfragekontingente (Requests/Min bzw. Tag): **`OFFEN (zu prüfen)`**.

### 2.3 Köln: KVB & VRS

#### KVB (Kölner Verkehrs-Betriebe AG)
- **Offizielle Quellen:** <https://www.kvb.koeln/service/open_data.html>, Webservice `https://data.webservice-kvb.koeln/service/opendata/...`
- **Fähigkeiten:**
  - *Soll/Haltestellen:* Statische Infrastruktur-/Haltestellenlisten (kein vollständiges GTFS).
  - *Routing, Live-Prognosen, Fahrzeugpositionen, Routengeometrie:* **Nein** (läuft über VRS).
  - *Anlagenstatus (Extras):* Aufzüge (`aufzuege`), Aufzugstörungen (`aufzugsstoerung`), Fahrtreppen (`fahrtreppen`), Fahrtreppenstörungen (~15 Min. Aktualisierung; Einschränkungen an einzelnen Knotenpunkten laut KVB möglich), Verkaufsstellen in JSON/CSV (EPSG:4326). Aktuelle Endpunkt-Pfade direkt auf `kvb.koeln/service/open_data.html` gegenprüfen.
  - *Linienstörungen:* Nicht als eigene dokumentierte KVB-Open-Data-API → **`OFFEN (zu prüfen)`** (über VRS abdecken).
- **Nutzungsrechte:**
  - Lizenz: **Datenlizenz Deutschland – Zero – Version 2.0 (`dl-de/zero-2-0`)** (Marken/KVB-Logos ausgenommen).
  - *Direktabruf, lokales Caching, Weiterverteilung:* Unter `dl-de/zero-2-0` zulässig (ohne Gewährleistung).
  - *API-Key / Rate Limits:* Kein API-Key dokumentiert; verbindliche technische Abruflimits **`OFFEN (zu prüfen)`**.

#### VRS (Verkehrsverbund Rhein-Sieg)
- **Offizielle Quellen:** <https://www.vrs.de/fuer-unternehmen/open-data-service> (Kontakt: `api@vrs.de`), Sekundärportale `offenedaten-koeln.de`, `open.nrw`.
- **Fähigkeiten:**
  - *Soll/Haltestellen:* Tägliche **GTFS-SOLL-Daten** (mastscharf mit Global-IDs/DHID).
  - *Routing & Live-Prognosen:* Über OpenService (**ASS**, **TRIAS**, **GTFS-RT**); Soll-Routing offline aus GTFS-SOLL.
  - *Ausfälle / Störungen & Fahrzeugpositionen:* Umfang der VRS-GTFS-RT-Feeds (*TripUpdates*, *ServiceAlerts*, *VehiclePositions*) sowie `shapes.txt`/ASS-Geometrie: **`OFFEN (zu prüfen)`** (Schnittstellenbeschreibung nach Registrierung prüfen).
- **Nutzungsrechte:**
  - *GTFS-SOLL:* **Datenlizenz Deutschland – Zero – Version 2.0** (auf Drittportalen Lizenzangabe je Download prüfen) → Direktabruf, lokales Caching und Weiterverteilung unter `dl-de/zero-2-0` zulässig.
  - *OpenService / GTFS-RT:* Registrierung per E-Mail an `api@vrs.de` und **Nutzungsvereinbarung OpenService** nötig.
    - *Direktabruf:* Nach Freischaltung mit Zugangsdaten/API-Key.
    - *Lokales Caching / Speicherung:* Vertragliche Grenzen für Echtzeitdaten: **`OFFEN (zu prüfen)`**.
    - *Weiterverteilung / Spiegelung:* Weitergabe von Zugangsdaten/Daten an Dritte typischerweise untersagt → Vertragstext **`OFFEN (zu prüfen)`**.
    - *Limits / Attribution:* Definierte tägliche Abrufgrenze und Pflichtnennung laut Vereinbarung: **`OFFEN (zu prüfen)`**.
  - *Adapter-Stand in Mitfahrt:* `VrsKoelnAdapter` implementiert das dokumentierte VDV-431-2-TRIAS-Format inklusive leerem Laufzeit-Konfigurationspunkt (`vrs_trias_endpoint` / `vrs_requestor_ref` ohne eingebettete Schlüssel). Ohne eingetragene Freigabedaten arbeitet Köln ausdrücklich mit markierten fiktiven Testdaten (`DataOriginStatus.FICTIONAL_NOT_LIVE`) und ohne Livekarte.

### 2.4 Düsseldorf: Rheinbahn & VRR

- **Offizielle Quellen:** <https://www.rheinbahn.de>, <https://opendata.duesseldorf.de>, zentraler ÖPNV-Verbund über **VRR** (Abschnitt 2.2).
- **Fähigkeiten & Rechte:**
  - Keine eigenständige, öffentlich dokumentierte Open-Data-ÖPNV-API der Rheinbahn verifiziert → eigene Schnittstelle **`OFFEN (zu prüfen)`**.
  - Haltestellen, Fahrpläne, Routing, Live-Prognosen, Ausfälle und Infrastruktur (MIP) für Düsseldorf laufen über den **VRR** (mit denselben Fähigkeiten und offenen Vertragspunkten wie in Abschnitt 2.2).

### 2.5 Optionales Extra für Umstiegsbahnhöfe: DB InfraGO FaSta API

- **Offizielle Quelle:** DB API Marketplace (<https://developers.deutschebahn.com>)
- **Fähigkeiten:** Betriebsstatus von Aufzügen und Fahrtreppen an DB-Bahnhöfen in allen drei Zielregionen (REST/JSON).
- **Nutzungsrechte:** **CC BY 4.0** (Namensnennung DB InfraGO AG); erfordert API-Marketplace-Registrierung/Client-ID. Aktuelle Tarif-Rate-Limits: **`OFFEN (zu prüfen)`**.

---

## 3. Lokaler GTFS-Fahrplanimport (`gtfs.org`)

- **Spezifikation:** <https://gtfs.org/documentation/schedule/reference/>
- **Format & Fähigkeiten:**
  - ZIP-Archiv mit UTF-8 CSV-Dateien (`agency.txt`, `stops.txt`, `routes.txt`, `trips.txt`, `stop_times.txt`, bedingt `calendar.txt`/`calendar_dates.txt`).
  - Optional für erweiterte lokale Nutzung: `transfers.txt` (Umsteigezeiten), `shapes.txt` (Streckenverlauf), `feed_info.txt` (Herausgeber, Version, Gültigkeitszeitraum `feed_start_date`/`feed_end_date`), `translations.txt` (Mehrsprachigkeit, bedingt `feed_info.txt`), `wheelchair_boarding`/`pathways.txt` (statische Barrierefreiheit), `attributions.txt` & `licenses.txt`.
  - **Keine** Live-Prognosen, Ausfälle oder Fahrzeugpositionen (bei rein lokalem Import wird immer eindeutig `SCHEDULE_ONLY` / „Fahrplan“ angezeigt; Fahrzeugkarte bleibt ausgeblendet).
- **Nutzungsrechte:**
  - GTFS ist nur das Austauschformat; die Lizenz bestimmt stets der Feed-Herausgeber.
  - *Direktimport durch den Nutzer auf dem Gerät:* App liest `feed_info.txt`, `attributions.txt` und `licenses.txt` aus und zeigt Herausgeber, Gültigkeit und Lizenzhinweis vor dem Import an.
  - *Lokales Caching:* Für eigene Offline-Nutzung auf dem Gerät bei Open-Data-Feeds (`dl-de/zero-2-0`, `CC BY 4.0`) zulässig; bei fremden Feeds ohne klare Lizenz **`OFFEN (zu prüfen)`**.
  - *Weiterverteilung / Bündelung:* Nur mit ausdrücklich passender Lizenz erlaubt; keine geschützten Betreiber-Feeds ins öffentliche Repository aufnehmen.

---

## 4. Konsequenzen für Phase 2 (Adapter-Schnittstelle)

1. **Verbund und Betreiber getrennt modellieren:** Eine Region (z. B. `de-mg`, `de-k`, `de-d`) kombiniert Verbund-Adapter (VRR / VRS), optionale Betreiber-/Infrastruktur-Adapter (z. B. KVB Anlagenstatus, DB FaSta, zulässige Fahrzeug-Feeds) und lokale GTFS-Fahrpläne.
2. **Fehlende Fähigkeiten sauber ausblenden:** Liefert keine aktivierte Quelle der Region `SourceCapability.VEHICLE_POSITIONS` (z. B. Köln/Düsseldorf ohne freigegebenen Fahrzeug-Feed oder Mönchengladbach mit ausgeschaltetem/unverfügbarem Fahrzeug-Feed), bleibt die Live-Fahrzeugkarte verborgen (`FeatureVisibility.HIDDEN_UNSUPPORTED`), während `PREDICTIONS` und `STOPS_AND_SCHEDULE` weiterhin funktionieren.
3. **Nutzungsrechte vor Aktivierung prüfen:** Alle oben als `OFFEN (zu prüfen)` markierten Produktivzugänge (VRR OpenService-Vereinbarung, VRS OpenService-Registrierung, etwaige NEW-/Rheinbahn-Direktfreigaben) müssen vor einer öffentlichen Freischaltung als Standard-Adapter geklärt und im Quellenprofil mit Lizenz- und Ziel-Hinweis dokumentiert werden.

## 5. Abnahmeregel für die Abfahrtstafel

Eine Fahrt-ID ist nur innerhalb ihrer Region und ihrer Quelle eindeutig. Gleiche
Linien-, Fahrt- oder Haltestellen-IDs aus zwei unabhängigen Quellen sind kein
Nachweis, dass beide dieselbe Fahrt meinen. Mitfahrt führt solche Zeilen erst
zusammen, wenn es dafür eine überprüfte Zuordnung gibt. Bis dahin bleiben
Abfahrten getrennt. Daten, deren Region oder Herkunft nicht zur liefernden
Quelle passt, werden verworfen.

Für Mönchengladbach heißt das: Eine NEW-Fahrzeugposition kann die Livekarte
unterstützen, erscheint aber allein nicht als Abfahrt und wird nicht über eine
zufällig gleiche ID an eine VRR-Abfahrt angehängt. Eine lokale Planzeit wird
nicht zur Live-Prognose und übernimmt keinen fremden Ausfall. Das gilt genauso
für Köln mit lokalem Fahrplan und für Düsseldorf mit VRR und lokalem Fahrplan.

Die automatisierten Tests verwenden fiktive Fahrten. Sie prüfen keine
Freigabe oder Produktionsanbindung eines Betreibers.

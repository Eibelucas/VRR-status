# Selbst gehosteter Mitfahrt-Server und Home Assistant

Diese Anleitung beschreibt den lokalen Betrieb von Mitfahrt: den selbst
gehosteten Server (`server/`), die Home-Assistant-Integration, die fertigen
Dashboards und die beiden Automations-Blueprints. Alle Beispiele verwenden
ausschließlich fiktive Haltestellen und Linien („Musterstadt Nordbahnhof“,
„Linie F10“, „Südplatz“). Es sind keine echten Personen, Adressen,
Wohnkoordinaten oder Zugangsdaten enthalten.

## 1. Überblick

Mitfahrt bleibt auch mit Home Assistant lokal:

- Die App und Home Assistant sprechen ausschließlich mit dem **eigenen
  Mitfahrt-Server im lokalen Netzwerk**.
- Es gibt **keine Cloud-Anbindung**, keine API-Schlüssel in der
  Home-Assistant-Konfiguration und keine Hintergrund-Ortung.
- Der Server hält Quellen-Zugangsdaten und Lizenzinformationen; Home
  Assistant sieht nur die normalisierten Abfahrts-, Störungs- und optionalen
  Fahrzeugdaten.
- Home Assistant pollt den Server unabhängig von der Mitfahrt-App. Das
  Telefon muss nicht laufen, damit das Abfahrtsboard aktuell bleibt.

Der Datenvertrag ist versioniert (`schemaVersion: 1`). Die Integration prüft
beim Einrichten den Status-Endpunkt und lehnt unbekannte Vertragsversionen
mit einer klaren Meldung ab.

## 2. Lokaler Server

Der Server wird separat aus `server/` gebaut und gestartet. Er lauscht im
lokalen Netzwerk, zum Beispiel auf Port `8080`. Die Einrichtung von TLS,
Zugriffsschutz und Firewall ist Aufgabe des Betreibers; Home Assistant
speichert keine Server-Passwörter.

### 2.1 Endpunkte (Vertrag v1)

| Endpunkt | Zweck |
| :--- | :--- |
| `GET /api/v1/health` | Status, Vertragsversion und verfügbare Profile |
| `GET /api/v1/profiles` | Regionen/Quellen mit Fähigkeiten, Lizenz und Kartenfreigabe |
| `GET /api/v1/stops?region=<id>&q=<suche>&limit=<n>` | Haltestellensuche |
| `GET /api/v1/departures?region=<id>&stop_id=<id>&lines=<csv>&direction=<filter>&limit=<n>` | Normalisierte Abfahrten inklusive Live-Zustand |
| `GET /api/v1/vehicles?region=<id>&line=<optional>` | Fahrzeugpositionen, nur bei freigegebener Live-Karte |

Beispiel für eine Abfahrtsantwort (fiktiv, gekürzt):

```json
{
  "schemaVersion": 1,
  "regionId": "demo-region",
  "stopId": "stop-nordbahnhof",
  "stopName": "Musterstadt Nordbahnhof",
  "evaluatedAt": "2026-12-11T08:00:00+01:00",
  "lastSuccessfulFetchAt": "2026-12-11T07:59:50+01:00",
  "liveCapability": true,
  "liveMapVisible": true,
  "departures": [
    {
      "tripId": "trip-f10-001",
      "line": "F10",
      "destination": "Südplatz",
      "platform": "2",
      "platformLabel": "Steig 2",
      "plannedAt": "2026-12-11T08:05:00+01:00",
      "liveAt": "2026-12-11T08:08:00+01:00",
      "delaySeconds": 180,
      "timeState": "LIVE",
      "sourceDisplayName": "Fiktive Demo-Quelle",
      "observedAt": "2026-12-11T07:59:50+01:00",
      "dataAgeSeconds": 10,
      "bookingRequired": false,
      "cancelled": false
    }
  ]
}
```

Wichtig für alle Clients:

- `timeState` ist einer von `LIVE`, `SCHEDULE_ONLY`,
  `STALE_FALLBACK_TO_SCHEDULE`, `CANCELLED`, `NOT_AVAILABLE`.
- Ein Ausfall gilt nur als bestätigt, wenn `cancelled: true` **und**
  `timeState: "CANCELLED"` frisch gemeldet werden.
- Fehlende oder veraltete Live-Daten dürfen niemals als Ausfall oder
  Störung interpretiert werden.
- Fahrzeugpositionen erscheinen nur, wenn das Profil
  `VEHICLE_POSITIONS` führt, `liveMapAllowed: true` setzt und der Server
  `featureVisibility: "VISIBLE"` liefert.

## 3. Home-Assistant-Integration installieren

Die Integration liegt unter
`homeassistant/custom_components/mitfahrt/`.

1. Den Ordner `mitfahrt` nach
   `<Home-Assistant-Konfiguration>/custom_components/mitfahrt` kopieren.
   Bei einer Container- oder Supervisor-Installation ist das üblicherweise
   `/config/custom_components/mitfahrt`.
2. Home Assistant neu starten: **Einstellungen → System → Neu starten**.
3. **Einstellungen → Geräte & Dienste → Integration hinzufügen** öffnen und
   nach **Mitfahrt** suchen.

Die Integration benötigt nur `aiohttp`, das in Home Assistant bereits
enthalten ist. Es werden keine zusätzlichen Python-Pakete und keine
Cloud-Dienste installiert.

### 3.1 Einrichtungsdialog

Der Dialog führt in vier Schritten durch die lokale Einrichtung:

1. **Server:** Adresse des lokalen Mitfahrt-Servers, zum Beispiel
   `http://fahrplan.example.invalid:8080`. Die Integration ruft `/api/v1/health` und
   `/api/v1/profiles` auf. Fehlerhafte Adressen, eingebettete Zugangsdaten
   und fremde Vertragsversionen werden abgelehnt.
2. **Region:** Auswahl des Quellenprofils. Angezeigt werden Anzeigename und
   optional die Stadtbezeichnung aus der Profilantwort.
3. **Haltestelle:** Suchbegriff eingeben, dann aus den Treffern die
   Haltestelle wählen. Es werden nur Haltestellen der gewählten Region
   abgefragt; Standortdaten des Telefons werden nicht übertragen.
4. **Filter und Intervall:** optional Zielrichtung und Linienfilter
   (Komma-getrennt, zum Beispiel `F10, F11`), Abfrageintervall zwischen 15
   und 3600 Sekunden sowie – nur wenn Profil und Lizenz es erlauben – die
   Fahrzeugkarte.

Die Optionen lassen sich später über **Konfigurieren** ändern. Ein
Abfrageintervall von 60 Sekunden ist ein guter Standard; kürzere Intervalle
erhöhen die Last auf dem lokalen Server.

## 4. Entitäten

Pro eingerichteter Haltestelle entsteht ein Gerät „Mitfahrt
<Haltestellenname>“ mit folgenden Entitäten:

| Entität | Bedeutung |
| :--- | :--- |
| `sensor.*_naechste_abfahrt` | Nächste Abfahrt als `HH:MM`, `Ausfall` oder `Keine Abfahrt`; Attribute enthalten die vollständige Abfahrtstabelle |
| `sensor.*_verspaetung` | Verspätung der nächsten Abfahrt in Minuten; `None` bei Fahrplan, Veraltet oder Ausfall |
| `sensor.*_datenalter` | Sekunden seit der letzten erfolgreichen Beobachtung |
| `sensor.*_quellenstatus` | `Live`, `Fahrplan`, `Veraltet` oder `Nicht verfügbar` |
| `binary_sensor.*_ausfall` | Nur bei frisch bestätigtem Ausfall `true` |
| `binary_sensor.*_verspaetung` | Nur bei frischer Verspätung ab 5 Minuten `true` |
| `binary_sensor.*_steigwechsel` | Impuls bei einem frischen, bestätigten Steigwechsel |

Die Abfahrtstabelle im Attribut `departures` enthält je Fahrt unter anderem
`line`, `destination`, `platform`, `platform_label`, `time_state`,
`status_label`, `delay_minutes`, `cancelled`, `booking_required`,
`source_name`, `data_age_seconds` und `last_successful_fetch`.

### 4.1 Status und Aktualität

- **Live** gilt für aktuelle Prognosen. Die Grenze schließt 120 Sekunden ein.
  Bei 121 Sekunden verfällt die Prognose. Der ältere Wert aus dem berechneten
  Alter der Beobachtung und dem gemeldeten Alter bestimmt die Gültigkeit.
  Die seit dem Abruf verstrichene Zeit wird beim Auswerten berücksichtigt.
- **Fahrplan** steht für Sollzeiten. Rein statische Quellen ohne Live-Fähigkeit
  behalten diesen Zustand unabhängig vom Alter der Fahrplandatei.
- **Veraltet** kennzeichnet alte Live-Daten. Fehlen sowohl `observedAt` als
  auch ein gültiges `dataAgeSeconds`, ist eine Live-Meldung unbestätigt.
  Bei veralteten Einträgen verwenden die Tafel und die nächste Abfahrt die
  Planzeit. Veraltete Livezeiten, Verspätungen und Ausfälle werden unterdrückt.
  Eine frische Fahrt bleibt auswertbar, wenn nur die Altersgrenze einer anderen
  Zeile überschritten ist. Ein insgesamt veralteter Abruf sperrt alle Live-Angaben.
- **Nicht verfügbar** erscheint bei fehlgeschlagenem Abruf. Auch dann kann die
  letzte Tafel noch Planzeiten zeigen. Ein Ausfall erfordert sowohl `cancelled`
  als auch `timeState` mit dem Wert `CANCELLED` und aktuelle Daten.

Die Zustände werden beim Abruf und bei der Auswertung berechnet. Die Anzeige im
Dashboard aktualisiert sich mit dem nächsten von Home Assistant veröffentlichten
Sensorzustand. Die 120-Sekunden-Grenze ist kein eigener Aktualisierungstimer.

### 4.2 Fahrzeugpositionen

`device_tracker`-Entitäten entstehen **nur**, wenn alle Bedingungen erfüllt
sind:

1. Das Profil führt die Fähigkeit `VEHICLE_POSITIONS`.
2. Das Profil erlaubt die Live-Karte (`liveMapAllowed: true`).
3. Die Option „Fahrzeugpositionen anzeigen“ ist aktiviert.
4. Der Server liefert `featureVisibility: "VISIBLE"`.

Andernfalls legt die Integration null Tracker an. Es werden keine Marker
erfunden und keine geraden Linien zwischen Haltestellen gezeichnet.
Ungültige oder fehlende Koordinaten werden verworfen.

## 5. Dashboards

Die Beispieldateien liegen unter `homeassistant/dashboards/`. Sie enthalten
nur fiktive Daten und müssen an die eigenen Entity-IDs angepasst werden. Die
Entity-IDs hängen vom Geräte- und Entitätsnamen ab; am einfachsten die
Entwicklerwerkzeuge → Zustände öffnen und die tatsächlichen IDs einsetzen.

### 5.1 Standard-Abfahrtsboard

`departure_board_standard.yaml`

- Markdown-Kopf mit Statustext, Datenalter und letztem Abruf.
- Jede Abfahrt als eigene, umbrechende Zeile: Linie, Ziel, Steig, Sollzeit,
  Live-Zeit, Verspätung, Ausfall, Rufbus/Anmeldung und Textstatus.
- Entities-Karte mit allen Sensoren und Binärsensoren.
- Bewusst **keine** reine Farbcodierung und **kein** horizontaler Scroll.

Einbau: **Einstellungen → Dashboards → Dashboard hinzufügen → leeres
Dashboard**, danach im Rohkonfigurations-Editor den Inhalt der Datei
einfügen. Alternativ die Datei in der YAML-Dashboard-Konfiguration
einbinden.

### 5.2 Kiosk-Ansicht für Wandtablets

`kiosk_wall_tablet.yaml`

- Große Überschrift mit nächster Abfahrt und Quellenstatus.
- Bis zu fünf Abfahrten als große, mehrzeilige Blöcke.
- Tile-Karten für nächste Abfahrt, Verspätung und Status.
- Kompakte Einzelzeile für den schnellen Blick.
- Geeignet für ein Tablet im Quer- oder Hochformat; Inhalte brechen um,
  statt seitlich zu scrollen.

### 5.3 Kompakte Mobilkarte

`compact_line_card.yaml`

Eine einzelne Markdown-Karte für die Mitfahrt-App oder ein schmales
Mobil-Dashboard. Sie zeigt die nächsten drei Abfahrten, den Textstatus und
das Datenalter – ohne horizontales Scrollen.

## 6. Blueprint: Störungsalarm

`homeassistant/blueprints/automation/mitfahrt/disruption_alert.yaml`

Die Integration liefert neue Ereignisse pro beobachteter Fahrt und Störungsart.
Der Blueprint beobachtet Änderungen an `cancellations`, `delays` und
`platform_changes`. Damit erreicht ihn auch eine zweite Störung, während der
Binärsensor durchgehend eingeschaltet bleibt. Er verwendet die Ereignisse aus
dem auslösenden Zustand und fasst passende Meldungen zusammen.
Siehe [Zustandsauslöser in Home Assistant](https://www.home-assistant.io/triggers/state/).

Der Sensor muss aktiv sein, der Quellenstatus muss `Live` oder `Fahrplan`
lauten und das Datenalter muss zwischen 0 und 120 Sekunden liegen. Leere Listen
lösen keine Meldung aus. Die Integration meldet Verspätungen ab fünf Minuten.
Die zusätzliche Grenze im Blueprint filtert die neu gelieferten Ereignisse.
Ist die erste Meldung unter dieser Grenze, löst eine später größere Verspätung
derselben durchgehend beobachteten Fahrt keine zweite Meldung aus.

Optionale Aktionen:

- Benachrichtigung über einen beliebigen `notify`-Dienst,
- Sprachansage über einen TTS-Dienst und Mediaplayer,
- Kiosk-Hinweis über einen `input_text`-Helfer.

Einbau: Datei nach
`<Home-Assistant-Konfiguration>/blueprints/automation/mitfahrt/` kopieren,
Automationen neu laden und unter **Einstellungen → Automatisierungen →
Blueprint verwenden** öffnen.

Der Blueprint enthält keine Zugangsdaten. Der Benachrichtigungsdienst wird
als Entity-/Dienstname ausgewählt, nicht als Token.

## 7. Blueprint: Lokaler Fahrtstatus-Webhook

`homeassistant/blueprints/automation/mitfahrt/ride_status_webhook.yaml`

Die Mitfahrt-App kann drei einzeln auswählbare Ereignisse senden. Die Funktion
ist standardmäßig ausgeschaltet.

| Ereignis | Bedeutung |
| :--- | :--- |
| `ride_started` | Fahrt gestartet |
| `exit_approaching` | Ausstieg nähert sich |
| `ride_ended` | Fahrt beendet |

Der Blueprint nimmt lokal `POST` mit einer selbst gewählten geheimen Webhook-ID
entgegen. Die App sendet `event`, `line`, `timestamp` und `schemaVersion`.
Sie sendet weder Haltestellen noch Koordinaten und startet keine zusätzliche
Standortabfrage. Ältere Absender dürfen weiterhin eine Haltestelle mitgeben.
Die Schalter für Benachrichtigung und Sprachausgabe sind als
[Blueprint-Variablen](https://www.home-assistant.io/docs/blueprint/schema/#blueprint-inputs-in-templates)
getrennt gebunden.

Für die Android-App ein im lokalen Netz erreichbares HTTPS-Ziel mit
vertrauenswürdigem Zertifikat einrichten. Das App-Manifest setzt
`android:usesCleartextTraffic="false"`. Der Editor meldet eine gesperrte
HTTP-Verbindung anhand der [Android-Netzwerkrichtlinie](https://developer.android.com/reference/android/security/NetworkSecurityPolicy).
Der [Manifest-Eintrag](https://developer.android.com/guide/topics/manifest/application-element#usesCleartextTraffic)
bleibt auch im lokalen Netz relevant. Die JVM-Prüfung mit einem eigenen Server
auf der Loopback-Adresse belegt keine Android-HTTPS-Verbindung.

Ein fiktiver Testaufruf mit der gleichen Nutzlast wie auf dem Handy sieht so aus.

```bash
curl -X POST "https://automation.example.invalid/api/webhook/<geheime-id>" \
  -H "Content-Type: application/json" \
  -d '{"event":"exit_approaching","line":"F10","timestamp":"2026-01-01T10:00:00Z","schemaVersion":1}'
```

Die Webhook-ID gehört nicht in öffentliche Repositories oder Screenshots.
Bei Verdacht auf Missbrauch einfach eine neue ID vergeben.

Einbau: Blueprint importieren oder nach
`<Home-Assistant-Konfiguration>/blueprints/automation/mitfahrt/` kopieren,
eine Automation daraus erstellen und die Webhook-ID eintragen. Optional
lassen sich Benachrichtigung, TTS und Kiosk-Hinweis aktivieren.

## 8. Datenschutz und Sicherheit

- **Keine Cloud:** Die Integration kontaktiert ausschließlich die
  konfigurierte lokale Server-Adresse.
- **Keine personenbezogenen Daten:** Gespeichert werden nur Server-Adresse,
  Region, Haltestellen-ID/-Name, optionale Filter, Intervall und die
  Fahrzeug-Opt-in-Einstellung. Keine Namen, Adressen, Telefonnummern oder
  Wohnkoordinaten.
- Die Integration verarbeitet den letzten Abfahrtszustand, die letzte erfolgreiche
  Abrufzeit und die bereits gemeldeten Störungen. Die Speicherung von Sensorverläufen
  durch Home Assistant hängt von der lokalen Konfiguration ab.
- **Zugangsdaten bleiben serverseitig:** Quellen-Schlüssel und
  Lizenzdaten liegen im Mitfahrt-Server, nicht in der
  Home-Assistant-Konfiguration. Die Server-Adresse darf keine eingebetteten
  Benutzernamen/Passwörter enthalten.
- Der optionale Webhook überträgt nur Ereignis, Linienbezeichnung, Zeitpunkt
  und Schemaversion. Die Adresse bleibt in der Oberfläche verdeckt, bis du sie
  einblendest. Beim Verlassen des Vordergrunds wird sie wieder verdeckt.
- **Minimale Datenanfragen:** Die Haltestellensuche fragt nur den
  ausgewählten Suchbegriff ab; das Telefon sendet keinen Standort.
- **Lokale Netzgrenze:** Webhook und Server sollten nur im lokalen Netz
  erreichbar sein. Für Fernzugriff einen VPN-Zugang verwenden, nicht den
  Webhook öffentlich freigeben.

Die Beispieldaten in diesem Dokument und in den Dashboards sind frei
erfunden. Sie dienen nur der Veranschaulichung und enthalten keine echten
Betriebs- oder Personendaten.

## 9. Fehlerbehebung

| Anzeige / Problem | Ursache und Lösung |
| :--- | :--- |
| Einrichtung meldet „nicht erreichbar“ | Server läuft nicht, falscher Port, Firewall blockiert oder URL enthält einen Pfad/Parameter. `curl http://<server>:8080/api/v1/health` testen. |
| „keine Quellenprofile“ | Der Server hat keine Region konfiguriert oder liefert eine leere Profilliste. Serverkonfiguration prüfen. |
| Status dauerhaft „Fahrplan“ | Die Quelle liefert keine Live-Prognosen oder das Profil erlaubt sie nicht. Das ist kein Fehler. |
| Status „Veraltet“ | Letzter erfolgreicher Abruf ist älter als 120 Sekunden. Netzwerk und Serverprotokoll prüfen; Störungsmeldungen bleiben absichtlich aus. |
| Status „Nicht verfügbar“ | Der Server ist für Home Assistant nicht erreichbar. Sensorwerte bleiben sichtbar, aber es werden keine Ausfälle gemeldet. |
| Keine Fahrzeug-Tracker | Profil ohne `VEHICLE_POSITIONS`, `liveMapAllowed: false`, Option deaktiviert oder `featureVisibility` nicht `VISIBLE`. Das ist beabsichtigt. |
| Dashboard zeigt Platzhalter-Entities | Entity-IDs anpassen (Entwicklerwerkzeuge → Zustände). |
| Blueprint sendet nichts | Quellenstatus prüfen; bei `Veraltet`/`Nicht verfügbar` greift die Schutzsperre. Benachrichtigungsdienst und Webhook-ID kontrollieren. |

## 10. Tests

Die Integrationslogik ist ohne Home-Assistant-Installation testbar. Für die
YAML- und Vorlagentests PyYAML und Jinja2 in der Testumgebung installieren.
Im Repository-Stamm beide Befehle ausführen.

```bash
python -m pip install PyYAML Jinja2
python -m unittest discover -s homeassistant/tests -p "test_*.py" -v
```

Die Tests prüfen unter anderem:

- Vertragsparsing und API-Parameter,
- Ablauf nach mehr als 120 Sekunden,
- dass veraltete oder fehlende Daten niemals Ausfall/Störung auslösen,
- Deduplizierung pro Fahrt und Störungsart,
- die Fahrzeug-Fähigkeitsschranke (`HIDDEN_UNSUPPORTED` → null Tracker),
- Manifest, Übersetzungen und Dashboards,
- beide Blueprints mit gerenderten Jinja-Vorlagen, einschließlich Schaltern für
  Benachrichtigung und Sprachausgabe, aufeinanderfolgender Störungen und leerer Listen.

Der [lokale HTTP-Vergleich](TESTANLEITUNG_NEXT.md#automatische-prüfungen-im-projektstamm)
testet Server, Android-Adapter und Home-Assistant-Client. Die Vorlagen verwenden
simulierte Auslöser und Sensorwerte. Der Betrieb in Home Assistant Core, echte
Zustellaktionen und der HTTPS-Webhook auf Android bleiben gesondert zu prüfen.

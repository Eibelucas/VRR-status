# Adapter-Vertrag (deklarativ, ohne ausführbaren Code)

Stand: Schema-Version 1. Gilt für `DeclarativeSourceProfile`
(`shared/.../transit/DeclarativeSourceProfile.kt`) und den selbst gehosteten Server
(`server/mitfahrt_server/http_api.py`, Endpunkte `/api/v1/*`).

## Grundregeln

1. **Nur Daten, nie Code.** Ein Profil beschreibt Quellen ausschließlich deklarativ
   (JSON-Felder). Es wird kein Skript, kein Ausdruck und kein Plug-in-Code aus einem
   Profil ausgeführt. Unbekannte Werte für `kind`, `capabilities` oder `connectionMode`
   werden abgelehnt (Exception), nicht still ignoriert.
2. **Schema-Version Pflicht.** `schemaVersion` muss `1` sein
   (`DECLARATIVE_SOURCE_PROFILE_SCHEMA_VERSION`); sonst wird das Profil verworfen.
3. **Kein Geheimnis im Profil.** Zugangsdaten stehen nie in einem Profil und werden nie
   an Clients ausgeliefert. Der Server gibt in Fehlern nur Fehlertypen, keine Inhalte.
4. **Vor Aktivierung offenlegen.** Vor dem Aktivieren einer neuen Quelle zeigt die App
   Quellenname, Fähigkeiten (z. B. Prognosen ja/nein), Lizenz-/Attributionshinweis und
   Verbindungsmodus an. Nichts wird ohne diese Anzeige still aktiviert.

## JSON-Schema (Kurzform)

```json
{
  "schemaVersion": 1,
  "id": "beispiel-region",
  "displayName": "Beispielregion",
  "cityLabel": "Musterstadt",
  "sources": [
    {
      "id": "musterstadt-fahrplan",
      "displayName": "Musterstadt Fahrplan (Beispiel)",
      "kind": "LOCAL_SCHEDULE",
      "capabilities": ["STOPS_AND_SCHEDULE"],
      "connectionMode": "LOCAL_SCHEDULE_ONLY",
      "operatorId": null,
      "enabledByDefault": true,
      "notes": "Fiktives Beispiel"
    }
  ],
  "predictionPriority": [],
  "schedulePriority": ["musterstadt-fahrplan"],
  "vehiclePositionPriority": []
}
```

Erlaubte Werte (aus dem Code):

- `kind`: `FEDERATION_REALTIME`, `OPERATOR_REALTIME`, `LOCAL_SCHEDULE`,
  `DEVICE_LOCATION`, `DEMO`
- `capabilities`: `STOPS_AND_SCHEDULE`, `PREDICTIONS`, `CANCELLATIONS`,
  `VEHICLE_POSITIONS`, `ROUTE_GEOMETRY`
- `connectionMode`: `LIVE_ADAPTER`, `LOCAL_SCHEDULE_ONLY`,
  `FICTIONAL_PREVIEW_NOT_LIVE`

Die kompakte Serverform (ein Eintrag pro Region, Regions-ID = Quellen-ID) wird beim
Parsen in dieselbe Struktur überführt; `capabilities` leitet dann `kind` und
`connectionMode` ab.

## Serverziel im Android-Import

Die Vorschau akzeptiert genau eine Region und zeigt das Ziel vor der Aktivierung. Bei einem
Serverprofil steht die HTTPS-Basisadresse ohne API-Pfad im Feld `serverBaseUrl`. Ein
fiktives Profil für die Vorschau sieht so aus.

```json
{
  "schemaVersion": 1,
  "serverBaseUrl": "https://fahrplan.example.invalid",
  "profiles": [
    {"id": "musterstadt", "displayName": "Musterstadt", "capabilities": ["STOPS_AND_SCHEDULE"]}
  ]
}
```

Der Import lehnt abweichende Zieladressen, eingebettete Zugangsdaten, Query, Fragment,
reservierte Regionskennungen und die eingebaute VRR-Quelle ab. Ein deaktiviertes oder
fehlendes eigenes Profil fällt auf lokalen Betrieb zurück. Die HTTPS-Regel der Android-Oberfläche
bleibt beim JVM-Integrationstest bestehen. Der JVM-Transport erlaubt zusätzlich Loopback-HTTP.
Beide Clients folgen keinen HTTP-Weiterleitungen.

Der Server verwendet die Zeitzone aus `agency_timezone` und für jeden Betriebstag die
[GTFS-Zeitdefinition](https://gtfs.org/documentation/schedule/reference/#field-types)
(ab lokalem Mittag minus zwölf Stunden). Fehlt die Angabe, bleibt UTC der Kompatibilitätswert.
Die API trennt den Betriebstag `serviceDate` vom UTC-Zeitpunkt und liefert die Steiganzahl
`platformCount`. Der Android-Adapter prüft Region, Haltestelle, Einstieg und deklarierte
Fähigkeiten vor der Ausgabe. Ein Soll-Fahrplan allein erzeugt keine Live-Prognose.

## Server-Endpunkte (`/api/v1/*`, nur GET)

| Endpunkt | Pflichtparameter | Antwort-Schlüssel |
|---|---|---|
| `/api/v1/health` | – | `status`, `schemaVersion`, `profiles` |
| `/api/v1/profiles` | – | `schemaVersion`, `profiles[]` |
| `/api/v1/stops` | `region` (optional `q`, `limit`) | `schemaVersion`, `regionId`, `sourceId`, `stops[]` |
| `/api/v1/departures` | `region`, `stop_id` (optional `lines`, `direction`, `limit`) | `schemaVersion`, Abfahrten mit Plan-/Prognosezeiten |
| `/api/v1/trips/{trip_id}` | `region` (optional `service_date`) | Fahrtverlauf einer `trip_id` |
| `/api/v1/vehicles` | `region` (optional `line`) | nur flüchtige Positionen, nichts wird gespeichert |

Fehler: `400` bei fehlenden Parametern, `404` bei unbekannter Region/Haltestelle,
`405` für POST/PUT/PATCH/DELETE, `500` ohne interne Details. Request-Logging ist
ausgeschaltet; es werden keine Abfragedaten auf Platte geschrieben.

## Fiktives Beispiel

Profil-ID `musterstadt`, Haltestelle „Musterstadt Nordbahnhof“, Linie `F10`:
Das Profil deklariert nur `STOPS_AND_SCHEDULE` + `LOCAL_SCHEDULE_ONLY`. Die App zeigt
Fahrplanzeiten, kennzeichnet fehlende Prognosen als „–“ und erfindet keine Live-Daten.
Erst ein Profil mit `PREDICTIONS`/`LIVE_ADAPTER` dürfte Prognosen anzeigen.

## Neue Quelle hinzufügen (Checkliste)

1. Profil als JSON nach obigem Schema schreiben (fiktive Beispiele in Doku/Tests).
2. Lizenz und Attribution des Datenanbieters klären (siehe `docs/OPEN_SOURCES_GUIDE.md`).
3. Fähigkeiten ehrlich deklarieren; was nicht geliefert wird, bleibt aus `capabilities` weg.
4. Vor Aktivierung Anzeige mit Quellenname, Fähigkeiten und Lizenz prüfen.

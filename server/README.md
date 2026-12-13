# Mitfahrt-Server (self-hosted, optional)

A small local service using Python 3.10+ and the standard library
that serves GTFS timetables of declarative region/source profiles to the
Mitfahrt Android app and the Home Assistant integration via the shared
v1 JSON contract. It stores **no personal data**, does **no telemetry**,
keeps nothing on disk, and binds to `127.0.0.1` by default.

> All names in this README and in `config.example.json` are fictional
> (e.g. “Musterstadt Nordbahnhof”, “Linie F10”). Never commit real
> addresses, credentials, API keys or tokens here.

## Run locally

The server reads the IANA time zone from GTFS `agency_timezone`. On systems
without the IANA database (including many Windows installations), install
`tzdata` in the server environment with `python -m pip install tzdata`.
Unknown or conflicting time zones fail import. An omitted time zone defaults to UTC.

```sh
cp config.example.json config.json   # then point gtfsPath at your GTFS ZIP
python -m mitfahrt_server --config config.json --host 127.0.0.1 --port 8088
```

`gtfsPath` may be absolute or relative to the config file. Or with Docker:

```sh
mkdir -p data   # put your GTFS ZIP here
docker compose up --build
```

## Config (`config.json`, schemaVersion 1)

```json
{
  "schemaVersion": 1,
  "profiles": [
    {
      "id": "musterstadt",
      "displayName": "Musterstadt (Fiktiv-Beispiel)",
      "cityLabel": "Musterstadt",
      "operatorId": "musterstadt-mobil-fiktiv",
      "capabilities": ["STOPS_AND_SCHEDULE"],
      "license": "…",
      "attribution": "…",
      "gtfsPath": "data/musterstadt.zip",
      "liveMapAllowed": false,
      "upstream": { "baseUrl": "https://example.invalid/…", "apiKeyEnv": "SOME_ENV_NAME" }
    }
  ]
}
```

Supported capabilities: `STOPS_AND_SCHEDULE`, `PREDICTIONS`,
`CANCELLATIONS`, `VEHICLE_POSITIONS`, `ROUTE_GEOMETRY`.

The optional `upstream` object is **server-only**: endpoints such as
`/api/v1/profiles` never return upstream settings, credentials, file paths
or any other secret.

## GTFS handling

The loader enforces ZIP path-traversal rejection, packed/unpacked byte and
row caps (counted while streaming, not just from the ZIP header), and
handles UTF-8 BOM, multi-line RFC 4180 CSV, `calendar.txt` +
`calendar_dates.txt`, overnight times ≥ 24:00:00, `platform_code` (with a
structured Steig/Gleis fallback from stop names), `parent_station`
platform counting (`platformCount`, `isMultiPlatformHub = platformCount > 2`),
`translations.txt`, `feed_info.txt`, `attributions.txt` and `licenses.txt`.

Departure boards exclude stops with `pickup_type == 1` (no pickup) and
terminal stops; the full sequence remains available via the trips endpoint.
Stops/trips with `pickup_type` 2/3 or on demand-responsive routes
(`route_type` 715 / 1500–1599, or Rufbus/AST/Anruf/Anmeldung) are flagged
with `bookingRequired: true` and a `pickupMode`.

## API (v1)

| Endpoint | Description |
| --- | --- |
| `GET /api/v1/health` | `{"status":"ok","schemaVersion":1,"profiles":[…ids]}` |
| `GET /api/v1/profiles` | Public profiles (no secrets) incl. `liveMapAllowed` |
| `GET /api/v1/stops?region=<id>&q=<query>&limit=<n>` | Stop search with platform counts |
| `GET /api/v1/departures?region=<id>&stop_id=<id>&lines=<csv>&direction=<filter>&limit=<n>` | Departure board |
| `GET /api/v1/trips/<trip_id>?region=<id>&service_date=<YYYY-MM-DD>` | Full stop sequence of one trip |
| `GET /api/v1/vehicles?region=<id>&line=<optional>` | Vehicle positions if the profile declares `VEHICLE_POSITIONS`; otherwise HTTP 200 with `featureVisibility:"HIDDEN_UNSUPPORTED"` and an empty list. Positions are ephemeral in-memory only — no movement history is ever persisted. |

Departure fields include `platformLabel` (`"Gleis X"` preserved from the
source, `"Steig X"` for bus platforms, `"Steig nicht angegeben"` for
multi-platform hubs without a platform, else `null`) and `timeState`
(`LIVE` | `SCHEDULE_ONLY` | `STALE_FALLBACK_TO_SCHEDULE` | `NO_LIVE_TIME` |
`CANCELLED`). This static build serves schedule times: profiles without
`PREDICTIONS` report `SCHEDULE_ONLY`, profiles declaring `PREDICTIONS`
report `NO_LIVE_TIME` until a server-side live fetcher is configured.

## Tests

```sh
python -m unittest discover -s server/tests -p "test_*.py" -v
```

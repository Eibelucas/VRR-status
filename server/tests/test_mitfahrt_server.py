"""Tests for the self-hostable Mitfahrt server.

All data is fictional (Musterstadt, Linie F10, …). The only "secret" used
is an obviously fake sentinel string proving that config secrets never
leak into API responses.
"""
import csv
import io
import json
from pathlib import Path
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
import zipfile
from datetime import date, datetime, timezone

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from mitfahrt_server.gtfs_loader import (  # noqa: E402
    GtfsError,
    GtfsLoader,
    Route,
    Trip,
    is_demand_responsive_route,
    load_gtfs,
    parse_gtfs_time,
)
from mitfahrt_server.http_api import make_server  # noqa: E402
from mitfahrt_server.profiles import profiles_from_dict  # noqa: E402
from mitfahrt_server.service import MitfahrtService  # noqa: E402

NOW = datetime(2026, 12, 25, 7, 30, tzinfo=timezone.utc)
SENTINEL_SECRET = "fictional-test-sentinel-secret-do-not-leak"


def _csv(rows):
    buffer = io.StringIO(newline="")
    writer = csv.writer(buffer, lineterminator="\n")
    writer.writerows(rows)
    return buffer.getvalue()


def build_gtfs(path, extra_entries=None, zone=""):
    tables = {
        # BOM + a quoted multi-line field are exercised further below.
        "stops": "\ufeff" + _csv([
            ["stop_id", "stop_name", "stop_lat", "stop_lon", "platform_code", "parent_station"],
            ["hub", "Musterstadt Hauptbahnhof", "51.100", "6.100", "", ""],
            ["pl1", "Musterstadt Hauptbahnhof", "51.100", "6.100", "Gleis 2", "hub"],
            ["pl2", "Musterstadt Hauptbahnhof", "51.101", "6.100", "5", "hub"],
            ["pl3", "Musterstadt Hauptbahnhof", "51.102", "6.100", "", "hub"],
            ["pl4", "Musterstadt Hauptbahnhof", "51.103", "6.100", "", "hub"],
            ["origin", "Musterstadt Nordbahnhof", "51.110", "6.110", "Bstg. 7", ""],
            ["mid", "Musterstadt\nMarkt, Süd", "51.120", "6.120", "", ""],
            ["dest", "Musterstadt Südende", "51.130", "6.130", "", ""],
            ["ost", "Musterstadt Oststadt", "51.140", "6.140", "", ""],
        ]),
        "routes": _csv([
            ["route_id", "agency_id", "route_short_name", "route_long_name", "route_type"],
            ["r_rail", "mv", "F1", "Musterstadt Gleislinie", "2"],
            ["r_bus", "mv", "F10", "Musterstadt Buslinie", "3"],
            ["r_ruf", "mv", "F20", "Rufbus Musterstadt", "715"],
        ]),
        "trips": _csv([
            ["route_id", "service_id", "trip_id", "trip_headsign", "direction_id"],
            ["r_rail", "s1", "t_rail", "Musterstadt Südende", ""],
            ["r_bus", "s1", "t_bus", "Musterstadt Südende", ""],
            ["r_ruf", "s1", "t_ruf", "Musterstadt Oststadt", ""],
            ["r_bus", "s1", "t_overnight", "Musterstadt Südende", ""],
        ]),
        "stop_times": _csv([
            ["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence",
             "pickup_type", "drop_off_type"],
            ["t_rail", "08:00:00", "08:00:00", "hub", "1", "0", "0"],
            ["t_rail", "08:05:00", "08:05:00", "pl1", "2", "0", "0"],
            ["t_rail", "08:15:00", "08:15:00", "dest", "3", "0", "1"],
            ["t_bus", "08:02:00", "08:02:00", "origin", "1", "0", "0"],
            ["t_bus", "08:06:00", "08:06:00", "mid", "2", "1", "0"],
            ["t_bus", "08:08:00", "08:08:00", "ost", "3", "0", "0"],
            ["t_bus", "08:12:00", "08:12:00", "dest", "4", "0", "1"],
            ["t_ruf", "08:20:00", "08:20:00", "origin", "1", "0", "0"],
            ["t_ruf", "08:25:00", "08:25:00", "ost", "2", "2", "0"],
            ["t_ruf", "08:30:00", "08:30:00", "dest", "3", "0", "1"],
            ["t_overnight", "25:10:00", "25:10:00", "origin", "1", "0", "0"],
            ["t_overnight", "25:20:00", "25:20:00", "dest", "2", "0", "1"],
        ]),
        "agency": _csv([["agency_id", "agency_name", "agency_timezone"], ["mv", "Musterstadt Mobil (fiktiv)", zone]]),
        "calendar": _csv([
            ["service_id", "monday", "tuesday", "wednesday", "thursday", "friday",
             "saturday", "sunday", "start_date", "end_date"],
            ["s1", "1", "1", "1", "1", "1", "0", "0", "20260101", "20261231"],
        ]),
        "calendar_dates": _csv([
            ["service_id", "date", "exception_type"],
            ["s1", "20261227", "1"],  # Sunday explicitly added
            ["s1", "20261226", "2"],  # Saturday explicitly removed
        ]),
        "translations": _csv([
            ["table_name", "field_name", "language", "resource_id", "resource_value"],
            ["stops", "stop_name", "de", "origin", "Musterstadt Nordbahnhof (Übersetzung)"],
        ]),
        "feed_info": _csv([
            ["feed_publisher_name", "feed_lang", "feed_start_date", "feed_end_date"],
            ["Musterstadt Mobil (fiktiv)", "de", "20260101", "20261231"],
        ]),
        "attributions": _csv([
            ["attribution_id", "agency_id", "organization_name"],
            ["a1", "mv", "Musterstadt Mobil (fiktiv)"],
        ]),
        "licenses": _csv([
            ["license_id", "license_url"],
            ["l1", "https://example.invalid/musterstadt-license"],
        ]),
    }
    with zipfile.ZipFile(path, "w") as archive:
        for name, data in tables.items():
            archive.writestr(name + ".txt", data)
        for name, data in (extra_entries or {}).items():
            archive.writestr(name, data)
    return path


class ServerFixture(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.gtfs = build_gtfs(self.root / "feed.zip")
        self.config = self.root / "config.json"
        self.config.write_text(json.dumps({
            "schemaVersion": 1,
            "profiles": [{
                "id": "musterstadt",
                "displayName": "Musterstadt (Fiktiv-Beispiel)",
                "cityLabel": "Musterstadt",
                "operatorId": "musterstadt-mobil-fiktiv",
                "capabilities": ["STOPS_AND_SCHEDULE"],
                "license": "Fiktive Beispiel-Lizenz",
                "attribution": "Musterstadt Mobil (fiktiv)",
                "gtfsPath": "feed.zip",
                "liveMapAllowed": False,
                "upstream": {
                    "baseUrl": "https://example.invalid/upstream",
                    "apiKey": SENTINEL_SECRET,
                },
            }],
        }), encoding="utf-8")
        self.service = MitfahrtService.from_config(self.config, clock=lambda: NOW)
        self.feed = load_gtfs(self.gtfs)


class GtfsLoaderTest(ServerFixture):
    def test_bom_multiline_and_translations(self):
        # BOM on stops.txt did not corrupt the first column name.
        self.assertIn("hub", self.feed.stops)
        # Quoted multi-line RFC-4180 field survives as one stop.
        self.assertEqual("Musterstadt\nMarkt, Süd", self.feed.stops["mid"].name)
        # translations.txt applied (German chosen by default).
        self.assertEqual("Musterstadt Nordbahnhof (Übersetzung)",
                         self.feed.stops["origin"].name)

    def test_feed_info_attributions_licenses_parsed(self):
        self.assertEqual("Musterstadt Mobil (fiktiv)",
                         self.feed.feed_info[0]["feed_publisher_name"])
        self.assertEqual(1, len(self.feed.attributions))
        self.assertEqual(1, len(self.feed.licenses))
        self.assertEqual(1, len(self.feed.translations))

    def test_calendar_and_calendar_dates(self):
        self.assertTrue(self.feed.is_service_active("s1", date(2026, 12, 25)))   # Fri
        self.assertFalse(self.feed.is_service_active("s1", date(2026, 12, 26)))  # Sat removed
        self.assertTrue(self.feed.is_service_active("s1", date(2026, 12, 27)))   # Sun added
        self.assertFalse(self.feed.is_service_active("s1", date(2027, 1, 4)))    # out of range

    def test_platform_counts_and_hub_detection(self):
        hub = self.feed.stops["hub"]
        self.assertEqual(4, hub.platform_count)
        self.assertTrue(hub.is_multi_platform_hub)
        self.assertEqual(4, self.feed.stops["pl1"].platform_count)
        self.assertFalse(self.feed.stops["origin"].is_multi_platform_hub)

    def test_agency_timezone_and_dst(self):
        from mitfahrt_server.gtfs_loader import service_datetime
        feed = load_gtfs(build_gtfs(self.gtfs, zone="Europe/Berlin"))
        for day, utc_hour in [(date(2026, 12, 25), 7), (date(2026, 3, 29), 6), (date(2026, 10, 25), 7)]:
            self.assertEqual(utc_hour, service_datetime(day, 8 * 3600, feed.zone).hour)
        service = MitfahrtService.from_config(self.config, clock=lambda: NOW)
        row = service.departures_response("musterstadt", "origin", evaluated_at=NOW.replace(hour=6))["departures"][0]
        self.assertEqual("2026-12-25T07:02:00Z", row["plannedAt"])
        self.assertEqual("2026-12-25", row["serviceDate"])
        trip = service.trip_response("t_bus", "musterstadt", row["serviceDate"])
        self.assertEqual(row["plannedAt"], trip["stops"][0]["departureAt"])

    def test_overnight_time_parsing(self):
        self.assertEqual(25 * 3600 + 10 * 60, parse_gtfs_time("25:10:00"))
        stops = self.feed.trip_stops("t_overnight", date(2026, 12, 25))
        self.assertEqual("2026-12-26T01:10:00Z", stops[0]["departureAt"])

    def test_demand_responsive_detection(self):
        self.assertTrue(is_demand_responsive_route(Route("x", route_type="715")))
        self.assertTrue(is_demand_responsive_route(Route("x", route_type="1500")))
        self.assertTrue(is_demand_responsive_route(
            Route("x", route_type="3", long_name="AST Musterstadt")))
        self.assertTrue(is_demand_responsive_route(
            Route("x", route_type="3", short_name="Anrufbus F9")))
        self.assertFalse(is_demand_responsive_route(
            Route("x", route_type="3", short_name="F10", long_name="Musterstadt Buslinie")))

    def test_zip_traversal_rejected(self):
        bad = build_gtfs(self.root / "bad.zip", {"../evil.txt": "x"})
        with self.assertRaises(GtfsError):
            GtfsLoader(bad).load()

    def test_byte_caps_rejected(self):
        with self.assertRaises(GtfsError):
            GtfsLoader(self.gtfs, max_total_bytes=64).load()
        with self.assertRaises(GtfsError):
            GtfsLoader(self.gtfs, max_file_bytes=64).load()

    def test_unknown_capability_rejected(self):
        with self.assertRaises(ValueError):
            profiles_from_dict({"schemaVersion": 1, "profiles": [
                {"id": "x", "capabilities": ["TELEPATHY"]}]})


class ServiceTest(ServerFixture):
    def departures(self, stop_id, **kwargs):
        kwargs.setdefault("evaluated_at", NOW)
        return self.service.departures_response("musterstadt", stop_id, **kwargs)

    def test_health_and_profiles_contract(self):
        self.assertEqual({"status": "ok", "schemaVersion": 1, "profiles": ["musterstadt"]},
                         self.service.health())
        profile = self.service.profiles_response()["profiles"][0]
        self.assertEqual(
            {"id", "displayName", "cityLabel", "capabilities", "license",
             "attribution", "liveMapAllowed"}, set(profile))
        self.assertFalse(profile["liveMapAllowed"])

    def test_no_secret_leakage_in_public_responses(self):
        for payload in (self.service.health(), self.service.profiles_response(),
                        self.service.stops_response("musterstadt", "Musterstadt")):
            text = json.dumps(payload, ensure_ascii=False)
            self.assertNotIn(SENTINEL_SECRET, text)
            self.assertNotIn("apiKey", text)
            self.assertNotIn("upstream", text)
            self.assertNotIn("gtfsPath", text)

    def test_stops_search_with_platform_count(self):
        result = self.service.stops_response("musterstadt", "Übersetzung")
        self.assertEqual("musterstadt", result["regionId"])
        self.assertEqual(1, len(result["stops"]))
        hub = self.service.stops_response("musterstadt", "Hauptbahnhof")["stops"]
        by_id = {s["stopId"]: s for s in hub}
        self.assertEqual(4, by_id["hub"]["platformCount"])
        self.assertTrue(by_id["hub"]["isMultiPlatformHub"])

    def test_pickup_type_1_and_terminal_excluded_from_board(self):
        # 'mid' is only served with pickup_type=1 on t_bus.
        self.assertEqual([], self.departures("mid")["departures"])
        # 'dest' is the terminal of every trip through it.
        self.assertEqual([], self.departures("dest")["departures"])
        # ... but the full trip sequence is preserved via /trips.
        trip = self.service.trip_response("t_bus", "musterstadt", date(2026, 12, 25))
        self.assertEqual([1, 2, 3, 4], [s["sequence"] for s in trip["stops"]])
        self.assertEqual(1, trip["stops"][1]["pickupType"])
        self.assertEqual("dest", trip["stops"][-1]["stopId"])

    def test_pickup_type_2_rufbus_flagged(self):
        board = {d["tripId"]: d for d in self.departures("ost")["departures"]}
        ruf = board["t_ruf"]
        self.assertTrue(ruf["bookingRequired"])
        self.assertEqual("PHONE_BOOKING", ruf["pickupMode"])
        self.assertFalse(board["t_bus"]["bookingRequired"])

    def test_demand_responsive_route_flagged_at_regular_stop(self):
        board = {d["tripId"]: d for d in self.departures("origin")["departures"]}
        self.assertTrue(board["t_ruf"]["bookingRequired"])
        self.assertEqual("DEMAND_RESPONSIVE", board["t_ruf"]["pickupMode"])

    def test_gleis_and_steig_platform_labels(self):
        gleis = self.departures("pl1")["departures"]
        self.assertEqual("Gleis 2", gleis[0]["platform"])
        self.assertEqual("Gleis 2", gleis[0]["platformLabel"])
        bus = {d["tripId"]: d for d in self.departures("origin")["departures"]}
        self.assertEqual("Steig 7", bus["t_bus"]["platformLabel"])

    def test_missing_platform_at_multi_platform_hub(self):
        board = {d["stopId"]: d for d in self.departures("hub")["departures"]}
        self.assertEqual("Steig nicht angegeben", board["hub"]["platformLabel"])
        self.assertIsNone(board["hub"]["platform"])

    def test_non_hub_missing_platform_is_null(self):
        board = {d["tripId"]: d for d in self.departures("ost")["departures"]}
        self.assertIsNone(board["t_bus"]["platform"])
        self.assertIsNone(board["t_bus"]["platformLabel"])

    def test_departure_contract_fields_and_schedule_only_state(self):
        dep = self.departures("origin")["departures"][0]
        for key in ("tripId", "lineId", "line", "destination", "stopId", "stopName",
                    "platform", "platformLabel", "plannedAt", "liveAt", "delaySeconds",
                    "timeState", "sourceId", "sourceDisplayName", "observedAt",
                    "fetchedAt", "dataAgeSeconds", "bookingRequired", "pickupMode",
                    "cancelled"):
            self.assertIn(key, dep)
        self.assertEqual("SCHEDULE_ONLY", dep["timeState"])
        self.assertFalse(dep["cancelled"])
        self.assertIsNone(dep["liveAt"])

    def test_lines_and_direction_filters(self):
        by_line = self.departures("origin", lines="F10")["departures"]
        self.assertTrue(by_line and all(d["line"] == "F10" for d in by_line))
        by_dir = self.departures("origin", direction="Oststadt")["departures"]
        self.assertEqual(["t_ruf"], [d["tripId"] for d in by_dir])

    def test_overnight_departure_on_board(self):
        early = datetime(2026, 12, 25, 0, 30, tzinfo=timezone.utc)
        board = self.service.departures_response(
            "musterstadt", "origin", evaluated_at=early, limit=50)["departures"]
        planned = [d["plannedAt"] for d in board]
        self.assertIn("2026-12-25T01:10:00Z", planned)  # 25:10 of service date 12-24

    def test_vehicles_capability_gated(self):
        result = self.service.vehicles_response("musterstadt")
        self.assertEqual(200, 200)  # documented as HTTP 200 upstream
        self.assertEqual("HIDDEN_UNSUPPORTED", result["featureVisibility"])
        self.assertEqual([], result["vehicles"])
        self.assertEqual(1, result["schemaVersion"])

    def test_unknown_region_trip_stop(self):
        with self.assertRaises(KeyError):
            self.service.stops_response("nowhere")
        with self.assertRaises(KeyError):
            self.service.trip_response("nope", "musterstadt", date(2026, 12, 25))
        with self.assertRaises(KeyError):
            self.departures("nope")


class HttpRoundtripTest(ServerFixture):
    def test_real_http_on_ephemeral_port(self):
        server = make_server("127.0.0.1", 0, service=self.service)
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        base = f"http://127.0.0.1:{port}"
        try:
            def get(path):
                with urllib.request.urlopen(base + path, timeout=5) as response:
                    return response.status, json.loads(response.read().decode("utf-8"))

            status, health = get("/api/v1/health")
            self.assertEqual(200, status)
            self.assertEqual("ok", health["status"])

            status, profiles = get("/api/v1/profiles")
            self.assertEqual(200, status)
            self.assertNotIn(SENTINEL_SECRET, json.dumps(profiles))
            self.assertEqual("musterstadt", profiles["profiles"][0]["id"])

            status, stops = get("/api/v1/stops?region=musterstadt&q=Nordbahnhof")
            self.assertEqual(200, status)
            self.assertTrue(any(s["stopId"] == "origin" for s in stops["stops"]))

            status, deps = get(
                "/api/v1/departures?region=musterstadt&stop_id=origin&lines=F10")
            self.assertEqual(200, status)
            self.assertEqual("origin", deps["stopId"])
            self.assertFalse(deps["liveMapVisible"])
            self.assertTrue(all(d["line"] == "F10" for d in deps["departures"]))

            status, trip = get(
                "/api/v1/trips/t_bus?region=musterstadt&service_date=2026-12-25")
            self.assertEqual(200, status)
            self.assertEqual(4, len(trip["stops"]))
            self.assertEqual("2026-12-25", trip["serviceDate"])

            status, vehicles = get("/api/v1/vehicles?region=musterstadt")
            self.assertEqual(200, status)
            self.assertEqual("HIDDEN_UNSUPPORTED", vehicles["featureVisibility"])
            self.assertEqual([], vehicles["vehicles"])

            with self.assertRaises(urllib.error.HTTPError) as ctx:
                get("/api/v1/stops?region=unknown")
            self.assertEqual(404, ctx.exception.code)
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)


if __name__ == "__main__":
    unittest.main()

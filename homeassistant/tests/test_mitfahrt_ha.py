"""Tests for the local Mitfahrt Home Assistant integration.

Runs with the Python standard library only:

    python -m unittest discover -s homeassistant/tests -p "test_*.py" -v

The Home Assistant runtime modules are intentionally not imported. ``models``
and ``api`` are loaded directly from their files so the tests work without
``homeassistant`` or ``aiohttp`` installed.
"""

from __future__ import annotations

import asyncio
import importlib.util
import json
import re
import sys
import types
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

try:
    import yaml
except ImportError:  # pragma: no cover - PyYAML is optional for the test run
    yaml = None


# ---------------------------------------------------------------------------
# Load the component modules without executing the HA-dependent package init
# ---------------------------------------------------------------------------
COMPONENT_DIR = (
    Path(__file__).resolve().parents[1]
    / "custom_components"
    / "mitfahrt"
)
HA_ROOT = Path(__file__).resolve().parents[1]
REPO_ROOT = HA_ROOT.parent
DOCS_FILE = REPO_ROOT / "docs" / "SELF_HOSTED_AND_HOME_ASSISTANT.md"

_PACKAGE_NAME = "_mitfahrt_component_under_test"
_package = types.ModuleType(_PACKAGE_NAME)
_package.__path__ = [str(COMPONENT_DIR)]
sys.modules[_PACKAGE_NAME] = _package


def _load_module(name: str) -> types.ModuleType:
    qualified = f"{_PACKAGE_NAME}.{name}"
    spec = importlib.util.spec_from_file_location(
        qualified, COMPONENT_DIR / f"{name}.py"
    )
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    sys.modules[qualified] = module
    setattr(_package, name, module)
    spec.loader.exec_module(module)
    return module


const = _load_module("const")
models = _load_module("models")
api = _load_module("api")

Departure = models.Departure
DeparturesSnapshot = models.DeparturesSnapshot
DisruptionTracker = models.DisruptionTracker
Profile = models.Profile


# ---------------------------------------------------------------------------
# Fixtures (fictional data only)
# ---------------------------------------------------------------------------
NOW = datetime(2026, 12, 11, 8, 0, tzinfo=timezone.utc)


def iso(value: datetime) -> str:
    return value.isoformat()


def departure_payload(**overrides: Any) -> dict[str, Any]:
    payload = {
        "tripId": "trip-f10-001",
        "lineId": "F10",
        "line": "F10",
        "destination": "Südplatz",
        "stopId": "stop-nordbahnhof",
        "stopName": "Musterstadt Nordbahnhof",
        "platform": "2",
        "platformLabel": "Steig 2",
        "plannedAt": iso(NOW + timedelta(minutes=5)),
        "liveAt": iso(NOW + timedelta(minutes=8)),
        "delaySeconds": 180,
        "timeState": "LIVE",
        "sourceId": "demo-source",
        "sourceDisplayName": "Fiktive Demo-Quelle",
        "observedAt": iso(NOW - timedelta(seconds=10)),
        "fetchedAt": iso(NOW),
        "dataAgeSeconds": 10,
        "bookingRequired": False,
        "pickupMode": "STOP",
        "cancelled": False,
    }
    payload.update(overrides)
    return payload


def snapshot_from(
    departures: list[dict[str, Any]] | None = None,
    *,
    now: datetime = NOW,
    age_seconds: int = 10,
    last_success: datetime | None = None,
    live_capability: bool = True,
    live_map_visible: bool = True,
) -> DeparturesSnapshot:
    payload = {
        "schemaVersion": 1,
        "regionId": "demo-region",
        "sourceId": "demo-source",
        "stopId": "stop-nordbahnhof",
        "stopName": "Musterstadt Nordbahnhof",
        "evaluatedAt": iso(now),
        "lastSuccessfulFetchAt": iso(
            last_success or now - timedelta(seconds=age_seconds)
        ),
        "liveCapability": live_capability,
        "liveMapVisible": live_map_visible,
        "departures": departures or [],
    }
    return DeparturesSnapshot.from_api(payload, fetched_at=now)


def profile_payload(**overrides: Any) -> dict[str, Any]:
    payload = {
        "id": "demo-region",
        "displayName": "Fiktive Demo-Region",
        "cityLabel": "Musterstadt",
        "capabilities": ["STOPS_AND_SCHEDULE", "PREDICTIONS", "VEHICLE_POSITIONS"],
        "license": "Fiktive Demo-Lizenz",
        "attribution": "Fiktive Demo-Quelle",
        "liveMapAllowed": True,
    }
    payload.update(overrides)
    return payload


class FakeTransport:
    """Pluggable async transport used instead of aiohttp."""

    def __init__(self, handlers: dict[str, Any]) -> None:
        self.handlers = handlers
        self.calls: list[tuple[str, dict[str, Any]]] = []

    async def __call__(self, url: str, params: dict[str, Any]) -> dict[str, Any]:
        self.calls.append((url, dict(params)))
        for suffix, payload in self.handlers.items():
            if url.endswith(suffix):
                if isinstance(payload, Exception):
                    raise payload
                return payload
        raise AssertionError(f"Unerwartete URL im Test: {url}")


# ---------------------------------------------------------------------------
# Contract parsing
# ---------------------------------------------------------------------------
class TestContractParsing(unittest.TestCase):
    def test_health_accepts_version_one(self) -> None:
        result = models.parse_health(
            {"status": "ok", "schemaVersion": 1, "profiles": ["demo"]}
        )
        self.assertEqual(result["schemaVersion"], 1)

    def test_health_rejects_other_schema(self) -> None:
        with self.assertRaises(models.ContractError):
            models.parse_health({"status": "ok", "schemaVersion": 2})
        with self.assertRaises(models.ContractError):
            models.parse_health({"status": "degraded", "schemaVersion": 1})
        with self.assertRaises(models.ContractError):
            models.parse_health({"schemaVersion": 1})  # type: ignore[arg-type]

    def test_profiles_parse_capabilities_and_permission(self) -> None:
        profiles = models.parse_profiles({"schemaVersion": 1, "profiles": [profile_payload()]})
        self.assertEqual(len(profiles), 1)
        profile = profiles[0]
        self.assertTrue(profile.supports_vehicle_positions)
        self.assertTrue(profile.vehicle_positions_allowed)

    def test_profile_without_live_map_permission_blocks_vehicles(self) -> None:
        profile = Profile.from_api(profile_payload(liveMapAllowed=False))
        self.assertTrue(profile.supports_vehicle_positions)
        self.assertFalse(profile.vehicle_positions_allowed)

    def test_stops_parse(self) -> None:
        stops = models.parse_stops(
            {
                "schemaVersion": 1,
                "stops": [
                    {
                        "stopId": "stop-nordbahnhof",
                        "name": "Musterstadt Nordbahnhof",
                        "latitude": 52.1,
                        "longitude": 13.2,
                        "platformCode": "2",
                        "parentStation": "Musterstadt Nordbahnhof",
                        "platformCount": 4,
                        "isMultiPlatformHub": True,
                    }
                ],
            }
        )
        self.assertEqual(stops[0].name, "Musterstadt Nordbahnhof")
        self.assertEqual(stops[0].platform_count, 4)
        self.assertTrue(stops[0].is_multi_platform_hub)

    def test_departure_normalization(self) -> None:
        departure = Departure.from_api(departure_payload(), fetched_at=NOW)
        self.assertEqual(departure.line, "F10")
        self.assertEqual(departure.destination, "Südplatz")
        self.assertEqual(departure.platform_display, "Steig 2")
        self.assertEqual(departure.delay_minutes, 3)
        self.assertEqual(departure.status_label(), "Live")
        self.assertFalse(departure.is_stale())
        expected = (NOW + timedelta(minutes=5)).astimezone().strftime("%H:%M")
        self.assertEqual(models.format_clock(departure.planned_at), expected)
        self.assertEqual(departure.to_attributes()["status_label"], "Live")

    def test_schedule_only_never_reports_a_delay(self) -> None:
        departure = Departure.from_api(
            departure_payload(
                timeState="SCHEDULE_ONLY",
                liveAt=None,
                delaySeconds=600,
            ),
            fetched_at=NOW,
        )
        self.assertIsNone(departure.delay_minutes)
        self.assertEqual(departure.status_label(), "Fahrplan")

    def test_verified_cancellation_label(self) -> None:
        departure = Departure.from_api(
            departure_payload(
                timeState="CANCELLED",
                cancelled=True,
                liveAt=None,
                delaySeconds=None,
            ),
            fetched_at=NOW,
        )
        self.assertTrue(departure.is_cancelled_verified())
        self.assertEqual(departure.status_label(), "Ausfall")
        self.assertEqual(departure.display_time(), "Ausfall")
        self.assertIsNone(departure.delay_minutes)

    def test_unknown_state_maps_to_unavailable(self) -> None:
        departure = Departure.from_api(
            departure_payload(timeState="SOMETHING_NEW", liveAt=None),
            fetched_at=NOW,
        )
        self.assertEqual(departure.time_state, "NOT_AVAILABLE")
        self.assertEqual(departure.status_label(), "Nicht verfügbar")

    def test_booking_required_and_pickup_mode(self) -> None:
        departure = Departure.from_api(
            departure_payload(bookingRequired=True, pickupMode="PHONE"),
            fetched_at=NOW,
        )
        self.assertTrue(departure.booking_required)
        self.assertEqual(departure.pickup_mode, "PHONE")
        self.assertTrue(departure.to_attributes()["booking_required"])


# ---------------------------------------------------------------------------
# API client
# ---------------------------------------------------------------------------
class TestApiClient(unittest.IsolatedAsyncioTestCase):
    async def test_endpoints_and_query_parameters(self) -> None:
        transport = FakeTransport(
            {
                "/api/v1/health": {"status": "ok", "schemaVersion": 1, "profiles": []},
                "/api/v1/profiles": {"schemaVersion": 1, "profiles": [profile_payload()]},
                "/api/v1/stops": {
                    "schemaVersion": 1,
                    "stops": [
                        {
                            "stopId": "stop-nordbahnhof",
                            "name": "Musterstadt Nordbahnhof",
                        }
                    ],
                },
                "/api/v1/departures": {
                    "schemaVersion": 1,
                    "regionId": "demo-region",
                    "stopId": "stop-nordbahnhof",
                    "stopName": "Musterstadt Nordbahnhof",
                    "lastSuccessfulFetchAt": iso(NOW),
                    "departures": [departure_payload()],
                },
            }
        )
        client = api.MitfahrtApiClient("192.168.1.20:8080/", transport=transport)

        await client.async_health()
        profiles = await client.async_profiles()
        await client.async_stops("demo-region", query="Nord", limit=5)
        snapshot = await client.async_departures(
            "demo-region",
            "stop-nordbahnhof",
            lines="F10, F11",
            direction="Südplatz",
            limit=3,
            now=NOW,
        )
        await client.async_close()

        self.assertEqual(profiles[0].id, "demo-region")
        self.assertEqual(len(snapshot.departures), 1)
        urls = [call[0] for call in transport.calls]
        self.assertEqual(urls[0], "http://192.168.1.20:8080/api/v1/health")
        departures_params = transport.calls[3][1]
        self.assertEqual(departures_params["region"], "demo-region")
        self.assertEqual(departures_params["stop_id"], "stop-nordbahnhof")
        self.assertEqual(departures_params["lines"], "F10, F11")
        self.assertEqual(departures_params["direction"], "Südplatz")
        self.assertEqual(departures_params["limit"], 3)
        stops_params = transport.calls[2][1]
        self.assertEqual(stops_params["q"], "Nord")
        self.assertEqual(stops_params["limit"], 5)

    async def test_transport_failure_is_wrapped(self) -> None:
        transport = FakeTransport({"/api/v1/health": RuntimeError("kein Netz")})
        client = api.MitfahrtApiClient("http://127.0.0.1:8080", transport=transport)
        with self.assertRaises(api.MitfahrtApiError):
            await client.async_health()

    async def test_non_object_json_is_rejected(self) -> None:
        transport = FakeTransport({"/api/v1/health": ["not", "an", "object"]})
        client = api.MitfahrtApiClient("http://127.0.0.1:8080", transport=transport)
        with self.assertRaises(api.MitfahrtApiError):
            await client.async_health()


class TestBaseUrlValidation(unittest.TestCase):
    def test_adds_http_scheme_and_strips_slash(self) -> None:
        self.assertEqual(
            api.validate_base_url("192.168.1.20:8080/"),
            "http://192.168.1.20:8080",
        )
        self.assertEqual(
            api.validate_base_url(" https://mitfahrt.local/base/ "),
            "https://mitfahrt.local/base",
        )

    def test_rejects_invalid_values(self) -> None:
        for value in ("", "ftp://example.local", "http://", "http://user:pw@host",
                      "http://host?x=1", "http://host:99999"):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    api.validate_base_url(value)


# ---------------------------------------------------------------------------
# Staleness and safety
# ---------------------------------------------------------------------------
class TestStaleness(unittest.TestCase):
    def test_failed_or_expired_poll_uses_schedule_for_labels_rows_and_order(self) -> None:
        cancelled = departure_payload(timeState="CANCELLED", cancelled=True, liveAt=None)
        active = snapshot_from([cancelled])
        expected = (NOW + timedelta(minutes=5)).astimezone().strftime("%H:%M")
        for board in (active.as_failed("offline", now=NOW),
                      snapshot_from([cancelled], age_seconds=121, live_capability=False)):
            self.assertEqual(board.next_departure_label(now=NOW), expected)
            self.assertFalse(board.has_verified_cancellation(now=NOW))
            self.assertFalse(DisruptionTracker().update(board, now=NOW))
            row = board.next_departure(now=NOW).to_attributes()
            self.assertFalse(row["cancelled"])
            self.assertEqual(row["status_label"], "Veraltet")

        first = departure_payload(tripId="a", delaySeconds=600, liveAt=iso(NOW + timedelta(minutes=15)))
        second = departure_payload(tripId="b", timeState="SCHEDULE_ONLY", liveAt=None,
                                   plannedAt=iso(NOW + timedelta(minutes=6)))
        live = snapshot_from([first, second])
        self.assertEqual(live.next_departure(now=NOW).trip_id, "b")
        failed = live.as_failed("offline", now=NOW)
        self.assertEqual(failed.next_departure(now=NOW).trip_id, "a")
        self.assertIsNone(failed.next_departure(now=NOW + timedelta(minutes=7)))
        row = live.departures[0].to_attributes(snapshot_stale=True)
        for key in ("live_at", "live_time", "delay_minutes"):
            self.assertIsNone(row[key])
        self.assertEqual(row["time_state"], "STALE_FALLBACK_TO_SCHEDULE")

    def test_observation_expires_while_its_poll_is_still_fresh(self) -> None:
        board = snapshot_from([departure_payload(
            observedAt=iso(NOW - timedelta(seconds=115)), dataAgeSeconds=0, delaySeconds=420,
        )], age_seconds=0)
        boundary = NOW + timedelta(seconds=5)
        expired = boundary + timedelta(seconds=1)
        self.assertTrue(board.has_relevant_delay(now=boundary))
        self.assertEqual(board.next_departure(now=boundary).data_age_seconds, 120)
        self.assertFalse(board.has_relevant_delay(now=expired))
        self.assertIsNone(board.max_delay_minutes(now=expired))
        self.assertFalse(DisruptionTracker().update(board, now=expired))
        self.assertEqual(board.source_status_label(now=expired), "Veraltet")
        row = board.next_departure(now=expired).to_attributes()
        self.assertTrue(row["is_stale"])
        self.assertIsNone(row["live_time"])
        self.assertEqual(row["data_age_seconds"], 121)

    def test_older_reported_age_wins_and_fresh_sibling_stays_live(self) -> None:
        old = departure_payload(tripId="old", delaySeconds=900, dataAgeSeconds=119)
        fresh = departure_payload(tripId="fresh", delaySeconds=360, dataAgeSeconds=10)
        board = snapshot_from([old, fresh], age_seconds=0)
        at = NOW + timedelta(seconds=2)
        self.assertEqual(board.source_status_label(now=at), "Live")
        self.assertEqual(board.max_delay_minutes(now=at), 6)
        self.assertEqual([e.trip_id for e in DisruptionTracker().update(board, now=at)], ["fresh"])
        stale, live = board.sorted_departures(now=at)
        self.assertEqual(stale.trip_id, "old")
        self.assertIsNone(stale.delay_minutes)
        self.assertEqual(live.delay_minutes, 6)

    def test_incomplete_cancellation_cannot_show_a_cancellation_label(self) -> None:
        board = snapshot_from([departure_payload(timeState="CANCELLED", cancelled=False, liveAt=None)])
        self.assertFalse(board.has_verified_cancellation(now=NOW))
        self.assertNotEqual(board.next_departure_label(now=NOW), "Ausfall")
        self.assertNotEqual(board.departures[0].status_label(), "Ausfall")
        self.assertNotEqual(board.departures[0].to_attributes()["status_label"], "Ausfall")

    def test_schedule_only_rows_do_not_age_as_predictions(self) -> None:
        scheduled = departure_payload(timeState="SCHEDULE_ONLY", liveAt=None, dataAgeSeconds=3600)
        board = snapshot_from([scheduled], age_seconds=3600, live_capability=False)
        self.assertEqual(board.next_departure(now=NOW).status_label(), "Fahrplan")
        self.assertFalse(board.next_departure(now=NOW).is_stale())

    def test_age_is_measured_once_even_when_the_source_fetch_precedes_the_poll(self) -> None:
        dep = departure_payload(dataAgeSeconds=100, observedAt=None,
                                fetchedAt=iso(NOW - timedelta(seconds=100)))
        board = snapshot_from([dep], age_seconds=0)
        boundary = NOW + timedelta(seconds=20)
        row = board.next_departure(now=boundary)
        self.assertEqual(row.data_age_seconds, 120)
        self.assertEqual(row.as_of(boundary).data_age_seconds, 120)
        self.assertFalse(row.is_stale())
        self.assertTrue(row.as_of(boundary + timedelta(seconds=1)).is_stale())

    def test_missing_observation_and_age_cannot_confirm_a_cancellation(self) -> None:
        for age in (None, -1):
            alert = departure_payload(timeState="CANCELLED", cancelled=True, liveAt=None,
                                      dataAgeSeconds=age, observedAt=None)
            board = snapshot_from([alert])
            self.assertFalse(board.has_verified_cancellation(now=NOW))
            self.assertEqual(board.source_status_label(now=NOW), "Veraltet")
            self.assertFalse(DisruptionTracker().update(board, now=NOW))

    def test_expired_row_does_not_reset_alert_history_while_the_trip_is_present(self) -> None:
        tracker = DisruptionTracker()
        delayed = snapshot_from([departure_payload(delaySeconds=600)])
        self.assertEqual(len(tracker.update(delayed, now=NOW)), 1)
        old = snapshot_from([departure_payload(dataAgeSeconds=123, delaySeconds=600)])
        self.assertFalse(tracker.update(old, now=NOW))
        self.assertFalse(tracker.update(delayed, now=NOW))

    def test_departure_stale_threshold(self) -> None:
        fresh = Departure.from_api(
            departure_payload(dataAgeSeconds=120), fetched_at=NOW
        )
        stale = Departure.from_api(
            departure_payload(dataAgeSeconds=121), fetched_at=NOW
        )
        self.assertFalse(fresh.is_stale())
        self.assertTrue(stale.is_stale())
        self.assertEqual(stale.status_label(), "Veraltet")

    def test_stale_time_state_is_stale(self) -> None:
        departure = Departure.from_api(
            departure_payload(timeState="STALE_FALLBACK_TO_SCHEDULE"),
            fetched_at=NOW,
        )
        self.assertTrue(departure.is_stale())
        self.assertEqual(departure.status_label(), "Veraltet")

    def test_no_live_time_is_a_schedule_fallback(self) -> None:
        departure = Departure.from_api(
            departure_payload(
                timeState="NO_LIVE_TIME",
                liveAt=None,
                delaySeconds=None,
            ),
            fetched_at=NOW,
        )
        self.assertEqual(departure.time_state, "SCHEDULE_ONLY")
        self.assertEqual(departure.status_label(), "Fahrplan")
        self.assertIsNone(departure.delay_minutes)

    def test_schedule_only_feed_is_not_stale_by_feed_age(self) -> None:
        departure = departure_payload(
            timeState="SCHEDULE_ONLY", liveAt=None, delaySeconds=None
        )
        snapshot = snapshot_from(
            [departure],
            age_seconds=3600,
            live_capability=False,
        )
        self.assertFalse(snapshot.is_stale(now=NOW))
        self.assertEqual(snapshot.source_status_label(now=NOW), "Fahrplan")

    def test_snapshot_stale_after_120_seconds(self) -> None:
        fresh = snapshot_from(age_seconds=120)
        stale = snapshot_from(age_seconds=121)
        self.assertFalse(fresh.is_stale(now=NOW))
        self.assertTrue(stale.is_stale(now=NOW))
        self.assertEqual(stale.source_status_label(now=NOW), "Veraltet")

    def test_failed_fetch_is_stale_and_unavailable(self) -> None:
        snapshot = snapshot_from([departure_payload()]).as_failed("offline", now=NOW)
        self.assertTrue(snapshot.is_stale(now=NOW))
        self.assertEqual(snapshot.source_status_label(now=NOW), "Nicht verfügbar")

    def test_stale_data_never_reports_cancellation(self) -> None:
        cancelled = departure_payload(
            timeState="CANCELLED", cancelled=True, liveAt=None, dataAgeSeconds=10
        )
        snapshot = snapshot_from([cancelled], last_success=NOW - timedelta(seconds=300))
        self.assertTrue(snapshot.is_stale(now=NOW))
        self.assertFalse(snapshot.has_verified_cancellation(now=NOW))
        attributes = snapshot.departures[0].to_attributes(snapshot_stale=True)
        self.assertFalse(attributes["cancelled"])
        self.assertEqual(attributes["status_label"], "Veraltet")
        self.assertIsNone(attributes["delay_minutes"])

    def test_failed_fetch_never_reports_cancellation(self) -> None:
        cancelled = departure_payload(
            timeState="CANCELLED", cancelled=True, liveAt=None
        )
        snapshot = snapshot_from([cancelled]).as_failed("offline", now=NOW)
        self.assertFalse(snapshot.has_verified_cancellation(now=NOW))

    def test_stale_data_never_reports_delay(self) -> None:
        delayed = departure_payload(delaySeconds=900, dataAgeSeconds=10)
        snapshot = snapshot_from([delayed], last_success=NOW - timedelta(seconds=300))
        self.assertFalse(snapshot.has_relevant_delay(now=NOW))
        self.assertIsNone(snapshot.max_delay_minutes(now=NOW))

    def test_missing_departures_do_not_alert(self) -> None:
        snapshot = snapshot_from([], age_seconds=5)
        self.assertFalse(snapshot.has_verified_cancellation(now=NOW))
        self.assertFalse(snapshot.has_relevant_delay(now=NOW))
        self.assertIsNone(snapshot.next_departure(now=NOW))

    def test_next_departure_labels(self) -> None:
        live = snapshot_from([departure_payload()])
        expected = (NOW + timedelta(minutes=8)).astimezone().strftime("%H:%M")
        self.assertEqual(live.next_departure_label(now=NOW), expected)

        cancelled = snapshot_from(
            [
                departure_payload(
                    timeState="CANCELLED",
                    cancelled=True,
                    liveAt=None,
                )
            ]
        )
        self.assertEqual(cancelled.next_departure_label(now=NOW), "Ausfall")
        self.assertEqual(snapshot_from([]).next_departure_label(now=NOW), "Keine Abfahrt")

    def test_source_status_labels(self) -> None:
        self.assertEqual(
            snapshot_from([departure_payload()]).source_status_label(now=NOW), "Live"
        )
        self.assertEqual(
            snapshot_from(
                [departure_payload(timeState="SCHEDULE_ONLY", liveAt=None)]
            ).source_status_label(now=NOW),
            "Fahrplan",
        )
        self.assertEqual(
            snapshot_from([], age_seconds=5).source_status_label(now=NOW),
            "Nicht verfügbar",
        )


# ---------------------------------------------------------------------------
# Disruption tracker
# ---------------------------------------------------------------------------
class TestDisruptionTracker(unittest.TestCase):
    def test_delay_threshold_and_deduplication(self) -> None:
        tracker = DisruptionTracker(delay_threshold_minutes=5)
        below = snapshot_from([departure_payload(delaySeconds=240)])
        self.assertEqual(tracker.update(below, now=NOW), [])

        above = snapshot_from([departure_payload(delaySeconds=300)])
        events = tracker.update(above, now=NOW)
        self.assertEqual(len(events), 1)
        self.assertEqual(events[0].change_kind, "delay")
        self.assertEqual(events[0].delay_minutes, 5)
        self.assertEqual(events[0].key, ("trip-f10-001", "delay"))

        self.assertEqual(tracker.update(above, now=NOW), [])
        bigger = snapshot_from([departure_payload(delaySeconds=900)])
        self.assertEqual(tracker.update(bigger, now=NOW), [])

    def test_cancellation_requires_explicit_fresh_state(self) -> None:
        tracker = DisruptionTracker()
        cancelled = snapshot_from(
            [
                departure_payload(
                    timeState="CANCELLED",
                    cancelled=True,
                    liveAt=None,
                )
            ]
        )
        events = tracker.update(cancelled, now=NOW)
        self.assertEqual(len(events), 1)
        self.assertEqual(events[0].change_kind, "cancelled")
        self.assertEqual(tracker.update(cancelled, now=NOW), [])

        unverified = snapshot_from(
            [departure_payload(cancelled=True, timeState="LIVE")]
        )
        self.assertEqual(tracker.update(unverified, now=NOW), [])

    def test_platform_change_is_deduplicated_per_trip(self) -> None:
        tracker = DisruptionTracker()
        first = snapshot_from([departure_payload(platform="2", platformLabel="Steig 2")])
        self.assertEqual(tracker.update(first, now=NOW), [])

        changed = snapshot_from([departure_payload(platform="4", platformLabel="Steig 4")])
        events = tracker.update(changed, now=NOW)
        self.assertEqual(len(events), 1)
        self.assertEqual(events[0].change_kind, "platform_changed")
        self.assertEqual(events[0].previous_platform, "2")
        self.assertEqual(events[0].platform, "4")
        self.assertEqual(tracker.update(changed, now=NOW), [])

    def test_platform_change_requires_live_state(self) -> None:
        tracker = DisruptionTracker()
        schedule_two = snapshot_from(
            [
                departure_payload(
                    timeState="SCHEDULE_ONLY",
                    liveAt=None,
                    platform="2",
                    platformLabel="Steig 2",
                )
            ]
        )
        self.assertEqual(tracker.update(schedule_two, now=NOW), [])

        schedule_four = snapshot_from(
            [
                departure_payload(
                    timeState="SCHEDULE_ONLY",
                    liveAt=None,
                    platform="4",
                    platformLabel="Steig 4",
                )
            ]
        )
        self.assertEqual(tracker.update(schedule_four, now=NOW), [])

        live_four = snapshot_from(
            [departure_payload(platform="4", platformLabel="Steig 4")]
        )
        self.assertEqual(tracker.update(live_four, now=NOW), [])

    def test_stale_or_failed_data_never_alerts(self) -> None:
        tracker = DisruptionTracker()
        cancelled = departure_payload(
            timeState="CANCELLED", cancelled=True, liveAt=None, delaySeconds=None
        )
        stale = snapshot_from([cancelled], last_success=NOW - timedelta(seconds=300))
        self.assertEqual(tracker.update(stale, now=NOW), [])

        failed = snapshot_from([cancelled]).as_failed("offline", now=NOW)
        self.assertEqual(tracker.update(failed, now=NOW), [])

    def test_missing_live_data_never_creates_events(self) -> None:
        tracker = DisruptionTracker()
        unavailable = snapshot_from(
            [
                departure_payload(
                    timeState="NOT_AVAILABLE",
                    cancelled=True,
                    liveAt=None,
                    delaySeconds=900,
                )
            ]
        )
        self.assertEqual(tracker.update(unavailable, now=NOW), [])

    def test_each_trip_alerts_independently(self) -> None:
        tracker = DisruptionTracker()
        one = snapshot_from([departure_payload(tripId="a", delaySeconds=600)])
        two = snapshot_from(
            [
                departure_payload(tripId="a", delaySeconds=600),
                departure_payload(tripId="b", delaySeconds=600, line="F11"),
            ]
        )
        self.assertEqual(len(tracker.update(one, now=NOW)), 1)
        events = tracker.update(two, now=NOW)
        self.assertEqual([event.trip_id for event in events], ["b"])


# ---------------------------------------------------------------------------
# Vehicle capability gate
# ---------------------------------------------------------------------------
class TestVehicleGate(unittest.TestCase):
    def payload(self, **overrides: Any) -> dict[str, Any]:
        payload = {
            "schemaVersion": 1,
            "regionId": "demo-region",
            "featureVisibility": "VISIBLE",
            "vehicles": [
                {
                    "vehicleId": "vehicle-1",
                    "line": "F10",
                    "destination": "Südplatz",
                    "latitude": 52.1,
                    "longitude": 13.2,
                    "headingDegrees": 90,
                    "observedAt": iso(NOW),
                }
            ],
        }
        payload.update(overrides)
        return payload

    def test_visible_and_opted_in_returns_positions(self) -> None:
        positions = models.gated_vehicle_positions(self.payload(), user_enabled=True)
        self.assertEqual(len(positions), 1)
        self.assertEqual(positions[0].line, "F10")
        self.assertAlmostEqual(positions[0].latitude, 52.1)

    def test_hidden_unsupported_creates_zero_positions(self) -> None:
        positions = models.gated_vehicle_positions(
            self.payload(featureVisibility="HIDDEN_UNSUPPORTED"),
            user_enabled=True,
        )
        self.assertEqual(positions, [])

    def test_user_disabled_creates_zero_positions(self) -> None:
        self.assertEqual(
            models.gated_vehicle_positions(self.payload(), user_enabled=False), []
        )

    def test_live_map_not_visible_creates_zero_positions(self) -> None:
        self.assertEqual(
            models.gated_vehicle_positions(
                self.payload(), user_enabled=True, live_map_visible=False
            ),
            [],
        )
        self.assertEqual(
            models.gated_vehicle_positions(
                self.payload(liveMapVisible=False), user_enabled=True
            ),
            [],
        )

    def test_invalid_coordinates_are_never_invented(self) -> None:
        payload = self.payload(
            vehicles=[
                {
                    "vehicleId": "broken-null",
                    "line": "F10",
                    "latitude": 0,
                    "longitude": 0,
                },
                {
                    "vehicleId": "broken-range",
                    "line": "F11",
                    "latitude": 999,
                    "longitude": 13.2,
                },
                {
                    "vehicleId": "missing",
                    "line": "F11",
                    "latitude": None,
                    "longitude": None,
                },
            ]
        )
        self.assertEqual(
            models.gated_vehicle_positions(payload, user_enabled=True), []
        )

    def test_profile_gate_requires_capability_and_permission(self) -> None:
        allowed = Profile.from_api(profile_payload())
        no_capability = Profile.from_api(
            profile_payload(capabilities=["STOPS_AND_SCHEDULE"])
        )
        no_permission = Profile.from_api(profile_payload(liveMapAllowed=False))
        self.assertTrue(models.profile_allows_vehicle_positions(allowed))
        self.assertFalse(models.profile_allows_vehicle_positions(no_capability))
        self.assertFalse(models.profile_allows_vehicle_positions(no_permission))
        self.assertFalse(models.profile_allows_vehicle_positions(None))


# ---------------------------------------------------------------------------
# Config flow validation helpers
# ---------------------------------------------------------------------------
class TestConfigValidation(unittest.TestCase):
    def test_scan_interval_bounds(self) -> None:
        self.assertEqual(models.validate_scan_interval(15), 15)
        self.assertEqual(models.validate_scan_interval("3600"), 3600)
        self.assertEqual(models.validate_scan_interval(None), 60)
        for value in (14, 3601, "abc"):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    models.validate_scan_interval(value)

    def test_filter_split(self) -> None:
        self.assertEqual(models.split_filter("F10, F11; F12"), ["F10", "F11", "F12"])
        self.assertEqual(models.split_filter(""), [])
        self.assertEqual(models.split_filter(None), [])

    def test_departure_and_stop_limits(self) -> None:
        self.assertEqual(models.validate_departure_limit(None), 10)
        self.assertEqual(models.validate_departure_limit(999), 50)
        self.assertEqual(models.validate_stop_limit(0), 10)
        self.assertEqual(models.validate_stop_limit(999), 25)

    def test_config_flow_contains_all_steps(self) -> None:
        source = (COMPONENT_DIR / "config_flow.py").read_text(encoding="utf-8")
        for step in ("async_step_user", "async_step_region", "async_step_stop",
                     "async_step_stop_select", "async_step_options"):
            self.assertIn(step, source)
        self.assertIn("async_health", source)
        self.assertIn("async_profiles", source)
        self.assertIn("async_stops", source)


# ---------------------------------------------------------------------------
# JSON resources
# ---------------------------------------------------------------------------
def _flatten(data: Any, prefix: str = "") -> set[str]:
    keys: set[str] = set()
    if isinstance(data, dict):
        for key, value in data.items():
            path = f"{prefix}.{key}" if prefix else str(key)
            keys.add(path)
            keys.update(_flatten(value, path))
    return keys


class TestJsonResources(unittest.TestCase):
    def test_manifest(self) -> None:
        manifest = json.loads(
            (COMPONENT_DIR / "manifest.json").read_text(encoding="utf-8")
        )
        self.assertEqual(manifest["domain"], "mitfahrt")
        self.assertEqual(manifest["name"], "Mitfahrt")
        self.assertEqual(manifest["version"], "0.1.0")
        self.assertEqual(manifest["iot_class"], "local_polling")
        self.assertTrue(manifest["config_flow"])
        self.assertEqual(manifest["requirements"], [])
        self.assertEqual(manifest["dependencies"], [])

    def test_translations_are_valid_and_have_matching_keys(self) -> None:
        strings = json.loads(
            (COMPONENT_DIR / "strings.json").read_text(encoding="utf-8")
        )
        german = json.loads(
            (COMPONENT_DIR / "translations" / "de.json").read_text(encoding="utf-8")
        )
        english = json.loads(
            (COMPONENT_DIR / "translations" / "en.json").read_text(encoding="utf-8")
        )
        expected = _flatten(strings)
        self.assertEqual(_flatten(german), expected)
        self.assertEqual(_flatten(english), expected)

    def test_required_translation_sections(self) -> None:
        strings = json.loads(
            (COMPONENT_DIR / "strings.json").read_text(encoding="utf-8")
        )
        for step in ("user", "region", "stop", "stop_select", "options"):
            self.assertIn(step, strings["config"]["step"])
        for entity in ("next_departure", "delay", "data_age", "source_status"):
            self.assertIn(entity, strings["entity"]["sensor"])
        for entity in ("cancelled", "delayed", "platform_changed"):
            self.assertIn(entity, strings["entity"]["binary_sensor"])
        self.assertIn("vehicle", strings["entity"]["device_tracker"])


# ---------------------------------------------------------------------------
# YAML dashboards and blueprints
# ---------------------------------------------------------------------------
if yaml is not None:

    class BlueprintLoader(yaml.SafeLoader):
        """Safe loader that understands Home Assistant's !input tags."""

    def _construct_unknown(loader: Any, tag_suffix: str, node: Any) -> Any:
        if isinstance(node, yaml.ScalarNode):
            return loader.construct_scalar(node)
        if isinstance(node, yaml.SequenceNode):
            return loader.construct_sequence(node)
        if isinstance(node, yaml.MappingNode):
            return loader.construct_mapping(node)
        return None

    BlueprintLoader.add_multi_constructor("!", _construct_unknown)

    def load_yaml(path: Path) -> Any:
        return yaml.load(path.read_text(encoding="utf-8"), Loader=BlueprintLoader)

else:  # pragma: no cover
    load_yaml = None  # type: ignore[assignment]


@unittest.skipIf(yaml is None, "PyYAML ist für die YAML-Prüfung nicht installiert")
class TestYamlResources(unittest.TestCase):
    dashboard_paths = [
        HA_ROOT / "dashboards" / "departure_board_standard.yaml",
        HA_ROOT / "dashboards" / "kiosk_wall_tablet.yaml",
        HA_ROOT / "dashboards" / "compact_line_card.yaml",
    ]
    blueprint_paths = [
        HA_ROOT / "blueprints" / "automation" / "mitfahrt" / "disruption_alert.yaml",
        HA_ROOT / "blueprints" / "automation" / "mitfahrt" / "ride_status_webhook.yaml",
    ]

    def test_dashboards_are_valid_yaml_without_tabs(self) -> None:
        for path in self.dashboard_paths:
            with self.subTest(path=path.name):
                raw = path.read_text(encoding="utf-8")
                self.assertNotIn("\t", raw)
                self.assertNotIn("overflow-x", raw)
                self.assertNotIn("type: custom:", raw)
                self.assertIn("Musterstadt", raw)
                self.assertIn("F10", raw)
                document = load_yaml(path)
                self.assertIsInstance(document, dict)
                self.assertTrue(document)

    def test_dashboard_structures(self) -> None:
        standard = load_yaml(self.dashboard_paths[0])
        self.assertIn("views", standard)
        self.assertTrue(standard["views"])
        for view in standard["views"]:
            self.assertIn("cards", view)
            for card in view["cards"]:
                self.assertIn("type", card)

        kiosk = load_yaml(self.dashboard_paths[1])
        self.assertIn("views", kiosk)
        for view in kiosk["views"]:
            for card in view["cards"]:
                self.assertIn("type", card)

        compact = load_yaml(self.dashboard_paths[2])
        self.assertIn("type", compact)
        self.assertIn("content", compact)

    def test_standard_dashboard_shows_explicit_status_and_data_age(self) -> None:
        raw = self.dashboard_paths[0].read_text(encoding="utf-8")
        for text in ("Live", "Fahrplan", "Veraltet", "Nicht verfügbar",
                     "Datenalter", "Anmeldung", "Steig"):
            self.assertIn(text, raw)
        self.assertIn("120", raw)

    def test_blueprints_are_valid_and_local(self) -> None:
        for path in self.blueprint_paths:
            with self.subTest(path=path.name):
                raw = path.read_text(encoding="utf-8")
                self.assertNotIn("\t", raw)
                document = load_yaml(path)
                blueprint = document["blueprint"]
                self.assertEqual(blueprint["domain"], "automation")
                self.assertTrue(blueprint["name"])
                self.assertTrue(blueprint["description"])
                self.assertIn("input", blueprint)
                self.assertIn("trigger", document)
                self.assertTrue(document.get("action") or document.get("actions"))
                self.assertIn("mode", document)

    def test_disruption_blueprint_has_stale_guard_and_dedup_inputs(self) -> None:
        path = self.blueprint_paths[0]
        raw = path.read_text(encoding="utf-8")
        self.assertIn("data_age_seconds", raw)
        self.assertIn("120", raw)
        self.assertIn("Veraltet", raw)
        self.assertIn("Nicht verfügbar", raw)
        document = load_yaml(path)
        trigger_ids = {item.get("id") for item in document["trigger"]}
        self.assertEqual(
            trigger_ids, {"cancelled", "delayed", "platform_changed"}
        )
        self.assertIn("notify_service", document["blueprint"]["input"])
        self.assertIn("tts_service", document["blueprint"]["input"])
        self.assertIn("kiosk_notice_entity", document["blueprint"]["input"])

    def test_webhook_blueprint_is_local_and_accepts_ride_events(self) -> None:
        path = self.blueprint_paths[1]
        raw = path.read_text(encoding="utf-8")
        document = load_yaml(path)
        webhook_trigger = document["trigger"][0]
        self.assertEqual(webhook_trigger["platform"], "webhook")
        self.assertTrue(webhook_trigger["local_only"])
        self.assertIn("POST", webhook_trigger["allowed_methods"])
        for event in ("ride_started", "exit_approaching", "ride_ended"):
            self.assertIn(event, raw)
        self.assertNotIn("device_tracker", raw)
        self.assertNotIn("latitude", raw)
        self.assertNotIn("longitude", raw)


# ---------------------------------------------------------------------------
# Documentation and privacy
# ---------------------------------------------------------------------------
class TestDocumentationAndPrivacy(unittest.TestCase):
    def test_documentation_exists_and_covers_contract(self) -> None:
        self.assertTrue(DOCS_FILE.exists(), f"Fehlt: {DOCS_FILE}")
        text = DOCS_FILE.read_text(encoding="utf-8")
        for needle in (
            "/api/v1/health",
            "/api/v1/profiles",
            "/api/v1/stops",
            "/api/v1/departures",
            "/api/v1/vehicles",
            "Home Assistant",
            "Webhook",
            "Musterstadt",
            "F10",
            "120",
            "Veraltet",
        ):
            self.assertIn(needle, text)

    def test_no_email_addresses_or_credentials_in_owned_files(self) -> None:
        owned = list(COMPONENT_DIR.rglob("*")) + list(
            (HA_ROOT / "dashboards").glob("*.yaml")
        ) + list((HA_ROOT / "blueprints").rglob("*.yaml")) + [DOCS_FILE]
        email_pattern = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
        secret_pattern = re.compile(
            r"(api[_-]?key|password|passwort|token)[ \t]*[:=][ \t]*['\"]?[A-Za-z0-9]",
            re.IGNORECASE,
        )
        text_suffixes = {".py", ".json", ".yaml", ".yml", ".md", ".txt"}
        for path in owned:
            if not path.is_file() or path.suffix.lower() not in text_suffixes:
                continue
            text = path.read_text(encoding="utf-8")
            with self.subTest(path=path.name):
                self.assertIsNone(email_pattern.search(text))
                self.assertIsNone(secret_pattern.search(text))


if __name__ == "__main__":
    unittest.main(verbosity=2)

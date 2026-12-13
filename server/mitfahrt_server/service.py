"""In-memory service implementing the exact v1 JSON contract.

The service holds GTFS feeds in memory, keeps vehicle positions (if any
are ever supplied by a server-side fetcher) ephemeral/ephemeral-only, and
stores nothing on disk and no telemetry. Upstream credentials from the
config are never exposed through any method here.
"""
from __future__ import annotations

from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .gtfs_loader import (
    GtfsFeed,
    GtfsLoader,
    booking_info,
    format_platform_label,
    service_datetime,
    _clean,
    _coerce_date,
    _iso,
)
from .profiles import SCHEMA_VERSION, RegionProfile, load_profiles

_MAX_LIMIT = 200


def _now_utc():
    return datetime.now(timezone.utc)


def _as_aware(dt):
    if dt is None:
        return _now_utc()
    if isinstance(dt, str):
        text = dt.replace("Z", "+00:00")
        dt = datetime.fromisoformat(text)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def _clamp_limit(limit, default=20):
    if limit is None or limit == "":
        return default
    try:
        value = int(limit)
    except (TypeError, ValueError):
        raise ValueError("limit must be an integer") from None
    if value < 1:
        raise ValueError("limit must be >= 1")
    return min(value, _MAX_LIMIT)


class NotFoundError(KeyError):
    pass


class MitfahrtService:
    """Serves profiles/stops/departures/trips/vehicles for loaded regions."""

    def __init__(self, profiles, feeds=None, clock=None):
        """
        profiles: iterable of RegionProfile
        feeds: dict profile_id -> GtfsFeed (optional per profile)
        clock: zero-arg callable returning the current (aware) datetime;
               injectable for tests.
        """
        self._clock = clock or _now_utc
        self._profiles = {}
        for profile in profiles:
            if profile.id in self._profiles:
                raise ValueError(f"duplicate profile id: {profile.id}")
            self._profiles[profile.id] = profile
        self._feeds = dict(feeds or {})
        # Ephemeral in-memory vehicle positions only; never persisted.
        self._vehicles = defaultdict(list)
        self._loaded_at = _as_aware(self._clock())

    # -- construction ------------------------------------------------------

    @classmethod
    def from_config(cls, config_path, clock=None):
        profiles = load_profiles(config_path)
        feeds = {}
        for profile in profiles:
            if profile.gtfs_path is not None:
                feeds[profile.id] = GtfsLoader(profile.gtfs_path).load()
        return cls(profiles, feeds, clock=clock)

    from_config_path = from_config

    # -- lookups -------------------------------------------------------------

    def profile_ids(self):
        return list(self._profiles.keys())

    def get_profile(self, region_id) -> RegionProfile:
        profile = self._profiles.get(region_id or "")
        if profile is None:
            raise NotFoundError(f"unknown region: {region_id}")
        return profile

    def _feed_for(self, profile: RegionProfile):
        feed = self._feeds.get(profile.id)
        if feed is None:
            raise NotFoundError(f"no schedule data loaded for region: {profile.id}")
        return feed

    # -- responses -----------------------------------------------------------

    def health(self):
        return {
            "status": "ok",
            "schemaVersion": SCHEMA_VERSION,
            "profiles": self.profile_ids(),
        }

    def profiles_response(self):
        return {
            "schemaVersion": SCHEMA_VERSION,
            "profiles": [p.public_dict() for p in self._profiles.values()],
        }

    # alias names
    list_profiles = profiles_response

    def stops_response(self, region_id, query="", limit=20):
        profile = self.get_profile(region_id)
        feed = self._feed_for(profile)
        limit = _clamp_limit(limit)
        stops = [s.to_dict() for s in feed.search_stops(query or "", limit)]
        return {
            "schemaVersion": SCHEMA_VERSION,
            "regionId": profile.id,
            "sourceId": profile.id,
            "stops": stops,
        }

    search_stops = stops_response

    def departures_response(self, region_id, stop_id, lines="", direction="",
                            limit=20, evaluated_at=None):
        profile = self.get_profile(region_id)
        feed = self._feed_for(profile)
        if not stop_id:
            raise ValueError("stop_id is required")
        queried_stop = feed.stops.get(stop_id)
        if queried_stop is None:
            raise NotFoundError(f"unknown stop: {stop_id}")
        limit = _clamp_limit(limit)
        now = _as_aware(evaluated_at) if evaluated_at is not None else _as_aware(self._clock())
        fetched_at = self._loaded_at
        line_filter = {part.strip().casefold() for part in (lines or "").split(",") if part.strip()}
        direction_needle = (direction or "").strip().casefold()

        candidate_stop_ids = feed.descendant_stop_ids(stop_id)
        has_predictions = profile.has_capability("PREDICTIONS")
        live_map_visible = profile.has_capability("VEHICLE_POSITIONS") and profile.liveMapAllowed

        departures = []
        # Overnight GTFS times (>= 24:00) belong to the previous service
        # date, so look at yesterday, today and tomorrow.
        for offset in (-1, 0, 1):
            service_day = now.astimezone(feed.zone).date() + timedelta(days=offset)
            for candidate_id in candidate_stop_ids:
                for st in feed.stop_times_by_stop.get(candidate_id, []):
                    if st.pickup_type == 1:
                        continue  # no pickup: not a boardable departure
                    if st.sequence == feed.max_sequence(st.trip_id):
                        continue  # terminal stop: not a departure
                    trip = feed.trips.get(st.trip_id)
                    if trip is None or not feed.is_service_active(trip.service_id, service_day):
                        continue
                    route = feed.routes.get(trip.route_id)
                    planned_seconds = st.departure_seconds
                    if planned_seconds is None:
                        planned_seconds = st.arrival_seconds
                    if planned_seconds is None:
                        continue
                    planned_at = service_datetime(service_day, planned_seconds, feed.zone)
                    if planned_at < now - timedelta(minutes=5):
                        continue
                    line_name = route.line if route else trip.route_id
                    if line_filter:
                        haystacks = {
                            line_name.casefold(),
                            (route.short_name or "").casefold() if route else "",
                            (route.long_name or "").casefold() if route else "",
                            (trip.route_id or "").casefold(),
                        }
                        if not (line_filter & haystacks):
                            continue
                    destination = self._destination(feed, trip, st)
                    if direction_needle:
                        direction_haystacks = [
                            (trip.direction_id or "").casefold(),
                            (trip.headsign or "").casefold(),
                            (destination or "").casefold(),
                            (st.stop_headsign or "").casefold(),
                        ]
                        if not any(direction_needle in h or h == direction_needle
                                   for h in direction_haystacks):
                            continue
                    stop = feed.stops.get(st.stop_id)
                    raw_platform = st.platform_code or (stop.platform_code if stop else None)
                    booking_required, pickup_mode = booking_info(route, trip, st)
                    departures.append({
                        "tripId": st.trip_id,
                        "serviceDate": service_day.isoformat(),
                        "platformCount": queried_stop.platform_count,
                        "lineId": trip.route_id,
                        "line": line_name,
                        "destination": destination,
                        "stopId": st.stop_id,
                        "stopName": stop.name if stop else st.stop_id,
                        "platform": raw_platform,
                        "platformLabel": format_platform_label(raw_platform, route, stop),
                        "plannedAt": _iso(planned_at),
                        "liveAt": None,
                        "delaySeconds": None,
                        "timeState": "NO_LIVE_TIME" if has_predictions else "SCHEDULE_ONLY",
                        "sourceId": profile.id,
                        "sourceDisplayName": profile.display_name,
                        "observedAt": None,
                        "fetchedAt": _iso(fetched_at),
                        "dataAgeSeconds": max(0, int((now - fetched_at).total_seconds()))
                        if fetched_at <= now else 0,
                        "bookingRequired": booking_required,
                        "pickupMode": pickup_mode,
                        "cancelled": False,
                        "_planned_dt": planned_at,  # internal sorting key, stripped below
                    })
        departures.sort(key=lambda d: (d["_planned_dt"], d["line"].casefold(), d["tripId"]))
        departures = departures[:limit]
        for departure in departures:
            del departure["_planned_dt"]
        return {
            "schemaVersion": SCHEMA_VERSION,
            "regionId": profile.id,
            "stopId": queried_stop.stop_id,
            "stopName": queried_stop.name,
            "evaluatedAt": _iso(now),
            "lastSuccessfulFetchAt": _iso(fetched_at),
            "liveCapability": has_predictions,
            "liveMapVisible": bool(live_map_visible),
            "departures": departures,
        }

    @staticmethod
    def _destination(feed: GtfsFeed, trip, stop_time):
        if trip.headsign:
            return trip.headsign
        if stop_time.stop_headsign:
            return stop_time.stop_headsign
        times = sorted(feed.stop_times_by_trip.get(trip.trip_id, []),
                       key=lambda s: s.sequence)
        if times:
            last_stop = feed.stops.get(times[-1].stop_id)
            if last_stop:
                return last_stop.name
        return ""

    get_departures = departures_response

    def trip_response(self, trip_id, region_id, service_date=None):
        profile = self.get_profile(region_id)
        feed = self._feed_for(profile)
        if trip_id not in feed.trips:
            raise NotFoundError(f"unknown trip: {trip_id}")
        if service_date is None:
            day = _as_aware(self._clock()).astimezone(feed.zone).date()
        else:
            day = _coerce_date(service_date)
        return {
            "schemaVersion": SCHEMA_VERSION,
            "tripId": trip_id,
            "serviceDate": day.isoformat(),
            "stops": feed.trip_stops(trip_id, day),
        }

    get_trip = trip_response

    def set_vehicle_positions(self, region_id, vehicles):
        """Store ephemeral vehicle positions (server-side callers only).

        Nothing is persisted and no movement history is kept: a new call
        replaces the previous snapshot for the region.
        """
        profile = self.get_profile(region_id)
        self._vehicles[profile.id] = list(vehicles or [])

    def vehicles_response(self, region_id, line=""):
        profile = self.get_profile(region_id)
        if not profile.has_capability("VEHICLE_POSITIONS"):
            return {
                "schemaVersion": SCHEMA_VERSION,
                "regionId": profile.id,
                "featureVisibility": "HIDDEN_UNSUPPORTED",
                "vehicles": [],
            }
        vehicles = list(self._vehicles.get(profile.id, []))
        if line:
            wanted = line.strip().casefold()
            vehicles = [v for v in vehicles
                        if str(v.get("line") or v.get("lineId") or "").casefold() == wanted]
        visibility = "VISIBLE" if vehicles else "UNAVAILABLE_TEMPORARILY"
        return {
            "schemaVersion": SCHEMA_VERSION,
            "regionId": profile.id,
            "featureVisibility": visibility,
            "vehicles": vehicles,
        }

    get_vehicles = vehicles_response


# Alias
Service = MitfahrtService

"""Safe GTFS ZIP loader (Python standard library only).

Safety / robustness properties:

* ZIP entries are rejected when their names traverse outside the archive
  (``..`` components, absolute paths, drive letters, backslash separators)
  or when a table appears twice.
* Both the central-directory ``file_size`` *and* the number of bytes
  actually streamed are capped; the header alone is never trusted.
* CSV is parsed as RFC 4180 via :mod:`csv` with UTF-8-BOM tolerance
  (``utf-8-sig``), so quoted multi-line fields survive intact.
* ``calendar.txt`` and ``calendar_dates.txt`` are combined
  (exception_type 1 = added, 2 = removed).
* Times at/after 24:00:00 (overnight trips belonging to the previous
  service date) are supported.
* ``translations.txt``, ``feed_info.txt``, ``attributions.txt`` and
  ``licenses.txt`` are parsed when present; translations are applied to
  stop/route/trip names.
"""
from __future__ import annotations

from collections import Counter, defaultdict
from dataclasses import dataclass, field
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
from datetime import date, datetime, time, timedelta, timezone
import csv
import io
from pathlib import Path, PurePosixPath
import re
import zipfile

MIB = 1024 * 1024
REQUIRED_TABLES = {"agency", "stops", "routes", "trips", "stop_times"}

_DEMAND_KEYWORDS = ("rufbus", "anruf", "anmeldung")
_AST_RE = re.compile(r"(?<![A-Za-zÄÖÜäöüß])AST(?![A-Za-zÄÖÜäöüß])")
_GLEIS_RE = re.compile(r"^Gleis[.\s:\-]*(.+)$", re.IGNORECASE)
_BUS_PLAT_RE = re.compile(r"^(?:Bussteig|Steig|Bstg?\.?|Bst)[.\s:\-]*(.+)$", re.IGNORECASE)
_NAME_PLATFORM_RE = re.compile(r"\b(Gleis|Steig|Bussteig)\s*([0-9]+[A-Za-z]?)\s*$", re.IGNORECASE)
_RAIL_ROUTE_TYPES = {"0", "1", "2", "4", "5", "6", "7", "11", "12"}


class GtfsError(ValueError):
    """Raised when a GTFS archive is unsafe or malformed."""


# --------------------------------------------------------------------------
# Small helpers
# --------------------------------------------------------------------------

def parse_gtfs_time(value):
    """Parse ``HH:MM:SS`` (hours may be >= 24) into seconds since midnight."""
    if value is None:
        return None
    text = str(value).strip()
    if not text:
        return None
    parts = text.split(":")
    if len(parts) != 3:
        raise GtfsError(f"invalid GTFS time: {value!r}")
    try:
        hours, minutes, seconds = (int(p) for p in parts)
    except ValueError:
        raise GtfsError(f"invalid GTFS time: {value!r}") from None
    if hours < 0 or not (0 <= minutes <= 59) or not (0 <= seconds <= 59):
        raise GtfsError(f"invalid GTFS time: {value!r}")
    return hours * 3600 + minutes * 60 + seconds


def _parse_date(value):
    text = str(value).strip()
    if len(text) != 8 or not text.isdigit():
        raise GtfsError(f"invalid GTFS date: {value!r}")
    return date(int(text[0:4]), int(text[4:6]), int(text[6:8]))


def _coerce_date(value):
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    if isinstance(value, str):
        return date.fromisoformat(value)
    raise GtfsError(f"invalid service_date: {value!r}")


def _iso(dt):
    return dt.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def service_datetime(service_date_value, seconds, zone=timezone.utc):
    """Combine a service date with GTFS seconds (>= 24h rolls into next day)."""
    day = _coerce_date(service_date_value)
    # GTFS counts elapsed seconds from local noon minus 12 hours, even on DST days.
    noon = datetime.combine(day, time(12), tzinfo=zone).astimezone(timezone.utc)
    return noon + timedelta(seconds=seconds - 43200)


def _int_or(value, default=0):
    text = str(value).strip() if value is not None else ""
    if not text:
        return default
    try:
        return int(text)
    except ValueError:
        return default


def _float_or_none(value):
    text = str(value).strip() if value is not None else ""
    if not text:
        return None
    try:
        return float(text)
    except ValueError:
        return None


def _clean(value):
    text = str(value).strip() if value is not None else ""
    return text or None


def format_platform_label(raw_platform, route=None, stop=None):
    """Build the ``platformLabel`` for a departure.

    ``"Gleis X"`` is preserved when the source supplies a Gleis,
    ``"Steig X"`` is used for bus platforms, ``"Steig nicht angegeben"``
    when the stop is a multi-platform hub (> 2 platforms) but no platform
    was supplied, otherwise ``None``.
    """
    raw = _clean(raw_platform)
    if raw:
        m = _GLEIS_RE.match(raw)
        if m:
            return f"Gleis {m.group(1).strip()}"
        m = _BUS_PLAT_RE.match(raw)
        if m:
            return f"Steig {m.group(1).strip()}"
        route_type = str(getattr(route, "route_type", "") or "")
        if route_type in _RAIL_ROUTE_TYPES:
            return f"Gleis {raw}"
        return f"Steig {raw}"
    if stop is not None and getattr(stop, "is_multi_platform_hub", False):
        return "Steig nicht angegeben"
    return None


def _structured_platform(stop_row_name, platform_code):
    """Fallback platform extraction from a stop name / bare platform text."""
    if _clean(platform_code):
        return _clean(platform_code)
    if stop_row_name:
        m = _NAME_PLATFORM_RE.search(stop_row_name)
        if m:
            return f"{m.group(1).capitalize()} {m.group(2)}"
    return None


def is_demand_responsive_route(route, trip=None):
    """True for Rufbus/AST/demand-responsive routes."""
    if route is None:
        return False
    route_type = str(route.route_type or "").strip()
    if route_type == "715":
        return True
    try:
        numeric = int(route_type)
    except ValueError:
        numeric = None
    if numeric is not None and 1500 <= numeric <= 1599:
        return True
    haystacks = [route.short_name or "", route.long_name or ""]
    if trip is not None:
        haystacks.append(trip.headsign or "")
    for text in haystacks:
        lowered = text.lower()
        if any(k in lowered for k in _DEMAND_KEYWORDS) or _AST_RE.search(text):
            return True
    return False


def booking_info(route, trip, stop_time):
    """Return ``(bookingRequired, pickupMode)`` for a stop time."""
    pickup = stop_time.pickup_type
    if pickup == 2:
        return True, "PHONE_BOOKING"
    if pickup == 3:
        return True, "COORDINATE_WITH_DRIVER"
    if is_demand_responsive_route(route, trip):
        return True, "DEMAND_RESPONSIVE"
    return False, "REGULAR"


# --------------------------------------------------------------------------
# Data model
# --------------------------------------------------------------------------

@dataclass
class Stop:
    stop_id: str
    name: str
    latitude: float | None = None
    longitude: float | None = None
    platform_code: str | None = None
    parent_station: str | None = None
    stop_code: str | None = None
    platform_count: int = 1
    is_multi_platform_hub: bool = False

    def to_dict(self):
        return {
            "stopId": self.stop_id,
            "name": self.name,
            "latitude": self.latitude,
            "longitude": self.longitude,
            "platformCode": self.platform_code,
            "parentStation": self.parent_station,
            "platformCount": self.platform_count,
            "isMultiPlatformHub": self.is_multi_platform_hub,
        }


@dataclass
class Route:
    route_id: str
    agency_id: str = ""
    short_name: str = ""
    long_name: str = ""
    route_type: str = ""

    @property
    def line(self):
        return self.short_name or self.long_name or self.route_id


@dataclass
class Trip:
    trip_id: str
    route_id: str
    service_id: str
    headsign: str = ""
    direction_id: str = ""


@dataclass
class StopTime:
    trip_id: str
    stop_id: str
    sequence: int
    arrival_seconds: int | None = None
    departure_seconds: int | None = None
    pickup_type: int = 0
    drop_off_type: int = 0
    platform_code: str | None = None
    stop_headsign: str = ""


@dataclass
class Calendar:
    service_id: str
    start_date: date
    end_date: date
    weekdays: tuple  # Mon..Sun booleans


@dataclass
class GtfsFeed:
    stops: dict = field(default_factory=dict)
    routes: dict = field(default_factory=dict)
    trips: dict = field(default_factory=dict)
    stop_times_by_trip: dict = field(default_factory=lambda: defaultdict(list))
    stop_times_by_stop: dict = field(default_factory=lambda: defaultdict(list))
    calendar: dict = field(default_factory=dict)
    calendar_dates: dict = field(default_factory=dict)  # service_id -> {date: exception}
    agency: list = field(default_factory=list)
    zone: object = timezone.utc
    feed_info: list = field(default_factory=list)
    attributions: list = field(default_factory=list)
    licenses: list = field(default_factory=list)
    translations: list = field(default_factory=list)

    # -- calendar --------------------------------------------------------

    def is_service_active(self, service_id, on_date) -> bool:
        day = _coerce_date(on_date)
        exceptions = self.calendar_dates.get(service_id, {})
        if day in exceptions:
            return exceptions[day] == 1
        cal = self.calendar.get(service_id)
        if cal is None:
            return False
        if not (cal.start_date <= day <= cal.end_date):
            return False
        return bool(cal.weekdays[day.weekday()])

    # Compatibility alias
    service_active = is_service_active

    # -- stops -----------------------------------------------------------

    def platform_count_for(self, stop) -> int:
        return stop.platform_count

    def child_stops(self, stop_id):
        return [s for s in self.stops.values() if s.parent_station == stop_id]

    def descendant_stop_ids(self, stop_id):
        result = {stop_id}
        frontier = [stop_id]
        while frontier:
            current = frontier.pop()
            for child in self.child_stops(current):
                if child.stop_id not in result:
                    result.add(child.stop_id)
                    frontier.append(child.stop_id)
        return result

    def search_stops(self, query="", limit=20):
        needle = (query or "").strip().casefold()
        results = []
        for stop in self.stops.values():
            if not needle or needle in stop.name.casefold() or needle in stop.stop_id.casefold() \
                    or (stop.platform_code and needle in stop.platform_code.casefold()):
                results.append(stop)
        results.sort(key=lambda s: (s.name.casefold(), s.stop_id))
        return results[:max(0, int(limit))]

    # -- trips -----------------------------------------------------------

    def max_sequence(self, trip_id) -> int:
        times = self.stop_times_by_trip.get(trip_id, [])
        return max((st.sequence for st in times), default=0)

    def trip_stops(self, trip_id, service_date):
        """Full stop sequence of a trip (no pickup/terminal filtering applied).

        Returns a list of JSON-ready dicts with times resolved against the
        given service date (overnight >= 24:00:00 rolls to the next day).
        """
        if trip_id not in self.trips:
            raise KeyError(f"unknown trip: {trip_id}")
        day = _coerce_date(service_date)
        trip = self.trips[trip_id]
        route = self.routes.get(trip.route_id)
        out = []
        for st in sorted(self.stop_times_by_trip.get(trip_id, []), key=lambda s: s.sequence):
            stop = self.stops.get(st.stop_id)
            platform = st.platform_code or (stop.platform_code if stop else None)
            out.append({
                "stopId": st.stop_id,
                "stopName": stop.name if stop else st.stop_id,
                "sequence": st.sequence,
                "arrivalAt": _iso(service_datetime(day, st.arrival_seconds, self.zone))
                if st.arrival_seconds is not None else None,
                "departureAt": _iso(service_datetime(day, st.departure_seconds, self.zone))
                if st.departure_seconds is not None else None,
                "platform": platform,
                "pickupType": st.pickup_type,
                "dropOffType": st.drop_off_type,
            })
        return out

    get_trip_stops = trip_stops


# --------------------------------------------------------------------------
# Loading
# --------------------------------------------------------------------------

class _CountingStream(io.RawIOBase):
    def __init__(self, stream, limit_error):
        self._stream = stream
        self._limit_error = limit_error
        self.bytes_read = 0

    def readable(self):
        return True

    def _account(self, count):
        self.bytes_read += count
        if count and self._limit_error(self.bytes_read):
            raise GtfsError("GTFS table exceeds the unpacked byte limit")

    def readinto(self, buffer):
        data = self._stream.read(len(buffer))
        if not data:
            return 0
        buffer[:len(data)] = data
        self._account(len(data))
        return len(data)

    def read(self, size=-1):
        data = self._stream.read(size)
        self._account(len(data))
        return data


def _safe_entry_name(name):
    """Reject ZIP entries that would escape the target directory."""
    normalized = name.replace("\\", "/")
    if not normalized or normalized.startswith("/") or re.match(r"^[A-Za-z]:/", normalized):
        raise GtfsError(f"unsafe ZIP entry name: {name!r}")
    parts = PurePosixPath(normalized).parts
    if any(part == ".." for part in parts):
        raise GtfsError(f"ZIP entry traverses outside the archive: {name!r}")
    return normalized


class GtfsLoader:
    """Loads a GTFS ZIP from a path (or file-like object) into a GtfsFeed."""

    def __init__(self, source, *, max_total_bytes=512 * MIB, max_file_bytes=256 * MIB,
                 max_rows_per_table=2_000_000, language=None):
        self.source = source
        self.max_total_bytes = int(max_total_bytes)
        self.max_file_bytes = int(max_file_bytes)
        self.max_rows_per_table = int(max_rows_per_table)
        self.language = language

    # -- table reading ----------------------------------------------------

    def _read_table(self, archive, info, table, total_state):
        def over_file(n):
            return n > self.max_file_bytes

        def over_total(n):
            return (total_state[0] + n) > self.max_total_bytes

        # Declared size is checked, but never trusted on its own: the
        # counting stream enforces the same caps on bytes really read.
        if info.file_size > self.max_file_bytes:
            raise GtfsError(f"{table}.txt exceeds the per-file byte limit")
        rows = []
        with archive.open(info) as raw:
            counting = _CountingStream(raw, lambda n: over_file(n) or over_total(n))
            text = io.TextIOWrapper(counting, encoding="utf-8-sig", newline="")
            reader = csv.DictReader(text)
            if not reader.fieldnames:
                raise GtfsError(f"{table}.txt: missing header")
            fieldnames = [f.strip() for f in reader.fieldnames]
            if len(set(fieldnames)) != len(fieldnames) or any(not f for f in fieldnames):
                raise GtfsError(f"{table}.txt: invalid or duplicate columns")
            for row in reader:
                if len(rows) >= self.max_rows_per_table:
                    raise GtfsError(f"{table}.txt exceeds the row limit")
                if None in row or None in row.values():
                    raise GtfsError(f"{table}.txt: malformed row {reader.line_num}")
                # DictReader yields None keys for surplus fields (checked
                # above) and fills missing trailing fields with None.
                cleaned = {k.strip(): (v if v is not None else "") for k, v in row.items()}
                if not any(value.strip() for value in cleaned.values()):
                    continue  # skip blank lines
                rows.append(cleaned)
            total_state[0] += counting.bytes_read
        return rows

    # -- main entry ---------------------------------------------------------

    def load(self) -> GtfsFeed:
        feed = GtfsFeed()
        with zipfile.ZipFile(self.source) as archive:
            infos = {}
            declared_total = 0
            for info in archive.infolist():
                if info.is_dir():
                    continue
                name = _safe_entry_name(info.filename)
                if "/" in name.rstrip("/"):
                    # GTFS tables live at the top level; nested entries are
                    # rejected rather than silently projected.
                    raise GtfsError(f"nested ZIP entry is not supported: {info.filename!r}")
                if not name.endswith(".txt"):
                    continue
                table = name[:-4]
                if not table:
                    continue
                if table in infos:
                    raise GtfsError(f"duplicate GTFS table: {name}")
                if info.file_size > self.max_file_bytes:
                    raise GtfsError(f"{table}.txt exceeds the per-file byte limit")
                declared_total += info.file_size
                if declared_total > self.max_total_bytes:
                    raise GtfsError("GTFS archive exceeds the total unpacked byte limit")
                infos[table] = info

            missing = REQUIRED_TABLES - infos.keys()
            if missing:
                raise GtfsError(f"GTFS archive is missing tables: {', '.join(sorted(missing))}")
            if "calendar" not in infos and "calendar_dates" not in infos:
                raise GtfsError("GTFS archive needs calendar.txt or calendar_dates.txt")

            total_state = [0]
            tables = {}
            for table, info in infos.items():
                tables[table] = self._read_table(archive, info, table, total_state)

        self._build(feed, tables)
        return feed

    # -- building -----------------------------------------------------------

    def _build(self, feed: GtfsFeed, tables):
        # translations first (raw list is kept; application happens below)
        feed.translations = tables.get("translations", [])
        feed.feed_info = tables.get("feed_info", [])
        feed.attributions = tables.get("attributions", [])
        feed.licenses = tables.get("licenses", [])
        feed.agency = tables.get("agency", [])
        zones = {row["agency_timezone"].strip() for row in feed.agency if row.get("agency_timezone")}
        if len(zones) > 1:
            raise GtfsError("Inconsistent agency time zones")
        if zones:
            try:
                feed.zone = ZoneInfo(zones.pop())
            except (ValueError, ZoneInfoNotFoundError) as exc:
                raise GtfsError("Unknown agency time zone or missing tzdata") from exc

        for row in tables.get("calendar", []):
            service_id = row.get("service_id", "").strip()
            if not service_id:
                continue
            weekdays = tuple(_int_or(row.get(day), 0) == 1 for day in
                             ("monday", "tuesday", "wednesday", "thursday",
                              "friday", "saturday", "sunday"))
            feed.calendar[service_id] = Calendar(
                service_id=service_id,
                start_date=_parse_date(row.get("start_date", "")),
                end_date=_parse_date(row.get("end_date", "")),
                weekdays=weekdays,
            )
        for row in tables.get("calendar_dates", []):
            service_id = row.get("service_id", "").strip()
            if not service_id:
                continue
            feed.calendar_dates.setdefault(service_id, {})[_parse_date(row.get("date", ""))] = \
                _int_or(row.get("exception_type"), 0)

        # Stops (platform counts are filled in after all stops are known)
        raw_stops = {}
        for row in tables["stops"]:
            stop_id = row.get("stop_id", "").strip()
            if not stop_id:
                raise GtfsError("stops.txt: row without stop_id")
            if stop_id in raw_stops:
                raise GtfsError(f"stops.txt: duplicate stop_id {stop_id}")
            raw_stops[stop_id] = row
            feed.stops[stop_id] = Stop(
                stop_id=stop_id,
                name=(row.get("stop_name") or stop_id).strip(),
                latitude=_float_or_none(row.get("stop_lat")),
                longitude=_float_or_none(row.get("stop_lon")),
                platform_code=_structured_platform(row.get("stop_name"), row.get("platform_code")),
                parent_station=_clean(row.get("parent_station")),
                stop_code=_clean(row.get("stop_code")),
            )

        children_counter = Counter(
            s.parent_station for s in feed.stops.values() if s.parent_station)
        for stop in feed.stops.values():
            direct_children = children_counter.get(stop.stop_id, 0)
            if direct_children:
                stop.platform_count = direct_children
            elif stop.parent_station and stop.parent_station in feed.stops:
                stop.platform_count = children_counter.get(stop.parent_station, 1)
            else:
                stop.platform_count = 1
            stop.is_multi_platform_hub = stop.platform_count > 2

        for row in tables["routes"]:
            route_id = row.get("route_id", "").strip()
            if not route_id:
                continue
            feed.routes[route_id] = Route(
                route_id=route_id,
                agency_id=(row.get("agency_id") or "").strip(),
                short_name=(row.get("route_short_name") or "").strip(),
                long_name=(row.get("route_long_name") or "").strip(),
                route_type=(row.get("route_type") or "").strip(),
            )

        for row in tables["trips"]:
            trip_id = row.get("trip_id", "").strip()
            if not trip_id:
                continue
            feed.trips[trip_id] = Trip(
                trip_id=trip_id,
                route_id=(row.get("route_id") or "").strip(),
                service_id=(row.get("service_id") or "").strip(),
                headsign=(row.get("trip_headsign") or "").strip(),
                direction_id=(row.get("direction_id") or "").strip(),
            )

        for row in tables["stop_times"]:
            trip_id = (row.get("trip_id") or "").strip()
            stop_id = (row.get("stop_id") or "").strip()
            if not trip_id or not stop_id:
                continue
            st = StopTime(
                trip_id=trip_id,
                stop_id=stop_id,
                sequence=_int_or(row.get("stop_sequence"), 0),
                arrival_seconds=parse_gtfs_time(row.get("arrival_time")),
                departure_seconds=parse_gtfs_time(row.get("departure_time")),
                pickup_type=_int_or(row.get("pickup_type"), 0),
                drop_off_type=_int_or(row.get("drop_off_type"), 0),
                platform_code=_clean(row.get("platform_code")),
                stop_headsign=(row.get("stop_headsign") or "").strip(),
            )
            feed.stop_times_by_trip[trip_id].append(st)
            feed.stop_times_by_stop[stop_id].append(st)

        self._apply_translations(feed)

    def _apply_translations(self, feed: GtfsFeed):
        if not feed.translations:
            return
        # Group by (table, field, resource_id); choose the requested
        # language, else German, else the first entry seen.
        candidates = defaultdict(list)
        for row in feed.translations:
            table = (row.get("table_name") or "").strip()
            field_name = (row.get("field_name") or "").strip()
            resource_id = (row.get("resource_id") or "").strip()
            value = row.get("resource_value") or row.get("translation_value") or ""
            language = (row.get("language") or row.get("lang") or "").strip()
            if table and field_name and resource_id:
                candidates[(table, field_name, resource_id)].append((language, value))

        def chosen(entries):
            for wanted in (self.language, "de"):
                if wanted:
                    for language, value in entries:
                        if language.casefold() == wanted.casefold():
                            return value
            return entries[0][1]

        for (table, field_name, resource_id), entries in candidates.items():
            value = chosen(entries)
            if table == "stops":
                stop = feed.stops.get(resource_id)
                if stop is None:
                    continue
                if field_name == "stop_name":
                    stop.name = value
                elif field_name == "platform_code":
                    stop.platform_code = _clean(value)
                elif field_name == "stop_code":
                    stop.stop_code = _clean(value)
            elif table == "routes":
                route = feed.routes.get(resource_id)
                if route is None:
                    continue
                if field_name == "route_short_name":
                    route.short_name = value
                elif field_name == "route_long_name":
                    route.long_name = value
            elif table == "trips":
                trip = feed.trips.get(resource_id)
                if trip is not None and field_name == "trip_headsign":
                    trip.headsign = value


def load_gtfs(source, **kwargs) -> GtfsFeed:
    return GtfsLoader(source, **kwargs).load()


# Convenience names some callers may expect
load_feed = load_gtfs
GtfsFeedLoader = GtfsLoader

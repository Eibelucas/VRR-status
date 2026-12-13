"""Pure data models and business rules for the Mitfahrt integration.

This module deliberately has **no Home Assistant dependency** so that the
contract parsing, staleness handling, disruption evaluation and the vehicle
capability gate can be unit-tested with the Python standard library only.

All data comes from the self-hosted Mitfahrt server contract v1.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from datetime import datetime, timezone
from typing import Any, Iterable, Mapping

from .const import (
    CAPABILITY_VEHICLE_POSITIONS,
    DEFAULT_DEPARTURE_LIMIT,
    DEFAULT_SCAN_INTERVAL,
    DEFAULT_STOP_SEARCH_LIMIT,
    DELAY_ALERT_THRESHOLD_MINUTES,
    FEATURE_VISIBILITY_VISIBLE,
    MAX_SCAN_INTERVAL,
    MIN_SCAN_INTERVAL,
    STALE_THRESHOLD_SECONDS,
    STATUS_CANCELLED,
    STATUS_LIVE,
    STATUS_SCHEDULE,
    STATUS_STALE,
    STATUS_UNAVAILABLE,
    TIME_STATE_CANCELLED,
    TIME_STATE_LABELS,
    TIME_STATE_LIVE,
    TIME_STATE_SCHEDULE,
    TIME_STATE_STALE,
    TIME_STATE_UNAVAILABLE,
)


class ContractError(ValueError):
    """Raised when the local server answers with an unexpected payload."""


# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------
def _now() -> datetime:
    return datetime.now(timezone.utc)


def _ensure_aware(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=timezone.utc)
    return value


def parse_datetime(value: Any) -> datetime | None:
    """Parse an ISO-8601 timestamp from the server into an aware datetime."""

    if value is None or value == "":
        return None
    if isinstance(value, datetime):
        return _ensure_aware(value)
    text = str(value).strip()
    if not text:
        return None
    if text.endswith("Z"):
        text = f"{text[:-1]}+00:00"
    try:
        return _ensure_aware(datetime.fromisoformat(text))
    except ValueError:
        return None


def format_clock(value: datetime | None) -> str:
    """Return a local ``HH:MM`` label, or a dash when unknown."""

    if value is None:
        return "–"
    return _ensure_aware(value).astimezone().strftime("%H:%M")


def format_timestamp(value: datetime | None) -> str | None:
    if value is None:
        return None
    return _ensure_aware(value).isoformat()


def _as_bool(value: Any) -> bool:
    if isinstance(value, bool):
        return value
    if isinstance(value, (int, float)):
        return value != 0
    if isinstance(value, str):
        return value.strip().lower() in {"1", "true", "yes", "ja", "on"}
    return False


def _as_int(value: Any) -> int | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _as_float(value: Any) -> float | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _as_text(value: Any) -> str:
    if value is None:
        return ""
    return str(value).strip()


def normalize_time_state(value: Any) -> str:
    """Map server states (and tolerant aliases) to the five known states."""

    text = _as_text(value).upper().replace("-", "_").replace(" ", "_")
    aliases = {
        "LIVE": TIME_STATE_LIVE,
        "REALTIME": TIME_STATE_LIVE,
        "REAL_TIME": TIME_STATE_LIVE,
        "SCHEDULE": TIME_STATE_SCHEDULE,
        "SCHEDULE_ONLY": TIME_STATE_SCHEDULE,
        "PLANNED": TIME_STATE_SCHEDULE,
        "STATIC": TIME_STATE_SCHEDULE,
        # A prediction-capable source without a live value for this trip is
        # still a valid scheduled departure, never a cancellation.
        "NO_LIVE_TIME": TIME_STATE_SCHEDULE,
        "NO_LIVE_DATA": TIME_STATE_SCHEDULE,
        "STALE": TIME_STATE_STALE,
        "STALE_FALLBACK_TO_SCHEDULE": TIME_STATE_STALE,
        "FALLBACK": TIME_STATE_STALE,
        "CANCELLED": TIME_STATE_CANCELLED,
        "CANCELED": TIME_STATE_CANCELLED,
        "CANCELLATION": TIME_STATE_CANCELLED,
        "NOT_AVAILABLE": TIME_STATE_UNAVAILABLE,
        "UNAVAILABLE": TIME_STATE_UNAVAILABLE,
        "UNKNOWN": TIME_STATE_UNAVAILABLE,
        "NONE": TIME_STATE_UNAVAILABLE,
    }
    return aliases.get(text, TIME_STATE_UNAVAILABLE)


def split_filter(value: Any) -> list[str]:
    """Split a comma/semicolon separated line or direction filter."""

    if value is None:
        return []
    if isinstance(value, (list, tuple, set)):
        items: Iterable[Any] = value
    else:
        text = str(value)
        items = text.replace(";", ",").split(",")
    result: list[str] = []
    for item in items:
        text = _as_text(item)
        if text and text not in result:
            result.append(text)
    return result


def validate_scan_interval(value: Any) -> int:
    """Validate the polling interval in seconds (15 ... 3600)."""

    if value is None or value == "":
        return DEFAULT_SCAN_INTERVAL
    try:
        interval = int(value)
    except (TypeError, ValueError) as err:
        raise ValueError("Das Abfrageintervall muss eine ganze Zahl sein.") from err
    if interval < MIN_SCAN_INTERVAL or interval > MAX_SCAN_INTERVAL:
        raise ValueError(
            f"Das Abfrageintervall muss zwischen {MIN_SCAN_INTERVAL} und "
            f"{MAX_SCAN_INTERVAL} Sekunden liegen."
        )
    return interval


def validate_departure_limit(value: Any) -> int:
    limit = _as_int(value)
    if limit is None or limit <= 0:
        return DEFAULT_DEPARTURE_LIMIT
    return min(limit, 50)


def validate_stop_limit(value: Any) -> int:
    limit = _as_int(value)
    if limit is None or limit <= 0:
        return DEFAULT_STOP_SEARCH_LIMIT
    return min(limit, 25)


# ---------------------------------------------------------------------------
# Health / profiles / stops
# ---------------------------------------------------------------------------
def parse_health(payload: Mapping[str, Any]) -> dict[str, Any]:
    """Validate the contract version and status of ``/api/v1/health``."""

    if not isinstance(payload, Mapping):
        raise ContractError("Der Mitfahrt-Server hat keine gültige Statusantwort geliefert.")
    status = _as_text(payload.get("status")).lower()
    schema_version = _as_int(payload.get("schemaVersion"))
    if status != "ok":
        raise ContractError("Der Mitfahrt-Server meldet keinen betriebsbereiten Status.")
    if schema_version != 1:
        raise ContractError(
            "Der Mitfahrt-Server verwendet eine unbekannte Vertragsversion "
            f"({payload.get('schemaVersion')!r}); unterstützt wird Version 1."
        )
    return dict(payload)


@dataclass(frozen=True)
class Profile:
    """A source profile advertised by the local server."""

    id: str
    display_name: str
    city_label: str
    capabilities: tuple[str, ...]
    license: str
    attribution: str
    live_map_allowed: bool

    @property
    def supports_vehicle_positions(self) -> bool:
        return CAPABILITY_VEHICLE_POSITIONS in self.capabilities

    @property
    def vehicle_positions_allowed(self) -> bool:
        """Vehicles may be shown only with capability **and** legal permission."""

        return self.supports_vehicle_positions and self.live_map_allowed

    @classmethod
    def from_api(cls, item: Mapping[str, Any]) -> "Profile":
        if not isinstance(item, Mapping):
            raise ContractError("Ungültiges Quellenprofil in der Serverantwort.")
        capabilities_raw = item.get("capabilities") or []
        if isinstance(capabilities_raw, str):
            capabilities_raw = split_filter(capabilities_raw)
        capabilities = tuple(
            _as_text(capability).upper()
            for capability in capabilities_raw
            if _as_text(capability)
        )
        profile_id = _as_text(item.get("id"))
        if not profile_id:
            raise ContractError("Quellenprofil ohne ID in der Serverantwort.")
        return cls(
            id=profile_id,
            display_name=_as_text(item.get("displayName")) or profile_id,
            city_label=_as_text(item.get("cityLabel")),
            capabilities=capabilities,
            license=_as_text(item.get("license")),
            attribution=_as_text(item.get("attribution")),
            live_map_allowed=_as_bool(item.get("liveMapAllowed")),
        )


def parse_profiles(payload: Mapping[str, Any]) -> list[Profile]:
    if not isinstance(payload, Mapping):
        raise ContractError("Ungültige Profilantwort des Mitfahrt-Servers.")
    raw = payload.get("profiles")
    if not isinstance(raw, (list, tuple)):
        raise ContractError("Die Profilantwort enthält keine Profilliste.")
    return [Profile.from_api(item) for item in raw]


@dataclass(frozen=True)
class Stop:
    """A stop from ``/api/v1/stops`` (no location history is stored)."""

    stop_id: str
    name: str
    latitude: float | None
    longitude: float | None
    platform_code: str
    parent_station: str
    platform_count: int | None
    is_multi_platform_hub: bool

    @classmethod
    def from_api(cls, item: Mapping[str, Any]) -> "Stop":
        if not isinstance(item, Mapping):
            raise ContractError("Ungültiger Halt in der Serverantwort.")
        stop_id = _as_text(item.get("stopId"))
        name = _as_text(item.get("name"))
        if not stop_id or not name:
            raise ContractError("Halt ohne ID oder Namen in der Serverantwort.")
        return cls(
            stop_id=stop_id,
            name=name,
            latitude=_as_float(item.get("latitude")),
            longitude=_as_float(item.get("longitude")),
            platform_code=_as_text(item.get("platformCode")),
            parent_station=_as_text(item.get("parentStation")),
            platform_count=_as_int(item.get("platformCount")),
            is_multi_platform_hub=_as_bool(item.get("isMultiPlatformHub")),
        )


def parse_stops(payload: Mapping[str, Any]) -> list[Stop]:
    if not isinstance(payload, Mapping):
        raise ContractError("Ungültige Haltestellenantwort des Mitfahrt-Servers.")
    raw = payload.get("stops")
    if not isinstance(raw, (list, tuple)):
        raise ContractError("Die Haltestellenantwort enthält keine Halteliste.")
    return [Stop.from_api(item) for item in raw]


# ---------------------------------------------------------------------------
# Departures
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class Departure:
    """One normalized departure from the local Mitfahrt server."""

    trip_id: str
    line_id: str
    line: str
    destination: str
    stop_id: str
    stop_name: str
    platform: str | None
    platform_label: str | None
    planned_at: datetime | None
    live_at: datetime | None
    delay_seconds: int | None
    time_state: str
    source_id: str
    source_name: str
    observed_at: datetime | None
    fetched_at: datetime | None
    data_age_seconds: int | None
    booking_required: bool
    pickup_mode: str | None
    cancelled: bool
    # dataAgeSeconds is measured when the response arrives, not at the source's earlier fetch.
    age_reference: datetime | None = field(default=None, repr=False, compare=False)

    # -- derived values -----------------------------------------------------
    @property
    def delay_minutes(self) -> int | None:
        """Delay in minutes, only when backed by live data.

        Returns ``None`` for schedule-only, stale, cancelled or unavailable
        departures. A missing live value never becomes ``0``.
        """

        return self.delay_at_threshold(STALE_THRESHOLD_SECONDS)

    def delay_at_threshold(self, threshold_seconds: int) -> int | None:
        if self.cancelled or self.time_state != TIME_STATE_LIVE or self.is_stale(threshold_seconds):
            return None
        if self.delay_seconds is not None:
            return int(round(self.delay_seconds / 60.0))
        if self.live_at is not None and self.planned_at is not None:
            return int(round((self.live_at - self.planned_at).total_seconds() / 60.0))
        return None

    @property
    def effective_at(self) -> datetime | None:
        if self.time_state == TIME_STATE_LIVE and self.live_at is not None and not self.is_stale():
            return self.live_at
        return self.planned_at

    @property
    def platform_display(self) -> str:
        return self.platform_label or self.platform or "–"

    def is_stale(self, threshold_seconds: int = STALE_THRESHOLD_SECONDS) -> bool:
        """A timetable has no live observation that can expire."""
        return self.time_state == TIME_STATE_STALE or (
            self.time_state in (TIME_STATE_LIVE, TIME_STATE_CANCELLED)
            and (self.data_age_seconds is None or self.data_age_seconds > threshold_seconds)
        )

    def as_of(
        self, now: datetime, *, snapshot_stale: bool = False,
        threshold_seconds: int = STALE_THRESHOLD_SECONDS,
    ) -> "Departure":
        """Build a view without promoting old live data when the board is polled again."""
        age = self.data_age_seconds
        reference = _ensure_aware(now)
        if self.time_state in (TIME_STATE_LIVE, TIME_STATE_CANCELLED):
            measured = self.age_reference or self.fetched_at
            if age is not None and measured is not None:
                age += max(0, int((reference - _ensure_aware(measured)).total_seconds()))
            if self.observed_at is not None:
                age = max(age or 0, int((reference - self.observed_at).total_seconds()))
        if snapshot_stale or self.time_state == TIME_STATE_STALE or (
            self.time_state in (TIME_STATE_LIVE, TIME_STATE_CANCELLED)
            and (age is None or age > threshold_seconds)
        ):
            return replace(
                self, time_state=TIME_STATE_STALE, live_at=None, delay_seconds=None,
                cancelled=False, data_age_seconds=age,
            )
        return self if age == self.data_age_seconds else replace(
            self, data_age_seconds=age, age_reference=reference,
        )

    def is_cancelled_verified(
        self, threshold_seconds: int = STALE_THRESHOLD_SECONDS
    ) -> bool:
        """Cancellation is verified only by explicit, fresh server data."""

        return (
            self.cancelled
            and self.time_state == TIME_STATE_CANCELLED
            and not self.is_stale(threshold_seconds)
        )

    def status_label(self, threshold_seconds: int = STALE_THRESHOLD_SECONDS) -> str:
        if self.is_cancelled_verified(threshold_seconds):
            return STATUS_CANCELLED
        if self.is_stale(threshold_seconds):
            return STATUS_STALE
        return TIME_STATE_LABELS.get(self.time_state, STATUS_UNAVAILABLE)

    def display_time(self, threshold_seconds: int = STALE_THRESHOLD_SECONDS) -> str:
        if self.is_cancelled_verified(threshold_seconds):
            return STATUS_CANCELLED
        if self.time_state == TIME_STATE_LIVE and not self.is_stale(threshold_seconds):
            return format_clock(self.live_at or self.planned_at)
        return format_clock(self.planned_at)

    def to_attributes(
        self,
        threshold_seconds: int = STALE_THRESHOLD_SECONDS,
        *,
        snapshot_stale: bool = False,
    ) -> dict[str, Any]:
        """Build the attribute row used by dashboards and blueprints.

        ``snapshot_stale`` lets the caller propagate a stale *poll* (for
        example an old ``lastSuccessfulFetchAt``) so a cancellation can never
        leak into the table merely because an individual row still carries a
        small ``dataAgeSeconds``.
        """

        stale = snapshot_stale or self.is_stale(threshold_seconds)
        cancelled = (
            self.cancelled
            and self.time_state == TIME_STATE_CANCELLED
            and not stale
        )
        if cancelled:
            status_label = STATUS_CANCELLED
        elif stale:
            status_label = STATUS_STALE
        else:
            status_label = TIME_STATE_LABELS.get(self.time_state, STATUS_UNAVAILABLE)
        return {
            "trip_id": self.trip_id,
            "line_id": self.line_id,
            "line": self.line,
            "destination": self.destination,
            "platform": self.platform,
            "platform_label": self.platform_label,
            "platform_display": self.platform_display,
            "planned_at": format_timestamp(self.planned_at),
            "live_at": format_timestamp(self.live_at) if not stale and self.time_state == TIME_STATE_LIVE else None,
            "planned_time": format_clock(self.planned_at),
            "live_time": format_clock(self.live_at) if not stale and self.time_state == TIME_STATE_LIVE else None,
            "time_state": TIME_STATE_STALE if stale else self.time_state,
            "status_label": status_label,
            "delay_minutes": None if stale else self.delay_at_threshold(threshold_seconds),
            "cancelled": cancelled,
            "booking_required": self.booking_required,
            "pickup_mode": self.pickup_mode,
            "source_name": self.source_name,
            "data_age_seconds": self.data_age_seconds,
            "is_stale": stale,
        }

    @classmethod
    def from_api(
        cls,
        item: Mapping[str, Any],
        fetched_at: datetime | None = None,
    ) -> "Departure":
        if not isinstance(item, Mapping):
            raise ContractError("Ungültiger Abfahrtsdatensatz in der Serverantwort.")

        planned_at = parse_datetime(item.get("plannedAt"))
        live_at = parse_datetime(item.get("liveAt"))
        observed_at = parse_datetime(item.get("observedAt"))
        item_fetched_at = parse_datetime(item.get("fetchedAt")) or fetched_at

        reference = _ensure_aware(fetched_at or item_fetched_at or _now())
        data_age = _as_int(item.get("dataAgeSeconds"))
        if data_age is not None and data_age < 0:
            data_age = None
        if observed_at is not None:
            data_age = max(data_age or 0, int((reference - observed_at).total_seconds()))

        time_state = normalize_time_state(item.get("timeState"))
        cancelled = _as_bool(item.get("cancelled"))
        if time_state == TIME_STATE_CANCELLED and not cancelled:
            time_state = TIME_STATE_UNAVAILABLE
        line = _as_text(item.get("line")) or _as_text(item.get("lineId"))
        line_id = _as_text(item.get("lineId")) or line
        trip_id = _as_text(item.get("tripId"))
        if not trip_id:
            # Stable fallback: line + planned time + destination. Never random,
            # otherwise deduplication would break on every poll.
            trip_id = f"{line_id}|{_as_text(item.get('plannedAt'))}|{_as_text(item.get('destination'))}"

        return cls(
            trip_id=trip_id,
            line_id=line_id,
            line=line,
            destination=_as_text(item.get("destination")),
            stop_id=_as_text(item.get("stopId")),
            stop_name=_as_text(item.get("stopName")),
            platform=_as_text(item.get("platform")) or None,
            platform_label=_as_text(item.get("platformLabel")) or None,
            planned_at=planned_at,
            live_at=live_at,
            delay_seconds=_as_int(item.get("delaySeconds")),
            time_state=time_state,
            source_id=_as_text(item.get("sourceId")),
            source_name=_as_text(item.get("sourceDisplayName")),
            observed_at=observed_at,
            fetched_at=item_fetched_at,
            data_age_seconds=data_age,
            age_reference=reference,
            booking_required=_as_bool(item.get("bookingRequired")),
            pickup_mode=_as_text(item.get("pickupMode")) or None,
            cancelled=cancelled,
        )


@dataclass(frozen=True)
class DeparturesSnapshot:
    """Normalized result of one ``/api/v1/departures`` poll."""

    region_id: str
    stop_id: str
    stop_name: str
    departures: tuple[Departure, ...] = field(default_factory=tuple)
    evaluated_at: datetime | None = None
    last_successful_fetch_at: datetime | None = None
    live_capability: bool = False
    live_map_visible: bool = False
    fetch_ok: bool = True
    fetched_at: datetime | None = None
    error: str | None = None

    # -- construction -------------------------------------------------------
    @classmethod
    def empty(
        cls,
        region_id: str,
        stop_id: str,
        stop_name: str,
        *,
        error: str | None = None,
        now: datetime | None = None,
    ) -> "DeparturesSnapshot":
        return cls(
            region_id=region_id,
            stop_id=stop_id,
            stop_name=stop_name,
            departures=(),
            last_successful_fetch_at=None,
            fetch_ok=False,
            fetched_at=now or _now(),
            error=error,
        )

    @classmethod
    def from_api(
        cls,
        payload: Mapping[str, Any],
        *,
        fetched_at: datetime | None = None,
    ) -> "DeparturesSnapshot":
        if not isinstance(payload, Mapping):
            raise ContractError("Ungültige Abfahrtsantwort des Mitfahrt-Servers.")
        raw_departures = payload.get("departures")
        if raw_departures is None:
            raw_departures = []
        if not isinstance(raw_departures, (list, tuple)):
            raise ContractError("Die Abfahrtsantwort enthält keine Abfahrtsliste.")

        fetched_at = fetched_at or _now()
        departures = tuple(
            Departure.from_api(item, fetched_at=fetched_at) for item in raw_departures
        )
        return cls(
            region_id=_as_text(payload.get("regionId")),
            stop_id=_as_text(payload.get("stopId")),
            stop_name=_as_text(payload.get("stopName")),
            departures=departures,
            evaluated_at=parse_datetime(payload.get("evaluatedAt")),
            last_successful_fetch_at=parse_datetime(payload.get("lastSuccessfulFetchAt")),
            live_capability=_as_bool(payload.get("liveCapability")),
            live_map_visible=_as_bool(payload.get("liveMapVisible")),
            fetch_ok=True,
            fetched_at=fetched_at,
        )

    # -- staleness ----------------------------------------------------------
    def data_age_seconds(self, now: datetime | None = None) -> int | None:
        reference = now or _now()
        base = (
            self.last_successful_fetch_at
            or self.evaluated_at
            or self.fetched_at
        )
        if base is None:
            return None
        return max(0, int((_ensure_aware(reference) - _ensure_aware(base)).total_seconds()))

    def is_stale(
        self,
        now: datetime | None = None,
        threshold_seconds: int = STALE_THRESHOLD_SECONDS,
    ) -> bool:
        """Stale when the fetch failed, data is too old, or a state is stale."""

        if not self.fetch_ok:
            return True
        if any(dep.time_state == TIME_STATE_STALE for dep in self.departures):
            return True
        age = self.data_age_seconds(now)
        if age is None:
            return True
        if age <= threshold_seconds:
            return False
        # A pure schedule source has no live freshness guarantee. Its
        # timetable does not become "stale" simply because the GTFS file was
        # loaded long ago; only failed polls and explicit stale states count.
        if not self.live_capability and all(
            dep.time_state == TIME_STATE_SCHEDULE for dep in self.departures
        ):
            return False
        return True

    def as_failed(self, error: str, now: datetime | None = None) -> "DeparturesSnapshot":
        """Keep the last known table but mark the poll as failed."""

        return replace(
            self,
            fetch_ok=False,
            error=error,
            fetched_at=now or _now(),
        )

    # -- views --------------------------------------------------------------
    def current_rows(
        self, now: datetime | None = None, threshold_seconds: int = STALE_THRESHOLD_SECONDS,
    ) -> tuple[Departure, ...]:
        """Resolve the same poll and observation ages for displays, ordering and alerts."""
        reference = _ensure_aware(now or _now())
        stale = self.is_stale(reference, threshold_seconds)
        return tuple(dep.as_of(reference, snapshot_stale=stale, threshold_seconds=threshold_seconds)
                     for dep in self.departures)

    def sorted_departures(self, now: datetime | None = None) -> list[Departure]:
        latest = datetime.max.replace(tzinfo=timezone.utc)
        return sorted(
            self.current_rows(now),
            key=lambda dep: (dep.effective_at is None, dep.effective_at or latest, dep.line),
        )

    def next_departure(self, now: datetime | None = None) -> Departure | None:
        reference = _ensure_aware(now or _now())
        for departure in self.sorted_departures(reference):
            moment = departure.effective_at
            if moment is not None and moment >= reference:
                return departure
        return None

    def next_departure_label(self, now: datetime | None = None) -> str:
        departure = self.next_departure(now)
        return departure.display_time() if departure else "Keine Abfahrt"

    def source_status_label(self, now: datetime | None = None) -> str:
        if not self.fetch_ok:
            return STATUS_UNAVAILABLE
        reference = now or _now()
        if self.is_stale(reference):
            return STATUS_STALE
        rows = self.current_rows(reference)
        if any(dep.time_state == TIME_STATE_LIVE for dep in rows):
            return STATUS_LIVE
        if any(dep.time_state == TIME_STATE_STALE for dep in rows) and not any(
            dep.is_cancelled_verified() for dep in rows
        ):
            return STATUS_STALE
        if rows:
            return STATUS_SCHEDULE
        return STATUS_UNAVAILABLE

    def has_verified_cancellation(self, now: datetime | None = None) -> bool:
        return any(dep.is_cancelled_verified() for dep in self.current_rows(now))

    def has_relevant_delay(
        self,
        threshold_minutes: int = DELAY_ALERT_THRESHOLD_MINUTES,
        now: datetime | None = None,
    ) -> bool:
        maximum = self.max_delay_minutes(now)
        return maximum is not None and maximum >= threshold_minutes

    def max_delay_minutes(self, now: datetime | None = None) -> int | None:
        return max((delay for row in self.current_rows(now)
                    if (delay := row.delay_minutes) is not None), default=None)


# ---------------------------------------------------------------------------
# Disruptions
# ---------------------------------------------------------------------------
CHANGE_KIND_DELAY = "delay"
CHANGE_KIND_CANCELLED = "cancelled"
CHANGE_KIND_PLATFORM = "platform_changed"


@dataclass(frozen=True)
class DisruptionEvent:
    """A deduplicated disruption for one trip."""

    trip_id: str
    change_kind: str
    line: str
    destination: str
    message: str
    delay_minutes: int | None = None
    previous_platform: str | None = None
    platform: str | None = None
    created_at: datetime | None = None

    @property
    def key(self) -> tuple[str, str]:
        return (self.trip_id, self.change_kind)


class DisruptionTracker:
    """Emits delay, cancellation and platform changes exactly once per trip.

    Safety rules:

    * A failed fetch, stale snapshot, stale departure or missing live data
      never produces an event.
    * A cancellation is only accepted when the server explicitly reports
      ``cancelled == true`` **and** ``timeState == CANCELLED`` on fresh data.
    * Platform changes are only evaluated against fresh live data.
    """

    def __init__(
        self,
        delay_threshold_minutes: int = DELAY_ALERT_THRESHOLD_MINUTES,
        stale_threshold_seconds: int = STALE_THRESHOLD_SECONDS,
    ) -> None:
        self.delay_threshold_minutes = delay_threshold_minutes
        self.stale_threshold_seconds = stale_threshold_seconds
        self._seen: set[tuple[str, str]] = set()
        self._platforms: dict[str, str] = {}

    def reset(self) -> None:
        self._seen.clear()
        self._platforms.clear()

    def update(
        self,
        snapshot: DeparturesSnapshot | None,
        now: datetime | None = None,
    ) -> list[DisruptionEvent]:
        events: list[DisruptionEvent] = []
        if snapshot is None:
            return events
        # Never evaluate alerts on missing or stale live data.
        if not snapshot.fetch_ok:
            return events
        if snapshot.is_stale(now, self.stale_threshold_seconds):
            return events

        current_trips: set[str] = set()
        for departure in snapshot.current_rows(now, self.stale_threshold_seconds):
            current_trips.add(departure.trip_id)
            if departure.is_stale(self.stale_threshold_seconds):
                continue

            # --- platform baseline / change --------------------------------
            platform = departure.platform or departure.platform_label
            if platform:
                previous = self._platforms.get(departure.trip_id)
                if previous is None:
                    self._platforms[departure.trip_id] = platform
                elif previous != platform:
                    self._platforms[departure.trip_id] = platform
                    if departure.time_state == TIME_STATE_LIVE:
                        event = self._build_platform_event(departure, previous, platform, now)
                        if event is not None:
                            events.append(event)

            # --- verified cancellation -------------------------------------
            if departure.is_cancelled_verified(self.stale_threshold_seconds):
                event = self._build_cancellation_event(departure, now)
                if event is not None:
                    events.append(event)

            # --- relevant delay --------------------------------------------
            delay = departure.delay_at_threshold(self.stale_threshold_seconds)
            if (
                departure.time_state == TIME_STATE_LIVE
                and delay is not None
                and delay >= self.delay_threshold_minutes
            ):
                event = self._build_delay_event(departure, delay, now)
                if event is not None:
                    events.append(event)

        # Forget trips that are no longer in the table so a later, genuinely
        # new observation can alert again.
        for trip_id in list(self._platforms):
            if trip_id not in current_trips:
                del self._platforms[trip_id]
        self._seen = {key for key in self._seen if key[0] in current_trips}
        return events

    # -- event builders -----------------------------------------------------
    def _remember(self, event: DisruptionEvent) -> DisruptionEvent | None:
        if event.key in self._seen:
            return None
        self._seen.add(event.key)
        return event

    def _build_delay_event(
        self,
        departure: Departure,
        delay: int,
        now: datetime | None,
    ) -> DisruptionEvent | None:
        return self._remember(
            DisruptionEvent(
                trip_id=departure.trip_id,
                change_kind=CHANGE_KIND_DELAY,
                line=departure.line,
                destination=departure.destination,
                message=(
                    f"Linie {departure.line} Richtung {departure.destination}: "
                    f"{delay} Minuten Verspätung."
                ),
                delay_minutes=delay,
                platform=departure.platform_display,
                created_at=now or _now(),
            )
        )

    def _build_cancellation_event(
        self,
        departure: Departure,
        now: datetime | None,
    ) -> DisruptionEvent | None:
        return self._remember(
            DisruptionEvent(
                trip_id=departure.trip_id,
                change_kind=CHANGE_KIND_CANCELLED,
                line=departure.line,
                destination=departure.destination,
                message=(
                    f"Linie {departure.line} Richtung {departure.destination} "
                    "fällt aus."
                ),
                platform=departure.platform_display,
                created_at=now or _now(),
            )
        )

    def _build_platform_event(
        self,
        departure: Departure,
        previous: str,
        platform: str,
        now: datetime | None,
    ) -> DisruptionEvent | None:
        return self._remember(
            DisruptionEvent(
                trip_id=departure.trip_id,
                change_kind=CHANGE_KIND_PLATFORM,
                line=departure.line,
                destination=departure.destination,
                message=(
                    f"Linie {departure.line} Richtung {departure.destination}: "
                    f"Steig wechselt von {previous} auf {platform}."
                ),
                previous_platform=previous,
                platform=platform,
                created_at=now or _now(),
            )
        )


# ---------------------------------------------------------------------------
# Vehicles
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class VehiclePosition:
    vehicle_id: str
    line: str
    destination: str
    latitude: float
    longitude: float
    heading_degrees: float | None
    observed_at: datetime | None

    @classmethod
    def from_api(cls, item: Mapping[str, Any]) -> "VehiclePosition | None":
        if not isinstance(item, Mapping):
            return None
        latitude = _as_float(item.get("latitude"))
        longitude = _as_float(item.get("longitude"))
        vehicle_id = _as_text(item.get("vehicleId"))
        if not vehicle_id or not valid_coordinate(latitude, longitude):
            return None
        return cls(
            vehicle_id=vehicle_id,
            line=_as_text(item.get("line")),
            destination=_as_text(item.get("destination")),
            latitude=latitude,
            longitude=longitude,
            heading_degrees=_as_float(item.get("headingDegrees")),
            observed_at=parse_datetime(item.get("observedAt")),
        )


def valid_coordinate(latitude: Any, longitude: Any) -> bool:
    lat = _as_float(latitude)
    lon = _as_float(longitude)
    if lat is None or lon is None:
        return False
    if lat == 0.0 and lon == 0.0:
        # Null island is always a bug, never a real stop/vehicle.
        return False
    return -90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0


def profile_allows_vehicle_positions(profile: Profile | Mapping[str, Any] | None) -> bool:
    """A profile must advertise the capability *and* permit the live map."""

    if profile is None:
        return False
    if isinstance(profile, Profile):
        return profile.vehicle_positions_allowed
    capabilities = profile.get("capabilities") or []
    if isinstance(capabilities, str):
        capabilities = split_filter(capabilities)
    normalized = {_as_text(capability).upper() for capability in capabilities}
    return (
        CAPABILITY_VEHICLE_POSITIONS in normalized
        and _as_bool(profile.get("liveMapAllowed"))
    )


def gated_vehicle_positions(
    payload: Mapping[str, Any] | None,
    *,
    user_enabled: bool,
    live_map_visible: bool = True,
) -> list[VehiclePosition]:
    """Return vehicle markers only when every gate is open.

    Gates: user opt-in, profile live-map permission, the server's
    ``featureVisibility == VISIBLE`` and an explicitly visible live map.
    Otherwise the result is empty -- no markers, no invented routes.
    """

    if not user_enabled or not live_map_visible or not isinstance(payload, Mapping):
        return []
    if _as_text(payload.get("featureVisibility")).upper() != FEATURE_VISIBILITY_VISIBLE:
        return []
    if payload.get("liveMapVisible") is False:
        return []
    raw = payload.get("vehicles")
    if not isinstance(raw, (list, tuple)):
        return []
    positions: list[VehiclePosition] = []
    for item in raw:
        position = VehiclePosition.from_api(item)
        if position is not None:
            positions.append(position)
    return positions

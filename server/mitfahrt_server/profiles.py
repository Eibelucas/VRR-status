"""Declarative, schema-versioned region/source profiles.

Profiles are loaded from a JSON config file. A profile may carry optional
server-only upstream settings/credentials (for a future live-data fetcher);
those values live only in memory on the server and are *never* returned by
any API endpoint -- see :meth:`RegionProfile.public_dict`.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
import json

SCHEMA_VERSION = 1

ALLOWED_CAPABILITIES = frozenset({
    "STOPS_AND_SCHEDULE",
    "PREDICTIONS",
    "CANCELLATIONS",
    "VEHICLE_POSITIONS",
    "ROUTE_GEOMETRY",
})


def _get(mapping, *names, default=None):
    for name in names:
        if name in mapping and mapping[name] is not None:
            return mapping[name]
    return default


@dataclass(frozen=True)
class RegionProfile:
    """One region/source served by this instance."""

    id: str
    display_name: str
    city_label: str
    operator_id: str = ""
    capabilities: tuple = ()
    license: str = ""
    attribution: str = ""
    gtfs_path: Path | None = None
    live_map_allowed: bool | None = None
    # Server-only upstream settings/credentials. Never serialised to clients.
    upstream: dict = field(default_factory=dict, repr=False)

    @property
    def liveMapAllowed(self) -> bool:  # noqa: N802 - mirrors the JSON contract
        if self.live_map_allowed is not None:
            return bool(self.live_map_allowed)
        return "VEHICLE_POSITIONS" in self.capabilities

    def has_capability(self, capability: str) -> bool:
        return capability in self.capabilities

    def public_dict(self) -> dict:
        """The client-safe view of this profile: no paths, no secrets."""
        return {
            "id": self.id,
            "displayName": self.display_name,
            "cityLabel": self.city_label,
            "capabilities": list(self.capabilities),
            "license": self.license,
            "attribution": self.attribution,
            "liveMapAllowed": self.liveMapAllowed,
        }


def profile_from_dict(data: dict, base_dir: Path | None = None) -> RegionProfile:
    if not isinstance(data, dict):
        raise ValueError("profile must be a JSON object")
    profile_id = _get(data, "id", "regionId", "region_id")
    if not profile_id or not isinstance(profile_id, str):
        raise ValueError("profile requires a string 'id'")
    capabilities = _get(data, "capabilities", default=[]) or []
    if not isinstance(capabilities, (list, tuple)):
        raise ValueError(f"profile {profile_id}: capabilities must be a list")
    unknown = [c for c in capabilities if c not in ALLOWED_CAPABILITIES]
    if unknown:
        raise ValueError(f"profile {profile_id}: unknown capabilities: {', '.join(map(str, unknown))}")
    gtfs_raw = _get(data, "gtfsPath", "gtfs_path", "gtfsZip", "path")
    gtfs_path = None
    if gtfs_raw:
        gtfs_path = Path(gtfs_raw)
        if base_dir is not None and not gtfs_path.is_absolute():
            gtfs_path = base_dir / gtfs_path
    upstream = _get(data, "upstream", default={}) or {}
    if not isinstance(upstream, dict):
        raise ValueError(f"profile {profile_id}: upstream must be an object")
    return RegionProfile(
        id=profile_id,
        display_name=_get(data, "displayName", "display_name", default=profile_id),
        city_label=_get(data, "cityLabel", "city_label", default=""),
        operator_id=_get(data, "operatorId", "operator_id", default=""),
        capabilities=tuple(capabilities),
        license=_get(data, "license", default=""),
        attribution=_get(data, "attribution", default=""),
        gtfs_path=gtfs_path,
        live_map_allowed=_get(data, "liveMapAllowed", "live_map_allowed"),
        upstream=dict(upstream),
    )


def profiles_from_dict(data, base_dir: Path | None = None) -> list:
    """Build profiles from parsed config data (dict with ``profiles`` or a list)."""
    if isinstance(data, dict):
        version = data.get("schemaVersion", SCHEMA_VERSION)
        if version != SCHEMA_VERSION:
            raise ValueError(f"unsupported schemaVersion: {version!r} (expected {SCHEMA_VERSION})")
        raw_profiles = data.get("profiles", [])
    elif isinstance(data, list):
        raw_profiles = data
    else:
        raise ValueError("config must be a JSON object with a 'profiles' list")
    profiles = [profile_from_dict(item, base_dir=base_dir) for item in raw_profiles]
    ids = [p.id for p in profiles]
    if len(ids) != len(set(ids)):
        raise ValueError("duplicate profile id in config")
    return profiles


def load_profiles(config_path) -> list:
    """Load profiles from a JSON config file, resolving GTFS paths next to it."""
    path = Path(config_path)
    data = json.loads(path.read_text(encoding="utf-8"))
    return profiles_from_dict(data, base_dir=path.resolve().parent)


# Compat alias
load_config = load_profiles

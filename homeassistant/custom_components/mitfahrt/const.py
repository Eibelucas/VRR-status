"""Constants for the local Mitfahrt Home Assistant integration.

The integration talks only to a self-hosted Mitfahrt server in the local
network (``server/``). There are no cloud endpoints, no API keys and no
location history involved.
"""

from __future__ import annotations

DOMAIN = "mitfahrt"
NAME = "Mitfahrt"
VERSION = "0.1.0"

# ---------------------------------------------------------------------------
# Config entry keys
# ---------------------------------------------------------------------------
CONF_BASE_URL = "base_url"
CONF_REGION_ID = "region_id"
CONF_REGION_NAME = "region_name"
CONF_STOP_ID = "stop_id"
CONF_STOP_NAME = "stop_name"
CONF_DIRECTION_FILTER = "direction_filter"
CONF_LINE_FILTER = "line_filter"
CONF_SCAN_INTERVAL = "scan_interval"
CONF_ENABLE_VEHICLES = "enable_vehicles"

# ---------------------------------------------------------------------------
# Polling and limits
# ---------------------------------------------------------------------------
DEFAULT_SCAN_INTERVAL = 60
MIN_SCAN_INTERVAL = 15
MAX_SCAN_INTERVAL = 3600
DEFAULT_DEPARTURE_LIMIT = 10
DEFAULT_STOP_SEARCH_LIMIT = 10
DEFAULT_API_TIMEOUT = 10

#: Live data older than this is shown as ``Veraltet`` and never used for
#: cancellation, delay or platform-change alerts.
STALE_THRESHOLD_SECONDS = 120

#: Minimum delay (in minutes) that counts as a relevant disruption.
DELAY_ALERT_THRESHOLD_MINUTES = 5

# ---------------------------------------------------------------------------
# Time states (shared Mitfahrt server contract v1)
# ---------------------------------------------------------------------------
TIME_STATE_LIVE = "LIVE"
TIME_STATE_SCHEDULE = "SCHEDULE_ONLY"
TIME_STATE_STALE = "STALE_FALLBACK_TO_SCHEDULE"
TIME_STATE_CANCELLED = "CANCELLED"
TIME_STATE_UNAVAILABLE = "NOT_AVAILABLE"

STATUS_LIVE = "Live"
STATUS_SCHEDULE = "Fahrplan"
STATUS_STALE = "Veraltet"
STATUS_CANCELLED = "Ausfall"
STATUS_UNAVAILABLE = "Nicht verfügbar"

TIME_STATE_LABELS = {
    TIME_STATE_LIVE: STATUS_LIVE,
    TIME_STATE_SCHEDULE: STATUS_SCHEDULE,
    TIME_STATE_STALE: STATUS_STALE,
    TIME_STATE_CANCELLED: STATUS_CANCELLED,
    TIME_STATE_UNAVAILABLE: STATUS_UNAVAILABLE,
}

# ---------------------------------------------------------------------------
# Source capabilities / feature visibility
# ---------------------------------------------------------------------------
CAPABILITY_VEHICLE_POSITIONS = "VEHICLE_POSITIONS"
CAPABILITY_PREDICTIONS = "PREDICTIONS"
CAPABILITY_STOPS_AND_SCHEDULE = "STOPS_AND_SCHEDULE"

FEATURE_VISIBILITY_VISIBLE = "VISIBLE"
FEATURE_VISIBILITY_HIDDEN_UNSUPPORTED = "HIDDEN_UNSUPPORTED"
FEATURE_VISIBILITY_HIDDEN_SOURCE_DISABLED = "HIDDEN_SOURCE_DISABLED"

# ---------------------------------------------------------------------------
# Platforms
# ---------------------------------------------------------------------------
PLATFORMS = ["sensor", "binary_sensor", "device_tracker"]

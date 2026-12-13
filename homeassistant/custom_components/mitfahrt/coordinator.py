"""Data coordinator for the local Mitfahrt integration."""

from __future__ import annotations

import logging
from datetime import datetime, timedelta, timezone
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator

from .api import MitfahrtApiClient, MitfahrtApiError
from .const import (
    CONF_DIRECTION_FILTER,
    CONF_ENABLE_VEHICLES,
    CONF_LINE_FILTER,
    CONF_REGION_ID,
    CONF_SCAN_INTERVAL,
    CONF_STOP_ID,
    CONF_STOP_NAME,
    DEFAULT_DEPARTURE_LIMIT,
    DOMAIN,
    STALE_THRESHOLD_SECONDS,
)
from .models import (
    CHANGE_KIND_PLATFORM,
    ContractError,
    DeparturesSnapshot,
    DisruptionEvent,
    DisruptionTracker,
    Profile,
    VehiclePosition,
    gated_vehicle_positions,
    profile_allows_vehicle_positions,
    split_filter,
    validate_scan_interval,
)

_LOGGER = logging.getLogger(__name__)


class MitfahrtCoordinator(DataUpdateCoordinator[DeparturesSnapshot]):
    """Poll the local server independently of the phone app."""

    def __init__(
        self,
        hass: HomeAssistant,
        entry: ConfigEntry,
        client: MitfahrtApiClient,
    ) -> None:
        interval = validate_scan_interval(
            entry.options.get(
                CONF_SCAN_INTERVAL,
                entry.data.get(CONF_SCAN_INTERVAL, 60),
            )
        )
        super().__init__(
            hass,
            _LOGGER,
            name=f"{DOMAIN}_{entry.data.get(CONF_STOP_ID, entry.entry_id)}",
            update_interval=timedelta(seconds=interval),
        )
        self.entry = entry
        self.client = client
        self.region_id: str = entry.data[CONF_REGION_ID]
        self.stop_id: str = entry.data[CONF_STOP_ID]
        self.stop_name: str = entry.data.get(CONF_STOP_NAME) or self.stop_id
        self.lines = split_filter(
            entry.options.get(CONF_LINE_FILTER, entry.data.get(CONF_LINE_FILTER))
        )
        self.direction = (
            entry.options.get(
                CONF_DIRECTION_FILTER, entry.data.get(CONF_DIRECTION_FILTER, "")
            )
            or ""
        ).strip()
        self.enable_vehicles = bool(
            entry.options.get(
                CONF_ENABLE_VEHICLES, entry.data.get(CONF_ENABLE_VEHICLES, False)
            )
        )

        self.profile: Profile | None = None
        self.vehicle_tracking_supported = False
        self.vehicle_positions: list[VehiclePosition] = []
        self.disruptions: list[DisruptionEvent] = []
        self.last_successful_fetch_at: datetime | None = None
        self.tracker = DisruptionTracker(
            stale_threshold_seconds=STALE_THRESHOLD_SECONDS
        )
        self._profile_loaded = False

    # -- coordinator --------------------------------------------------------
    async def _async_update_data(self) -> DeparturesSnapshot:
        await self._async_ensure_profile()
        snapshot = await self._async_fetch_departures()
        self.disruptions = self.tracker.update(snapshot) if snapshot.fetch_ok else []
        for event in self.disruptions:
            _LOGGER.info("Mitfahrt Störung: %s", event.message)
        await self._async_update_vehicles()
        return snapshot

    async def _async_ensure_profile(self) -> None:
        if self._profile_loaded:
            return
        try:
            profiles = await self.client.async_profiles()
        except (MitfahrtApiError, ContractError) as err:
            _LOGGER.warning("Mitfahrt-Profile konnten nicht geladen werden: %s", err)
            return
        self.profile = next(
            (profile for profile in profiles if profile.id == self.region_id),
            None,
        )
        if self.profile is None:
            _LOGGER.warning(
                "Mitfahrt-Region %s ist im lokalen Server nicht vorhanden.",
                self.region_id,
            )
        self._profile_loaded = True
        self.vehicle_tracking_supported = bool(
            self.enable_vehicles
            and profile_allows_vehicle_positions(self.profile)
        )

    async def _async_fetch_departures(self) -> DeparturesSnapshot:
        try:
            snapshot = await self.client.async_departures(
                self.region_id,
                self.stop_id,
                lines=self.lines or None,
                direction=self.direction or None,
                limit=DEFAULT_DEPARTURE_LIMIT,
            )
        except (MitfahrtApiError, ContractError) as err:
            _LOGGER.warning("Mitfahrt-Abfahrten nicht erreichbar: %s", err)
            if self.data is not None:
                return self.data.as_failed(str(err))
            return DeparturesSnapshot.empty(
                self.region_id,
                self.stop_id,
                self.stop_name,
                error=str(err),
            )

        self.last_successful_fetch_at = (
            snapshot.last_successful_fetch_at
            or snapshot.fetched_at
            or datetime.now(timezone.utc)
        )
        return snapshot

    async def _async_update_vehicles(self) -> None:
        if not self.vehicle_tracking_supported or self.profile is None:
            self.vehicle_positions = []
            return
        try:
            payload: Any = await self.client.async_vehicles(
                self.region_id,
                line=self.lines[0] if len(self.lines) == 1 else None,
            )
        except (MitfahrtApiError, ContractError) as err:
            _LOGGER.debug("Mitfahrt-Fahrzeugpositionen nicht verfügbar: %s", err)
            self.vehicle_positions = []
            return
        self.vehicle_positions = gated_vehicle_positions(
            payload,
            user_enabled=self.enable_vehicles,
            live_map_visible=self.profile.live_map_allowed,
        )

    # -- helpers for entities ----------------------------------------------
    @property
    def platform_changed(self) -> bool:
        return any(
            event.change_kind == CHANGE_KIND_PLATFORM for event in self.disruptions
        )

    @property
    def data_age_seconds(self) -> int | None:
        if self.data is None:
            return None
        return self.data.data_age_seconds()

    async def async_shutdown(self) -> None:
        await self.client.async_close()
        await super().async_shutdown()

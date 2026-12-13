"""Vehicle trackers for the local Mitfahrt integration.

Entities are created **only** when the selected profile advertises
``VEHICLE_POSITIONS`` *and* permits the live map. Otherwise this platform
creates zero entities. Positions are always taken 1:1 from the local server;
no markers or straight-line routes are invented.
"""

from __future__ import annotations

import logging

from homeassistant.components.device_tracker import SourceType
from homeassistant.components.device_tracker.config_entry import TrackerEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity_platform import AddEntitiesCallback
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import DOMAIN
from .coordinator import MitfahrtCoordinator
from .models import VehiclePosition, format_timestamp

_LOGGER = logging.getLogger(__name__)


class MitfahrtVehicleTracker(
    CoordinatorEntity[MitfahrtCoordinator], TrackerEntity
):
    """One device_tracker per vehicle reported by the local server."""

    _attr_has_entity_name = True
    _attr_should_poll = False
    _attr_source_type = SourceType.GPS

    def __init__(
        self,
        coordinator: MitfahrtCoordinator,
        entry: ConfigEntry,
        vehicle_id: str,
    ) -> None:
        super().__init__(coordinator)
        self._entry = entry
        self._vehicle_id = vehicle_id
        self._attr_translation_key = "vehicle"
        self._attr_name = f"Fahrzeug {vehicle_id}"
        self._attr_unique_id = f"{entry.entry_id}_vehicle_{vehicle_id}"
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, entry.entry_id)},
            name=f"Mitfahrt {coordinator.stop_name}",
            manufacturer="Mitfahrt",
            model="Lokaler Mitfahrt-Server",
            configuration_url=coordinator.client.base_url,
        )

    @property
    def _position(self) -> VehiclePosition | None:
        for position in self.coordinator.vehicle_positions:
            if position.vehicle_id == self._vehicle_id:
                return position
        return None

    @property
    def available(self) -> bool:
        return (
            self.coordinator.last_update_success
            and self.coordinator.vehicle_tracking_supported
            and self._position is not None
        )

    @property
    def latitude(self) -> float | None:
        position = self._position
        return position.latitude if position else None

    @property
    def longitude(self) -> float | None:
        position = self._position
        return position.longitude if position else None

    @property
    def extra_state_attributes(self) -> dict[str, object]:
        position = self._position
        if position is None:
            return {}
        return {
            "vehicle_id": position.vehicle_id,
            "line": position.line,
            "destination": position.destination,
            "heading_degrees": position.heading_degrees,
            "observed_at": format_timestamp(position.observed_at),
        }


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    coordinator: MitfahrtCoordinator = hass.data[DOMAIN][entry.entry_id]

    known: set[str] = set()

    def _add_vehicles() -> None:
        # Capability gate: no capability or no live-map permission -> no
        # entities. The listener stays registered so trackers can still appear
        # if the profile becomes available after a temporary server outage.
        if not coordinator.vehicle_tracking_supported:
            return
        new_positions = [
            position
            for position in coordinator.vehicle_positions
            if position.vehicle_id not in known
        ]
        if not new_positions:
            return
        known.update(position.vehicle_id for position in new_positions)
        async_add_entities(
            [
                MitfahrtVehicleTracker(coordinator, entry, position.vehicle_id)
                for position in new_positions
            ]
        )

    _add_vehicles()
    entry.async_on_unload(coordinator.async_add_listener(_add_vehicles))

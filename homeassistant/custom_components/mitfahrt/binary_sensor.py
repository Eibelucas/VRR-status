"""Binary sensors for the local Mitfahrt integration.

All three sensors are strictly ``False`` when live data is missing or stale.
Missing data must never look like a cancellation or a disruption.
"""

from __future__ import annotations

from typing import Any

from homeassistant.components.binary_sensor import (
    BinarySensorDeviceClass,
    BinarySensorEntity,
)
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity_platform import AddEntitiesCallback
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import DELAY_ALERT_THRESHOLD_MINUTES, DOMAIN
from .coordinator import MitfahrtCoordinator
from .models import CHANGE_KIND_CANCELLED, CHANGE_KIND_DELAY, format_timestamp


class MitfahrtBinarySensorBase(
    CoordinatorEntity[MitfahrtCoordinator], BinarySensorEntity
):
    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(
        self,
        coordinator: MitfahrtCoordinator,
        entry: ConfigEntry,
        key: str,
    ) -> None:
        super().__init__(coordinator)
        self._entry = entry
        self._key = key
        self._attr_translation_key = key
        self._attr_unique_id = f"{entry.entry_id}_{key}"
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, entry.entry_id)},
            name=f"Mitfahrt {coordinator.stop_name}",
            manufacturer="Mitfahrt",
            model="Lokaler Mitfahrt-Server",
            configuration_url=coordinator.client.base_url,
        )

    @property
    def _snapshot(self):
        return self.coordinator.data

    @property
    def available(self) -> bool:
        # Keep the entity available so a stale/unavailable state is visible as
        # an explicit text status instead of an opaque "unavailable" entity.
        return self.coordinator.last_update_success and self._snapshot is not None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        snapshot = self._snapshot
        if snapshot is None:
            return {}
        return {
            "stop_name": snapshot.stop_name,
            "status_label": snapshot.source_status_label(),
            "data_age_seconds": snapshot.data_age_seconds(),
            "last_successful_fetch": format_timestamp(
                snapshot.last_successful_fetch_at
            ),
        }


class MitfahrtCancelledBinarySensor(MitfahrtBinarySensorBase):
    """True only for a fresh, explicitly reported cancellation."""

    _attr_device_class = BinarySensorDeviceClass.PROBLEM

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "cancelled")

    @property
    def is_on(self) -> bool:
        snapshot = self._snapshot
        if snapshot is None or not self.coordinator.last_update_success:
            return False
        return snapshot.has_verified_cancellation()

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        attributes = super().extra_state_attributes
        cancellations = [
            {
                "trip_id": event.trip_id,
                "line": event.line,
                "destination": event.destination,
                "message": event.message,
                "platform": event.platform,
            }
            for event in self.coordinator.disruptions
            if event.change_kind == CHANGE_KIND_CANCELLED
        ]
        attributes["cancellations"] = cancellations
        attributes["cancelled_trips"] = [
            item["trip_id"] for item in cancellations
        ]
        return attributes


class MitfahrtDelayedBinarySensor(MitfahrtBinarySensorBase):
    """True when a fresh departure exceeds the delay threshold."""

    _attr_device_class = BinarySensorDeviceClass.PROBLEM

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "delayed")

    @property
    def is_on(self) -> bool:
        snapshot = self._snapshot
        if snapshot is None or not self.coordinator.last_update_success:
            return False
        return snapshot.has_relevant_delay(DELAY_ALERT_THRESHOLD_MINUTES)

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        attributes = super().extra_state_attributes
        delays = [
            {
                "trip_id": event.trip_id,
                "line": event.line,
                "destination": event.destination,
                "delay_minutes": event.delay_minutes,
                "message": event.message,
            }
            for event in self.coordinator.disruptions
            if event.change_kind == CHANGE_KIND_DELAY
        ]
        attributes.update(
            {
                "delay_threshold_minutes": DELAY_ALERT_THRESHOLD_MINUTES,
                "delays": delays,
                "delayed_trips": [item["trip_id"] for item in delays],
            }
        )
        return attributes


class MitfahrtPlatformChangedBinarySensor(MitfahrtBinarySensorBase):
    """Pulses when the server reports a fresh live platform change."""

    _attr_icon = "mdi:sign-direction"

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "platform_changed")

    @property
    def is_on(self) -> bool:
        if not self.coordinator.last_update_success:
            return False
        return self.coordinator.platform_changed

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        attributes = super().extra_state_attributes
        attributes["platform_changes"] = [
            {
                "trip_id": event.trip_id,
                "line": event.line,
                "destination": event.destination,
                "previous_platform": event.previous_platform,
                "platform": event.platform,
                "message": event.message,
            }
            for event in self.coordinator.disruptions
            if event.change_kind == "platform_changed"
        ]
        return attributes


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    coordinator: MitfahrtCoordinator = hass.data[DOMAIN][entry.entry_id]
    async_add_entities(
        [
            MitfahrtCancelledBinarySensor(coordinator, entry),
            MitfahrtDelayedBinarySensor(coordinator, entry),
            MitfahrtPlatformChangedBinarySensor(coordinator, entry),
        ]
    )

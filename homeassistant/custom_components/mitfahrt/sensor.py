"""Sensors for the local Mitfahrt integration."""

from __future__ import annotations

from datetime import datetime, timezone
from typing import Any

from homeassistant.components.sensor import (
    SensorDeviceClass,
    SensorEntity,
    SensorStateClass,
)
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity_platform import AddEntitiesCallback
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import (
    DELAY_ALERT_THRESHOLD_MINUTES,
    DOMAIN,
    STATUS_LIVE,
    STATUS_SCHEDULE,
    STATUS_STALE,
    STATUS_UNAVAILABLE,
)
from .coordinator import MitfahrtCoordinator
from .models import format_timestamp


def _device_info(coordinator: MitfahrtCoordinator, entry: ConfigEntry) -> DeviceInfo:
    return DeviceInfo(
        identifiers={(DOMAIN, entry.entry_id)},
        name=f"Mitfahrt {coordinator.stop_name}",
        manufacturer="Mitfahrt",
        model="Lokaler Mitfahrt-Server",
        configuration_url=coordinator.client.base_url,
    )


class MitfahrtSensorBase(CoordinatorEntity[MitfahrtCoordinator], SensorEntity):
    """Common sensor behaviour and shared source attributes."""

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
        self._attr_device_info = _device_info(coordinator, entry)

    @property
    def _snapshot(self):
        return self.coordinator.data

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        snapshot = self._snapshot
        if snapshot is None:
            return {}
        return {
            "region_id": snapshot.region_id,
            "stop_id": snapshot.stop_id,
            "stop_name": snapshot.stop_name,
            "data_age_seconds": snapshot.data_age_seconds(),
            "last_successful_fetch": format_timestamp(
                snapshot.last_successful_fetch_at
            ),
            "status_label": snapshot.source_status_label(),
            "fetch_ok": snapshot.fetch_ok,
            "error": snapshot.error,
        }


class MitfahrtNextDepartureSensor(MitfahrtSensorBase):
    """Next departure time with the complete normalized departure table."""

    _attr_icon = "mdi:bus-clock"

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "next_departure")

    @property
    def native_value(self) -> str | None:
        snapshot = self._snapshot
        if snapshot is None:
            return None
        return snapshot.next_departure_label()

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        attributes = super().extra_state_attributes
        snapshot = self._snapshot
        if snapshot is None:
            return attributes
        last_fetch = format_timestamp(snapshot.last_successful_fetch_at)
        now = datetime.now(timezone.utc)
        rows: list[dict[str, Any]] = []
        for departure in snapshot.sorted_departures(now):
            row = departure.to_attributes()
            row["last_successful_fetch"] = last_fetch
            rows.append(row)
        next_departure = snapshot.next_departure(now)
        attributes.update(
            {
                "departures": rows,
                "departure_count": len(rows),
                "next_trip_id": next_departure.trip_id if next_departure else None,
                "next_line": next_departure.line if next_departure else None,
                "next_destination": (
                    next_departure.destination if next_departure else None
                ),
                "next_time_state": (
                    next_departure.time_state if next_departure else None
                ),
                "delay_alert_threshold_minutes": DELAY_ALERT_THRESHOLD_MINUTES,
            }
        )
        return attributes


class MitfahrtDelaySensor(MitfahrtSensorBase):
    """Delay of the next departure in minutes (``None`` when not live)."""

    _attr_icon = "mdi:clock-alert-outline"
    _attr_native_unit_of_measurement = "min"
    _attr_device_class = SensorDeviceClass.DURATION
    _attr_state_class = SensorStateClass.MEASUREMENT

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "delay")

    @property
    def native_value(self) -> int | None:
        snapshot = self._snapshot
        if snapshot is None or snapshot.is_stale():
            return None
        departure = snapshot.next_departure()
        if departure is None:
            return None
        return departure.delay_minutes

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        attributes = super().extra_state_attributes
        snapshot = self._snapshot
        if snapshot is None:
            return attributes
        departure = snapshot.next_departure()
        attributes.update(
            {
                "time_state": departure.time_state if departure else None,
                "status_label": (
                    departure.status_label() if departure else snapshot.source_status_label()
                ),
                "trip_id": departure.trip_id if departure else None,
            }
        )
        return attributes


class MitfahrtDataAgeSensor(MitfahrtSensorBase):
    """Seconds since the last successful server observation."""

    _attr_icon = "mdi:database-clock-outline"
    _attr_native_unit_of_measurement = "s"
    _attr_device_class = SensorDeviceClass.DURATION
    _attr_state_class = SensorStateClass.MEASUREMENT

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "data_age")

    @property
    def native_value(self) -> int | None:
        return self.coordinator.data_age_seconds


class MitfahrtSourceStatusSensor(MitfahrtSensorBase):
    """Text status: Live, Fahrplan, Veraltet or Nicht verfügbar."""

    _attr_icon = "mdi:information-outline"

    def __init__(self, coordinator, entry) -> None:
        super().__init__(coordinator, entry, "source_status")

    @property
    def native_value(self) -> str | None:
        snapshot = self._snapshot
        if snapshot is None:
            return None
        return snapshot.source_status_label()

    @property
    def icon(self) -> str:
        status = self.native_value
        if status == STATUS_LIVE:
            return "mdi:access-point-network"
        if status == STATUS_SCHEDULE:
            return "mdi:calendar-clock"
        if status == STATUS_STALE:
            return "mdi:clock-alert-outline"
        if status == STATUS_UNAVAILABLE:
            return "mdi:cloud-off-outline"
        return "mdi:information-outline"


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    coordinator: MitfahrtCoordinator = hass.data[DOMAIN][entry.entry_id]
    async_add_entities(
        [
            MitfahrtNextDepartureSensor(coordinator, entry),
            MitfahrtDelaySensor(coordinator, entry),
            MitfahrtDataAgeSensor(coordinator, entry),
            MitfahrtSourceStatusSensor(coordinator, entry),
        ]
    )

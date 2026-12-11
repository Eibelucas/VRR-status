"""Config flow for the local Mitfahrt integration.

Setup is intentionally local-only:

1. local Mitfahrt server URL + health check,
2. region/profile selection from ``/api/v1/profiles``,
3. stop search and selection from ``/api/v1/stops``,
4. optional direction/line filters and polling interval.
"""

from __future__ import annotations

import logging
from typing import Any

import voluptuous as vol

from homeassistant.config_entries import ConfigEntry, ConfigFlow, OptionsFlow
from homeassistant.core import callback
from homeassistant.data_entry_flow import FlowResult
from homeassistant.helpers.aiohttp_client import async_get_clientsession

from .api import MitfahrtApiClient, MitfahrtApiError, validate_base_url
from .const import (
    CONF_BASE_URL,
    CONF_DIRECTION_FILTER,
    CONF_ENABLE_VEHICLES,
    CONF_LINE_FILTER,
    CONF_REGION_ID,
    CONF_REGION_NAME,
    CONF_SCAN_INTERVAL,
    CONF_STOP_ID,
    CONF_STOP_NAME,
    DEFAULT_SCAN_INTERVAL,
    DOMAIN,
    MAX_SCAN_INTERVAL,
    MIN_SCAN_INTERVAL,
)
from .models import ContractError, Profile, Stop, validate_scan_interval

_LOGGER = logging.getLogger(__name__)


def _stop_label(stop: Stop) -> str:
    """Human readable stop label without any location data."""

    label = stop.name
    if stop.platform_code:
        label = f"{label} · Steig {stop.platform_code}"
    if stop.is_multi_platform_hub and stop.platform_count:
        label = f"{label} · {stop.platform_count} Steige"
    return label


class MitfahrtConfigFlow(ConfigFlow, domain=DOMAIN):
    """Multi-step local setup."""

    VERSION = 1

    def __init__(self) -> None:
        self._data: dict[str, Any] = {}
        self._client: MitfahrtApiClient | None = None
        self._profiles: list[Profile] = []
        self._profile: Profile | None = None
        self._stops: list[Stop] = []

    # -- step 1: server -----------------------------------------------------
    async def async_step_user(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        errors: dict[str, str] = {}
        if user_input is not None:
            client: MitfahrtApiClient | None = None
            try:
                base_url = validate_base_url(user_input.get(CONF_BASE_URL))
                client = MitfahrtApiClient(
                    base_url,
                    session=async_get_clientsession(self.hass),
                )
                await client.async_health()
                profiles = await client.async_profiles()
            except (ValueError, MitfahrtApiError, ContractError) as err:
                _LOGGER.debug("Mitfahrt-Serverprüfung fehlgeschlagen: %s", err)
                if client is not None:
                    await client.async_close()
                errors["base"] = "cannot_connect"
            else:
                if not profiles:
                    errors["base"] = "no_profiles"
                else:
                    self._client = client
                    self._profiles = profiles
                    self._data[CONF_BASE_URL] = base_url
                    return await self.async_step_region()

        return self.async_show_form(
            step_id="user",
            data_schema=vol.Schema(
                {
                    vol.Required(
                        CONF_BASE_URL,
                        default=self._data.get(CONF_BASE_URL, ""),
                    ): str,
                }
            ),
            errors=errors,
        )

    # -- step 2: region -----------------------------------------------------
    async def async_step_region(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        assert self._client is not None
        choices = {
            profile.id: (
                f"{profile.display_name} ({profile.city_label})"
                if profile.city_label
                else profile.display_name
            )
            for profile in self._profiles
        }
        if user_input is not None:
            region_id = str(user_input.get(CONF_REGION_ID, ""))
            profile = next(
                (item for item in self._profiles if item.id == region_id), None
            )
            if profile is None:
                return self.async_show_form(
                    step_id="region",
                    data_schema=vol.Schema({vol.Required(CONF_REGION_ID): vol.In(choices)}),
                    errors={"base": "unknown_region"},
                )
            self._profile = profile
            self._data[CONF_REGION_ID] = profile.id
            self._data[CONF_REGION_NAME] = profile.display_name
            return await self.async_step_stop()

        return self.async_show_form(
            step_id="region",
            data_schema=vol.Schema({vol.Required(CONF_REGION_ID): vol.In(choices)}),
        )

    # -- step 3a: stop search ----------------------------------------------
    async def async_step_stop(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        assert self._client is not None
        errors: dict[str, str] = {}
        if user_input is not None:
            query = str(user_input.get("q", "")).strip()
            if len(query) < 2:
                errors["base"] = "query_too_short"
            else:
                try:
                    stops = await self._client.async_stops(
                        self._data[CONF_REGION_ID],
                        query=query,
                        limit=10,
                    )
                except (MitfahrtApiError, ContractError) as err:
                    _LOGGER.debug("Haltestellensuche fehlgeschlagen: %s", err)
                    errors["base"] = "cannot_connect"
                else:
                    if not stops:
                        errors["base"] = "no_stops"
                    else:
                        self._stops = stops
                        return await self.async_step_stop_select()

        return self.async_show_form(
            step_id="stop",
            data_schema=vol.Schema({vol.Required("q"): str}),
            errors=errors,
        )

    # -- step 3b: stop selection -------------------------------------------
    async def async_step_stop_select(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        choices = {stop.stop_id: _stop_label(stop) for stop in self._stops}
        if user_input is not None:
            stop_id = str(user_input.get(CONF_STOP_ID, ""))
            stop = next((item for item in self._stops if item.stop_id == stop_id), None)
            if stop is None:
                return self.async_show_form(
                    step_id="stop_select",
                    data_schema=vol.Schema({vol.Required(CONF_STOP_ID): vol.In(choices)}),
                    errors={"base": "unknown_stop"},
                )
            self._data[CONF_STOP_ID] = stop.stop_id
            self._data[CONF_STOP_NAME] = stop.name
            return await self.async_step_options()

        return self.async_show_form(
            step_id="stop_select",
            data_schema=vol.Schema({vol.Required(CONF_STOP_ID): vol.In(choices)}),
        )

    # -- step 4: filters and interval --------------------------------------
    async def async_step_options(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        errors: dict[str, str] = {}
        allows_vehicles = bool(
            self._profile and self._profile.vehicle_positions_allowed
        )
        if user_input is not None:
            try:
                interval = validate_scan_interval(
                    user_input.get(CONF_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL)
                )
            except ValueError:
                errors["base"] = "invalid_interval"
            else:
                data = dict(self._data)
                data[CONF_DIRECTION_FILTER] = str(
                    user_input.get(CONF_DIRECTION_FILTER, "")
                ).strip()
                data[CONF_LINE_FILTER] = str(
                    user_input.get(CONF_LINE_FILTER, "")
                ).strip()
                data[CONF_SCAN_INTERVAL] = interval
                data[CONF_ENABLE_VEHICLES] = bool(
                    allows_vehicles
                    and user_input.get(CONF_ENABLE_VEHICLES, False)
                )
                await self.async_set_unique_id(
                    f"{data[CONF_BASE_URL]}|{data[CONF_REGION_ID]}|{data[CONF_STOP_ID]}",
                    raise_on_progress=False,
                )
                self._abort_if_unique_id_configured()
                await self._async_close_client()
                return self.async_create_entry(
                    title=f"Mitfahrt {data[CONF_STOP_NAME]}",
                    data=data,
                )

        schema_fields: dict[Any, Any] = {
            vol.Optional(CONF_DIRECTION_FILTER, default=""): str,
            vol.Optional(CONF_LINE_FILTER, default=""): str,
            vol.Optional(
                CONF_SCAN_INTERVAL, default=DEFAULT_SCAN_INTERVAL
            ): vol.All(vol.Coerce(int), vol.Range(min=MIN_SCAN_INTERVAL, max=MAX_SCAN_INTERVAL)),
        }
        if allows_vehicles:
            schema_fields[vol.Optional(CONF_ENABLE_VEHICLES, default=False)] = bool

        return self.async_show_form(
            step_id="options",
            data_schema=vol.Schema(schema_fields),
            errors=errors,
            description_placeholders={
                "stop": self._data.get(CONF_STOP_NAME, ""),
                "profile": self._data.get(CONF_REGION_NAME, ""),
            },
        )

    async def _async_close_client(self) -> None:
        if self._client is not None:
            await self._client.async_close()
            self._client = None

    @staticmethod
    @callback
    def async_get_options_flow(config_entry: ConfigEntry) -> "MitfahrtOptionsFlow":
        return MitfahrtOptionsFlow()


class MitfahrtOptionsFlow(OptionsFlow):
    """Change filters and polling interval without re-adding the stop.

    Home Assistant injects ``self.config_entry``; no constructor argument is
    assigned here so the flow works with current and older HA versions.
    """

    async def async_step_init(
        self, user_input: dict[str, Any] | None = None
    ) -> FlowResult:
        current = {**self.config_entry.data, **self.config_entry.options}
        errors: dict[str, str] = {}
        if user_input is not None:
            try:
                interval = validate_scan_interval(
                    user_input.get(CONF_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL)
                )
            except ValueError:
                errors["base"] = "invalid_interval"
            else:
                options = {
                    CONF_DIRECTION_FILTER: str(
                        user_input.get(CONF_DIRECTION_FILTER, "")
                    ).strip(),
                    CONF_LINE_FILTER: str(
                        user_input.get(CONF_LINE_FILTER, "")
                    ).strip(),
                    CONF_SCAN_INTERVAL: interval,
                    CONF_ENABLE_VEHICLES: bool(
                        user_input.get(CONF_ENABLE_VEHICLES, False)
                    ),
                }
                return self.async_create_entry(title="", data=options)

        return self.async_show_form(
            step_id="init",
            data_schema=vol.Schema(
                {
                    vol.Optional(
                        CONF_DIRECTION_FILTER,
                        default=current.get(CONF_DIRECTION_FILTER, ""),
                    ): str,
                    vol.Optional(
                        CONF_LINE_FILTER,
                        default=current.get(CONF_LINE_FILTER, ""),
                    ): str,
                    vol.Optional(
                        CONF_SCAN_INTERVAL,
                        default=current.get(CONF_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL),
                    ): vol.All(
                        vol.Coerce(int),
                        vol.Range(min=MIN_SCAN_INTERVAL, max=MAX_SCAN_INTERVAL),
                    ),
                    vol.Optional(
                        CONF_ENABLE_VEHICLES,
                        default=current.get(CONF_ENABLE_VEHICLES, False),
                    ): bool,
                }
            ),
            errors=errors,
        )

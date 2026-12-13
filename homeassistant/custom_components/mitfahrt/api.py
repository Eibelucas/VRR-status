"""Async HTTP client for the local Mitfahrt server contract v1.

The client is intentionally independent of Home Assistant. In Home Assistant
the default transport uses ``aiohttp``; unit tests inject a small callable
transport, so no third-party package is required to test the contract.
"""

from __future__ import annotations

import logging
from datetime import datetime
from typing import Any, Awaitable, Callable, Mapping
from urllib.parse import urlparse

from .const import DEFAULT_API_TIMEOUT, DEFAULT_DEPARTURE_LIMIT, DEFAULT_STOP_SEARCH_LIMIT
from .models import (
    ContractError,
    DeparturesSnapshot,
    Profile,
    Stop,
    parse_health,
    parse_profiles,
    parse_stops,
    validate_departure_limit,
    validate_stop_limit,
)

_LOGGER = logging.getLogger(__name__)

#: ``transport(url, params)`` must return the decoded JSON object.
Transport = Callable[[str, Mapping[str, Any]], Awaitable[Mapping[str, Any]]]


class MitfahrtApiError(Exception):
    """Raised for unreachable server, HTTP errors or invalid JSON."""


def validate_base_url(value: Any) -> str:
    """Validate and normalize the local server base URL.

    Rules:
    * ``http`` or ``https`` only,
    * a host is required,
    * no embedded credentials, query or fragment,
    * no trailing slash.
    """

    text = str(value or "").strip()
    if not text:
        raise ValueError("Bitte die Adresse des lokalen Mitfahrt-Servers angeben.")
    if "://" not in text:
        text = f"http://{text}"
    parsed = urlparse(text)
    if parsed.scheme not in {"http", "https"}:
        raise ValueError("Die Server-Adresse muss mit http:// oder https:// beginnen.")
    if not parsed.hostname:
        raise ValueError("Die Server-Adresse enthält keinen gültigen Hostnamen.")
    if parsed.username or parsed.password:
        raise ValueError("Zugangsdaten gehören nicht in die Server-Adresse.")
    if parsed.query or parsed.fragment:
        raise ValueError("Die Server-Adresse darf keine Parameter oder Fragmente enthalten.")
    try:
        port = parsed.port
    except ValueError as err:
        raise ValueError("Die Server-Adresse enthält einen ungültigen Port.") from err
    if port is not None and not (1 <= port <= 65535):
        raise ValueError("Die Server-Adresse enthält einen ungültigen Port.")
    path = parsed.path.rstrip("/")
    return f"{parsed.scheme}://{parsed.netloc}{path}"


class MitfahrtApiClient:
    """Small async client for ``/api/v1/*`` of the local server."""

    def __init__(
        self,
        base_url: str,
        *,
        transport: Transport | None = None,
        timeout: float = DEFAULT_API_TIMEOUT,
        session: Any | None = None,
    ) -> None:
        self.base_url = validate_base_url(base_url)
        self._timeout = timeout
        self._transport = transport
        # Home Assistant passes its shared aiohttp session; tests pass a
        # transport and no session at all.
        self._session: Any | None = session
        self._owns_session = session is None

    # -- plumbing -----------------------------------------------------------
    async def _request(
        self,
        path: str,
        params: Mapping[str, Any] | None = None,
    ) -> Mapping[str, Any]:
        url = f"{self.base_url}{path}"
        transport = self._transport or self._aiohttp_transport
        try:
            payload = await transport(url, dict(params or {}))
        except MitfahrtApiError:
            raise
        except Exception as err:  # noqa: BLE001 - normalize transport failures
            raise MitfahrtApiError(
                f"Der lokale Mitfahrt-Server ist nicht erreichbar: {err}"
            ) from err
        if not isinstance(payload, Mapping):
            raise MitfahrtApiError(
                "Der lokale Mitfahrt-Server hat keine gültige JSON-Antwort geliefert."
            )
        return payload

    async def _aiohttp_transport(
        self,
        url: str,
        params: Mapping[str, Any],
    ) -> Mapping[str, Any]:
        # Imported lazily: unit tests never need aiohttp installed.
        import aiohttp

        if self._session is None or self._session.closed:
            self._session = aiohttp.ClientSession()
            self._owns_session = True
        timeout = aiohttp.ClientTimeout(total=self._timeout)
        try:
            async with self._session.get(url, params=params, timeout=timeout, allow_redirects=False) as response:
                if response.status != 200:
                    raise MitfahrtApiError(
                        f"Der lokale Mitfahrt-Server antwortete mit HTTP {response.status}."
                    )
                return await response.json(content_type=None)
        except MitfahrtApiError:
            raise
        except aiohttp.ClientError as err:
            raise MitfahrtApiError(
                f"Der lokale Mitfahrt-Server ist nicht erreichbar: {err}"
            ) from err

    # -- endpoints ----------------------------------------------------------
    async def async_health(self) -> dict[str, Any]:
        return parse_health(await self._request("/api/v1/health"))

    async def async_profiles(self) -> list[Profile]:
        return parse_profiles(await self._request("/api/v1/profiles"))

    async def async_stops(
        self,
        region_id: str,
        *,
        query: str | None = None,
        limit: int = DEFAULT_STOP_SEARCH_LIMIT,
    ) -> list[Stop]:
        params: dict[str, Any] = {
            "region": region_id,
            "limit": validate_stop_limit(limit),
        }
        if query:
            params["q"] = query.strip()
        return parse_stops(await self._request("/api/v1/stops", params))

    async def async_departures(
        self,
        region_id: str,
        stop_id: str,
        *,
        lines: str | list[str] | None = None,
        direction: str | None = None,
        limit: int = DEFAULT_DEPARTURE_LIMIT,
        now: datetime | None = None,
    ) -> DeparturesSnapshot:
        if not region_id or not stop_id:
            raise ValueError("Region und Haltestelle sind erforderlich.")
        params: dict[str, Any] = {
            "region": region_id,
            "stop_id": stop_id,
            "limit": validate_departure_limit(limit),
        }
        if lines:
            if isinstance(lines, (list, tuple, set)):
                lines_value = ",".join(str(item).strip() for item in lines if str(item).strip())
            else:
                lines_value = str(lines).strip()
            if lines_value:
                params["lines"] = lines_value
        if direction:
            params["direction"] = str(direction).strip()
        payload = await self._request("/api/v1/departures", params)
        return DeparturesSnapshot.from_api(payload, fetched_at=now)

    async def async_vehicles(
        self,
        region_id: str,
        line: str | None = None,
    ) -> Mapping[str, Any]:
        """Return the raw vehicle payload so the capability gate can inspect it."""

        params: dict[str, Any] = {"region": region_id}
        if line:
            params["line"] = str(line).strip()
        return await self._request("/api/v1/vehicles", params)

    async def async_close(self) -> None:
        # A session supplied by Home Assistant is shared and must not be
        # closed by this integration.
        if self._session is not None and self._owns_session:
            await self._session.close()
            self._session = None


__all__ = [
    "ContractError",
    "MitfahrtApiClient",
    "MitfahrtApiError",
    "Transport",
    "validate_base_url",
]

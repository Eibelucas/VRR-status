"""HTTP JSON API (stdlib ``http.server.ThreadingHTTPServer`` only).

Binds to 127.0.0.1 by default (see ``__main__``); request logging is
disabled so no query data is written to disk/logs.
"""
from __future__ import annotations

import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

from .service import MitfahrtService, NotFoundError


class MitfahrtHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, server_address, service: MitfahrtService):
        self.service = service
        super().__init__(server_address, _Handler)


def make_server(host="127.0.0.1", port=8088, service=None, config=None):
    if service is None:
        if config is None:
            raise ValueError("make_server needs a service or a config path")
        service = MitfahrtService.from_config(config)
    return MitfahrtHTTPServer((host, int(port)), service)


create_server = make_server


class _Handler(BaseHTTPRequestHandler):
    server_version = "MitfahrtServer/1"

    # -- plumbing ---------------------------------------------------------

    def log_message(self, fmt, *args):  # privacy: no request logging at all
        return

    def _send_json(self, payload, status=200):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _error(self, status, message):
        self._send_json({"schemaVersion": 1, "error": message}, status=status)

    # -- routing ------------------------------------------------------------

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = {k: v[0] for k, v in parse_qs(parsed.query).items()}
        service = self.server.service
        try:
            if path == "/api/v1/health":
                self._send_json(service.health())
            elif path == "/api/v1/profiles":
                self._send_json(service.profiles_response())
            elif path == "/api/v1/stops":
                region = query.get("region", "")
                if not region:
                    return self._error(400, "region query parameter is required")
                self._send_json(service.stops_response(
                    region, query=query.get("q", ""), limit=query.get("limit", 20)))
            elif path == "/api/v1/departures":
                region = query.get("region", "")
                stop_id = query.get("stop_id", "")
                if not region:
                    return self._error(400, "region query parameter is required")
                if not stop_id:
                    return self._error(400, "stop_id query parameter is required")
                self._send_json(service.departures_response(
                    region, stop_id,
                    lines=query.get("lines", ""),
                    direction=query.get("direction", ""),
                    limit=query.get("limit", 20),
                ))
            elif path.startswith("/api/v1/trips/"):
                trip_id = unquote(path[len("/api/v1/trips/"):])
                region = query.get("region", "")
                if not region:
                    return self._error(400, "region query parameter is required")
                if "/" in trip_id:
                    return self._error(404, "not found")
                self._send_json(service.trip_response(
                    trip_id, region, service_date=query.get("service_date") or None))
            elif path == "/api/v1/vehicles":
                region = query.get("region", "")
                if not region:
                    return self._error(400, "region query parameter is required")
                self._send_json(service.vehicles_response(
                    region, line=query.get("line", "")))
            else:
                self._error(404, "not found")
        except NotFoundError as exc:
            self._error(404, str(exc))
        except ValueError as exc:
            self._error(400, str(exc))
        except BrokenPipeError:
            pass
        except Exception as exc:  # never leak internals (or config) to clients
            self._error(500, f"internal error: {type(exc).__name__}")

    def _method_not_allowed(self):
        self._error(405, "method not allowed")

    do_POST = _method_not_allowed
    do_PUT = _method_not_allowed
    do_PATCH = _method_not_allowed
    do_DELETE = _method_not_allowed

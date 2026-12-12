"""Run from the repository root with aiohttp and tzdata installed."""
import asyncio
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import unittest

ROOT = Path(__file__).resolve().parents[4]
sys.path[:0] = [str(ROOT / p) for p in ("server", "server/tests", "homeassistant/tests")]
from test_mitfahrt_server import NOW, ServerFixture, make_server
from test_mitfahrt_ha import api


class ServerIntegration(ServerFixture):
    async def read_home_assistant(self, url):
        client = api.MitfahrtApiClient(url)
        try:
            await client.async_health()
            profile, = await client.async_profiles()
            self.assertEqual("musterstadt", profile.id)
            stops = await client.async_stops(profile.id, query="Nordbahnhof")
            stop = next(s for s in stops if s.stop_id == "origin")
            board = await client.async_departures(profile.id, stop.stop_id, limit=50, now=NOW)
            self.assertFalse(board.live_map_visible)
            self.assertTrue(any(d.booking_required for d in board.departures))
            self.assertTrue(all(d.time_state == "SCHEDULE_ONLY" and not d.cancelled for d in board.departures))
            return {"name": stop.name, "rows": [
                [d.trip_id, d.line, d.destination, d.platform_label, d.booking_required,
                 int(d.planned_at.timestamp())] for d in board.departures]}
        finally:
            await client.async_close()

    def test_clients_agree(self):
        with make_server("127.0.0.1", 0, service=self.service) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                url = f"http://127.0.0.1:{server.server_port}"
                expected = asyncio.run(self.read_home_assistant(url))
                wrapper = "gradlew.bat" if os.name == "nt" else "gradlew"
                subprocess.run([str(ROOT / wrapper), ":app:testDebugUnitTest", "--tests",
                                "*ServerRoundTripTest", "--no-build-cache"], cwd=ROOT, check=True,
                               env=dict(os.environ, MITFAHRT_TEST_URL=url,
                                        MITFAHRT_EXPECTED=json.dumps(expected)))
            finally:
                server.shutdown()
                thread.join()


if __name__ == "__main__":
    unittest.main()

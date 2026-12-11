"""CLI: ``python -m mitfahrt_server --config config.json --host 127.0.0.1 --port 8088``"""
from __future__ import annotations

import argparse
import sys

from .http_api import make_server
from .service import MitfahrtService


def main(argv=None):
    parser = argparse.ArgumentParser(prog="mitfahrt_server", description=__doc__)
    parser.add_argument("--config", required=True, help="path to the JSON profile config")
    parser.add_argument("--host", default="127.0.0.1",
                        help="bind address (default: 127.0.0.1, localhost only)")
    parser.add_argument("--port", type=int, default=8088)
    args = parser.parse_args(argv)

    service = MitfahrtService.from_config(args.config)
    server = make_server(args.host, args.port, service=service)
    print(f"Mitfahrt server listening on http://{args.host}:{server.server_address[1]}/api/v1/health",
          file=sys.stderr)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

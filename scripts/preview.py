"""Serve the standalone stage on loopback. Only the public duo/ folder is served."""

import argparse
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8080, help="Use 0 for a free port")
    args = parser.parse_args()
    stage = Path(__file__).resolve().parents[1] / "duo"
    if not (stage / "index.html").is_file():
        parser.error("Missing duo/index.html")
    handler = partial(SimpleHTTPRequestHandler, directory=str(stage))
    with ThreadingHTTPServer(("127.0.0.1", args.port), handler) as server:
        print(f"http://127.0.0.1:{server.server_port}/", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()

"""Local control panel + JSON API (http://127.0.0.1:7700).

  GET  /                       control panel
  GET  /api/status             live state (head pose, fps, tracker, screens)
  GET  /api/config             current configuration
  POST /api/config             partial config to apply live (JSON)
  POST /api/action/<name>      recenter | mode | toggle | zoom_in | zoom_out | closer | farther | save | quit
  POST /api/preset/<name>      single | big | ultrawide | triple | stack | mirror | test
  GET  /api/host               while `arcdesk host` runs: its displays, VNC ports and layout

POSTs must carry the header `X-ArcDesk: 1` (blocks drive-by requests from web
pages) and the Host header must be local (blocks DNS rebinding). The server
listens on this machine only; the phone reaches /api/host through its SSH
tunnel (Mode D). `arcdesk host` serves only the GETs: it has no panel and takes
no actions.
"""
from __future__ import annotations

import json
import logging
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from .. import config as cfgmod

log = logging.getLogger("arcdesk.control")
PANEL = Path(__file__).with_name("panel.html")
ACTIONS = {"recenter", "mode", "toggle", "zoom_in", "zoom_out", "closer", "farther", "save", "quit", "stereo"}


class ControlServer:
    def __init__(self, app, host: str = "127.0.0.1", port: int = 7700):
        self.app = app
        handler = self._make_handler()
        self.httpd = ThreadingHTTPServer((host, port), handler)
        self.httpd.daemon_threads = True
        self.url = f"http://{host}:{port}/"
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True, name="control")

    def start(self) -> None:
        self.thread.start()
        log.info("control panel: %s", self.url)

    def stop(self) -> None:
        if self.thread.is_alive():          # shutdown() waits for serve_forever, so only once it runs
            self.httpd.shutdown()
        self.httpd.server_close()

    def _make_handler(self):
        app = self.app
        allowed_hosts = {"127.0.0.1", "localhost", "[::1]"}

        class H(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                log.debug(fmt, *args)

            def _host_ok(self) -> bool:
                host = (self.headers.get("Host") or "").rsplit(":", 1)[0]
                return host in allowed_hosts

            def _send(self, code: int, body, ctype="application/json"):
                data = body if isinstance(body, bytes) else json.dumps(body).encode()
                self.send_response(code)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                if not self._host_ok():
                    return self._send(403, {"error": "bad host"})
                if self.path == "/api/host":
                    layout = getattr(app, "host_layout", None)
                    return self._send(200, layout()) if layout else self._send(404, {"error": "not hosting"})
                if self.path in ("/", "/index.html"):
                    if not hasattr(app, "post"):
                        return self._send(404, {"error": "no panel while hosting"})
                    return self._send(200, PANEL.read_bytes(), "text/html; charset=utf-8")
                if self.path == "/api/status":
                    return self._send(200, app.status())
                if self.path == "/api/config":
                    return self._send(200, app.cfg.to_dict())
                if self.path == "/api/presets":
                    return self._send(200, list(cfgmod.PRESETS))
                return self._send(404, {"error": "not found"})

            def do_POST(self):
                if not self._host_ok() or self.headers.get("X-ArcDesk") != "1":
                    return self._send(403, {"error": "forbidden"})
                if not hasattr(app, "post"):
                    return self._send(405, {"error": "no actions while hosting"})
                n = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(n) if n else b""
                try:
                    body = json.loads(raw) if raw else {}
                except ValueError:
                    return self._send(400, {"error": "bad json"})
                if self.path == "/api/config":
                    if not isinstance(body, dict):
                        return self._send(400, {"error": "expected object"})
                    app.post("apply", body)
                    return self._send(200, {"ok": True})
                if self.path.startswith("/api/action/"):
                    name = self.path.rsplit("/", 1)[1]
                    if name not in ACTIONS:
                        return self._send(404, {"error": f"unknown action {name}"})
                    app.post(name)
                    return self._send(200, {"ok": True})
                if self.path.startswith("/api/preset/"):
                    name = self.path.rsplit("/", 1)[1]
                    if name not in cfgmod.PRESETS:
                        return self._send(404, {"error": f"unknown preset {name}"})
                    screens = [vars(cfgmod.ScreenConfig(**s)) for s in cfgmod.PRESETS[name]]
                    app.post("apply", {"screens": screens})
                    return self._send(200, {"ok": True})
                return self._send(404, {"error": "not found"})

        return H


def client(action: str, port: int = 7700, body: dict | None = None, host: str = "127.0.0.1"):
    """Tiny client used by `arcdesk ctl`."""
    import urllib.request
    if action in ("status", "config"):
        req = urllib.request.Request(f"http://{host}:{port}/api/{action}")
    else:
        path = f"/api/preset/{action.split(':', 1)[1]}" if action.startswith("preset:") else \
            "/api/config" if action == "set" else f"/api/action/{action}"
        req = urllib.request.Request(f"http://{host}:{port}{path}", data=json.dumps(body or {}).encode(),
                                     headers={"X-ArcDesk": "1", "Content-Type": "application/json"},
                                     method="POST")
    with urllib.request.urlopen(req, timeout=3) as r:
        return json.loads(r.read())

"""`arcdesk host` (Android execution plan 11.1, index R§10): virtual displays for another device.

Makes the config's (or a preset's) virtual screens as real virtual displays on this computer, with
no glasses attached, so that a VNC server can serve them to the phone. Nothing is captured or drawn
here. Each display's place on the desktop and the screen's place in the room (yaw, pitch, distance,
width) make the layout: printed, written as JSON with `--json`, and served as GET /api/host (11.2).
On X11 each display also gets its own VNC server, on this machine only (11.4, `serve_x11`).

Everything is put back on exit (Ctrl+C, SIGTERM, SIGHUP, or `--run-for`), with the same guarantees
as `arcdesk run`: on macOS the arrangement is per session and macOS restores it even after a crash;
on X11 `arcdesk restore` removes what a killed run left.
"""
from __future__ import annotations

import json
import logging
import signal
import sys
import threading
import time
from pathlib import Path

from .config import Config, ScreenConfig

log = logging.getLogger("arcdesk.host")


def platform_displays(cfg: Config):
    if sys.platform == "darwin":
        from .displays.macos import MacDisplays
        return MacDisplays(cfg)
    from .displays.linux import LinuxDisplays
    return LinuxDisplays(cfg)


def layout(screens: list[ScreenConfig], made: dict, platform: str) -> dict:
    """The displays and where their screens float: what the phone needs to show them (Mode D)."""
    out = []
    for sc in screens:
        ident, (x, y, w, h) = made[sc.name]
        out.append({
            "name": sc.name, "display": ident,
            "x": x, "y": y, "w": w, "h": h, "width_px": sc.width_px, "height_px": sc.height_px,
            "yaw": sc.yaw, "pitch": sc.pitch, "distance": sc.distance, "width": sc.width,
            "curvature": sc.curvature,
            "vnc_port": None,          # filled in when the display is served (X11: 11.4; macOS: 11.3)
        })
    return {"platform": platform, "displays": out}


def describe(lay: dict) -> list[str]:
    lines = []
    for d in lay["displays"]:
        served = f", VNC on 127.0.0.1:{d['vnc_port']}" if d.get("vnc_port") else ""
        lines.append(f"{d['name']:<12} {d['width_px']}x{d['height_px']} at {d['x']},{d['y']}  "
                     f"({d['display']})  yaw {d['yaw']:g} pitch {d['pitch']:g}, {d['width']:g} m wide at {d['distance']:g} m{served}")
    return lines


class HostApi:
    """What the control server serves while hosting (11.2): GET /api/host, /api/status and
    /api/config; no panel, no actions (it has no `post`)."""

    def __init__(self, cfg: Config):
        self.cfg = cfg
        self.layout: dict | None = None

    def host_layout(self) -> dict:
        return self.layout or {"platform": None, "displays": []}

    def status(self) -> dict:
        return {"hosting": self.layout is not None, "displays": len(self.host_layout()["displays"])}


def run(cfg: Config, run_for: float = 0.0, json_path: str | None = None, displays=None, serve: bool = True,
        vnc: bool = True, vnc_port: int = 5901) -> int:
    screens = [s for s in cfg.screens if s.source == "virtual"]
    if not screens:
        print("no virtual screens to host: use --preset (e.g. triple) or screens with \"source\": \"virtual\"",
              file=sys.stderr)
        return 2
    names = [s.name for s in screens]
    if len(set(names)) != len(names):
        print(f"screen names must differ: {names}", file=sys.stderr)
        return 2
    stop = threading.Event()
    old = {}

    def on_signal(sig, _frame):
        log.info("%s: putting the displays back", signal.Signals(sig).name)
        stop.set()

    for sig in (signal.SIGINT, signal.SIGTERM, getattr(signal, "SIGHUP", None)):
        if sig is not None:
            old[sig] = signal.signal(sig, on_signal)
    api, server = HostApi(cfg), None
    if serve:
        from .control.server import ControlServer
        try:
            # first, so that a busy port changes nothing
            server = ControlServer(api, cfg.control_host, cfg.control_port)
        except OSError as e:
            print(f"arcdesk host: the API can't listen on {cfg.control_host}:{cfg.control_port} ({e}); "
                  "use --port, or --no-api", file=sys.stderr)
            return 1
    d = displays or platform_displays(cfg)
    servers = None
    try:
        try:
            made = d.create_virtual(screens)
        except RuntimeError as e:
            print(f"arcdesk host: {e}", file=sys.stderr)
            return 1
        lay = layout(screens, made, "macos" if sys.platform == "darwin" else "x11")
        if vnc and lay["platform"] == "x11":
            from . import serve_x11
            if serve_x11.available():
                servers = serve_x11.X11Vnc(vnc_port)
                try:
                    ports = servers.start(lay["displays"])
                except RuntimeError as e:
                    print(f"arcdesk host: {e}", file=sys.stderr)
                    return 1
                for disp in lay["displays"]:
                    disp["vnc_port"] = ports[disp["name"]]
                lay["vnc_host"] = "127.0.0.1"
            else:
                print("x11vnc is not installed, so the displays aren't served (vnc_port stays null); "
                      "install it (e.g. `sudo apt install x11vnc`) or point your own VNC server at them")
        elif vnc and lay["platform"] == "macos":
            from . import serve_mac
            servers = serve_mac.MacVnc(vnc_port)
            try:
                ports = servers.start(lay["displays"])
            except RuntimeError as e:
                print(f"arcdesk host: {e}", file=sys.stderr)
                return 1
            for disp in lay["displays"]:
                disp["vnc_port"] = ports[disp["name"]]
            lay["vnc_host"] = "127.0.0.1"
        api.layout = lay
        if server:
            server.start()
            print(f"layout for the phone: {server.url}api/host (this machine only; the phone uses its SSH tunnel)")
        for ln in describe(lay):
            print(ln)
        if json_path:
            Path(json_path).write_text(json.dumps(lay, indent=1) + "\n")
        print("hosting; Ctrl+C puts the displays back" + (f" (or in {run_for:g} s)" if run_for else ""), flush=True)
        end = time.monotonic() + run_for if run_for > 0 else None
        while not stop.wait(0.25):       # short waits: a signal always gets through
            if end is not None and time.monotonic() >= end:
                break
        return 0
    finally:
        if server:
            server.stop()
        if servers:
            servers.stop()
        d.close()
        for sig, h in old.items():
            signal.signal(sig, h)
        print("displays put back", flush=True)

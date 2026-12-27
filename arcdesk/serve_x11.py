"""Serving `arcdesk host`'s displays on X11 (Android execution plan 11.4, index R§10).

One `x11vnc -clip WxH+X+Y` per display, each on its own port (5901, 5902, ... by default), so the
phone gets every display as its own surface. The servers listen on this machine only
(`-localhost`) and ask no password: the phone reaches them through its SSH tunnel, which is the
access control, as for the control server. They are stopped when hosting ends.
"""
from __future__ import annotations

import logging
import os
import shutil
import socket
import subprocess
import time

log = logging.getLogger("arcdesk.host")


def available() -> bool:
    return shutil.which("x11vnc") is not None


def port_free(port: int) -> bool:
    """Nothing listens on the port. Connections a stopped server left in TIME_WAIT (the phone was
    connected a moment ago) don't count: x11vnc binds with SO_REUSEADDR, and so does this test."""
    with socket.socket() as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("127.0.0.1", port))
            return True
        except OSError:
            return False


def listening(port: int) -> bool:
    with socket.socket() as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", port)) == 0


class X11Vnc:
    def __init__(self, base_port: int = 5901):
        self.base_port = base_port
        self.procs: list[subprocess.Popen] = []

    def start(self, displays: list[dict], timeout: float = 15.0) -> dict[str, int]:
        """Serves each display (name, x, y, w, h); returns name -> port. Raises RuntimeError, with
        nothing left running, when a port is taken or a server doesn't come up."""
        ports = {d["name"]: self.base_port + i for i, d in enumerate(displays)}
        busy = [p for p in ports.values() if not port_free(p)]
        if busy:
            raise RuntimeError(f"VNC port(s) {busy} already in use; choose another --vnc-port")
        try:
            for d in displays:
                cmd = ["x11vnc", "-display", os.environ.get("DISPLAY", ":0"),
                       "-clip", f"{d['w']}x{d['h']}+{d['x']}+{d['y']}", "-rfbport", str(ports[d["name"]]),
                       "-localhost", "-nopw", "-forever", "-shared", "-quiet", "-desktop", f"ArcDesk {d['name']}"]
                self.procs.append(subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            end = time.monotonic() + timeout
            waiting = set(ports.values())
            while waiting and time.monotonic() < end:
                dead = [p for p in self.procs if p.poll() is not None]
                if dead:
                    raise RuntimeError(f"x11vnc exited with {dead[0].returncode}")
                waiting = {p for p in waiting if not listening(p)}
                time.sleep(0.1)
            if waiting:
                raise RuntimeError(f"x11vnc did not start listening on {sorted(waiting)}")
        except BaseException:
            self.stop()
            raise
        for name, port in ports.items():
            log.info("serving %s on 127.0.0.1:%d", name, port)
        return ports

    def stop(self) -> None:
        for p in self.procs:
            if p.poll() is None:
                p.terminate()
        for p in self.procs:
            try:
                p.wait(5)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait(5)
        self.procs.clear()

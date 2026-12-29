#!/usr/bin/env python3
"""Execution plan 5.11: VNC and SSH servers on the network show in the Hosts tab, can be added
with a tap, and a host with a MAC address gets a Wake-on-LAN packet before each connection.

In the emulator, the app's mDNS queries reach the Mac's Bonjour (answers come back), but what the
emulator itself announces doesn't get out. So the check advertises from the Mac:
  - `dns-sd -P` advertises a test VNC server (`_rfb._tcp`) whose address is 10.0.2.2, the Mac as
    the emulator reaches it. Behind it, the Docker VNC server listens on 127.0.0.1 only, so
    nothing new is opened to the network.
  - The Mac's own Screen Sharing, if it is on, is reported too: it shows with the Mac's network
    address, as it would on a phone on the same Wi-Fi.
The test server is added from the Hosts tab with a Wake-on-LAN MAC address and a password. A
screen is pointed at it on the panel, and it connects. A UDP listener on the Mac's port 9 must
catch the magic packet, which comes before the connection and again from the Wake button. Leaving
the tab stops the looking. After a restart the host is still there and connects again.

  .venv/bin/python android/testinfra/device/check-discovery.py --out /tmp/c511    # from the repo root; needs Docker
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
import secrets as rnd
import socket
import string
import subprocess
import sys
import threading
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent


def _load(name: str, file: str):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


cp = _load("check_panel", "check-panel.py")
cr = cp.cr
PKG = cr.PKG
VNC = "arcdesk-discovery-vnc"
PORT = 5999
MAC = "02:00:5e:10:00:a1"


def magic(mac: str) -> bytes:
    b = bytes.fromhex(mac.replace(":", ""))
    return b"\xff" * 6 + b * 16


class Listener:
    """Catches UDP packets sent to the Mac's port 9 (Wake-on-LAN)."""

    def __init__(self):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.bind(("0.0.0.0", 9))
        self.sock.settimeout(0.2)
        self.got: list[tuple[float, str, bytes]] = []
        self.running = True
        self.thread = threading.Thread(target=self.run, daemon=True)
        self.thread.start()

    def run(self):
        while self.running:
            try:
                data, addr = self.sock.recvfrom(512)
                self.got.append((time.time(), addr[0], data))
            except socket.timeout:
                pass

    def close(self):
        self.running = False
        self.thread.join()
        self.sock.close()


def lines(prefix: str) -> list[dict]:
    out = []
    for ln in cr.status()["lines"]:
        if ln.startswith(prefix):
            out.append(dict(p.split("=", 1) for p in ln.split() if "=" in p))
    return out


def wait(what: str, ok, seconds: float = 20):
    end = time.time() + seconds
    while time.time() < end:
        r = ok()
        if r:
            return r
        time.sleep(0.3)
    raise SystemExit(f"timed out waiting for {what}")


def vnc_line(host: str) -> dict | None:
    return next((d for d in lines("vnc=") if d.get("vnc") == host), None)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c511"))
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    suffix = "".join(rnd.choice(string.ascii_lowercase + string.digits) for _ in range(4))
    name = f"ArcDesk-check-{suffix}"
    host_id = name.lower()
    pw = "".join(rnd.choice(string.ascii_letters + string.digits) for _ in range(8))
    result: dict = {"service": name}
    ok = True

    cp.docker("rm", "-f", VNC, check=False)
    os.environ["VNC_PASSWORD"] = pw
    cp.docker("run", "--rm", "-d", "--name", VNC, "-p", f"127.0.0.1:{PORT}:5901", "-e", "VNC_PASSWORD", "arcdesk-vnc-test")
    adv = subprocess.Popen(["dns-sd", "-P", name, "_rfb._tcp", "local.", str(PORT), f"{host_id}.local.", "10.0.2.2"],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    wol = Listener()
    try:
        # a clean app with one test-pattern screen and no hosts
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cfg = {"mode": "anchored", "screens": [{"name": "Found", "source": "test", "distance": 1.6, "width": 1.0}]}
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --ez still true --es tab hosts")
        t0 = time.time()
        found = wait("the test server to be found and resolved", lambda: next(
            (d for d in lines("found ") if d.get("name") == name and d.get("address") != "-"), None), 30)
        took = time.time() - t0
        others = [d for d in lines("found ") if d.get("name") != name]
        print(f"found {name}: {found['kind']} {found['address']}:{found['port']} after {took:.1f} s")
        print(f"also found: {[(d['name'], d['type'], d['address'], d['port']) for d in others] or 'nothing'}")
        ok &= found["kind"] == "vnc" and found["address"] == "10.0.2.2" and found["port"] == str(PORT)
        result["found"] = {"address": found["address"], "port": found["port"], "seconds": round(took, 1),
                           "others": [{k: d[k] for k in ("name", "type", "address", "port")} for d in others]}

        # add it from the list: the form starts filled in
        v = wait("the found row", lambda: (lambda v: v if any(t.startswith("found.") and v[t]["state"].startswith(name) for t in v) else None)(cp.ui(tab="hosts")))
        row = next(t for t in v if t.startswith("found.") and not t.endswith(".add") and v[t]["state"].startswith(name))
        cp.tap(v, row + ".add")
        v = cp.ui(tab="hosts", show="form.wol")
        prefilled = {f: v[f"form.{f}"]["state"] for f in ("id", "kind", "address", "port")}
        print(f"form filled in: {prefilled}")
        ok &= prefilled == {"id": host_id, "kind": "vnc", "address": "10.0.2.2", "port": str(PORT)}
        cp.tap(v, "form.wol")
        cr.shell(f"input text {MAC}")
        v = cp.ui(tab="hosts", show="form.save")
        cp.tap(v, "form.save")
        time.sleep(1)
        saved = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        h = next((x for x in saved.get("hosts", []) if x["id"] == host_id), None)
        print(f"saved host: {h}")
        ok &= h is not None and h.get("address") == "10.0.2.2" and h.get("port") == PORT and h.get("wol_mac") == MAC
        v = cp.ui(tab="hosts")
        gone = not any(t.startswith("found.") and v[t]["state"].startswith(name) for t in v)
        print(f"no longer offered once saved: {gone}")
        ok &= gone

        # its password, then a screen pointed at it
        v = cp.ui(tab="hosts", show=f"host.{host_id}.password")
        cp.tap(v, f"host.{host_id}.password")
        cr.shell(f"input text {pw}")
        v = cp.ui(tab="hosts", show=f"host.{host_id}.password.save")
        cp.tap(v, f"host.{host_id}.password.save")
        time.sleep(1)
        packets_before = len(wol.got)
        v = cp.ui(tab="panel", show="screen.source")
        cp.tap(v, "screen.source")
        cr.shell("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
        cr.shell(f"input text vnc:{host_id}")
        cr.shell("input keyevent KEYCODE_ENTER")
        wait("a connection", lambda: (vnc_line(host_id) or {}).get("connected") == "true", 30)
        t_conn = time.time()
        packets = [(t, a, d) for t, a, d in wol.got[packets_before:]]
        right = [p for p in packets if p[2] == magic(MAC)]
        print(f"connected to {host_id}; Wake-on-LAN packets before it: {len(right)} of {len(packets)} received"
              f" (from {sorted({a for _, a, _ in packets})})")
        ok &= bool(right) and right[0][0] <= t_conn
        cp.cv.write_png(args.out / "glasses.png", cr.screenshot(cr.status(), (1920, 1080)))
        # the Wake button sends one whenever it is tapped
        n = len(wol.got)
        v = cp.ui(tab="hosts", show=f"host.{host_id}.wake")
        cp.tap(v, f"host.{host_id}.wake")
        woke = wait("the Wake button's packet", lambda: any(d == magic(MAC) for _, _, d in wol.got[n:]), 5)
        sent = next((d for d in lines("wol ") if d.get("host") == host_id), {})
        print(f"Wake button: packet received {bool(woke)}; the app counts {sent.get('sent')} sent")
        ok &= bool(woke) and int(sent.get("sent", 0)) >= 2
        (args.out / "phone-hosts.png").write_bytes(cr.adb("exec-out", "screencap", "-p"))

        # leaving the tab stops the looking
        cp.ui(tab="panel")
        stopped = wait("discovery to stop", lambda: any(d.get("running") == "false" for d in lines("discovery ")), 10)
        print(f"discovery stopped after leaving the tab: {bool(stopped)}")
        ok &= bool(stopped)

        # after a restart: the host is kept, woken and connected again
        n = len(wol.got)
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --ez still true --es tab panel")
        wait("a connection after the restart", lambda: (vnc_line(host_id) or {}).get("connected") == "true", 30)
        again = any(d == magic(MAC) for _, _, d in wol.got[n:])
        print(f"after a restart: connected, woken first: {again}")
        ok &= again
        result |= {"prefilled": prefilled, "saved": h, "wol_packets": len(right), "wake_button": bool(woke),
                   "discovery_stops": bool(stopped), "restart": again}
    finally:
        wol.close()
        adv.terminate()
        cp.docker("rm", "-f", VNC, check=False)
    result["pass"] = bool(ok)
    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

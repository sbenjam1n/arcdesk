#!/usr/bin/env python3
"""Execution plan 12.5 (the fallback ladder's L7): looking round the workspace without head tracking.

Three web screens, red, green and blue, at yaw -38, 0 and 38 (pages served from this machine's
loopback, which the emulator reaches as 10.0.2.2). The emulator has no glasses, so nothing steers
the view until the phone does. The colour at the middle of the glasses' picture says where the
view points. Checks:
  - straight ahead: green;
  - look mode: one finger on the trackpad turns the view by 0.25 degrees a dp. A drag right turns it to
    the blue screen, a drag left past the middle to the red one. Taps still click, and the pointer
    doesn't move;
  - recenter: straight ahead again;
  - a three-finger swipe (raw multi-touch through the emulator console) moves focus to the next
    screen, and the view turns straight to it: blue, then red, wrapping round;
  - the panel's "Steer by tilting the phone" sets the tracker to `phone`. The emulator's virtual
    gyroscope turning at 0.5 rad/s turns the view at 28.6 degrees a second, the right way. A swipe
    then moves focus but doesn't turn the view: the phone steers.

  .venv/bin/python android/testinfra/device/check-look.py --out /tmp/c125      # from the repo root
"""
from __future__ import annotations

import argparse
import functools
import http.server
import importlib.util
import json
import math
import sys
import tempfile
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
cr, cv = cp.cr, cp.cv
PKG = cr.PKG
COLOURS = {"red": (255, 0, 0), "green": (0, 255, 0), "blue": (0, 0, 255)}
SCREENS = [("Left", -38.0, "red"), ("Center", 0.0, "green"), ("Right", 38.0, "blue")]
DEG_PER_DP = 0.25
SYN = "EV_SYN:0:0"          # SYN_REPORT (the console has no aliases for EV_SYN's codes)


def emu(*args: str) -> str:
    return cr.adb("emu", *args).decode().strip()


def status() -> dict:
    return cr.status()


def pan(s: dict) -> tuple[float, float, int]:
    ln = next(ln for ln in s["lines"] if ln.startswith("pan "))
    kv = dict(p.split("=", 1) for p in ln.split()[1:])
    return float(kv["yaw"]), float(kv["pitch"]), int(kv["turns"])


def phone_line(s: dict) -> dict:
    ln = next((ln for ln in s["lines"] if ln.startswith("phoneTracker ")), "")
    return dict(p.split("=", 1) for p in ln.split()[1:] if "=" in p)


def centre_colour() -> str:
    """The name of the colour nearest the middle of the glasses' picture (or what it is, if none is near)."""
    img = cr.screenshot(cr.status(), (1920, 1080))
    mid = img[520:560, 940:980, :3].reshape(-1, 3).mean(axis=0)
    name, d = min(((n, math.dist(mid, c)) for n, c in COLOURS.items()), key=lambda x: x[1])
    return name if d < 60 else f"rgb{tuple(int(v) for v in mid)}"


def until(what: str, fn, timeout: float = 20):
    end = time.time() + timeout
    while time.time() < end:
        v = fn()
        if v:
            return v
        time.sleep(0.3)
    raise SystemExit(f"timed out waiting for {what}")


class Touch:
    """Raw multi-touch on the emulator's screen through its console (adb's `input` has one finger)."""

    def __init__(self) -> None:
        w, h = (int(v) for v in cr.shell("wm size").split()[-1].split("x"))
        self.sx, self.sy = 32767 / w, 32767 / h
        self.ids = 100

    def send(self, fingers: list[tuple[float, float]] | None, slots: int) -> None:
        ev = []
        for i in range(slots):
            ev += [f"EV_ABS:ABS_MT_SLOT:{i}"]
            if fingers is None:
                ev += ["EV_ABS:ABS_MT_TRACKING_ID:-1"]
            else:
                x, y = fingers[i]
                ev += [f"EV_ABS:ABS_MT_POSITION_X:{round(x * self.sx)}", f"EV_ABS:ABS_MT_POSITION_Y:{round(y * self.sy)}",
                       "EV_ABS:ABS_MT_PRESSURE:200"]
        emu("event", "send", *ev, SYN)

    def swipe(self, points: list[tuple[float, float]], dx: float, steps: int = 8) -> None:
        """Puts len(points) fingers down at [points], moves them all [dx] px across, and lifts them."""
        ev = []
        for i, (x, y) in enumerate(points):
            self.ids += 1
            ev += [f"EV_ABS:ABS_MT_SLOT:{i}", f"EV_ABS:ABS_MT_TRACKING_ID:{self.ids}",
                   f"EV_ABS:ABS_MT_POSITION_X:{round(x * self.sx)}", f"EV_ABS:ABS_MT_POSITION_Y:{round(y * self.sy)}",
                   "EV_ABS:ABS_MT_PRESSURE:200"]
        emu("event", "send", *ev, SYN)
        for k in range(1, steps + 1):
            self.send([(x + dx * k / steps, y) for x, y in points], len(points))
            time.sleep(0.03)
        lift = []
        for i in range(len(points)):
            lift += [f"EV_ABS:ABS_MT_SLOT:{i}", "EV_ABS:ABS_MT_TRACKING_ID:-1"]
        emu("event", "send", *lift, SYN)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c125"))
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    result: dict = {}
    ok = True

    def check(name: str, passed, detail="") -> None:
        nonlocal ok
        passed = bool(passed)
        ok &= passed
        result[name] = {"pass": passed, "detail": detail}
        print(f"{name}: {passed}{f' ({detail})' if detail != '' else ''}")

    site = Path(tempfile.mkdtemp(prefix="arcdesk-look-"))
    for name in COLOURS:
        hexc = "#" + "".join(f"{v:02x}" for v in COLOURS[name])
        (site / f"{name}.html").write_text(f"<html><head><title>{name}</title></head><body style='margin:0;background:{hexc}'></body></html>")

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a) -> None:
            pass

    httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Quiet, directory=str(site)))
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    port = httpd.server_address[1]
    try:
        cfg = {"mode": "anchored", "tracker": "auto", "screens": [
            {"name": n, "source": f"web:http://10.0.2.2:{port}/{c}.html", "yaw": y, "distance": 1.6, "width": 1.0} for n, y, c in SCREENS]}
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        emu("sensor", "set", "gyroscope", "0:0:0")
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es tab input")
        until("the three pages", lambda: sum(1 for ln in status()["lines"] if ln.startswith("web ") and "webProgress=100" in ln
                                             and "webFrames=0" not in ln) == 3, 40)
        time.sleep(1)
        density = int(cr.shell("wm density").split()[-1]) / 160
        check("straight ahead: the middle screen", centre_colour() == "green" and pan(status())[:2] == (0.0, 0.0), centre_colour())

        # ---- look mode: a drag turns the view
        v = cp.ui(tab="input", show="input.look")
        cp.tap(v, "input.look")
        v = cp.ui(tab="input", show="input.trackpad")
        check("the Look button switches the trackpad to looking", v["input.look"]["state"] == "Pointer", v["input.look"]["state"])
        t = v["input.trackpad"]
        cx, cy = t["x"] + t["w"] // 2, t["y"] + t["h"] // 2
        moves0 = int(status().get("moves", 0))
        dx = round(38.0 / DEG_PER_DP * density)
        cr.shell(f"input swipe {cx - dx // 2} {cy} {cx + dx - dx // 2} {cy} 800")
        until("the turn", lambda: (lambda st: st if pan(st)[0] > 30 else None)(status()), 5)
        time.sleep(0.5)
        yaw, pitch, _ = pan(status())
        want = dx / density * DEG_PER_DP
        check("a drag right turns the view right, to the right screen", abs(yaw - want) < 1.0 and centre_colour() == "blue",
              f"{dx} px: yaw {yaw:.1f} (want {want:.1f}), pitch {pitch:.1f}, middle {centre_colour()}")
        cr.shell(f"input swipe {cx + dx} {cy} {cx - dx} {cy} 1200")
        time.sleep(1)
        yaw, _, _ = pan(status())
        check("a drag left past the middle: the left screen", abs(yaw + want) < 1.5 and centre_colour() == "red",
              f"yaw {yaw:.1f}, middle {centre_colour()}")
        cr.shell(f"input swipe {cx} {cy + 150} {cx} {cy - 150} 600")
        time.sleep(0.5)
        _, pitch, _ = pan(status())
        wantp = 300 / density * DEG_PER_DP
        check("a drag up looks up", abs(pitch - wantp) < 1.0, f"pitch {pitch:.1f} (want {wantp:.1f})")
        check("looking doesn't move the pointer", int(status().get("moves", 0)) == moves0, f"moves {moves0} -> {status().get('moves')}")

        # ---- recenter
        v = cp.ui(tab="panel", show="action.recenter")
        cp.tap(v, "action.recenter")
        time.sleep(1)
        check("recenter: straight ahead again", pan(status())[:2] == (0.0, 0.0) and centre_colour() == "green", centre_colour())

        # ---- three-finger swipes: focus moves and the view turns to it
        v = cp.ui(tab="input", show="input.trackpad")
        t = v["input.trackpad"]
        cx, cy = t["x"] + t["w"] // 2, t["y"] + t["h"] // 2
        touch = Touch()
        seen = []
        for _ in range(2):
            turns0 = pan(status())[2]
            touch.swipe([(cx + 50, cy - 120), (cx + 150, cy), (cx + 250, cy + 120)], -350)
            until("the swipe", lambda: (lambda x: x if pan(x)[2] > turns0 else None)(status()), 5)
            time.sleep(0.6)
            st = status()
            seen.append((st.get("focusName"), pan(st)[0], centre_colour()))
        check("a three-finger swipe turns the view to the next screen, wrapping round",
              [(f, y, c) for f, y, c in seen] == [("Right", 38.0, "blue"), ("Left", -38.0, "red")], seen)
        cv.write_png(args.out / "glasses-left.png", cr.screenshot(cr.status(), (1920, 1080)))

        # ---- the phone's own motion sensor
        v = cp.ui(tab="panel", show="action.recenter")
        cp.tap(v, "action.recenter")
        v = cp.ui(tab="panel", show="chip.tracking")
        cp.tap(v, "chip.tracking")
        v = cp.ui(tab="panel", show="global.phone_tracker")
        cp.tap(v, "global.phone_tracker")
        until("the phone's sensor", lambda: (lambda x: x if phone_line(x).get("connected") == "true"
                                                   and int(phone_line(x).get("samples", 0)) > 300 else None)(status()), 15)
        saved = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        check("the panel's checkbox steers by the phone", saved.get("tracker") == "phone", f"tracker {saved.get('tracker')}")
        time.sleep(1.5)                     # the steering recenters after its first 200 samples
        y0 = float(phone_line(status())["yaw"])
        emu("sensor", "set", "gyroscope", "0:-0.5:0")       # turning right
        time.sleep(0.5)
        a, ta = float(phone_line(status())["yaw"]), time.monotonic()
        time.sleep(1.0)
        b, tb = float(phone_line(status())["yaw"]), time.monotonic()
        emu("sensor", "set", "gyroscope", "0:0:0")
        rate = (b - a) / (tb - ta)
        check("the phone turning right at 0.5 rad/s turns the view right at about 28.6 degrees a second",
              24 < rate < 33, f"{rate:.1f} degrees a second, from yaw {y0:.1f}")
        v = cp.ui(tab="input", show="input.trackpad")     # back to the trackpad
        time.sleep(0.5)
        before = status()
        turns0, focus0 = pan(before)[2], before.get("focusName")
        touch.swipe([(cx + 50, cy - 120), (cx + 150, cy), (cx + 250, cy + 120)], -350)
        time.sleep(1)
        after = status()
        check("with the phone steering, a swipe moves focus but doesn't turn the view",
              pan(after)[2] == turns0 and after.get("focusChanges") != before.get("focusChanges"),
              f"focus {focus0} -> {after.get('focusName')}, turns {turns0} -> {pan(after)[2]}")
        cv.write_png(args.out / "glasses-phone.png", cr.screenshot(cr.status(), (1920, 1080)))
        result["phone"] = phone_line(after)
    finally:
        emu("sensor", "set", "gyroscope", "0:0:0")
        cr.shell(f"am force-stop {PKG}")
        httpd.shutdown()
    (args.out / "result.json").write_text(json.dumps(result, indent=1) + "\n")
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

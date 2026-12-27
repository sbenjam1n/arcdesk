#!/usr/bin/env python3
"""Execution plan 5.5 (rung C-4, metric MT-13): desktop ArcDesk's IMU bridge steers the app live.

Starts `arcdesk imu-bridge` on this machine and points the app at it. The emulator reaches the
computer directly at 10.0.2.2; `--adb-reverse` goes through `adb reverse tcp:7701 tcp:7701` instead.
The app's status is read about four times a second, and these are checked:
  - samples arrive at the tracker's rate (at least 90% of 500 Hz);
  - MT-13: the round trip through the bridge (the app's pings) is at most 10 ms at the 95th
    percentile;
  - with the simulator (`--tracker sim:golden`, the default: still for 2 s, then a look-around of up
    to 40 degrees, then still) the view turns the way the simulated head does. Between any two
    readings at least 2 s apart, the app's rotation must match the simulator's true rotation within
    2.5 degrees (95% of pairs). The recenter reference cancels out of that comparison. The app is
    connected before the bridge starts, so its filter sees the still start, as it would see the
    wearer keeping still at startup. (Connected mid-motion, the filter can take a slow steady turn
    for gyro bias; see the execution plan's v1.23 snapshot.);
  - with real glasses (`--tracker auto --guided`) the person wearing them is asked to look left,
    right, up and down, and the view must turn the right way each time.
Results go to --out.

  .venv/bin/python android/testinfra/device/check-bridge.py --out /tmp/c4              # from the repo root
  .venv/bin/python android/testinfra/device/check-bridge.py --out /tmp/c4 --tracker auto --guided
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
import os
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)
sys.path.insert(0, str(cr.REPO))

from arcdesk.devices.sim import angles  # noqa: E402
from arcdesk.math3d import q_angle, q_conj, q_from_yaw_pitch_roll, q_mul  # noqa: E402

PKG = cr.PKG
PORT = 7701
MIN_RATE = 0.9 * 500
MAX_RTT_P95_MS = 10.0
MAX_ROTATION_ERROR_DEG = 2.5
PREDICT_S = 0.016           # the pose controller predicts this far ahead (config default)


def reading() -> dict | None:
    s = cr.status()
    if "q" not in s or s.get("connected") != "true":
        return None
    return {"t": time.time(), "tDev": float(s["tDev"]), "q": tuple(float(v) for v in s["q"].split(",")),
            "yaw": float(s["yaw"]), "pitch": float(s["pitch"]), "samples": int(s["samples"]),
            "rttP50Ms": float(s["rttP50Ms"]), "rttP95Ms": float(s["rttP95Ms"]), "rtts": int(s["rtts"])}


def sim_truth(motion: str, t: float):
    yaw, pitch = angles(motion, t)
    return q_from_yaw_pitch_roll(yaw, pitch)


def rotation_check(rs: list[dict], motion: str) -> dict:
    """The app's rotation between readings against the simulator's, with the reference cancelled."""
    errors, sizes = [], []
    for i, a in enumerate(rs):
        for b in rs[i + 1:]:
            if b["tDev"] - a["tDev"] < 2.0:
                continue
            d_app = q_mul(q_conj(a["q"]), b["q"])
            d_true = q_mul(q_conj(sim_truth(motion, a["tDev"] + PREDICT_S)), sim_truth(motion, b["tDev"] + PREDICT_S))
            errors.append(math.degrees(q_angle(d_app, d_true)))
            sizes.append(math.degrees(q_angle(d_true, (1.0, 0.0, 0.0, 0.0))))
    errors.sort()
    p95 = errors[int(0.95 * (len(errors) - 1))] if errors else float("nan")
    return {"pairs": len(errors), "error_p50_deg": round(errors[len(errors) // 2], 2) if errors else None,
            "error_p95_deg": round(p95, 2), "largest_rotation_deg": round(max(sizes), 1) if sizes else 0,
            "pass": bool(errors) and p95 <= MAX_ROTATION_ERROR_DEG and max(sizes) >= 20}


def guided(seconds_each: float = 3.0) -> dict:
    """Ask the wearer to look around; the view must turn the right way each time."""
    steps = [("straight ahead", None), ("LEFT", ("yaw", +1)), ("straight ahead", None), ("RIGHT", ("yaw", -1)),
             ("straight ahead", None), ("UP", ("pitch", +1)), ("straight ahead", None), ("DOWN", ("pitch", -1))]
    out, base = [], None
    for where, want in steps:
        print(f"\n>>> Look {where} and hold it...", flush=True)
        time.sleep(seconds_each)
        r = reading()
        if r is None:
            return {"pass": False, "error": "the bridge disconnected"}
        if want is None:
            base = r
            continue
        axis, sign = want
        moved = r[axis] - base[axis]
        ok = moved * sign >= 10.0 if axis == "yaw" else moved * sign >= 6.0
        out.append({"look": where, axis: round(moved, 1), "pass": ok})
        print(f"    {axis} moved {moved:+.1f} degrees: {'ok' if ok else 'WRONG WAY or too little'}", flush=True)
    return {"steps": out, "pass": all(s["pass"] for s in out)}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--tracker", default="sim:golden", help="passed to arcdesk imu-bridge (sim:golden, sim:sweep, auto, rayneo, xreal)")
    ap.add_argument("--seconds", type=float, default=11, help="how long to read the app's view")
    ap.add_argument("--adb-reverse", action="store_true", help="connect through adb reverse instead of 10.0.2.2")
    ap.add_argument("--guided", action="store_true", help="real glasses: ask the wearer to look around")
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device"))
    os.environ["ANDROID_SERIAL"] = serial
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    if a.adb_reverse or not serial.startswith("emulator-"):
        cr.adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        address = f"127.0.0.1:{PORT}"
    else:
        address = f"10.0.2.2:{PORT}"
    duration = a.seconds + (40 if a.guided else 0) + 15
    stay = cr.shell("settings get global stay_on_while_plugged_in").strip()
    result: dict = {"device": serial, "tracker": a.tracker, "address": address}
    bridge = None
    try:
        cr.shell("svc power stayon true")
        cr.shell("run-as dev.arcdesk.app rm -f files/config.json")      # defaults: anchored
        # the app first: it retries every 250 ms, so it is connected when the first samples come
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es bridge {address}")
        time.sleep(2)
        bridge = subprocess.Popen([sys.executable, "-m", "arcdesk", "imu-bridge", "--tracker", a.tracker, "--port",
                                   str(PORT), "--seconds", str(duration)], cwd=cr.REPO, stdout=subprocess.DEVNULL,
                                  stderr=open(out / "bridge.log", "w"))
        deadline = time.time() + 30
        first = None
        while time.time() < deadline and first is None:
            first = reading()
            time.sleep(0.3)
        if first is None:
            raise SystemExit("the app didn't connect:\n" + "\n".join(cr.status().get("lines", [])))
        if bridge.poll() is not None:
            raise SystemExit(f"arcdesk imu-bridge exited: {(out / 'bridge.log').read_text()}")
        if first["tDev"] > 1.0:
            raise SystemExit(f"the app connected late, at {first['tDev']:.2f} s of the bridge's stream")
        time.sleep(1.0)                                     # past the 200-sample settling and recenter
        rs = []
        t_end = time.time() + a.seconds
        while time.time() < t_end:
            r = reading()
            if r:
                rs.append(r)
            time.sleep(0.25)
        last = rs[-1]
        rate = (last["samples"] - rs[0]["samples"]) / (last["tDev"] - rs[0]["tDev"]) if len(rs) > 1 else 0
        (out / "readings.json").write_text(json.dumps(rs) + "\n")
        result.update(readings=len(rs), sample_rate_hz=round(rate, 1), rtt_p50_ms=last["rttP50Ms"],
                      rtt_p95_ms=last["rttP95Ms"], rtt_count=last["rtts"])
        ok = rate >= MIN_RATE and last["rttP95Ms"] <= MAX_RTT_P95_MS
        print(f"samples {rate:.0f}/s, round trip p50 {last['rttP50Ms']} ms, p95 {last['rttP95Ms']} ms"
              f" ({last['rtts']} pings) via {address}")
        if a.tracker.startswith("sim:"):
            rot = rotation_check(rs, a.tracker.split(":", 1)[1])
            result["rotation"] = rot
            ok &= rot["pass"]
            print(f"rotation against the simulator: {rot}")
        if a.guided:
            g = guided()
            result["guided"] = g
            ok &= g["pass"]
        result["pass"] = ok
    finally:
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true")    # drop the bridge
        cr.shell(f"settings put global stay_on_while_plugged_in {stay}")
        if bridge:
            bridge.terminate()
        if address.startswith("127.0.0.1"):
            cr.adb("reverse", "--remove", f"tcp:{PORT}")
    (out / "results.json").write_text(json.dumps(result, indent=1) + "\n")
    print("PASS" if result.get("pass") else "FAIL")
    return 0 if result.get("pass") else 1


if __name__ == "__main__":
    sys.exit(main())

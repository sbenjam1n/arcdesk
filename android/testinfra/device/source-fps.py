#!/usr/bin/env python3
"""Execution plan 5.3: does a source updating random rectangles hold the display's frame rate?

The app draws the config's screens (three by default) with each synthetic source in turn, and the
frame rate is measured over --seconds from the render thread's frame counter:
  - still:   the test pattern, uploaded once (the baseline: rendering alone);
  - pattern: the pattern with its moving marker, one strip uploaded per change;
  - random:  24 random rectangles of up to 240x240 px per update, about 60 updates a second, on
             every screen, through the PBO ring;
  - surface: the pattern drawn into a Surface each frame and sampled as an external texture.
It passes when `random` keeps at least 95% of the baseline's frame rate. Results go to --out.

  .venv/bin/python android/testinfra/device/source-fps.py --out /tmp/fps     # from the repo root
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
ADB = os.environ.get("ADB") or str(Path.home() / "Library/Android/sdk/platform-tools/adb")
PKG = "dev.arcdesk.app"
SCENES = [("still", "pattern", True), ("pattern", "pattern", False), ("random", "random", False), ("surface", "surface", False)]
HOLD = 0.95


def adb(*args: str, stdin: bytes | None = None) -> bytes:
    return subprocess.run([ADB, *args], input=stdin, capture_output=True, check=True).stdout


def shell(cmd: str) -> str:
    return adb("shell", cmd).decode().replace("\r", "")


def status() -> dict:
    out = shell(f"dumpsys activity service {PKG}/.ArcDeskService")
    lines = [ln.strip() for ln in out.splitlines()]
    lines = lines[next((i for i, ln in enumerate(lines) if ln.startswith("service=")), len(lines)):]
    d: dict = {"lines": lines, "sources_detail": []}
    for ln in lines:
        if ln.startswith("display "):
            continue
        if ln.startswith("source "):
            d["sources_detail"].append({k: v for k, v in (p.split("=", 1) for p in ln.split(" ") if "=" in p)})
            continue
        for part in ln.split(" "):
            if "=" in part:
                k, v = part.split("=", 1)
                d.setdefault(k, v)
    return d


def totals(s: dict) -> tuple[int, int, float, int, int]:
    """(frames, upload rectangles, megabytes uploaded, GL-thread ms updating, of which waiting) across all sources."""
    src = s["sources_detail"]
    return (int(s.get("frames", 0)), sum(int(x.get("rects", 0)) for x in src), sum(float(x.get("mb", 0)) for x in src),
            sum(int(x.get("updateMs", 0)) for x in src), sum(int(x.get("waitMs", 0)) for x in src))


def measure(scene: str, still: bool, seconds: float, warmup: float) -> dict:
    shell(f"am start -n {PKG}/.MainActivity --ez start true --es scene {scene} --ez still {'true' if still else 'false'}")
    deadline = time.time() + 120
    while time.time() < deadline:
        s = status()
        if s.get("scene") == scene and s.get("still") == str(still).lower() and s.get("render") == "drawing":
            break
        time.sleep(0.5)
    else:
        raise SystemExit(f"{scene} didn't start drawing:\n" + "\n".join(s.get("lines", [])))
    time.sleep(warmup)
    s0, t0 = status(), time.time()
    per_second, worst_gap = [], 0.0
    while time.time() - t0 < seconds:
        time.sleep(1)
        s = status()
        per_second.append(float(s.get("fps", 0)))
        worst_gap = max(worst_gap, float(s.get("maxIntervalMs", 0)))
    s1, t1 = status(), time.time()
    (f0, r0, m0, u0, w0), (f1, r1, m1, u1, w1) = totals(s0), totals(s1)
    dt = t1 - t0
    frames = max(1, f1 - f0)
    return {
        "fps": round((f1 - f0) / dt, 2),
        "worst_second_fps": round(min(per_second), 1),
        "worst_frame_gap_ms": round(worst_gap, 1),
        "rects_per_s": round((r1 - r0) / dt),
        "upload_mb_per_s": round((m1 - m0) / dt, 1),
        "update_ms_per_frame": round((u1 - u0) / frames, 2),     # GL thread, all sources
        "wait_ms_per_frame": round((w1 - w0) / frames, 2),       # of which waiting for producers
        "screens": int(s1.get("sources", 0)),
        "surface": s1.get("surface"),
        "gl": s1.get("gl", ""),
    }


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--config", default="testdata/config/triple_follow.json", help="from the repo root")
    ap.add_argument("--seconds", type=float, default=20)
    ap.add_argument("--warmup", type=float, default=4)
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in adb("devices").decode().splitlines()[1:] if ln.endswith("device"))
    os.environ["ANDROID_SERIAL"] = serial
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    shell(f"run-as {PKG} mkdir -p files")
    adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=(REPO / a.config).read_bytes())
    stay = shell("settings get global stay_on_while_plugged_in").strip()
    results = {}
    try:
        shell("svc power stayon true")
        shell("input keyevent KEYCODE_WAKEUP")
        for name, scene, still in SCENES:
            results[name] = measure(scene, still, a.seconds, a.warmup)
            print(f"{name}: {results[name]}", flush=True)
    finally:
        shell(f"settings put global stay_on_while_plugged_in {stay}")
    base = results["still"]["fps"]
    ok = results["random"]["fps"] >= HOLD * base
    (out / "results.json").write_text(json.dumps(
        {"device": serial, "config": a.config, "seconds": a.seconds, "hold": HOLD, "pass": ok, "scenes": results}, indent=1) + "\n")
    print(f"random holds {results['random']['fps'] / base:.1%} of the baseline's {base} fps: {'PASS' if ok else 'FAIL'}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

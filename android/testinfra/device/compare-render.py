#!/usr/bin/env python3
"""Execution plans 5.2 and 5.3: the Android renderer against the desktop renderer, frame for frame.

For each case, the same config is rendered twice with the test pattern, the head looking straight
ahead and the pattern's marker held at t = 0:
  - on the device (the emulator, or a phone with the glasses): the app's config is written with
    run-as, the app is started with `still`, and the external display is screenshotted;
  - on this machine, by desktop ArcDesk's renderer offscreen, at the same size.
The Kotlin test pattern is byte for byte the desktop one (TestPatternTest), so what differs is
only the renderers: geometry, projection, the screen shader and the GPU. On the device the pattern
reaches the GPU by one of the source framework's paths (the case's scene): CPU pixels uploaded
through the PBO ring (`pattern`), the same arriving in random pieces, so every sub-rectangle upload
must land in place (`pieces`), or drawn into a Surface and sampled as an external texture
(`surface`). The frames, a diff image and the numbers go to --out.

  .venv/bin/python android/testinfra/device/compare-render.py --out /tmp/cmp     # from the repo root

The emulator's secondary display is resized for each case (adb emu multidisplay). On a phone,
only cases at the glasses' current size can run (--case).
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
from pathlib import Path

import numpy as np

REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(REPO))

ADB = os.environ.get("ADB") or str(Path.home() / "Library/Android/sdk/platform-tools/adb")
PKG = "dev.arcdesk.app"

# The desktop "ultrawide" preset: a 3840x1080 source on a fully curved screen
ULTRAWIDE = [dict(name="Ultrawide", width_px=3840, height_px=1080, width=2.4, distance=1.5, curvature=1.0)]

CASES = {
    # name: (config file, changes to it, display size, HUD, the app's scene: how the pattern is fed)
    "single": ("testdata/config/default.json", {}, (1920, 1080), "", "pattern"),
    "triple": ("testdata/config/triple_follow.json", {}, (1920, 1080), "", "pattern"),
    "triple-stereo": ("testdata/config/triple_follow.json", {}, (3840, 1080), "", "pattern"),   # stereo: true, side by side
    "curved": ("testdata/config/default.json", {"screens": ULTRAWIDE}, (1920, 1080), "", "pattern"),
    "hud": ("testdata/config/default.json", {}, (1920, 1080), "lost,following,calibrating=0.5,flash", "pattern"),
    "pieces": ("testdata/config/triple_follow.json", {}, (1920, 1080), "", "pieces"),
    "surface": ("testdata/config/default.json", {}, (1920, 1080), "", "surface"),
    "surface-curved": ("testdata/config/default.json", {"screens": ULTRAWIDE}, (1920, 1080), "", "surface"),
}

# Agreement required between the two renderers (8-bit channels, the whole frame). The emulator on
# SwiftShader gives a mean of 0.15 and 48.8 dB for one screen; on the Mac's GPU (-gpu host) every
# case matches exactly or within one level. For scale, desktop against desktop: sharpening off gives
# 0.58 and 40.7 dB, half the sharpening 0.28 and 46.8 dB, the frame shifted by one pixel 4.9 and
# 19.8 dB. All three fail these limits.
MAX_MEAN_ABS = 0.25         # mean absolute difference per channel
MIN_PSNR_DB = 44.0
MAX_FRACTION_OFF = 0.0005   # share of pixels where some channel differs by more than 32


def adb(*args: str, stdin: bytes | None = None) -> bytes:
    return subprocess.run([ADB, *args], input=stdin, capture_output=True, check=True).stdout


def shell(cmd: str) -> str:
    return adb("shell", cmd).decode().replace("\r", "")


def status() -> dict:
    out = shell(f"dumpsys activity service {PKG}/.ArcDeskService")
    lines = [ln.strip() for ln in out.splitlines()]
    lines = lines[next((i for i, ln in enumerate(lines) if ln.startswith("service=")), len(lines)):]
    d = {"lines": lines}
    for ln in lines:
        if ln.startswith("display "):
            continue
        for part in ln.split(" "):
            if "=" in part:
                k, v = part.split("=", 1)
                d.setdefault(k, v)
    return d


def device_frame(config: Path, size: tuple[int, int], serial: str, hud: str, scene: str) -> np.ndarray:
    w, h = size
    shell(f"run-as {PKG} mkdir -p files")
    adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=config.read_bytes())
    if serial.startswith("emulator-"):
        adb("emu", "multidisplay", "add", "1", str(w), str(h), "240", "0")
        time.sleep(2)
    shell("svc power stayon true")
    shell("input keyevent KEYCODE_WAKEUP")
    shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still true --es scene {scene}"
          + (f" --es hud '{hud}'" if hud else ""))
    deadline = time.time() + 120
    s, settled_at = {}, None
    while time.time() < deadline:
        s = status()
        ready = (s.get("presentation") == "shown" and s.get("config", "").endswith("files/config.json")
                 and s.get("scene") == scene and s.get("hud") == (hud or "-") and s.get("surface") == f"{w}x{h}"
                 and s.get("sources") is not None and s.get("settled") == s.get("sources"))
        frames = int(s.get("frames", "0"))
        if ready and settled_at is None:
            settled_at = frames
        if ready and frames >= settled_at + 3:      # every source's last upload has been drawn
            break
        time.sleep(0.5)
    else:
        raise SystemExit("the device didn't render the case in time:\n" + "\n".join(s.get("lines", [])))
    return screenshot(s, size)


def screenshot(s: dict, size: tuple[int, int]) -> np.ndarray:
    """The display the presentation is shown on (from status `s`), as RGBA."""
    w, h = size
    shown = s["display"]
    name = next(ln.split('"')[1] for ln in s["lines"] if ln.startswith(f"display {shown} "))
    ids = [ln for ln in shell("dumpsys SurfaceFlinger --display-id").splitlines() if ln.startswith("Display ")]
    # by name where SurfaceFlinger gives names; else the one that isn't the phone's own (HWC display 0):
    # Android 10 lists "Display 1 (HWC display 1): no identification data" first
    sf = next((ln.split()[1] for ln in ids if f'"{name}"' in ln), None) \
        or next((ln.split()[1] for ln in ids if "(HWC display 0)" not in ln), None) or ids[-1].split()[1]
    raw = adb("exec-out", "screencap", "-d", sf)
    rw, rh = np.frombuffer(raw[:8], dtype="<u4")
    if (rw, rh) != (w, h):
        raise SystemExit(f"screenshot is {rw}x{rh}, expected {w}x{h}")
    return np.frombuffer(raw[len(raw) - w * h * 4:], dtype=np.uint8).reshape(h, w, 4).copy()


def desktop_frame(config: Path, size: tuple[int, int], hud: str) -> np.ndarray:
    from arcdesk import config as cfgmod
    from arcdesk.capture.testpattern import TestPattern
    from arcdesk.math3d import IDENTITY
    from arcdesk.render.renderer import Renderer

    cfg = cfgmod.load(config)
    r = Renderer(cfg, preview=True, preview_size=size, offscreen=True)
    r.open()
    try:
        r.set_screens([(s, TestPattern(s.width_px, s.height_px, label=s.name, clock=lambda: 0.0)) for s in cfg.screens])
        parts = set(hud.split(",")) - {""}
        state = {"tracker_lost": "lost" in parts, "following": "following" in parts}
        for p in parts:
            if p.startswith("calibrating="):
                state["calibrating"] = float(p.split("=", 1)[1])
        if "flash" in parts:
            r.flash_until = time.perf_counter() + 3600
        r.draw(IDENTITY, state, capture=True)
        return r.last_capture.copy()
    finally:
        r.close()


def compare(a: np.ndarray, b: np.ndarray) -> dict:
    d = np.abs(a[..., :3].astype(np.int16) - b[..., :3].astype(np.int16))
    mse = float(np.mean(d.astype(np.float64) ** 2))
    return {
        "mean_abs": round(float(d.mean()), 4),
        "fraction_off_32": round(float((d.max(axis=2) > 32).mean()), 6),
        "max": int(d.max()),
        "psnr_db": round(float(10 * np.log10(255 ** 2 / mse)), 2) if mse else float("inf"),
        "lit_pixels_device": int((a[..., :3].max(axis=2) > 8).sum()),
        "lit_pixels_desktop": int((b[..., :3].max(axis=2) > 8).sum()),
    }


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True, help="directory for the frames, diffs and results.json")
    ap.add_argument("--case", action="append", choices=sorted(CASES), help="run only these (default: all)")
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in adb("devices").decode().splitlines()[1:] if ln.endswith("device"))
    os.environ["ANDROID_SERIAL"] = serial
    from arcdesk.render.renderer import write_png

    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    stay = shell("settings get global stay_on_while_plugged_in").strip()
    results, ok = {}, True
    try:
        for name in a.case or list(CASES):
            cfg_file, changes, size, hud, scene = CASES[name]
            cfg = out / f"{name}-config.json"
            # a phone with the glasses: their sensor steers, so lock the screens in front (the
            # desktop renders the same config, straight ahead, so both sides still agree)
            phone = {} if serial.startswith("emulator-") else {"mode": "locked"}
            cfg.write_text(json.dumps({**json.loads((REPO / cfg_file).read_text()), **changes, **phone}, indent=1) + "\n")
            dev = device_frame(cfg, size, serial, hud, scene)
            ref = desktop_frame(cfg, size, hud)
            r = compare(dev, ref)
            r["pass"] = (r["mean_abs"] <= MAX_MEAN_ABS and r["psnr_db"] >= MIN_PSNR_DB
                         and r["fraction_off_32"] <= MAX_FRACTION_OFF and r["lit_pixels_device"] > 0)
            ok &= r["pass"]
            results[name] = r
            write_png(str(out / f"{name}-device.png"), dev)
            write_png(str(out / f"{name}-desktop.png"), ref)
            diff = np.clip(np.abs(dev.astype(np.int16) - ref.astype(np.int16)) * 4, 0, 255).astype(np.uint8)
            diff[..., 3] = 255
            write_png(str(out / f"{name}-diff.png"), diff)
            print(f"{name}: {r}")
    finally:
        shell(f"settings put global stay_on_while_plugged_in {stay}")
        if serial.startswith("emulator-"):
            adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
    (out / "results.json").write_text(json.dumps({"device": serial, "cases": results}, indent=1) + "\n")
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

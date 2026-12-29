#!/usr/bin/env python3
"""Execution plan 9.1: the phone's screen floats on the glasses, captured with no copy.

The app gets one `mirror` screen, the phone's shape, small enough to fit in view. Checks:
  - Before consent the screen waits. The panel's "Show the phone's screen" button asks, and the
    system's dialog is answered "Share screen".
  - The glasses show the phone. The screen's part of the glasses' picture, scaled, matches a
    screenshot of the phone (correlation of brightness). After the phone's screen changes (another
    tab), it matches the new one.
  - No copy: the source is external, and nothing is uploaded.
  - Rebuilding the glasses' picture keeps capturing, without asking again, and the picture stays on
    the glasses (the mirror's own display is a presentation display too, and bigger).
  - Stopping the share from the status bar's chip (Android 15 and later) stops the mirror and the
    glasses go on; the panel's button asks again.
  - Removing the screen ends the capture (none left in `dumpsys media_projection`).

  .venv/bin/python android/testinfra/device/check-mirror.py --out /tmp/c91    # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent


def _load(name: str, file: str):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


cp = _load("check_panel", "check-panel.py")
cpdf = _load("check_pdf", "check-pdf.py")
cr = cp.cr
PKG = cr.PKG


def mirror() -> dict:
    s = cr.status()
    ln = next((x for x in s["lines"] if x.startswith("mirror ")), "")
    m = {k[6].lower() + k[7:]: v for k, v in (p.split("=", 1) for p in ln.split()[1:] if "=" in p)}
    src = next((x for x in s["lines"] if x.startswith("source Phone ")), "")
    m["source"] = src
    m["shows"] = s.get("shows")
    return m


def fgs() -> int:
    """The service's foreground types (0x10 a connected device, 0x20 media projection); -1 where
    Android doesn't show them (Android 10 prints no `types=`). They matter from Android 14 on."""
    m = re.search(r"types=0x([0-9a-f]+)", cr.shell(f"dumpsys activity services {PKG}"))
    return int(m.group(1), 16) if m else -1


def types_are(types: int, want: int) -> bool:
    return types == want or types == -1


def portrait():
    """Holds the phone upright for the check (the mirror screen is the phone's shape, from `wm size`)
    and returns what puts the rotation settings back."""
    auto = cr.shell("settings get system accelerometer_rotation").strip()
    rot = cr.shell("settings get system user_rotation").strip()
    cr.shell("settings put system accelerometer_rotation 0")
    cr.shell("settings put system user_rotation 0")
    time.sleep(1.5)

    def restore():
        for k, v in (("user_rotation", rot), ("accelerometer_rotation", auto)):
            cr.shell(f"settings delete system {k}" if v in ("", "null") else f"settings put system {k} {v}")
    return restore


def until(what: str, ok, seconds: float = 15):
    end = time.time() + seconds
    while time.time() < end:
        r = ok(mirror())
        if r:
            return r
        time.sleep(0.3)
    raise SystemExit(f"timed out waiting for {what}: {mirror()}")


def phone_shot() -> np.ndarray:
    """The phone's screen: screencap's raw RGBA after its header (12 or 16 bytes)."""
    data = cr.adb("exec-out", "screencap")
    w, h = int.from_bytes(data[0:4], "little"), int.from_bytes(data[4:8], "little")
    px = np.frombuffer(data[len(data) - w * h * 4:], dtype=np.uint8).reshape(h, w, 4)
    return px[:, :, :3].astype(int)


def glasses_shot() -> np.ndarray:
    return cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)


BLOCK = 8


def match(glasses: np.ndarray, phone: np.ndarray) -> tuple[float, list]:
    """The screen's part of the glasses' picture (what isn't black) against the phone, scaled to it,
    compared in blocks of [BLOCK] glasses pixels. The glasses shrink the phone's screen about 2.4
    times with no mipmaps (an external texture has none) and sharpen it, so small text aliases: on
    the XP8 the same picture correlates 0.80 pixel by pixel and 0.94 in 8-pixel blocks, a stale one
    0.35."""
    lum = glasses.mean(axis=2)
    rows = np.where((lum > 6).sum(axis=1) > 20)[0]
    cols = np.where((lum > 6).sum(axis=0) > 20)[0]
    if not len(rows) or not len(cols):
        return 0.0, []
    y0, y1, x0, x1 = rows[0], rows[-1] + 1, cols[0], cols[-1] + 1
    crop = lum[y0:y1, x0:x1]
    p = phone.mean(axis=2)
    # the phone scaled to the crop by averaging blocks (area sampling)
    ys = np.linspace(0, p.shape[0], crop.shape[0] + 1).astype(int)
    xs = np.linspace(0, p.shape[1], crop.shape[1] + 1).astype(int)
    small = np.add.reduceat(np.add.reduceat(p, ys[:-1], axis=0), xs[:-1], axis=1)
    small /= np.outer(np.diff(ys), np.diff(xs))
    crop, small = blocks(crop), blocks(small)
    a, b = crop.ravel() - crop.mean(), small.ravel() - small.mean()
    r = float((a * b).sum() / np.sqrt((a * a).sum() * (b * b).sum()))
    return r, [int(x0), int(y0), int(x1 - x0), int(y1 - y0)]


def blocks(a: np.ndarray) -> np.ndarray:
    h, w = a.shape[0] // BLOCK * BLOCK, a.shape[1] // BLOCK * BLOCK
    return a[:h, :w].reshape(h // BLOCK, BLOCK, w // BLOCK, BLOCK).mean(axis=(1, 3))


def ask(check) -> bool:
    """The panel's button, then "Share screen" in the system's dialog."""
    views = cp.ui(tab="panel", show="screen.mirror")
    if "screen.mirror" not in views:
        check("the panel offers to show the phone's screen", False, "no screen.mirror view")
        return False
    cp.tap(views, "screen.mirror")
    for _ in range(20):
        time.sleep(0.5)
        pos = cpdf.node(cpdf.dump(), r"^(Share screen|Start now|Start)$")
        if pos:
            cr.shell(f"input tap {pos[0]} {pos[1]}")
            return True
    check("the consent dialog", False, "not found")
    return False


def chip(phone: np.ndarray):
    """The red screen-sharing chip in the phone's status bar (Android 15 and later), or None."""
    top = phone[: phone.shape[0] // 30]
    red = (top[:, :, 0] > 150) & (top[:, :, 1] < 90) & (top[:, :, 2] < 90)
    ys, xs = np.nonzero(red)
    return (int(xs.mean()), int(ys.mean())) if len(xs) > 200 else None


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c91"))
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

    size = cr.shell("wm size").split()[-1]
    pw, ph = (int(v) for v in size.split("x"))
    cr.shell(f"am force-stop {PKG}")
    cr.shell(f"pm clear {PKG}")
    cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
    cr.shell(f"run-as {PKG} mkdir -p files")
    # locked: the screen stays in view however the head turns (a real sensor moves; the emulator's doesn't)
    cfg = {"mode": "locked", "screens": [{"name": "Phone", "source": "mirror", "width_px": pw, "height_px": ph, "width": 0.28}]}
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
    cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab panel")
    m = until("the mirror screen", lambda m: m if m.get("state") else None)
    check("before consent it waits", m["state"] == "waiting" and m["frames"] == "0", f"{m['state']}, {m['frames']} frames")

    if not ask(check):
        return 1
    m = until("capturing", lambda m: m if m.get("state") == "running" and int(m.get("frames", "0")) > 0 else None)
    types = fgs()
    check("consent starts the capture", m["showing"] == "true" and types_are(types, 0x30),
          f"{m['state']}, {m['frames']} frames; foreground types {types:#x} (connected device and media projection)")

    time.sleep(1.5)
    g, p = glasses_shot(), phone_shot()
    cp.cv.write_png(args.out / "glasses.png", g.astype(np.uint8))
    cp.cv.write_png(args.out / "phone.png", p.astype(np.uint8))
    r1, box = match(g, p)
    check("the glasses show the phone", r1 > 0.9, f"correlation {r1:.3f} with the phone's screenshot; the screen at {box} on the picture")

    # the phone's screen changes: the mirror follows
    cr.shell(f"am start -n {PKG}/.MainActivity --es tab status")
    time.sleep(2.0)
    g2, p2 = glasses_shot(), phone_shot()
    cp.cv.write_png(args.out / "glasses-status.png", g2.astype(np.uint8))
    cp.cv.write_png(args.out / "phone-status.png", p2.astype(np.uint8))
    r2, _ = match(g2, p2)
    stale, _ = match(g2, p)
    changed = float(np.abs(g2 - g).mean())
    # the status tab's counters move between the two screenshots: a little lower than a still picture
    check("it follows the phone", r2 > 0.85 and changed > 1.0 and r2 > stale + 0.3,
          f"correlation {r2:.3f} with the new screenshot ({stale:.3f} with the old); the picture changed by {changed:.1f}")

    src = m2 = mirror()
    mb = re.search(r"mb=([\d.]+)", src["source"])
    check("no copy", " external " in src["source"] and mb and float(mb.group(1)) == 0.0,
          src["source"].split(" settled")[0])

    shows0, starts0, frames0 = int(m2["shows"]), m2["starts"], int(m2["frames"])
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still true --es tab panel")
    m3 = until("the rebuilt picture", lambda m: m if int(m.get("shows", "0")) > shows0 and int(m.get("frames", "0")) > frames0 + 5 else None, 20)
    lines = cr.status()["lines"]
    own = [ln.split()[1] for ln in lines if ln.startswith("display ") and '"arcdesk-' in ln]
    shown = next((re.search(r" display=(\d+)", ln).group(1) for ln in lines if ln.startswith("presentation=shown")), None)
    check("a rebuild keeps capturing, without asking again", m3["state"] == "running" and m3["starts"] == starts0,
          f"presentations {shows0} -> {m3['shows']}; consents {starts0} -> {m3['starts']}; frames {frames0} -> {m3['frames']}")
    # the mirror's own display is a presentation display too, with more pixels than the glasses
    check("the glasses' picture stays on the glasses, not on the mirror's display", shown is not None and own and shown not in own,
          f"shown on display {shown}; the app's own displays {own}")

    # the user stops sharing from the status bar: the mirror stops, the glasses go on, the button asks again
    at = chip(phone_shot())
    if at is None:
        print("stopping from the status bar: skipped (no sharing chip: before Android 15)")
    else:
        cr.shell(f"input tap {at[0]} {at[1]}")
        pos = None
        for _ in range(10):
            time.sleep(0.5)
            pos = cpdf.node(cpdf.dump(), r"^Stop sharing$")
            if pos:
                break
        if pos:
            cr.shell(f"input tap {pos[0]} {pos[1]}")
        st = until("stopped", lambda m: m if m.get("state") == "stopped" else None) if pos else mirror()
        time.sleep(1.0)
        fps = float(cr.status().get("fps", "0"))
        types = fgs()
        check("stopping from the status bar stops the mirror; the glasses go on", pos is not None and st.get("showing") == "false"
              and types_are(types, 0x10) and PKG not in cr.shell("dumpsys media_projection") and fps > 50,
              f"{st.get('state')}; foreground types {types:#x}; the glasses at {fps:.0f} fps")
        starts = st.get("starts")
        again = ask(check) and until("capturing again", lambda m: m if m.get("state") == "running" and m.get("starts") != starts else None)
        check("the panel's button asks again", bool(again), f"consents {starts} -> {again and again['starts']}")

    was = PKG in cr.shell("dumpsys media_projection")
    cfg["screens"][0]["source"] = "test"
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still false --es tab panel")
    time.sleep(2.0)
    now = PKG in cr.shell("dumpsys media_projection")
    gone = mirror().get("state") is None
    types = fgs()
    check("removing the screen ends the capture", was and not now and gone and types_are(types, 0x10),
          f"a projection for the app before: {was}, after: {now}; mirror status gone: {gone}; foreground types {types:#x}")

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    restore = portrait()
    try:
        rc = main()
    finally:
        restore()
    sys.exit(rc)

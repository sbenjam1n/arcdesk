#!/usr/bin/env python3
"""Rung C-3 (execution plan 5.4): a recording steers the test pattern on the device, and turns in
the recording move the view correctly.

The recording goes through the same filter and pose controller as live tracking, on its own clock,
in the app (ReplayDriver) and in desktop ArcDesk (`arcdesk render-replay`). For each config, the
desktop renders a frame every --every seconds of the recording. The app is held at each of those
steps (`replay`, `replayStep`) and its external display is screenshotted. Each step must give:
  - the same head orientation as the desktop (yaw, pitch and roll within 0.002 degrees), and the
    same follow state;
  - the same frame, within compare-render.py's limits;
  - turns that move the screens the right way: looking left (yaw up) moves them right, looking up
    (pitch up) moves them down. Over the anchored run, the lit area's centre must follow yaw and
    pitch with a correlation of at least 0.9.
Frames, diffs and results go to --out.

  .venv/bin/python android/testinfra/device/check-replay.py --out /tmp/c3     # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)

REPO = cr.REPO
PKG = cr.PKG
POSE_TOLERANCE_DEG = 0.002
MIN_CORRELATION = 0.9


def device_step(k: int, size: tuple[int, int]) -> tuple[np.ndarray, dict]:
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es scene pattern --es replay replay.adim --ei replayStep {k}")
    deadline = time.time() + 60
    s, settled_at = {}, None
    while time.time() < deadline:
        s = cr.status()
        ready = (s.get("presentation") == "shown" and s.get("replay") == "replay.adim" and s.get("step") == str(k)
                 and s.get("held") == "true" and s.get("surface") == f"{size[0]}x{size[1]}"
                 and s.get("sources") is not None and s.get("settled") == s.get("sources"))
        frames = int(s.get("frames", "0"))
        if ready and settled_at is None:
            settled_at = frames
        if ready and frames >= settled_at + 3:
            return cr.screenshot(s, size), s
        time.sleep(0.5)
    raise SystemExit(f"step {k} didn't render in time:\n" + "\n".join(s.get("lines", [])))


def lit_centre(img: np.ndarray) -> tuple[float, float] | None:
    lit = img[..., :3].max(axis=2) > 8
    ys, xs = np.nonzero(lit)
    if len(xs) < 1000:
        return None
    return float(xs.mean()), float(ys.mean())


def correlation(a: list[float], b: list[float]) -> float:
    return float(np.corrcoef(np.array(a), np.array(b))[0, 1])


def run_config(cfg_file: str, recording: Path, out: Path, every: float, size: tuple[int, int]) -> dict:
    from arcdesk import config as cfgmod
    from arcdesk.render.renderer import write_png
    from arcdesk.render.replay_render import render_replay

    name = Path(cfg_file).stem
    d = out / name
    cfg = cfgmod.load(str(REPO / cfg_file))
    manifest = render_replay(cfg, str(recording), str(d / "desktop"), every=every, fps=60.0, size=size)
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=(REPO / cfg_file).read_bytes())
    steps, ok = [], True
    for f in manifest["frames"]:
        k = f["frame"]
        dev, s = device_step(k, size)
        ref = read_png(d / "desktop" / f["file"])
        r = cr.compare(dev, ref)
        r["frame_pass"] = (r["mean_abs"] <= cr.MAX_MEAN_ABS and r["psnr_db"] >= cr.MIN_PSNR_DB
                           and r["fraction_off_32"] <= cr.MAX_FRACTION_OFF and r["lit_pixels_device"] > 0)
        dpose = max(abs(float(s[a]) - f[a]) for a in ("yaw", "pitch", "roll"))
        r.update(step=k, t=f["t"], yaw=f["yaw"], pitch=f["pitch"], following=f["following"],
                 pose_diff_deg=round(dpose, 4), follow_match=(s["following"] == str(f["following"]).lower()),
                 centre=lit_centre(dev))
        r["pass"] = r["frame_pass"] and dpose <= POSE_TOLERANCE_DEG and r["follow_match"]
        ok &= r["pass"]
        steps.append(r)
        write_png(str(d / f"device_{k:05d}.png"), dev)
        print(f"{name} t={f['t']:5.2f} yaw={f['yaw']:+7.2f} pitch={f['pitch']:+6.2f}"
              f"{' following' if f['following'] else ''}: mean {r['mean_abs']}, max {r['max']},"
              f" pose diff {r['pose_diff_deg']} -> {'ok' if r['pass'] else 'FAIL'}", flush=True)
    result = {"mode": manifest["mode"], "pass": ok, "steps": steps}
    if manifest["mode"] == "anchored":
        pts = [(st["yaw"], st["pitch"], st["centre"]) for st in steps if st["centre"]]
        yaw_span = max(p[0] for p in pts) - min(p[0] for p in pts)
        pitch_span = max(p[1] for p in pts) - min(p[1] for p in pts)
        cx = correlation([p[0] for p in pts], [p[2][0] for p in pts])      # look left -> screens move right
        cy = correlation([p[1] for p in pts], [p[2][1] for p in pts])      # look up -> screens move down
        result["direction"] = {"yaw_span_deg": round(yaw_span, 1), "pitch_span_deg": round(pitch_span, 1),
                               "corr_yaw_centre_x": round(cx, 3), "corr_pitch_centre_y": round(cy, 3)}
        dir_ok = yaw_span >= 10 and pitch_span >= 5 and cx >= MIN_CORRELATION and cy >= MIN_CORRELATION
        result["direction"]["pass"] = dir_ok
        result["pass"] = ok and dir_ok
        print(f"{name}: directions {result['direction']}")
    return result


def read_png(path: Path) -> np.ndarray:
    """RGBA from the PNGs write_png makes (8-bit RGBA, unfiltered rows)."""
    import struct
    import zlib
    data = path.read_bytes()
    i, idat, w, h = 8, b"", 0, 0
    while i < len(data):
        n, kind = struct.unpack(">I4s", data[i:i + 8])
        body = data[i + 8:i + 8 + n]
        if kind == b"IHDR":
            w, h = struct.unpack(">II", body[:8])
        elif kind == b"IDAT":
            idat += body
        i += 12 + n
    raw = np.frombuffer(zlib.decompress(idat), dtype=np.uint8).reshape(h, w * 4 + 1)
    if raw[:, 0].any():
        raise SystemExit(f"{path}: filtered PNG rows are not supported")
    return raw[:, 1:].reshape(h, w, 4).copy()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--config", action="append", help="from the repo root (default: an anchored and a follow config)")
    ap.add_argument("--recording", default="testdata/recordings/sim_golden.adim")
    ap.add_argument("--every", type=float, default=0.5, help="seconds of recording between checked steps")
    ap.add_argument("--size", default="1920x1080")
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device"))
    os.environ["ANDROID_SERIAL"] = serial
    size = tuple(int(v) for v in a.size.lower().split("x"))
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    recording = REPO / a.recording
    cr.shell(f"run-as {PKG} mkdir -p files")
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/replay.adim'", stdin=recording.read_bytes())
    stay = cr.shell("settings get global stay_on_while_plugged_in").strip()
    results, ok = {}, True
    try:
        if serial.startswith("emulator-"):
            cr.adb("emu", "multidisplay", "add", "1", str(size[0]), str(size[1]), "240", "0")
            time.sleep(2)
        cr.shell("svc power stayon true")
        cr.shell("input keyevent KEYCODE_WAKEUP")
        for cfg_file in a.config or ["testdata/config/default.json", "testdata/config/triple_follow.json"]:
            r = run_config(cfg_file, recording, out, a.every, size)
            results[cfg_file] = r
            ok &= r["pass"]
    finally:
        cr.shell(f"settings put global stay_on_while_plugged_in {stay}")
        if serial.startswith("emulator-") and size != (1920, 1080):
            cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
    (out / "results.json").write_text(json.dumps({"device": serial, "recording": a.recording, "configs": results}, indent=1) + "\n")
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

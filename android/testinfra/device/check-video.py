#!/usr/bin/env python3
"""Execution plan 9.3: a video on a screen, without dropping the glasses' frame rate.

ffmpeg makes a 12-second clip of its moving test pattern (H.264, a keyframe a second) at --clip
size and rate, 1920x1080 at 60 by default: the done-when. It is served from this machine's
loopback (10.0.2.2 from the emulator; --host for a phone on the network) and played on one
screen at the default size.
  - It plays, and the picture moves on the glasses.
  - Frame rate, over 6 s: the renderer holds the glasses' rate (at least 58.5 fps), the screen
    shows at least 95% of the clip's frames, and the decoder drops at most 1%.
  - The frame queue (plan 9.3): a clip faster than 52 fps keeps it, a slower one goes back to
    latching directly once its rate is known. Reported with it: the rate measured, the frames
    the queue pushed out, the latch thread's time a frame, and the frames missing between those
    shown. `--no-queue` latches directly throughout, for comparing.
  - Space pauses and plays, Home goes to the start, Right seeks 5 s, 5 goes to the middle,
    M mutes, a trackpad click pauses.
  - Rebuilding the glasses' picture keeps it playing where it was.
  - A video picked through the panel's "File…" button plays (content://).

The emulator decodes on its host. There, decoding 1080p60 alone takes the renderer below 30 fps,
even with nothing drawn, so the frame-rate part is judged on a phone. On the emulator,
`--measure-only` reports the frame rate without judging it, and checks the rest.

  .venv/bin/python android/testinfra/device/check-video.py --out /tmp/c93                    # from the repo root
  .venv/bin/python android/testinfra/device/check-video.py --measure-only --out /tmp/c93     # the emulator
  .venv/bin/python android/testinfra/device/check-video.py --no-queue --out /tmp/c93b        # without the queue

It clears the app's data (`pm clear`): on a phone in use, keep `files/config.json` first.
"""
from __future__ import annotations

import argparse
import functools
import http.server
import importlib.util
import json
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent


def _load(name: str, file: str):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


ci = _load("check_input", "check-input.py")
cp = _load("check_panel", "check-panel.py")
cpdf = _load("check_pdf", "check-pdf.py")
cr = cp.cr
PKG = cr.PKG


def make_clip(path: Path, w: int, h: int, fps: int, seconds: int = 12) -> None:
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", f"testsrc2=size={w}x{h}:rate={fps}",
                    "-t", str(seconds), "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "high", "-pix_fmt", "yuv420p",
                    "-g", str(fps), "-movflags", "+faststart", str(path)], check=True)


def status() -> dict:
    """The video line (prefix dropped: videoPosMs= is posMs) and the renderer's frames= and fps=."""
    s = cr.status()
    ln = next((x for x in s["lines"] if x.startswith("video ")), "")
    v = {k[5].lower() + k[6:]: val for k, val in (p.split("=", 1) for p in ln.split()[1:] if "=" in p)}
    v["renderer_fps"] = s.get("fps")
    v["renderer_frames"] = s.get("frames")
    v["max_interval_ms"] = s.get("maxIntervalMs")
    v["shows"] = s.get("shows")                       # presentations shown: one more per rebuild of the picture
    return v


def until(what: str, ok, seconds: float = 15):
    end = time.time() + seconds
    while time.time() < end:
        r = ok(status())
        if r:
            return r
        time.sleep(0.2)
    raise SystemExit(f"timed out waiting for {what}: {status()}")


def pos() -> int:
    return int(status().get("posMs", "-1"))


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c93"))
    ap.add_argument("--clip", default="1920x1080@60", help="WxH@fps")
    ap.add_argument("--host", default="10.0.2.2", help="this machine as the device reaches it")
    ap.add_argument("--no-picker", action="store_true")
    ap.add_argument("--no-queue", action="store_true", help="latch video frames directly, without the frame queue")
    ap.add_argument("--measure-only", action="store_true",
                    help="report the frame rate without judging it (the emulator, which decodes on its host)")
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    if not shutil.which("ffmpeg"):
        raise SystemExit("needs ffmpeg")
    m = re.fullmatch(r"(\d+)x(\d+)@(\d+)", args.clip)
    if not m:
        raise SystemExit("--clip is WxH@fps")
    w, h, fps = (int(x) for x in m.groups())
    result: dict = {"clip": args.clip, "queue": not args.no_queue}
    qx = " --ez videoQueue false" if args.no_queue else ""
    ok = True

    def check(name: str, passed, detail="") -> None:
        nonlocal ok
        passed = bool(passed)
        ok &= passed
        result[name] = {"pass": passed, "detail": detail}
        print(f"{name}: {passed}{f' ({detail})' if detail != '' else ''}")

    site = Path(tempfile.mkdtemp(prefix="arcdesk-video-"))
    clip = site / "clip.mp4"
    make_clip(clip, w, h, fps)

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a):
            pass

    bind = "127.0.0.1" if args.host == "10.0.2.2" else "0.0.0.0"
    server = http.server.ThreadingHTTPServer((bind, 0), functools.partial(Quiet, directory=str(site)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://{args.host}:{server.server_address[1]}/clip.mp4"
    try:
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        # locked: the screen stays in view however the head turns (a real sensor moves; the emulator's doesn't)
        cfg = {"mode": "locked", "screens": [{"name": "Clip", "source": f"video:{url}"}]}       # the default size
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true{qx} --es tab input")
        v = until("playing", lambda v: v if v.get("state") in ("playing", "failed") and int(v.get("shown", "0")) > 0 or v.get("state") == "failed" else None, 30)
        check("it plays", v["state"] == "playing" and v["size"] == f"{w}x{h}", f"{v['state']}, {v['size']}, {int(v['durMs']) / 1000:.1f} s")

        time.sleep(2.0)                                  # past the start
        a = status()
        t0 = time.time()
        time.sleep(6.0)
        b = status()
        dt = time.time() - t0
        shown = (int(b["shown"]) - int(a["shown"])) / dt
        decoded = int(b["decoded"]) - int(a["decoded"])
        dropped = int(b["dropped"]) - int(a["dropped"])
        perf = {"renderer_fps": float(b["renderer_fps"]), "max_interval_ms": float(b["max_interval_ms"]), "shown_per_s": round(shown, 1),
                "decoded_per_s": round(decoded / dt, 1), "dropped": dropped,
                "queue": b.get("queue"), "measured_fps": b.get("fps"), "missed_per_s": round((int(b["missed"]) - int(a["missed"])) / dt, 1),
                "skipped_per_s": round((int(b["skipped"]) - int(a["skipped"])) / dt, 1), "latch_us": int(b.get("latchUs", 0))}
        result["frame_rate"] = perf
        held = perf["renderer_fps"] >= 58.5 and shown >= 0.95 * fps and dropped <= 0.01 * max(decoded, 1)
        perf["held"] = held
        check(f"{args.clip} without dropping the glasses' frame rate" + (" (measured only)" if args.measure_only else ""),
              held or args.measure_only,
              f"{'held' if held else 'NOT held'}: renderer {perf['renderer_fps']} fps (longest frame {perf['max_interval_ms']} ms); "
              f"shown {perf['shown_per_s']}/s of {fps}; decoded {perf['decoded_per_s']}/s, dropped {dropped}; "
              f"missing between those shown {perf['missed_per_s']}/s")
        want = "off" if args.no_queue else ("on" if fps > 52 else "direct")
        check(f"the frame queue is {want} for {fps} fps" + (" (measured only)" if args.measure_only else ""),
              perf["queue"] == want or args.measure_only,
              f"{perf['queue']}, measured {perf['measured_fps']} fps; pushed out {perf['skipped_per_s']}/s, latch {perf['latch_us']} us a frame")

        s1 = cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)
        time.sleep(0.5)
        s2 = cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)
        cp.cv.write_png(args.out / "glasses.png", s2.astype(np.uint8))
        moved = float(np.abs(s1 - s2).mean())
        lit = float((s2.sum(axis=2) > 60).mean())
        check("the picture moves on the glasses", moved > 1.0 and lit > 0.3, f"two pictures 0.5 s apart differ by {moved:.1f}; {lit:.2f} of the picture lit")

        x0, y0, x1, y1 = ci.trackpad_bounds()
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        # from the start: paused near the end, playing on would loop round (a slower phone gets here later)
        cr.shell("input keyevent KEYCODE_MOVE_HOME")
        until("back at the start", lambda v: v if int(v.get("posMs", "99999")) < 3000 else None)
        cr.shell("input keyevent KEYCODE_SPACE")
        until("paused", lambda v: v if v.get("state") == "paused" else None)
        p1 = pos()
        time.sleep(1.0)
        p2 = pos()
        cr.shell("input keyevent KEYCODE_SPACE")
        until("playing again", lambda v: v if v.get("state") == "playing" else None)
        time.sleep(1.0)
        p3 = pos()
        check("Space pauses and plays", abs(p2 - p1) < 50 and p3 > p2 + 500, f"paused at {p1} then {p2} ms; playing again: {p3} ms")

        cr.shell("input keyevent KEYCODE_MOVE_HOME")
        until("the start", lambda v: v if 0 <= int(v.get("posMs", "-1")) < 1500 else None)
        p0 = pos()
        cr.shell("input keyevent KEYCODE_DPAD_RIGHT")
        v = until("a seek", lambda v: v if int(v.get("posMs", "-1")) >= p0 + 3500 else None)
        check("Home goes to the start and Right seeks 5 s", True, f"{p0} ms, then {v['posMs']} ms (to a keyframe: one a second)")
        cr.shell("input keyevent KEYCODE_5")
        v = until("the middle", lambda v: v if 5000 <= int(v.get("posMs", "-1")) <= 7500 else None)
        check("5 goes to the middle", True, f"{v['posMs']} ms of {v['durMs']}")
        cr.shell("input keyevent KEYCODE_M")
        v = until("muted", lambda v: v if v.get("muted") == "true" else None)
        cr.shell("input keyevent KEYCODE_M")
        until("unmuted", lambda v: v if v.get("muted") == "false" else None)
        check("M mutes and unmutes", True)
        cr.shell(f"input tap {cx} {cy}")
        until("paused by a click", lambda v: v if v.get("state") == "paused" else None)
        cr.shell(f"input tap {cx} {cy}")
        until("playing after a click", lambda v: v if v.get("state") == "playing" else None)
        check("a trackpad click pauses and plays", True)

        # a rebuild of the glasses' picture (a test extra that changes rebuilds it): it plays on where it was.
        # The player makes a new decoder for the new Surface, so its own frame count starts again.
        before = status()
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still true{qx} --es tab input")
        time.sleep(3)
        after = status()
        span = (int(after["posMs"]) - int(before["posMs"])) % int(after["durMs"])
        shown = int(after["shown"]) - int(before["shown"])
        check("a rebuild keeps it playing", int(after["shows"]) > int(before["shows"]) and after["state"] == "playing"
              and 1500 <= span <= 6000 and shown >= max(10, 1.5 * perf["shown_per_s"]) and int(after["reattached"]) > int(before["reattached"]),
              f"rebuilt: presentations {before['shows']} -> {after['shows']}; {before['posMs']} ms, then {after['posMs']} ms 3 s later; "
              f"{shown} frames shown since")

        if not args.no_picker:
            ok &= picker(clip, check)
    finally:
        server.shutdown()

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


def picker(clip: Path, check) -> bool:
    """The panel's File button, the system picker, a video from Downloads: the screen plays it."""
    name = "arcdesk-check.mp4"
    for ui_pkg in cpdf.PICKERS:
        cr.shell(f"am force-stop {ui_pkg}")
    cr.adb("push", str(clip), f"/sdcard/Download/{name}")
    views = cp.ui(tab="panel")
    if "screen.file" not in views:
        check("the panel has a File button", False, "no screen.file view")
        return False
    cp.tap(views, "screen.file")
    pos_ = None
    for attempt in range(20):
        time.sleep(1.0)
        xml = cpdf.dump()
        pos_ = cpdf.node(xml, f"^{re.escape(name)}$")
        if pos_:
            break
        if attempt in (2, 8):
            menu = cpdf.node(xml, r"^Show roots$")
            if menu:
                cr.shell(f"input tap {menu[0]} {menu[1]}")
                time.sleep(1.0)
                d = cpdf.node(cpdf.dump(), r"^Downloads$")
                if d:
                    cr.shell(f"input tap {d[0]} {d[1]}")
    if not pos_:
        cr.shell("input keyevent KEYCODE_BACK")
        check("the system picker shows the video", False, "not found in the picker")
        return False
    cr.shell(f"input tap {pos_[0]} {pos_[1]}")
    v = until("the picked video", lambda v: v if v.get("uri", "").startswith("content://") and v.get("state") in ("playing", "failed") else None, 20)
    check("a video picked from Downloads plays", v["state"] == "playing", f"{v['uri']}: {v['state']}, {v['size']}")
    cr.shell(f"rm -f /sdcard/Download/{name} /sdcard/arcdesk-ui.xml")
    return True


if __name__ == "__main__":
    sys.exit(main())

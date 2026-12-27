#!/usr/bin/env python3
"""Execution plan 5.6 (part of rung C-5): a three-screen Xvnc desktop floats in the emulator.

Starts TigerVNC's Xvnc in Docker (`android/testinfra/vnc`: one 1920x1080 monitor, no password) on
this machine. The app gets the triple preset, with its Left, Center and Right screens showing
`vnc:xvnc#0`, `#1` and `#2`; the emulator reaches the container at 10.0.2.2:5901. Checks:
  - the app asks for three monitors and the server makes them (mode C, index R§8.4): 5760x1080;
  - local cursor: once the app points at the centre monitor, the server's cursor shape arrives and
    is drawn there (a screenshot of the glasses' display goes to --out);
  - each screen's texture, read back from the GPU, equals the server's monitor exactly: a CRC of
    its pixels against desktop `vncShot`'s of the same moment (the clock and the eyes are stopped
    so that the desktop holds still, and `vncShot` points where the app does, so that the server
    leaves the cursor out of both);
  - load (the backpressure of execution plan 5.6): with a slideshow of photo-like images changing
    every 300 ms, updates keep coming (2 a second or more), the session waits for the textures to
    catch up before asking for more, the renderer's uploads stay within their budget (4 ms a frame
    on average), and every texture has caught up within 2 s of the slideshow stopping. The frame
    rate is reported for idle and loaded windows (three each, alternating) and fails only below 90%
    of idle: on its own the emulator's rate wanders by about 5%, and the frame-rate targets (MT-2,
    MT-3) are measured on the phone.

A terminal is opened on the centre monitor and the photo-like image on the right one, so every
monitor has something to compare.

  .venv/bin/python android/testinfra/device/check-vnc.py --out /tmp/c56      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
import socket
import struct
import subprocess
import sys
import time
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)

PKG = cr.PKG
NAME = "arcdesk-vnc-c5"
IMAGE = "arcdesk-vnc-test"
PORT = 5901
MONITORS = {"Left": 0, "Center": 1, "Right": 2}


def docker(*args: str, check: bool = True) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True, check=check).stdout


def write_png(path: Path, rgba) -> None:
    h, w = rgba.shape[:2]
    raw = b"".join(b"\x00" + rgba[y, :, :3].tobytes() for y in range(h))
    def chunk(t: bytes, d: bytes) -> bytes:
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b""))


def vnc_sources(s: dict) -> dict:
    out = {}
    for ln in s["lines"]:
        if ln.startswith("source "):
            label = ln.split()[1]
            if label in MONITORS:
                out[label] = dict(p.split("=", 1) for p in ln.split()[3:] if "=" in p) | {"size": ln.split()[3]}
    return out


def wait(what: str, ok, seconds: float = 60) -> dict:
    deadline = time.time() + seconds
    s = {}
    while time.time() < deadline:
        s = cr.status()
        if ok(s):
            return s
        time.sleep(0.5)
    raise SystemExit(f"timed out waiting for {what}:\n" + "\n".join(s.get("lines", [])))


def stamped() -> tuple[float, dict]:
    """The status, and when it was taken: the middle of the dumpsys call (a few hundred ms)."""
    t0 = time.time()
    s = cr.status()
    return (t0 + time.time()) / 2, s


def fps_over(seconds: float) -> tuple[float, int, float, float, float]:
    """Frames a second, updates, the decoding and copying time per update (ms), and the GL thread's
    time bringing the three textures up to date, per frame (ms)."""
    ta, a = stamped()
    time.sleep(seconds)
    tb, b = stamped()
    n = int(b["updates"]) - int(a["updates"])
    frames = int(b["frames"]) - int(a["frames"])
    per = (lambda k: (float(b[k]) - float(a[k])) / n if n else 0.0)
    gl = sum(int(vb["updateMs"]) - int(vnc_sources(a)[k]["updateMs"]) for k, vb in vnc_sources(b).items())
    return frames / (tb - ta), n, per("decodeMs"), per("copyMs"), gl / max(1, frames)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--seconds", type=float, default=10, help="for each frame-rate window (six of them)")
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device"))
    os.environ["ANDROID_SERIAL"] = serial
    if not serial.startswith("emulator-"):
        raise SystemExit("this check runs on the emulator (it reaches the Mac at 10.0.2.2)")
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    result: dict = {"device": serial}
    docker("rm", "-f", NAME, check=False)
    docker("run", "--rm", "-d", "--name", NAME, "-p", f"127.0.0.1:{PORT}:{PORT}", "-e", "SECURITY=none", IMAGE)
    stay = cr.shell("settings get global stay_on_while_plugged_in").strip()
    try:
        for _ in range(100):
            try:
                with socket.create_connection(("127.0.0.1", PORT), timeout=1) as sock:
                    if sock.recv(12).startswith(b"RFB"):
                        break
            except OSError:
                pass
            time.sleep(0.2)
        cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
        for sc in cfg["screens"]:
            sc["source"] = f"vnc:xvnc#{MONITORS[sc['name']]}"
        cfg["hosts"] = [{"id": "xvnc", "kind": "vnc", "address": "10.0.2.2", "port": PORT, "security": "none"}]
        (out / "config.json").write_text(json.dumps(cfg, indent=1))
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
        time.sleep(2)
        cr.shell("svc power stayon true")
        cr.shell("input keyevent KEYCODE_WAKEUP")
        cr.shell(f"am force-stop {PKG}")                     # no pointer or connection left from a run before
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true")
        s = wait("three monitors", lambda s: s.get("vnc") == "xvnc" and s.get("connected") == "true"
                 and s.get("fb") == "5760x1080" and all(v["size"] == "1920x1080" and v["settled"] == "true"
                                                        for v in vnc_sources(s).values()) and len(vnc_sources(s)) == 3)
        result["layout"] = {k: s[k] for k in ("fb", "serverScreens", "monitors", "layoutRequested", "layoutStatus")}
        print(f"layout: {result['layout']}")
        ok = s["monitors"] == "1920x1080+0+0,1920x1080+1920+0,1920x1080+3840+0"
        # something on the other two monitors as well: a terminal in the centre, the photo on the right
        docker("exec", "-d", "-e", "DISPLAY=:1", NAME, "xterm", "-geometry", "80x16+2050+120", "-fa", "Monospace", "-fs", "13",
               "-bg", "#101820", "-fg", "#e0e8f0", "-e", "bash", "-c",
               "echo 'centre monitor (vnc:xvnc#1)'; echo; seq -f 'row %g: floating over the room' 1 10; exec sleep infinity")
        docker("exec", "-d", "-e", "DISPLAY=:1", NAME, "xwud", "-noclick", "-in", "/tmp/photo.xwd", "-geometry", "+4600+380")
        time.sleep(2)

        # the local cursor: point at the centre monitor
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es vncPointer 2880,540")
        s = wait("the cursor shape", lambda s: s.get("cursor", "-") != "-" and s.get("pointer") == "2880,540", 20)
        result["cursor"] = s["cursor"]
        xy = docker("exec", "-e", "DISPLAY=:1", NAME, "xdotool", "getmouselocation").split()[:2]
        result["server_pointer"] = " ".join(xy)
        ok &= xy == ["x:2880", "y:540"]
        time.sleep(1)
        shot = cr.screenshot(cr.status(), (1920, 1080))
        write_png(out / "glasses.png", shot)
        print(f"cursor {s['cursor']} at 2880,540 (the server's pointer: {result['server_pointer']}); screenshot {out / 'glasses.png'}")

        # exact content: stop what moves, then compare the textures with the server's pixels
        # (the image has no pkill)
        docker("exec", NAME, "sh", "-c", 'for p in /proc/[0-9]*; do case "$(cat $p/comm 2>/dev/null)" in '
               'xclock|xeyes) kill "${p#/proc/}";; esac; done')
        time.sleep(2)
        wait("the textures to catch up", lambda s: all(v["settled"] == "true" for v in vnc_sources(s).values()), 20)
        shotdir = out / "vncshot"
        # pointing where the app points, so the server leaves the cursor out of its pixels too
        p = subprocess.run(["./gradlew", "-q", ":core:vncShot", f"-Pargs=127.0.0.1 {PORT} {shotdir} --seconds 3 --pointer 2880,540"],
                           cwd=cr.REPO / "android", capture_output=True, text=True)
        (out / "vncshot.txt").write_text(p.stdout + p.stderr)
        server = {int(ln.split("screen")[1].split(".")[0]): ln.rsplit("crc=", 1)[1]
                  for ln in p.stdout.splitlines() if ln.startswith("wrote ") and "crc=" in ln}
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez digest true")
        s = wait("the digests", lambda s: all("digest" in v for v in vnc_sources(s).values()), 20)
        app = {MONITORS[k]: v["digest"] for k, v in vnc_sources(s).items()}
        cpu = {MONITORS[k]: v.get("cpuDigest") for k, v in vnc_sources(s).items()}
        result["digests"] = {"server": server, "app": app, "app_cpu": cpu}
        print(f"app CPU pixels: {cpu}")
        same = len(server) == 3 and all(server.get(i) == app.get(i) for i in range(3))
        print(f"texture CRCs: app {app}, server {server}: {'equal' if same else 'DIFFERENT'}")
        ok &= same

        # load: a new photo-like image every 300 ms. The emulator's frame rate wanders by a few per
        # cent on its own, so idle and loaded windows alternate, three of each, and the totals count.
        idles, loads = [], []
        for _ in range(3):
            idles.append(fps_over(a.seconds))
            docker("exec", "-d", NAME, "slideshow", "start")
            time.sleep(1.5)
            loads.append(fps_over(a.seconds))
            docker("exec", NAME, "slideshow", "stop", check=False)
            time.sleep(1.5)
        mean = (lambda xs, k: sum(x[k] for x in xs) / len(xs))
        idle, idle_updates = mean(idles, 0), sum(x[1] for x in idles)
        loaded, updates, decode_ms, copy_ms = mean(loads, 0), sum(x[1] for x in loads) / 3, mean(loads, 2), mean(loads, 3)
        gl_ms = mean(loads, 4)
        t_stop = time.time()                  # the slideshow has just stopped: how soon is everything uploaded?
        wait("the textures to catch up after the slideshow", lambda s: all(v["settled"] == "true" for v in vnc_sources(s).values()), 10)
        caught_up_s = time.time() - t_stop
        s = cr.status()
        result["load"] = {"idle_fps": round(idle, 2), "loaded_fps": round(loaded, 2), "idle_updates": idle_updates,
                          "windows": {"idle": [round(x[0], 2) for x in idles], "loaded": [round(x[0], 2) for x in loads]},
                          "max_interval_ms": s["maxIntervalMs"],
                          "updates_per_s": round(updates / a.seconds, 1), "decode_ms_per_update": round(decode_ms, 1),
                          "copy_ms_per_update": round(copy_ms, 1), "gl_upload_ms_per_frame": round(gl_ms, 2),
                          "caught_up_after_s": round(caught_up_s, 2), "waits": s["waits"], "timeouts": s["timeouts"]}
        print(f"load: {result['load']}")
        ok &= (updates / a.seconds >= 2 and int(s["waits"]) > 0 and gl_ms <= 4.0 and caught_up_s <= 2.0
               and loaded >= 0.90 * idle)
        result["pass"] = bool(ok)
    finally:
        cr.shell(f"settings put global stay_on_while_plugged_in {stay}")
        docker("rm", "-f", NAME, check=False)
    (out / "results.json").write_text(json.dumps(result, indent=1) + "\n")
    print("PASS" if result.get("pass") else "FAIL")
    return 0 if result.get("pass") else 1


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Execution plan 11.3: `arcdesk host` on this Mac serves each display, and the app shows them.

Runs `arcdesk host --preset triple` on this Mac, so it adds three displays and moves windows for
about two minutes, then puts everything back. Each display is painted one colour: red, green and
blue for Left, Center and Right (`tests/mac/paint_displays.py`). The emulator reaches the Mac's
127.0.0.1 as 10.0.2.2, so the app connects straight to the ports the layout gives (on a phone that
path is the SSH tunnel, as `check-host.py` checks with X11). Checks:
  - the layout gives each display its own port, 5901 to 5903;
  - the app connects to each, every framebuffer is 1920x1080, and each texture holds exactly its
    display's colour (CRC of the pixels read back from the GPU). The time from start is reported;
  - after hosting stops, the Mac's displays are as they were.
Needs Screen Recording permission for the program that runs it, and the app installed.

  .venv/bin/python android/testinfra/device/check-host-mac.py --out /tmp/c113      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent


def _load(name: str, file: str):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


ch = _load("check_host", "check-host.py")
cr, cw, cv = ch.cr, ch.cw, ch.cv
PKG, REPO = cr.PKG, cr.REPO
PY = sys.executable


def displays() -> list:
    out = subprocess.run([PY, "-m", "arcdesk", "displays"], cwd=REPO, capture_output=True, text=True).stdout
    return sorted(" ".join(ln.split()) for ln in out.splitlines() if "@" in ln)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c113"))
    ap.add_argument("--seconds", type=float, default=150, help="how long hosting runs (it puts the displays back after)")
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

    before = displays()
    lay_file = args.out / "host.json"
    lay_file.unlink(missing_ok=True)
    log = open(args.out / "host.log", "w")
    host = subprocess.Popen([PY, "-m", "arcdesk", "host", "--preset", "triple", "--run-for", str(args.seconds),
                             "--json", str(lay_file)], cwd=REPO, stdout=log, stderr=subprocess.STDOUT)
    paint = None
    try:
        for _ in range(300):
            if lay_file.exists() and lay_file.stat().st_size:
                break
            if host.poll() is not None:
                raise SystemExit("arcdesk host stopped: " + (args.out / "host.log").read_text())
            time.sleep(0.1)
        lay = json.loads(lay_file.read_text())
        ports = [d["vnc_port"] for d in lay["displays"]]
        check("each display has its own port", lay["platform"] == "macos" and ports == [5901, 5902, 5903],
              ", ".join(f"{d['name']} on {d['vnc_port']}" for d in lay["displays"]))
        colours = " ".join(f"{d['display']}=" + "".join(f"{c:02x}" for c in ch.COLOURS[i]) for i, d in enumerate(lay["displays"]))
        paint = subprocess.Popen([PY, str(REPO / "tests/mac/paint_displays.py"), str(args.seconds - 20), colours],
                                 cwd=REPO, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

        ids = [f"mac-{d['name'].lower()}" for d in lay["displays"]]
        want = [{"name": d["name"], "source": f"vnc:{i}", "yaw": float(d["yaw"]), "pitch": float(d["pitch"]),
                 "width": float(d["width"]), "distance": float(d["distance"])} for d, i in zip(lay["displays"], ids)]
        cfg = {"mode": "anchored", "screens": want,
               "hosts": [{"id": i, "kind": "vnc", "address": "10.0.2.2", "port": d["vnc_port"], "label": d["name"],
                          "security": "none"} for d, i in zip(lay["displays"], ids)]}
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        t0 = time.time()
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true")

        def drawn(s):
            v, src = ch.vnc_lines(s), cw.sources(s)
            return s if all(v.get(i, {}).get("connected") == "true" for i in ids) and all(
                int(src.get(w["name"], {}).get("uploads", "0")) > 0 and src.get(w["name"], {}).get("settled") == "true"
                for w in want) else None

        s, _ = cw.until("the Mac's screens", drawn, 90)
        took = time.time() - t0
        v = ch.vnc_lines(s)
        seen = ", ".join(i + " " + v[i]["address"] + " " + v[i]["fb"] for i in ids)
        check("the app shows the Mac's three displays", cw.placed(s, want) and all(v[i]["fb"] == "1920x1080" for i in ids),
              f"{seen}; {took:.1f} s from start")
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez digest true")
        s, _ = cw.until("the digests", lambda s: s if all("digest" in cw.sources(s).get(w["name"], {}) for w in want) else None, 30)
        got = {w["name"]: cw.sources(s)[w["name"]]["digest"] for w in want}
        exp = {w["name"]: ch.solid_crc(1920, 1080, ch.COLOURS[i]) for i, w in enumerate(want)}
        check("each screen shows its own display's pixels", got == exp, f"app {got}, expected {exp}")
        cv.write_png(args.out / "glasses.png", cr.screenshot(cr.status(), (1920, 1080)))
        result["took_s"] = round(took, 1)
    finally:
        cr.shell(f"am force-stop {PKG}")
        if paint and paint.poll() is None:
            paint.terminate()
        if host.poll() is None:
            host.terminate()                    # SIGTERM: hosting puts the displays back
        host.wait(60)
        log.close()
    time.sleep(2)
    after = displays()
    check("the Mac's displays are as they were", after == before, after)
    (args.out / "result.json").write_text(json.dumps(result, indent=1) + "\n")
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

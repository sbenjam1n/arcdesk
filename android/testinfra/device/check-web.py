#!/usr/bin/env python3
"""Execution plan 9.2: a web page on a screen, browsed with the trackpad and keyboard.

A test site is served from this machine's loopback (127.0.0.1, which the emulator reaches as
10.0.2.2). Each page reports what it received in its title, and the app's status shows the title.
The app gets one screen, `web:http://10.0.2.2:<port>/index.html`, straight ahead. Checks:
  - the page loads and shows on the glasses (its colours, in a screenshot);
  - a tap on the trackpad clicks where the pointer is (the screen's centre at first), and a drag
    moves the pointer first (gain 2);
  - text typed on the phone goes into the page's focused field, and keys reach the page;
  - a mouse wheel over the trackpad scrolls the page, both ways;
  - a link navigates, and Alt+Left goes back;
  - rebuilding the glasses' picture keeps the page as it was (no reload).

  .venv/bin/python android/testinfra/device/check-web.py --out /tmp/c92    # from the repo root
"""
from __future__ import annotations

import argparse
import functools
import http.server
import importlib.util
import json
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
cr = cp.cr
PKG = cr.PKG

INDEX = """<!doctype html><html><head><title>ArcDesk web check</title>
<style>body{margin:0;background:#1d5f8a;color:#fff;font:32px sans-serif}
#b{position:absolute;left:760px;top:390px;width:400px;height:300px;background:#e8a33d;color:#000;font-size:48px;border:0}
#t{position:absolute;left:660px;top:120px;width:600px;font-size:40px}
#l{position:absolute;left:100px;top:860px;width:400px;height:120px;background:#3a3;color:#fff;font-size:48px;display:block}
#spacer{position:absolute;top:0;left:0;width:10px;height:5000px}</style></head>
<body><div id="spacer"></div><input id="t" placeholder="type here"><button id="b">Click me</button>
<a id="l" href="page2.html">Page two</a>
<script>
b.onclick = e => { document.title = 'clicked ' + e.clientX + ',' + e.clientY; t.focus(); };
t.oninput = () => { document.title = 'typed ' + t.value; };
window.onscroll = () => { document.title = 'scrolled ' + Math.round(window.scrollY); };
document.onkeydown = e => { if (e.key === 'F2') document.title = 'key ' + e.key; };
</script></body></html>
"""
PAGE2 = """<!doctype html><html><head><title>Page two</title>
<style>body{margin:0;background:#6a2c70;color:#fff;font:64px sans-serif}</style></head>
<body><p>The second page.</p></body></html>
"""


def web() -> dict:
    s = cr.status()
    ln = next((x for x in s["lines"] if x.startswith("web ")), "")
    # the line's keys are prefixed (webTitle=...): read them without it
    return {k[3].lower() + k[4:]: v for k, v in (p.split("=", 1) for p in ln.split()[1:] if "=" in p)}


def until(what: str, ok, seconds: float = 10):
    end = time.time() + seconds
    while time.time() < end:
        r = ok()
        if r:
            return r
        time.sleep(0.2)
    raise SystemExit(f"timed out waiting for {what}: {web()}")


def title_is(t: str) -> dict:
    return until(f"the title {t!r}", lambda: (lambda w: w if w.get("title") == t.replace(" ", "_") else None)(web()))


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c92"))
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    result: dict = {}
    ok = True

    def check(name: str, passed: bool, detail="") -> None:
        nonlocal ok
        ok &= passed
        passed = bool(passed)
        result[name] = {"pass": passed, "detail": detail}
        print(f"{name}: {passed}{f' ({detail})' if detail != '' else ''}")

    site = Path(tempfile.mkdtemp(prefix="arcdesk-web-"))
    (site / "index.html").write_text(INDEX)
    (site / "page2.html").write_text(PAGE2)
    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a):
            pass

    handler = functools.partial(Quiet, directory=str(site))
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://10.0.2.2:{server.server_address[1]}/index.html"
    try:
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cfg = {"mode": "anchored", "screens": [{"name": "Web", "source": f"web:{url}", "distance": 1.6, "width": 1.0}]}
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab input")
        w = until("the page", lambda: (lambda w: w if w.get("loads", "0") != "0" and w.get("frames", "0") != "0" else None)(web()), 20)
        check("the page loads", w["title"] == "ArcDesk_web_check" and w["progress"] == "100", f"{w['title']}, {w['frames']} frames")

        time.sleep(1.0)
        shot = cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)
        cp.cv.write_png(args.out / "glasses.png", shot.astype(np.uint8))
        blue = np.abs(shot - [0x1d, 0x5f, 0x8a]).sum(axis=2) < 40
        orange = np.abs(shot - [0xe8, 0xa3, 0x3d]).sum(axis=2) < 40
        check("it shows on the glasses", blue.mean() > 0.3 and orange.mean() > 0.02,
              f"page blue {blue.mean():.2f}, button orange {orange.mean():.3f} of the picture")

        x0, y0, x1, y1 = ci.trackpad_bounds()
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        cr.shell(f"input tap {cx} {cy}")
        title_is("clicked 960,540")
        check("a tap clicks at the pointer", True, "960,540")

        cr.shell("input text hello%sdesk")
        title_is("typed hello desk")
        check("typing goes into the focused field", True)
        cr.shell("input keyevent KEYCODE_F2")
        title_is("key F2")
        check("keys reach the page", True)

        cr.shell(f"input swipe {cx} {cy} {cx + 50} {cy + 25} 400")
        time.sleep(0.5)
        cr.shell(f"input tap {cx} {cy}")
        w = until("a click", lambda: (lambda w: w if w.get("title", "").startswith("clicked_") and w["title"] != "clicked_960,540" else None)(web()))
        px, py = (int(v) for v in w["title"][len("clicked_"):].split(","))
        check("a drag moves the pointer (gain 2)", abs(px - 1060) <= 3 and abs(py - 590) <= 3, f"clicked at {px},{py}, about 1060,590 wanted")

        cr.shell(f"input mouse scroll {cx} {cy} --axis VSCROLL,-3")
        down = until("a scroll", lambda: (lambda w: w if w.get("title", "").startswith("scrolled_") else None)(web()))["title"]
        time.sleep(1.0)
        down = web()["title"]
        cr.shell(f"input mouse scroll {cx} {cy} --axis VSCROLL,1")
        time.sleep(1.0)
        up = web()["title"]
        yd, yu = int(down.split("_")[1]), int(up.split("_")[1])
        check("the wheel scrolls the page", yd > 0 and 0 < yu < yd, f"3 notches down: {yd} px; 1 up: {yu} px")

        # the link is at 100..500 x 860..980 of the page; scroll back to the top first
        cr.shell(f"input mouse scroll {cx} {cy} --axis VSCROLL,5")
        time.sleep(1.0)
        for _ in range(2):
            cr.shell(f"input swipe {cx} {cy} {cx - 228} {cy + 81} 400")       # (1060,590) to about (150,920), at gain 2
            time.sleep(0.3)
        cr.shell(f"input tap {cx} {cy}")
        w = title_is("Page two")
        check("a link navigates", w["url"].endswith("/page2.html"), w["url"])
        cr.shell("input keycombination KEYCODE_ALT_LEFT KEYCODE_DPAD_LEFT")
        w = until("going back", lambda: (lambda w: w if w.get("url", "").endswith("/index.html") else None)(web()))
        check("Alt+Left goes back", True, w["url"])
        time.sleep(1.0)
        before = web()
        shows0 = int(cr.status()["shows"])

        # a rebuild of the glasses' picture (a test extra that changes rebuilds it): the page stays as it was
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still true --es tab input")
        until("the rebuilt picture", lambda: (lambda s: int(s.get("shows", "0")) > shows0 and int(s.get("frames", "0")) > 30)(cr.status()), 20)
        time.sleep(1.5)
        after = web()
        shows1 = int(cr.status()["shows"])
        check("a rebuild keeps the page", shows1 > shows0 and after["loads"] == before["loads"] and after["url"] == before["url"] and int(after["frames"]) > 0,
              f"rebuilt: presentations {shows0} -> {shows1}; loads {before['loads']} then {after['loads']}, {after['url']}")
        shot = cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)
        cp.cv.write_png(args.out / "glasses-rebuilt.png", shot.astype(np.uint8))
        blue = np.abs(shot - [0x1d, 0x5f, 0x8a]).sum(axis=2) < 40
        check("and shows it", blue.mean() > 0.3, f"page blue {blue.mean():.2f}")
    finally:
        server.shutdown()

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Execution plan 9.6: the trackpad's gestures and the phone's keyboard, on a web screen, in the emulator.

A test page is served from this machine's loopback (the emulator reaches it as 10.0.2.2). It is
wider and taller than the screen, and reports in its title how far it has scrolled, its zoom, and
the clicks, touches and keys it received; the app's status shows the title. Touches are played on
the real trackpad view through the activity's `touches` extra (`adb shell input` makes one finger
only, and the emulator's own multi-touch puts its keyboard into stylus mode). Checks:
  - a tap clicks;
  - two fingers scroll the page up and down, and sideways: wheel events the right way, on one axis;
  - a quick two-finger flick coasts on after the fingers lift (more wheel events, and the page
    scrolls), and with inertia off it doesn't;
  - one finger along the right-edge strip scrolls;
The wheel events are what the page receives: for a few seconds after it loads (and at times after),
the emulator's WebView takes them without scrolling, so scrolls are checked by the events.
  - tap, then touch again and move: the page gets a drag (a touch that moves);
  - a pinch, set to zoom, zooms the page; set to resize (the default), widens the screen;
  - three fingers up show the phone's keyboard, three down hide it; the Keyboard button shows it
    and Back hides it; Enter goes to the page;
  - the settings are kept on the phone.

  .venv/bin/python android/testinfra/device/check-trackpad.py --out /tmp/c96    # from the repo root
"""
from __future__ import annotations

import argparse
import functools
import http.server
import importlib.util
import json
import re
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


ci = _load("check_input", "check-input.py")
cr = ci.cr
PKG = cr.PKG

INDEX = """<!doctype html><html><head><title>start</title><meta name="viewport" content="width=device-width, initial-scale=1">
<style>body{margin:0;background:#1d5f8a}#spacer{position:absolute;top:0;left:0;width:3000px;height:60000px;background:#6a2c70}</style></head>
<body><div id="spacer"></div><script>
let c = 0, ts = 0, tm = 0, k = 0, wh = 0, v = 0, h = 0;
function report() {
  const z = window.visualViewport ? visualViewport.scale.toFixed(2) : '0';
  document.title = 'x' + Math.round(scrollX) + '_y' + Math.round(scrollY) + '_z' + z + '_c' + c + '_s' + ts + '_m' + tm + '_k' + k + '_w' + wh + '_v' + v + '_h' + h;
}
addEventListener('scroll', report);
if (window.visualViewport) visualViewport.addEventListener('resize', report);
addEventListener('click', () => { c++; report(); });
addEventListener('touchstart', () => { ts++; report(); }, {passive: true});
addEventListener('touchmove', () => { tm++; report(); }, {passive: true});
addEventListener('wheel', e => { wh++; v += Math.sign(e.deltaY); h += Math.sign(e.deltaX); report(); }, {passive: true});
addEventListener('keydown', e => { if (e.key === 'Enter') { k++; report(); } });
report();
</script></body></html>
"""


def page() -> dict:
    """The page's report: x, y (scroll), z (zoom), c (clicks), s and m (touches started, moved), k (Enters),
    w (wheel events), v and h (their directions added up: down and right positive)."""
    s = cr.status()
    ln = next((x for x in s["lines"] if x.startswith("web ")), "")
    title = next((p.split("=", 1)[1] for p in ln.split()[1:] if p.startswith("webTitle=")), "")
    return {m[0]: float(m[1:]) for m in title.split("_") if re.fullmatch(r"[a-z]-?[\d.]+", m)}


def until(what: str, ok, seconds: float = 10):
    end = time.time() + seconds
    while time.time() < end:
        r = ok()
        if r:
            return r
        time.sleep(0.2)
    raise SystemExit(f"timed out waiting for {what}: {page()}")


def settle(seconds: float = 0.8) -> dict:
    """The page once it has stopped changing (a scroll finished)."""
    last, still = page(), time.time()
    while time.time() - still < seconds:
        time.sleep(0.15)
        now = page()
        if now != last:
            last, still = now, time.time()
    return last


def start(extra: str) -> None:
    cr.shell(f"am start -n {PKG}/.MainActivity {extra}")


def touches(script: str, wait: float) -> None:
    start(f"--es touches '{script}'")
    time.sleep(wait)


def settings(s: dict) -> None:
    start(f"--es trackpad '{json.dumps(s)}'")
    time.sleep(0.5)


def keyboard() -> bool:
    return "mInputShown=true" in cr.shell("dumpsys input_method")


def screen_width() -> float:
    ln = next(x for x in cr.status()["lines"] if x.startswith("screen=0 "))
    return float(re.search(r" width=([\d.]+)", ln).group(1))


def two(x0: float, y0: float, dx: float, dy: float, ms: int, steps: int = 10, gap: float = 120) -> str:
    """Two fingers [gap] apart moving by ([dx], [dy]) over [ms], then lifting one after the other."""
    ev = [f"0 down 0 {x0} {y0}", f"10 pdown 1 {x0} {y0} {x0 + gap} {y0}"]
    for i in range(1, steps + 1):
        x, y = x0 + dx * i / steps, y0 + dy * i / steps
        ev.append(f"{10 + ms * i // steps} move 0 {x:.0f} {y:.0f} {x + gap:.0f} {y:.0f}")
    x, y = x0 + dx, y0 + dy
    ev += [f"{ms + 15} pup 1 {x:.0f} {y:.0f} {x + gap:.0f} {y:.0f}", f"{ms + 20} up 0 {x:.0f} {y:.0f}"]
    return ";".join(ev)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c96"))
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    result: dict = {}
    ok = True

    def check(name: str, passed: bool, detail="") -> None:
        nonlocal ok
        ok &= bool(passed)
        result[name] = {"pass": bool(passed), "detail": detail}
        print(f"{name}: {bool(passed)}{f' ({detail})' if detail != '' else ''}")

    site = Path(tempfile.mkdtemp(prefix="arcdesk-trackpad-"))
    (site / "index.html").write_text(INDEX)

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Quiet, directory=str(site)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://10.0.2.2:{server.server_address[1]}/index.html"
    try:
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")
        cr.shell(f"run-as {PKG} mkdir -p files")
        cfg = {"mode": "anchored", "screens": [{"name": "Web", "source": f"web:{url}", "distance": 1.6, "width": 1.0}]}
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab input")
        until("the page", lambda: page().get("c") == 0 or None, 25)
        time.sleep(1.0)
        x0, y0, x1, y1 = ci.trackpad_bounds()
        w, h = x1 - x0, y1 - y0
        cx, cy = w // 2, h // 2
        print(f"trackpad {w}x{h} at {x0},{y0}")
        # for a few seconds after it loads, the page takes wheel events without scrolling (the emulator's
        # WebView still busy with it): wheel until it moves, then back to the top
        def wheeled():
            cr.shell(f"input mouse scroll {x0 + cx} {y0 + cy} --axis VSCROLL,-1")
            time.sleep(0.4)
            return page().get("y", 0) > 0 or None
        until("the page to scroll", wheeled, 30)
        cr.shell(f"input mouse scroll {x0 + cx} {y0 + cy} --axis VSCROLL,20")
        until("the top", lambda: page().get("y") == 0 or None)

        touches(f"0 down 0 {cx} {cy};60 up 0 {cx} {cy}", 1.0)
        p = until("a click", lambda: (lambda p: p if p.get("c") == 1 else None)(page()))
        check("a tap clicks", p["c"] == 1, p)

        # two fingers, inertia off: up scrolls the page down (natural), down back up, left scrolls right
        def delta(f) -> dict:
            before = settle()
            f()
            after = settle()
            return {k: after.get(k, 0) - before.get(k, 0) for k in ("w", "v", "h", "x", "y")} | {"after": after}
        settings({"inertia": False})
        up = delta(lambda: touches(two(cx - 100, cy + 300, 0, -600, 400), 1.0))
        down = delta(lambda: touches(two(cx - 100, cy - 300, 0, 300, 400), 1.0))
        check("two fingers up scroll down, and down back up", up["v"] >= 8 and up["h"] == 0 and down["v"] <= -4 and down["h"] == 0,
              f"up: {up['v']:.0f} wheel events down; down: {-down['v']:.0f} up")
        left = delta(lambda: touches(two(cx + 200, cy, -500, 0, 400), 1.0))
        check("two fingers left scroll right", left["h"] >= 6 and left["v"] == 0, f"{left['h']:.0f} wheel events right, {left['v']:.0f} down")

        # a quick flick: with inertia the scroll goes on after the fingers lift
        touches(two(cx - 100, cy + 200, 0, -300, 60, steps=6), 0.3)
        lifted = page()
        still = settle(1.2)
        settings({"inertia": True})
        touches(two(cx - 100, cy + 200, 0, -300, 60, steps=6), 0.3)
        lifted2 = page()
        coasted = settle(1.2)
        check("a flick coasts on with inertia, and not without",
              still["w"] == lifted["w"] and coasted["w"] - lifted2["w"] >= 8 and coasted["y"] > lifted2["y"],
              f"after the lift without: {still['w'] - lifted['w']:.0f} wheel events; with: {coasted['w'] - lifted2['w']:.0f}, "
              f"the page {lifted2['y']:.0f} to {coasted['y']:.0f} px")

        # one finger along the right-edge strip
        ex = w - 10
        strip = delta(lambda: touches(";".join([f"0 down 0 {ex} {cy + 300}"] + [f"{20 * i} move 0 {ex} {cy + 300 - 60 * i}" for i in range(1, 11)] + [f"400 up 0 {ex} {cy - 300}"]), 1.0))
        check("one finger along the right edge scrolls", strip["v"] >= 8 and strip["h"] == 0, f"{strip['v']:.0f} wheel events down")

        # tap, then touch again and move: a drag (the web screen's left button is a finger)
        before = page()
        touches(f"0 down 0 {cx} {cy};60 up 0 {cx} {cy};200 down 0 {cx} {cy};" + ";".join(f"{200 + 20 * i} move 0 {cx + 15 * i} {cy}" for i in range(1, 9)) + f";420 up 0 {cx + 120} {cy}", 1.0)
        drag = settle()
        check("tap then drag holds the button", drag["s"] - before["s"] >= 2 and drag["m"] - before["m"] >= 3,
              f"{drag['s'] - before['s']:.0f} touches started, {drag['m'] - before['m']:.0f} moves")

        # a pinch: zoom the page; then the default, resize the screen
        settings({"pinch": "ZOOM"})
        z0 = settle()["z"]
        touches(f"0 down 0 {cx - 60} {cy};10 pdown 1 {cx - 60} {cy} {cx + 60} {cy};" + ";".join(f"{10 + 30 * i} move 0 {cx - 60 - 20 * i} {cy} {cx + 60 + 20 * i} {cy}" for i in range(1, 9)) +
                f";300 pup 1 {cx - 220} {cy} {cx + 220} {cy};310 up 0 {cx - 220} {cy}", 1.0)
        z1 = settle()["z"]
        check("a pinch set to zoom zooms the page", z1 > z0 * 1.2, f"zoom {z0} to {z1}")
        settings({})
        w0 = screen_width()
        touches(f"0 down 0 {cx - 60} {cy};10 pdown 1 {cx - 60} {cy} {cx + 60} {cy};" + ";".join(f"{10 + 30 * i} move 0 {cx - 60 - 15 * i} {cy} {cx + 60 + 15 * i} {cy}" for i in range(1, 9)) +
                f";300 pup 1 {cx - 180} {cy} {cx + 180} {cy};310 up 0 {cx - 180} {cy}", 1.0)
        w1 = screen_width()
        check("a pinch resizes the screen by the fingers' spread", abs(w1 - w0 * 3.0) < 0.05, f"width {w0} to {w1} m (spread ×3)")
        time.sleep(0.6)
        saved = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        check("the new width is saved", abs(saved["screens"][0]["width"] - w1) < 1e-6, saved["screens"][0]["width"])

        # three fingers up show the keyboard, down hide it
        three = lambda dy: ";".join([f"0 down 0 {cx - 100} {cy}", f"5 pdown 1 {cx - 100} {cy} {cx} {cy}", f"10 pdown 2 {cx - 100} {cy} {cx} {cy} {cx + 100} {cy}"] +
                                    [f"{10 + 20 * i} move 0 {cx - 100} {cy + dy * i / 6:.0f} {cx} {cy + dy * i / 6:.0f} {cx + 100} {cy + dy * i / 6:.0f}" for i in range(1, 7)] +
                                    [f"200 up 0 {cx - 100} {cy + dy}"])
        touches(three(-250), 1.5)
        shown = keyboard()
        touches(three(250), 1.5)
        check("three fingers up show the keyboard, down hide it", shown and not keyboard(), f"shown {shown}, then {keyboard()}")

        # the Keyboard button and Back; Enter on the keyboard goes to the page
        start("--es keyboard show")
        time.sleep(1.5)
        shown = keyboard()
        k0 = page()["k"]
        cr.shell("input keyevent ENTER")
        until("Enter on the page", lambda: page()["k"] > k0 or None, 5)
        cr.shell("input keyevent BACK")
        time.sleep(1.5)
        check("the keyboard shows, Enter reaches the page, and Back hides it", shown and not keyboard(), f"shown {shown}, Enter {page()['k'] - k0:.0f}, after Back {keyboard()}")

        settings({"pointerSpeed": 3.5, "edgeScroll": "LEFT"})
        prefs = cr.shell(f"run-as {PKG} cat shared_prefs/trackpad.xml")
        check("the settings are kept", "3.5" in prefs and "LEFT" in prefs, re.sub(r"\s+", " ", prefs)[-160:])
    finally:
        server.shutdown()
    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

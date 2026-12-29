#!/usr/bin/env python3
"""Execution plan 9.5: a PDF on a screen, which reads well at the default size.

A three-page Letter PDF is made here (no libraries: the PDF is written by hand, in Helvetica).
Page 1 has a 72 pt black square, to measure the page's size on the glasses, and a row of 11 pt
x's, to measure body text's x-height. Pages 2 and 3 each have a coloured block.

The app gets one screen at the default size (1.0 m wide at 1.6 m, 1920x1080) showing
`pdf:http://10.0.2.2:<port>/check.pdf` (this machine's loopback, as the emulator sees it).
  - The document opens: 3 pages, page 1, at the width of the screen.
  - It reads well. 11 pt text's x-height, measured on the glasses' picture, is at least 12 arcmin
    (0.2°): the critical print size, above which reading speed is at its best. The ink is dark on
    white paper.
  - The wheel, Page Down, Right (next page), End, Home, + and 0, and P (whole page) do what they
    say. The page and zoom are read from the status, and the colour blocks from the picture.
  - Rebuilding the glasses' picture keeps the place in the document.
  - The panel's "PDF…" button opens the system picker. A file picked from Downloads opens
    (content://), and the app keeps read access to it.

  .venv/bin/python android/testinfra/device/check-pdf.py --out /tmp/c95    # from the repo root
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

# the default screen: 1.0 m wide at 1.6 m
SCREEN_DEG = 2 * np.degrees(np.arctan(0.5 / 1.6))
SQUARE = (468, 648, 72)            # x, y (PDF coordinates, from the bottom left), side, in points
X_ROW = (72, 600, 11, 30)          # x, baseline y, size, count of x's
HELVETICA_X = 0.523                # Helvetica's x-height, in ems
BODY = [
    "Reading on the glasses: this page is fit to the width of the screen, as it opens.",
    "Body text is set in 11 point Helvetica, as in a manual or a paper. At the default size",
    "its x-height subtends about a third of a degree, above the critical print size, so",
    "reading speed is not limited by the size of the print. The wheel scrolls; Page Down",
    "goes a screen; the arrows go a page; plus and minus zoom; zero fits the width again.",
]


def _esc(s: str) -> str:
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")


def make_pdf() -> bytes:
    """Three Letter pages, written by hand."""
    def text(font: str, size: float, x: float, y: float, s: str) -> str:
        return f"BT /{font} {size} Tf {x} {y} Td ({_esc(s)}) Tj ET\n"

    sx, sy, side = SQUARE
    p1 = text("F2", 24, 72, 720, "ArcDesk PDF check") + f"0 0 0 rg {sx} {sy} {side} {side} re f\n"
    p1 += text("F1", X_ROW[2], X_ROW[0], X_ROW[1], "x" * X_ROW[3])
    for k, line in enumerate(BODY):
        p1 += text("F1", 11, 72, 570 - 14 * k, line)
    p2 = text("F2", 24, 72, 720, "Page two") + "1 0 0 rg 72 400 300 150 re f\n"
    p3 = text("F2", 24, 72, 720, "Page three") + "0 0.7 0 rg 72 72 300 150 re f\n"      # at the bottom: End shows it
    objs = [
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [5 0 R 7 0 R 9 0 R] /Count 3 >>",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>",
    ]
    for content in (p1, p2, p3):
        n = len(objs) + 1
        objs.append(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
                    f"/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents {n + 1} 0 R >>")
        objs.append(f"<< /Length {len(content.encode('latin-1'))} >>\nstream\n{content}endstream")
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, o in enumerate(objs, 1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n{o}\nendobj\n".encode("latin-1")
    xref = len(out)
    out += f"xref\n0 {len(objs) + 1}\n0000000000 65535 f \n".encode()
    for off in offsets:
        out += f"{off:010d} 00000 n \n".encode()
    out += f"trailer\n<< /Size {len(objs) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    return bytes(out)


def pdf() -> dict:
    ln = next((x for x in cr.status()["lines"] if x.startswith("pdf ")), "")
    # the line's keys are prefixed (pdfPage=...): read them without it
    return {k[3].lower() + k[4:]: v for k, v in (p.split("=", 1) for p in ln.split()[1:] if "=" in p)}


def until(what: str, ok, seconds: float = 10):
    end = time.time() + seconds
    while time.time() < end:
        r = ok(pdf())
        if r:
            return r
        time.sleep(0.2)
    raise SystemExit(f"timed out waiting for {what}: {pdf()}")


def settle(seconds: float = 0.8) -> dict:
    """Waits until the screen has drawn what the layout says (renders done) and returns the status."""
    time.sleep(seconds)
    last = None
    for _ in range(30):
        p = pdf()
        if last and p.get("renders") == last.get("renders") and p.get("draws") == last.get("draws"):
            return p
        last = p
        time.sleep(0.3)
    return last


def shot() -> np.ndarray:
    return cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(int)


def colour_fraction(img: np.ndarray, rgb) -> float:
    return float((np.abs(img - rgb).sum(axis=2) < 60).mean())


def measure(img: np.ndarray, min_run: int | None = None) -> dict:
    """The square and the x row on the glasses' picture: the page's scale and the text's x-height."""
    lum = img.mean(axis=2)
    # only inside the page (the white): around the screen the picture is black too
    bright = lum > 200
    rows = np.where(bright.sum(axis=1) > 100)[0]
    cols = np.where(bright.sum(axis=0) > 100)[0]
    if not len(rows) or not len(cols):
        raise SystemExit("no page on the glasses' picture")
    y0, y1, x0, x1 = rows[0] + 2, rows[-1] - 2, cols[0] + 2, cols[-1] - 2
    dark = np.zeros_like(bright)
    dark[y0:y1, x0:x1] = lum[y0:y1, x0:x1] < 60
    if min_run is None:
        # 60% of the square's side if the page fills the width: longer than any stroke of the heading
        min_run = int(0.6 * SQUARE[2] * (x1 - x0) / 612)
    # the square is the only solid dark area: rows with a long dark run
    best = []
    for y in range(y0, y1):
        row = dark[y]
        if row.sum() < min_run:
            continue
        d = np.diff(np.concatenate([[0], row.astype(int), [0]]))
        starts, ends = np.where(d == 1)[0], np.where(d == -1)[0]
        k = int(np.argmax(ends - starts))
        if ends[k] - starts[k] >= min_run:
            best.append((y, starts[k], ends[k]))
    if not best:
        raise SystemExit("no square on the glasses' picture")
    top, bottom = best[0][0], best[-1][0]
    left = int(np.median([b[1] for b in best]))
    right = int(np.median([b[2] for b in best]))
    k = (right - left) / SQUARE[2]                      # display pixels per point
    page_left = left - SQUARE[0] * k
    page_top = top - (792 - SQUARE[1] - SQUARE[2]) * k
    # the x row: ink between a little above the x-height and the baseline
    x0, base, size, n = X_ROW
    y_base = page_top + (792 - base) * k
    band = lum[int(y_base - size * k):int(y_base + 0.3 * size * k), int(page_left + x0 * k):int(page_left + (x0 + n * 0.5 * size) * k)]
    ink_rows = np.where((band < 128).sum(axis=1) >= 3)[0]
    x_height = int(ink_rows[-1] - ink_rows[0] + 1) if len(ink_rows) else 0
    # the page's width on the picture: the white across the square's row
    white = np.where(lum[(top + bottom) // 2] > 200)[0]
    page_w = int(white[-1] - white[0] + 1) if len(white) else 0
    return {"square": [left, top, right - left, bottom - top + 1], "px_per_pt": round(k, 3), "x_height_px": x_height,
            "ink_min": int(band.min()) if band.size else 255, "paper": int(np.median(lum[(top + bottom) // 2, white])) if len(white) else 0,
            "page_w_px": page_w}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c95"))
    ap.add_argument("--no-picker", action="store_true", help="skip the system picker part")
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

    data = make_pdf()
    site = Path(tempfile.mkdtemp(prefix="arcdesk-pdf-"))
    (site / "check.pdf").write_bytes(data)
    (args.out / "check.pdf").write_bytes(data)

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Quiet, directory=str(site)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://10.0.2.2:{server.server_address[1]}/check.pdf"
    try:
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cfg = {"mode": "anchored", "screens": [{"name": "Manual", "source": f"pdf:{url}"}]}      # the default size
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab input")
        p = until("the document", lambda p: p if p.get("state") == "failed" or (p.get("state") == "open" and p.get("renders", "0") != "0") else None, 30)
        check("the document opens", p["state"] == "open" and p["pages"] == "3" and p["page"] == "1" and p["zoom"] == "1.00",
              f"{p['state']}, {p['pages']} pages, page {p['page']}, zoom {p['zoom']}, first page rendered in {p.get('renderMs')} ms")

        p = settle()
        img = shot()
        cp.cv.write_png(args.out / "glasses.png", img.astype(np.uint8))
        m = measure(img)
        arcmin_per_px = SCREEN_DEG * 60 / m["page_w_px"] if m["page_w_px"] else 0
        x_arcmin = m["x_height_px"] * arcmin_per_px
        want_px = X_ROW[2] * HELVETICA_X * m["px_per_pt"]
        result["measure"] = m
        check("it fills the screen's width", abs(m["px_per_pt"] * 612 - m["page_w_px"]) <= 0.02 * m["page_w_px"],
              f"page {m['page_w_px']} px wide on the picture; 612 pt at {m['px_per_pt']} px/pt is {612 * m['px_per_pt']:.0f}")
        check("11 pt text reads well (x-height ≥ 12 arcmin)", x_arcmin >= 12 and abs(m["x_height_px"] - want_px) <= 2.5,
              f"x-height {m['x_height_px']} display px (Helvetica's {want_px:.1f} expected) = {x_arcmin:.1f} arcmin = {x_arcmin / 60:.2f}°")
        check("the ink is dark on white", m["ink_min"] <= 90 and m["paper"] >= 220, f"darkest ink {m['ink_min']}, paper {m['paper']}")

        x0, y0, x1, y1 = ci.trackpad_bounds()
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        cr.shell(f"input mouse scroll {cx} {cy} --axis VSCROLL,-3")
        p = until("a scroll", lambda p: p if p.get("scrollY") == "288" else None)
        cr.shell(f"input mouse scroll {cx} {cy} --axis VSCROLL,1")
        q = until("a scroll back", lambda p: p if p.get("scrollY") == "192" else None)
        check("the wheel scrolls (96 px a notch)", True, f"3 down: {p['scrollY']} px; 1 up: {q['scrollY']} px")

        # straight after the wheel: Android once spent this key on leaving touch mode
        cr.shell("input keyevent KEYCODE_PAGE_DOWN")
        p = until("Page Down", lambda p: p if p.get("scrollY") == str(192 + 972) else None)
        check("Page Down goes most of a screen (the first key after the wheel)", True, f"scrolled to {p['scrollY']} (972 = 90% of 1080)")
        cr.shell(f"input tap {cx} {cy}")
        time.sleep(0.5)
        cr.shell("input keyevent KEYCODE_SPACE")
        p = until("Space", lambda p: p if p.get("scrollY") == str(192 + 2 * 972) else None)
        check("Space after a trackpad tap goes a screen too", True, f"scrolled to {p['scrollY']}")

        cr.shell("input keyevent KEYCODE_MOVE_HOME")
        until("the start", lambda p: p if p.get("scrollY") == "0" else None)
        cr.shell("input keyevent KEYCODE_DPAD_RIGHT")
        p = until("page 2", lambda p: p if p.get("page") == "2" else None)
        settle()
        img = shot()
        cp.cv.write_png(args.out / "glasses-page2.png", img.astype(np.uint8))
        red = colour_fraction(img, (255, 0, 0))
        check("Right goes to the next page", red > 0.03, f"page {p['page']}, scrolled to {p['scrollY']}; red block {red:.3f} of the picture")

        cr.shell("input keyevent KEYCODE_MOVE_END")
        p = until("the end", lambda p: p if p.get("page") == "3" else None)
        settle()
        img = shot()
        green = colour_fraction(img, (0, 178, 0))
        check("End goes to the last page", green > 0.03, f"page {p['page']}; green block {green:.3f}")
        cr.shell("input keyevent KEYCODE_MOVE_HOME")
        p = until("the start", lambda p: p if p.get("page") == "1" and p.get("scrollY") == "0" else None)
        check("Home goes back to the start", True)

        cr.shell("input keyevent KEYCODE_EQUALS")
        p = until("a zoom", lambda p: p if p.get("zoom") == "1.25" else None)
        settle()
        zoomed = measure(shot())
        cr.shell("input keyevent KEYCODE_0")
        q = until("the width again", lambda p: p if p.get("zoom") == "1.00" else None)
        check("+ zooms in and 0 fits the width again", abs(zoomed["px_per_pt"] / m["px_per_pt"] - 1.25) < 0.03,
              f"zoom {p['zoom']}: the square {zoomed['px_per_pt'] / m['px_per_pt']:.3f}× as big; then {q['zoom']}")
        cr.shell("input keyevent KEYCODE_P")
        p = until("the whole page", lambda p: p if p.get("zoom") not in ("1.00", None) else None)
        settle()
        whole = measure(shot(), min_run=40)
        page_h = whole["px_per_pt"] * 792
        cr.shell("input keyevent KEYCODE_0")
        until("the width again", lambda p: p if p.get("zoom") == "1.00" else None)
        check("P shows the whole page", abs(float(p["zoom"]) - 1080 / (792 * 1920 / 612)) < 0.01,
              f"zoom {p['zoom']}; the page {page_h:.0f} px high on the picture")

        # a rebuild of the glasses' picture: the same place
        cr.shell("input keyevent KEYCODE_DPAD_RIGHT")
        before = until("page 2", lambda p: p if p.get("page") == "2" else None)
        shows0 = int(cr.status()["shows"])
        settle()
        a = shot()
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez still true --es tab input")
        time.sleep(3)
        after = settle()
        b = shot()
        diff = float(np.abs(a - b).mean())
        shows1 = int(cr.status()["shows"])
        check("a rebuild keeps the place", shows1 > shows0 and after["page"] == before["page"] and after["scrollY"] == before["scrollY"]
              and after["renders"] == before["renders"] and diff < 1.0,
              f"rebuilt: presentations {shows0} -> {shows1}; page {before['page']} at {before['scrollY']}, then page {after['page']} at {after['scrollY']}; "
              f"renders {before['renders']} then {after['renders']}; the picture differs by {diff:.3f}")

        if not args.no_picker:
            ok &= picker(args.out, check)
    finally:
        server.shutdown()

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


PICKERS = ("com.google.android.documentsui", "com.android.documentsui")


def dump() -> str:
    """The screen's views as uiautomator gives them; "" when it can't (it never saw the screen idle).
    The old file goes first, so a failed dump doesn't read as the screen before."""
    cr.shell("rm -f /sdcard/arcdesk-ui.xml; uiautomator dump /sdcard/arcdesk-ui.xml >/dev/null 2>&1 || true")
    return cr.shell("cat /sdcard/arcdesk-ui.xml 2>/dev/null || true")


def node(xml: str, pattern: str):
    """The centre of the first node whose text or description matches [pattern]."""
    for tag in re.findall(r"<node [^>]*>", xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', tag))
        if any(re.search(pattern, attrs.get(k, ""), re.IGNORECASE) for k in ("text", "content-desc")):     # Android 10: "START NOW"
            b = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
            if b:
                x0, y0, x1, y1 = (int(v) for v in b.groups())
                return (x0 + x1) // 2, (y0 + y1) // 2
    return None


def picker(out: Path, check) -> bool:
    """The panel's PDF button, the system picker, a file from Downloads: the screen opens it."""
    name = "arcdesk-check.pdf"
    for ui_pkg in PICKERS:                           # a picker left from an earlier run sits in the app's task
        cr.shell(f"am force-stop {ui_pkg}")
    cr.adb("push", str(out / "check.pdf"), f"/sdcard/Download/{name}")
    views = cp.ui(tab="panel")
    if "screen.file" not in views:
        check("the panel has a File button", False, "no screen.file view")
        return False
    cp.tap(views, "screen.file")
    pos = None
    for attempt in range(20):
        time.sleep(1.0)
        xml = dump()
        pos = node(xml, f"^{re.escape(name)}$")      # the name, not "Preview the file <name>"
        if pos:
            break
        if attempt in (2, 8):
            # not among the recent files: open Downloads from the roots
            menu = node(xml, r"^Show roots$")
            if menu:
                cr.shell(f"input tap {menu[0]} {menu[1]}")
                time.sleep(1.0)
                d = node(dump(), r"^Downloads$")
                if d:
                    cr.shell(f"input tap {d[0]} {d[1]}")
    if not pos:
        cr.shell("input keyevent KEYCODE_BACK")
        check("the system picker shows the file", False, "not found in the picker")
        return False
    focus = re.findall(r"mCurrentFocus=\S+ \S+ (\S+)\}", cr.shell("dumpsys window"))
    cr.shell(f"input tap {pos[0]} {pos[1]}")
    opened = lambda p: p if p.get("uri", "").startswith("content://") and p.get("state") in ("open", "failed") else None
    p = until("the picked document", opened, 20)
    picker_app = sorted({f.split("/")[0] for f in focus if "documentsui" in f.lower()})
    check("a PDF picked from Downloads opens", p["state"] == "open" and p["pages"] == "3",
          f"{p['uri']}: {p['state']}, {p['pages']} pages; picker {', '.join(picker_app) or '-'}")
    saved = p["uri"] in cr.shell(f"run-as {PKG} sh -c 'cat files/config.json'")
    # a grant that wasn't kept ends with the process: a fresh start opens it only if it was
    cr.shell(f"am force-stop {PKG}")
    cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab input")
    q = until("the document after a restart", opened, 30)
    check("the read grant is kept across a restart", saved and q["state"] == "open" and q["uri"] == p["uri"],
          f"saved in the config: {saved}; after a force-stop: {q['state']}" + (f" ({q.get('error')})" if q.get("error") else ""))
    cr.shell(f"rm -f /sdcard/Download/{name} /sdcard/arcdesk-ui.xml")
    return True


if __name__ == "__main__":
    sys.exit(main())

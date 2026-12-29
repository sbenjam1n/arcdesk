#!/usr/bin/env python3
"""Execution plan 6.1: the glasses USB probe (spike S11) on the phone's Status tab.

Tapping "Probe the glasses' USB" runs the probe with the real driver. Meanwhile the service lets
go of the glasses, and it reads them again after. The report is kept as JSON and text and shown on
the tab. "Share report" opens Android's share sheet with it. The emulator has the glasses' video
but no USB, so the report must say "no glasses" with F1, describe this phone, and leave the
glasses' picture as it was. The `probe` extra runs the probe too.

  .venv/bin/python android/testinfra/device/check-probe.py --out /tmp/c61    # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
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
cr = cp.cr
PKG = cr.PKG
SU = ["/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su"]


def usb_lines() -> list[str]:
    return [ln for ln in cr.status()["lines"] if ln.startswith("usb")]


def wait(what: str, ok, seconds: float = 20):
    end = time.time() + seconds
    while time.time() < end:
        r = ok()
        if r:
            return r
        time.sleep(0.2)
    raise SystemExit(f"timed out waiting for {what}")


def report() -> dict | None:
    txt = cr.shell(f"run-as {PKG} sh -c 'cat files/probe/usb-probe.json 2>/dev/null || true'")
    return json.loads(txt) if txt.strip() else None


def settled():
    """The glasses' picture once it is lit and holds (the presentation fades in after a start)."""
    a = cp.shot()
    end = time.time() + 15
    while time.time() < end:
        time.sleep(0.3)
        b = cp.shot()
        if b.mean() > 5 and cp.differs(a, b) < 0.05:
            return b
        a = b
    raise SystemExit("the glasses' picture didn't settle")


def focus() -> str:
    """The focused windows, one per display (the glasses' display has its own)."""
    return " ".join(ln.strip() for ln in cr.shell("dumpsys window").splitlines() if "mCurrentFocus" in ln)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c61"))
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    result: dict = {}
    ok = True

    def check(name: str, passed: bool, detail="") -> None:
        nonlocal ok
        ok &= passed
        result[name] = {"pass": passed, "detail": detail}
        print(f"{name}: {passed}{f' ({detail})' if detail != '' else ''}")

    # a clean app drawing the still test pattern, the service reading the glasses' USB
    cr.shell(f"am force-stop {PKG}")
    cr.shell(f"pm clear {PKG}")
    cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
    cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --ez still true --es tab status")
    before_lines = wait("the service's USB status", lambda: (lambda u: u if any("usbFailures=F1" in x for x in u) else None)(usb_lines()))
    check("the service looks for the glasses", before_lines[0].startswith("usb usbState=searching"), before_lines[0][:60])
    wait("the glasses' picture", lambda: cr.status().get("frames", "0") not in ("0", None))
    pic = settled()
    cp.cv.write_png(args.out / "glasses-before.png", pic.astype(np.uint8))
    v = cp.ui(tab="status")
    check("no report yet: the hint, and nothing to share", "tries every way" in v["probe.report"]["state"] and "probe.share" in v,
          v["probe.report"]["state"][:50])

    # the button runs the probe; the service lets go meanwhile and takes the glasses back after
    t0 = time.time()
    cp.tap(v, "probe")
    paused = wait("the service to let go of the glasses", lambda: not usb_lines() or None, 5)
    check("the service lets go during the probe", paused is True)
    r = wait("the report", report, 20)
    took = time.time() - t0
    resumed = wait("the service to read the glasses again", lambda: usb_lines() or None, 10)
    check("the service reads the glasses again after", resumed[0].startswith("usb usbState="), resumed[0][:40])
    (args.out / "usb-probe.json").write_text(json.dumps(r, indent=2))
    txt = cr.shell(f"run-as {PKG} cat files/probe/usb-probe.txt")
    (args.out / "usb-probe.txt").write_text(txt)
    print(txt)

    check("the result: no glasses, F1", r["result"] == "no glasses" and [f["code"] for f in r["failures"]] == ["F1"],
          f"{r['result']}, {[f['code'] for f in r['failures']]}")
    check("about three seconds", 2.5 <= r["seconds"] <= 5 and took < 12, f"probe {r['seconds']} s, tap to report {took:.1f} s")
    props = {"model": "ro.product.model", "maker": "ro.product.manufacturer", "android": "ro.build.version.release", "sdk": "ro.build.version.sdk"}
    want = {k: cr.shell(f"getprop {p}").strip() for k, p in props.items()}
    got = {k: r["phone"].get(k) for k in props}
    check("this phone described", got == want, got)
    shizuku = "moe.shizuku.privileged.api" in cr.shell("pm list packages moe.shizuku.privileged.api")
    root = any(cr.shell(f"ls {p} 2>/dev/null || true").strip() == p for p in SU)
    check("L2: Shizuku and root as the phone has them", r["l2"] == {"shizuku": shizuku, "root": root, "tried": False}, r["l2"])
    check("what to try next", any("(L3)" in n and "(L5)" in n for n in r["next"]) and "(L7)" in r["next"][-1], r["next"][0][:60])
    check("the text report", txt.startswith("ArcDesk USB probe, ") and "Result: no glasses" in txt and "  F1: no glasses on USB" in txt)
    v = cp.ui(tab="status")
    shown = v["probe.report"]["state"]
    check("the report shows on the tab", "Result: no glasses" in shown and "F1:" in shown, shown[:70])
    after = settled()
    cp.cv.write_png(args.out / "glasses-after.png", after.astype(np.uint8))
    diff = cp.differs(pic, after)
    check("the glasses' picture unchanged", diff < 0.05, f"{diff:.3f}")

    # one tap shares it
    cp.tap(v, "probe.share")
    sheet = wait("the share sheet", lambda: (lambda f: f if "Chooser" in f or "Resolver" in f else None)(focus()), 10)
    time.sleep(1.0)
    (args.out / "share-sheet.png").write_bytes(cr.adb("exec-out", "screencap", "-p"))     # the phone's screen
    check("the share sheet opens", True, next(w for w in sheet.split() if "Chooser" in w or "Resolver" in w).rstrip("}"))
    cr.shell("input keyevent 4")
    back = wait("the app again", lambda: (lambda f: f if "MainActivity" in f else None)(focus()), 10)
    check("back to the app", "MainActivity" in back)

    # the extra runs it too
    first = r["time"]
    time.sleep(1.1)                         # report times are to the second
    cr.shell(f"am start -n {PKG}/.MainActivity --ez probe true")
    again = wait("the second report", lambda: (lambda x: x if x and x["time"] != first else None)(report()), 20)
    check("the probe extra runs it", again["result"] == "no glasses", again["time"])
    wait("the service to read the glasses again", lambda: usb_lines() or None, 10)

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

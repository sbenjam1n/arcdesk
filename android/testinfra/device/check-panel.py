#!/usr/bin/env python3
"""Execution plan 5.9: every screen field of the config (index R§17) can be edited live from the
phone's control panel, in the emulator.

The check works the panel as a person would, with taps and drags (`adb shell input`) on the
views the activity reports (the `uiDump` extra writes where each tagged view is):
  - each of a screen's fields: yaw, pitch, roll, distance, width, curvature and opacity on their
    sliders, and enabled on its box;
  - the tracking and optics settings (field of view, prediction, follow, jitter, sharpen, IPD);
  - the mode, stereo, and hiding the screens;
  - dragging a screen on the room map (it moves and keeps its width, as a real screen would);
  - renaming, adding and removing a screen, which rebuild the screens.
For a live edit, the service's status must show the new value, the glasses must show it (their
picture changes, unless the setting needs head motion or stereo to be seen), and the screens must
not have been rebuilt: the presentation was shown once and the panel counted a live edit. After a
restart the app has all the edits (they were saved).

With Docker, the Hosts tab too: a new SSH host key is trusted with a tap, and passwords typed in
for the SSH and VNC hosts (kept encrypted) let both connect; a host is added and removed.

  .venv/bin/python android/testinfra/device/check-panel.py --out /tmp/c59      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
import os
import secrets as rnd
import string
import subprocess
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)
_spec = importlib.util.spec_from_file_location("check_vnc", HERE / "check-vnc.py")
cv = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cv)

PKG = cr.PKG
VNC = "arcdesk-panel-vnc"
SSH = "arcdesk-panel-ssh"
# the panel's sliders (core Panel.SCREEN and Panel.GLOBAL): min, max, step
SCREEN = {"yaw": (-90, 90, 0.5), "pitch": (-60, 60, 0.5), "roll": (-30, 30, 0.5), "distance": (0.4, 6, 0.01),
          "width": (0.2, 6, 0.01), "curvature": (0, 1, 0.01), "opacity": (0.1, 1, 0.01)}
GLOBAL = {"fov_diagonal": (30, 70, 0.5), "predict_ms": (0, 50, 1), "follow_threshold": (3, 60, 1),
          "follow_speed": (0.3, 10, 0.1), "jitter_deg": (0, 0.3, 0.005), "sharpen": (0, 1, 0.05), "ipd_mm": (50, 80, 0.5)}
# settings whose effect needs head motion (or a stereo display) to be seen
UNSEEN = {"predict_ms", "follow_threshold", "follow_speed", "jitter_deg", "ipd_mm"}


def docker(*args: str, check: bool = True) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True, check=check).stdout


def panel() -> dict:
    """The service's view of the config: the panel line, the settings and each screen."""
    s = cr.status()
    out = {"status": s, "screens": []}
    for ln in s["lines"]:
        kv = dict(p.split("=", 1) for p in ln.split()[1:] if "=" in p)
        if ln.startswith("panel "):
            out["panel"] = kv
        elif ln.startswith("settings "):
            out["settings"] = {k: float(v) for k, v in kv.items()}
        elif ln.startswith("screen="):
            kv["index"] = ln.split()[0].split("=")[1]
            out["screens"].append(kv)
    return out


def ui(tab: str | None = None, show: str | None = None) -> dict:
    """Asks the activity where its tagged views are (after picking [tab] and scrolling to [show])."""
    cr.shell(f"run-as {PKG} rm -f files/ui.txt")
    extras = (f" --es tab {tab}" if tab else "") + (f" --es uiShow {show}" if show else "")
    cr.shell(f"am start -n {PKG}/.MainActivity{extras} --ez uiDump true")
    for _ in range(50):
        txt = cr.shell(f"run-as {PKG} sh -c 'cat files/ui.txt 2>/dev/null || true'")
        if txt.strip():
            break
        time.sleep(0.2)
    else:
        raise SystemExit("the activity wrote no ui.txt")
    views = {}
    for ln in txt.splitlines():
        p = ln.split("\t")
        if p[0].startswith("map."):
            views[p[0]] = [float(x) for x in p[1:]]
        elif len(p) >= 7:
            views[p[0]] = {"x": int(p[1]), "y": int(p[2]), "w": int(p[3]), "h": int(p[4]), "pl": int(p[5]), "pr": int(p[6]),
                           "state": p[7] if len(p) > 7 else ""}
    return views


def tap(views: dict, tag: str) -> None:
    v = views[tag]
    cr.shell(f"input tap {v['x'] + v['w'] // 2} {v['y'] + v['h'] // 2}")


def slide(views: dict, tag: str, rng: tuple, value: float) -> None:
    """Taps the slider [tag] where [value] is."""
    lo, hi, step = rng
    v = views[tag]
    steps = round((hi - lo) / step)
    frac = round((value - lo) / step) / steps
    avail = v["w"] - v["pl"] - v["pr"]
    cr.shell(f"input tap {round(v['x'] + v['pl'] + frac * avail)} {v['y'] + v['h'] // 2}")


def shot() -> np.ndarray:
    return cr.screenshot(cr.status(), (1920, 1080))[:, :, :3].astype(np.int16)


def differs(a: np.ndarray, b: np.ndarray) -> float:
    return float(np.abs(a - b).mean())


def wait_for(what: str, ok, seconds: float = 10):
    end = time.time() + seconds
    while time.time() < end:
        p = panel()
        if ok(p):
            return p
        time.sleep(0.3)
    raise SystemExit(f"timed out waiting for {what}")


class Live:
    """Checks one live edit: the value, the picture, and no rebuild."""

    def __init__(self, results: list):
        self.results = results
        self.ok = True

    def check(self, what: str, before: dict, after: dict, got: float | str, want: float | str, tol: float,
              pic_before: np.ndarray | None, pic_after: np.ndarray | None, seen: bool = True) -> None:
        bp, ap = before["panel"], after["panel"]
        value_ok = abs(float(got) - float(want)) <= tol + 1e-9 if isinstance(want, (int, float)) else str(got) == str(want)
        live = ap["shows"] == bp["shows"] and int(ap["liveEdits"]) > int(bp["liveEdits"]) and ap["rebuilds"] == bp["rebuilds"]
        diff = differs(pic_before, pic_after) if pic_before is not None else None
        pic_ok = (diff is not None and diff > 0.05) if seen else True
        good = value_ok and live and pic_ok
        self.ok &= good
        self.results.append({"edit": what, "want": want, "got": got, "live": live, "picture_change": diff, "pass": good})
        print(f"  {what}: {got} (want {want}{f' ±{tol:g}' if tol else ''}); live: {live}; picture changed by "
              f"{'-' if diff is None else f'{diff:.2f}'}{'' if seen else ' (not visible without head motion)'} -> {'ok' if good else 'FAIL'}")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--no-hosts", action="store_true", help="skip the Hosts tab (needs Docker)")
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device") and ln.startswith("emulator-"))
    os.environ["ANDROID_SERIAL"] = serial
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    result: dict = {"device": serial, "edits": []}
    live = Live(result["edits"])

    cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
    cfg["mode"] = "anchored"
    cfg["stereo"] = False
    cr.shell(f"am force-stop {PKG}")
    cr.shell(f"pm clear {PKG}")
    cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
    cr.shell(f"run-as {PKG} mkdir -p files")
    cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
    cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
    cr.shell("svc power stayon true")
    cr.shell("input keyevent KEYCODE_WAKEUP")
    cr.shell("wm dismiss-keyguard")
    # a still pattern, so the picture changes only when an edit changes it
    cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --ez still true --es tab panel")
    p0 = wait_for("the screens on the glasses", lambda p: p["status"].get("presentation") == "shown" and int(p["status"].get("frames", "0")) > 10, 30)
    shows = p0["panel"]["shows"]
    print(f"three screens, shown {shows} time(s)")

    # ---- a screen's fields, on the Center screen (straight ahead)
    v = ui(tab="panel")
    tap(v, "chip.1")
    centre = p0["screens"][1]
    # a fifth of the slider away: a tap near the thumb grabs the thumb instead of moving it
    targets = {}
    for key, (lo, hi, step) in SCREEN.items():
        cur = float(centre[key])
        t = cur + 0.2 * (hi - lo) if cur + 0.2 * (hi - lo) <= hi else cur - 0.2 * (hi - lo)
        targets[key] = round(lo + round((t - lo) / step) * step, 6)
    print("screen 1 (Center):")
    for key, want in targets.items():
        v = ui(show=f"screen.{key}")
        before, pic = panel(), shot()
        slide(v, f"screen.{key}", SCREEN[key], want)
        after = wait_for(f"{key} to change", lambda p: p["screens"][1][key] != before["screens"][1][key], 5)
        time.sleep(0.3)
        live.check(f"screen {key}", before, after, float(after["screens"][1][key]), want, SCREEN[key][2], pic, shot())
        # and back, so the screen stays in view for the next field
        v = ui(show=f"screen.{key}")
        slide(v, f"screen.{key}", SCREEN[key], float(centre[key]))
        back = wait_for(f"{key} back", lambda p: p["screens"][1][key] != after["screens"][1][key], 5)
        time.sleep(0.3)
        live.check(f"screen {key} back", after, back, float(back["screens"][1][key]), float(centre[key]), SCREEN[key][2], None, None, seen=False)
    v = ui(show="screen.enabled")
    before, pic = panel(), shot()
    tap(v, "screen.enabled")
    after = wait_for("enabled to change", lambda p: p["screens"][1]["enabled"] == "false", 5)
    time.sleep(0.3)
    live.check("screen enabled", before, after, after["screens"][1]["enabled"], "false", 0, pic, shot())
    v = ui(show="screen.enabled")
    before, pic = panel(), shot()
    tap(v, "screen.enabled")
    after = wait_for("enabled to change back", lambda p: p["screens"][1]["enabled"] == "true", 5)
    time.sleep(0.3)
    live.check("screen enabled again", before, after, after["screens"][1]["enabled"], "true", 0, pic, shot())

    # ---- tracking and optics
    v = ui(show="chip.tracking")
    tap(v, "chip.tracking")
    print("tracking and optics:")
    for key, rng in GLOBAL.items():
        lo, hi, step = rng
        v = ui(show=f"global.{key}")
        before, pic = panel(), shot()
        cur = before["settings"][key]
        want = round(lo + round(((cur - lo) + (hi - lo) * 0.3) % (hi - lo) / step) * step, 6)
        slide(v, f"global.{key}", rng, want)
        after = wait_for(f"{key} to change", lambda p: p["settings"][key] != before["settings"][key], 5)
        time.sleep(0.3)
        live.check(key, before, after, after["settings"][key], want, step, pic, shot(), seen=key not in UNSEEN)

    # ---- quick actions
    print("quick actions:")
    v = ui(show="mode.follow")
    before = panel()
    tap(v, "mode.follow")
    after = wait_for("follow mode", lambda p: p["panel"]["mode"] == "follow", 5)
    live.check("mode", before, after, after["panel"]["mode"], "follow", 0, None, None, seen=False)
    before = panel()
    tap(v, "mode.anchored")
    after = wait_for("anchored mode", lambda p: p["panel"]["mode"] == "anchored", 5)
    live.check("mode back", before, after, after["panel"]["mode"], "anchored", 0, None, None, seen=False)
    before = panel()
    tap(v, "action.stereo")
    after = wait_for("stereo", lambda p: p["panel"]["stereo"] == "true", 5)
    live.check("stereo", before, after, after["panel"]["stereo"], "true", 0, None, None, seen=False)
    before = panel()
    tap(v, "action.stereo")
    after = wait_for("stereo off", lambda p: p["panel"]["stereo"] == "false", 5)
    live.check("stereo off", before, after, after["panel"]["stereo"], "false", 0, None, None, seen=False)
    pic = shot()
    tap(v, "action.hide")
    hidden = wait_for("hidden", lambda p: p["panel"]["hidden"] == "true", 5)
    time.sleep(0.3)
    dark = shot()
    tap(v, "action.hide")
    wait_for("shown again", lambda p: p["panel"]["hidden"] == "false", 5)
    time.sleep(0.3)
    back = shot()
    hide_ok = float(dark.mean()) < 1.0 < float(pic.mean()) and differs(pic, back) < 0.05 and hidden["panel"]["shows"] == shows
    live.ok &= hide_ok
    print(f"  hide: picture mean {pic.mean():.1f} -> {dark.mean():.2f} -> {back.mean():.1f}, unchanged after: "
          f"{differs(pic, back) < 0.05} -> {'ok' if hide_ok else 'FAIL'}")
    result["hide"] = {"before": float(pic.mean()), "hidden": float(dark.mean()), "after": float(back.mean()), "pass": hide_ok}

    # ---- the room map: drag the Left screen to 25° left of ahead, 2.5 m away
    print("room map:")
    v = ui(show="chip.0")
    tap(v, "chip.0")
    v = ui(show="map")
    before, pic = panel(), shot()
    ox, oy, scale = v["map.origin"]
    hx, hy = v["map.handle.0"]
    old = before["screens"][0]
    tx, ty = ox + 2.5 * scale * math.sin(math.radians(-25)), oy - 2.5 * scale * math.cos(math.radians(-25))
    cr.shell(f"input swipe {round(hx)} {round(hy)} {round(tx)} {round(ty)} 800")
    after = wait_for("the drag", lambda p: p["screens"][0]["yaw"] != old["yaw"], 5)
    time.sleep(0.3)
    sc = after["screens"][0]
    want_w = float(old["width"])                       # nearer is bigger: the width stays
    live.check("map drag yaw", before, after, float(sc["yaw"]), -25.0, 1.0, pic, shot())
    keep = abs(float(sc["distance"]) - 2.5) <= 0.05 and abs(float(sc["width"]) - want_w) <= 0.02
    live.ok &= keep
    print(f"  map drag: distance {sc['distance']} (want 2.5), width {old['width']} -> {sc['width']} (keeps its width: {want_w}) "
          f"-> {'ok' if keep else 'FAIL'}")
    result["map_drag"] = {"yaw": sc["yaw"], "distance": sc["distance"], "width": sc["width"], "pass": keep}

    # ---- rename, add and remove: the screens are rebuilt
    print("rebuilding edits:")
    v = ui(show="screen.name")
    before = panel()
    tap(v, "screen.name")
    cr.shell("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
    cr.shell("input text Leftmost")
    cr.shell("input keyevent KEYCODE_ENTER")
    after = wait_for("the new name", lambda p: p["screens"][0]["name"] == "Leftmost", 5)
    rebuilt = int(after["panel"]["rebuilds"]) == int(before["panel"]["rebuilds"]) + 1
    v = ui(show="chip.add")
    tap(v, "chip.add")
    added = wait_for("a fourth screen", lambda p: len(p["screens"]) == 4, 5)
    v = ui(show="screen.remove")
    tap(v, "screen.remove")
    removed = wait_for("three screens again", lambda p: len(p["screens"]) == 3, 5)
    structural = rebuilt and added["screens"][3]["name"] == "Screen_4" and int(removed["panel"]["rebuilds"]) == int(before["panel"]["rebuilds"]) + 3
    live.ok &= structural
    print(f"  renamed to {after['screens'][0]['name']}, added {added['screens'][3]['name']}, removed it; "
          f"rebuilds {before['panel']['rebuilds']} -> {removed['panel']['rebuilds']} -> {'ok' if structural else 'FAIL'}")
    result["structural"] = structural

    # ---- saved: a restart has every edit
    # the last edit rebuilt the screens, and the new presentation fades in: wait until the picture holds
    final, final_pic = panel(), shot()
    end = time.time() + 10
    while time.time() < end:
        time.sleep(0.3)
        again = shot()
        if differs(final_pic, again) < 0.05:
            break
        final_pic = again
    cv.write_png(out / "glasses.png", final_pic.astype(np.uint8))
    cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --ez still true --es tab panel")
    restarted = wait_for("the restarted app", lambda p: p["status"].get("presentation") == "shown" and int(p["status"].get("frames", "0")) > 10, 30)
    same = restarted["screens"] == final["screens"] and restarted["settings"] == final["settings"]
    # frames are counted before the emulator shows the presentation (its window fades in): wait for the picture
    end = time.time() + 10
    while True:
        after_pic = shot()
        same_pic = differs(final_pic, after_pic)
        if same_pic < 0.05 or time.time() > end:
            break
        time.sleep(0.3)
    cv.write_png(out / "glasses-restarted.png", after_pic.astype(np.uint8))
    live.ok &= same and same_pic < 0.05
    print(f"after a restart, the same screens and settings: {same}; the same picture: {same_pic < 0.05} (differs by {same_pic:.3f})")
    result["saved"] = {"config": same, "picture_difference": same_pic}
    v = ui(tab="panel", show="chip.0")
    cr.adb("exec-out", "screencap", "-p")  # warm up
    (out / "phone.png").write_bytes(cr.adb("exec-out", "screencap", "-p"))
    print(f"screenshots: {out / 'glasses.png'}, {out / 'phone.png'}")

    hosts_ok = True
    if not a.no_hosts:
        hosts_ok = check_hosts(out, result)
    ok = live.ok and hosts_ok
    result["pass"] = bool(ok)
    (out / "results.json").write_text(json.dumps(result, indent=1))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


def check_hosts(out: Path, result: dict) -> bool:
    """The Hosts tab: trust a host key, type passwords, add and remove a host."""
    print("hosts:")
    vnc_pw, ssh_pw = (lambda n: "".join(rnd.choice(string.ascii_letters + string.digits) for _ in range(n)))(8), \
        "".join(rnd.choice(string.ascii_letters + string.digits) for _ in range(12))
    for n in (VNC, SSH):
        docker("rm", "-f", n, check=False)
    os.environ["VNC_PASSWORD"] = vnc_pw
    docker("run", "--rm", "-d", "--name", VNC, "-p", "127.0.0.1:5901:5901", "-e", "VNC_PASSWORD", "arcdesk-vnc-test")
    docker("run", "--rm", "-d", "--name", SSH, "-p", "127.0.0.1:2223:22", "arcdesk-ssh-test")
    ok = True
    try:
        for _ in range(100):
            if subprocess.run(["docker", "exec", SSH, "bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/22"], capture_output=True).returncode == 0:
                break
            time.sleep(0.2)
        subprocess.run(["docker", "exec", "-i", SSH, "chpasswd"], input=f"arcdesk:{ssh_pw}\n", text=True, check=True)
        fp = docker("exec", SSH, "ssh-keygen", "-lf", "/etc/ssh/ssh_host_ed25519_key.pub").split()[1]
        cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
        base = cfg["screens"][1]
        cfg["mode"] = "anchored"
        cfg["screens"] = [base | {"name": "Term", "source": "ssh:box", "yaw": -15, "width": 0.6},
                          base | {"name": "Desk", "source": "vnc:desk#0", "yaw": 15, "width": 0.6}]
        cfg["hosts"] = [{"id": "box", "kind": "ssh", "address": "10.0.2.2", "port": 2223, "user": "arcdesk"},
                        {"id": "desk", "kind": "vnc", "address": "10.0.2.2", "port": 5901}]
        cr.shell(f"am force-stop {PKG}")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -S -W -n {PKG}/.MainActivity --ez start true --es tab hosts")
        wait_for("the host key to be asked about", lambda p: any(ln.startswith("sshAsk=") for ln in p["status"]["lines"]), 30)
        v = ui(tab="hosts")
        keys = [t for t in v if t.startswith("hostkey.trust.")]
        print(f"  host keys waiting: {len(keys)}")
        # the ed25519 key is the one sshj takes; trust each that is waiting, as a person reading the fingerprint would
        tap(v, keys[0])
        time.sleep(2)
        st = {ln.split()[0]: ln for ln in panel()["status"]["lines"] if ln.startswith("sshHost=")}
        print(f"  after trusting: {list(st.values())}")
        known = cr.shell(f"run-as {PKG} cat files/ssh/known_hosts 2>/dev/null")
        trusted = fp in known
        # now the passwords, typed into the Hosts tab
        for host, pw in (("box", ssh_pw), ("desk", vnc_pw)):
            v = ui(tab="hosts", show=f"host.{host}.password")
            tap(v, f"host.{host}.password")
            cr.shell(f"input text {pw}")
            v = ui(tab="hosts", show=f"host.{host}.password.save")
            tap(v, f"host.{host}.password.save")
            time.sleep(1)
        s = wait_for("both hosts connected", lambda p: p["status"].get("connected") == "true"
                     and any(" open=true" in ln for ln in p["status"]["lines"] if ln.startswith("term=")), 40)
        names = next(ln for ln in s["status"]["lines"] if ln.startswith("secrets "))
        logins = [ln.split("]: ", 1)[-1] for ln in subprocess.run(["docker", "logs", SSH], capture_output=True, text=True).stderr.splitlines()
                  if "Accepted password" in ln]
        v = ui(tab="hosts")
        states = {t: v[t]["state"] for t in v if t.startswith("host.") and t.endswith(".forget")}
        print(f"  host key trusted and kept: {trusted}; {names}; sshd: {logins}; forget buttons: {sorted(states)}")
        ok &= trusted and "ssh-password:box" in names and "vnc-password:desk" in names and bool(logins)
        # add a host with the form, then remove it
        tap(v, "host.add")
        v = ui(tab="hosts", show="form.id")
        tap(v, "form.id")
        cr.shell("input text extra")
        v = ui(tab="hosts", show="form.address")
        tap(v, "form.address")
        cr.shell("input text 10.0.2.99")
        v = ui(tab="hosts", show="form.save")
        tap(v, "form.save")
        v = ui(tab="hosts")
        added = "host.extra.remove" in v
        tap(v, "host.extra.remove")
        v = ui(tab="hosts")
        removed = "host.extra.remove" not in v
        time.sleep(1)
        saved = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        print(f"  added a host: {added}, removed it: {removed}; saved hosts: {[h['id'] for h in saved['hosts']]}")
        ok &= added and removed and [h["id"] for h in saved["hosts"]] == ["box", "desk"]
        log = cr.adb("logcat", "-d", "-b", "all").decode("utf-8", "replace")
        status = "\n".join(cr.status()["lines"])
        leaked = [n for n, pw in (("ssh", ssh_pw), ("vnc", vnc_pw)) if pw in status or pw in cr.shell(f"run-as {PKG} sh -c 'cat files/config.json'")]
        in_log = [n for n, pw in (("ssh", ssh_pw), ("vnc", vnc_pw)) if pw in log]
        # `adb shell input text` itself may log what it types; the app must not
        app_log = "\n".join(ln for ln in log.splitlines() if PKG in ln or "ArcDesk" in ln)
        app_leak = [n for n, pw in (("ssh", ssh_pw), ("vnc", vnc_pw)) if pw in app_log]
        print(f"  passwords in the status or config: {leaked or 'none'}; in the app's log lines: {app_leak or 'none'}"
              f" (anywhere in logcat: {in_log or 'none'})")
        ok &= not leaked and not app_leak
        (out / "phone-hosts.png").write_bytes(cr.adb("exec-out", "screencap", "-p"))
        result["hosts"] = {"trusted": trusted, "secrets": names, "logins": logins, "added": added, "removed": removed, "pass": bool(ok)}
    finally:
        for n in (VNC, SSH):
            docker("rm", "-f", n, check=False)
    return bool(ok)


if __name__ == "__main__":
    sys.exit(main())

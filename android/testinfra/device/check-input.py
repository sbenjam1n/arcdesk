#!/usr/bin/env python3
"""Execution plan 5.8 (completes rung C-5): typing reaches the screen you're looking at, in the emulator.

Starts the VNC test desktop and the SSH test server in Docker on this machine. The app gets two
screens 20 degrees either side of ahead: on the left a terminal (`ssh:box`, tmux session main1),
on the right the VNC desktop (`vnc:xvnc#0`) with an xterm that writes what it is typed into a
file. The golden recording steers the view, held at moments where the head is turned about 25
degrees left (step 270) or right (step 390), or looks straight ahead between the screens (step 0).
Keys are typed with `adb shell input`, as a hardware keyboard would type them. Checks:
  - focus follows the gaze: left at step 270, right at step 390. Straight ahead, between the two,
    the screen that had focus keeps it (hysteresis);
  - typing reaches the focused screen: a command run in the terminal (its output is read back from
    tmux), and a line typed into the xterm on the VNC desktop (read back from the file);
  - keys that are not characters reach the terminal as xterm sends them: arrows move bash's cursor,
    Ctrl+U clears the line;
  - the trackpad moves the VNC pointer (gain 2), and moving it past the left edge hands it, and
    focus, to the terminal;
  - the focused screen is outlined (a screenshot goes to --out).

  .venv/bin/python android/testinfra/device/check-input.py --out /tmp/c58      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("compare_render", HERE / "compare-render.py")
cr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cr)
_spec = importlib.util.spec_from_file_location("check_vnc", HERE / "check-vnc.py")
cv = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cv)

PKG = cr.PKG
VNC = "arcdesk-input-vnc"
SSH = "arcdesk-input-ssh"
VNC_PORT = 5901
SSH_PORT = 2223
STEPS = {"left": 270, "right": 390, "ahead": 0}
TERM, DESK = 0, 1


def docker(*args: str, check: bool = True) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True, check=check).stdout


def tmux(*args: str) -> str:
    return docker("exec", "-u", "arcdesk", SSH, "tmux", *args)


def pane() -> list[str]:
    return [ln.rstrip() for ln in tmux("capture-pane", "-p", "-t", "main1").split("\n")]


def typed() -> str:
    return docker("exec", VNC, "sh", "-c", "cat /tmp/typed 2>/dev/null || true")


def look(where: str) -> dict:
    """Holds the recording at the step for [where] and returns the status once focus has settled."""
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es replay replay.adim --ei replayStep {STEPS[where]} --es tab input")
    return cv.wait(f"the view {where}", lambda s: s.get("step") == str(STEPS[where]) and s.get("presentation") == "shown"
                   and "focus" in s and int(s.get("frames", "0")) > 5, 30)


def focus() -> int:
    return int(cr.status()["focus"])


def type_text(text: str) -> None:
    cr.shell("input text " + text.replace(" ", "%s"))


def until(what: str, ok, seconds: float = 10):
    end = time.time() + seconds
    while time.time() < end:
        v = ok()
        if v:
            return v
        time.sleep(0.3)
    raise SystemExit(f"timed out waiting for {what}")


def trackpad_bounds() -> tuple[int, int, int, int]:
    """The trackpad's bounds on the phone's screen, from the activity's view tree (uiautomator never
    sees the activity idle: its status refreshes twice a second). Each view's bounds are relative to
    its parent's, so the parents' offsets are added up by indentation."""
    lines = cr.shell("dumpsys activity top").split("\n")
    start = next(i for i, ln in enumerate(lines) if "DecorView" in ln and "[MainActivity]" in ln)
    stack: list[tuple[int, int, int]] = []          # (indent, absolute x, absolute y)
    for ln in lines[start:]:
        m = re.search(r"\{[^}]* (-?\d+),(-?\d+)-(-?\d+),(-?\d+)", ln)
        if not m:
            continue
        indent = len(ln) - len(ln.lstrip())
        while stack and stack[-1][0] >= indent:
            stack.pop()
        px, py = (stack[-1][1], stack[-1][2]) if stack else (0, 0)
        l, t, r, b = (int(v) for v in m.groups())
        if "TrackpadView" in ln:
            return px + l, py + t, px + r, py + b
        stack.append((indent, px + l, py + t))
    raise SystemExit("no trackpad in the activity")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    serial = os.environ.get("ANDROID_SERIAL") or next(
        ln.split()[0] for ln in cr.adb("devices").decode().splitlines()[1:] if ln.endswith("device") and ln.startswith("emulator-"))
    os.environ["ANDROID_SERIAL"] = serial
    if not serial.startswith("emulator-"):
        raise SystemExit("this check runs on the emulator (it reaches the Mac at 10.0.2.2)")
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    result: dict = {"device": serial}
    ok = True
    for n in (VNC, SSH):
        docker("rm", "-f", n, check=False)
    docker("run", "--rm", "-d", "--name", VNC, "-p", f"127.0.0.1:{VNC_PORT}:{VNC_PORT}", "-e", "SECURITY=none", "arcdesk-vnc-test")
    docker("run", "--rm", "-d", "--name", SSH, "-p", f"127.0.0.1:{SSH_PORT}:22", "arcdesk-ssh-test")
    try:
        for _ in range(100):
            if subprocess.run(["docker", "exec", SSH, "bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/22"], capture_output=True).returncode == 0:
                break
            time.sleep(0.2)
        trust = ",".join(docker("exec", SSH, "ssh-keygen", "-lf", f"/etc/ssh/ssh_host_{t}_key.pub").split()[1] for t in ("ed25519", "ecdsa", "rsa"))
        # the xterm on the VNC desktop writes each line it is typed into /tmp/typed; the X pointer over it gives it the keyboard
        docker("exec", "-d", "-e", "DISPLAY=:1", VNC, "xterm", "-geometry", "100x30+0+0", "-fa", "Monospace", "-fs", "14",
               "-e", "bash", "-c", "echo 'type here (vnc:xvnc#0)'; cat > /tmp/typed")
        time.sleep(1)
        docker("exec", "-e", "DISPLAY=:1", VNC, "xdotool", "mousemove", "300", "200")

        cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
        base = cfg["screens"][1]
        cfg["mode"] = "anchored"
        cfg["screens"] = [base | {"name": "Term", "source": "ssh:box", "yaw": -20, "width": 0.55},
                          base | {"name": "Desk", "source": "vnc:xvnc#0", "yaw": 20, "width": 0.55}]
        cfg["hosts"] = [{"id": "box", "kind": "ssh", "address": "10.0.2.2", "port": SSH_PORT, "user": "arcdesk", "command": "tmux -u new -A -s main{n}"},
                        {"id": "xvnc", "kind": "vnc", "address": "10.0.2.2", "port": VNC_PORT, "security": "none"}]
        (out / "config.json").write_text(json.dumps(cfg, indent=1))
        # a clean app: secrets and host keys from other checks (a stored password for "box") must not count
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/replay.adim'", stdin=(cr.REPO / "testdata/recordings/sim_golden.adim").read_bytes())
        cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
        time.sleep(2)
        cr.shell("svc power stayon true")
        cr.shell("input keyevent KEYCODE_WAKEUP")
        cr.shell("wm dismiss-keyguard")

        # the app's key on the SSH server: a first start makes it, then a fresh start connects
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es sshTrust {trust}")
        s = cv.wait("the app's key", lambda s: "sshKey" in s, 60)
        key = f"{s['sshKeyType']} {s['sshKey']} arcdesk"
        docker("exec", SSH, "sh", "-c", f"echo '{key}' >> /home/arcdesk/.ssh/authorized_keys && "
               "chown arcdesk:arcdesk /home/arcdesk/.ssh/authorized_keys && chmod 600 /home/arcdesk/.ssh/authorized_keys")
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es sshTrust {trust} --es replay replay.adim --ei replayStep 0 --es tab input")
        s = cv.wait("the terminal and the desktop", lambda s: "open=true" in " ".join(s["lines"]) and s.get("connected") == "true"
                    and all(v["settled"] == "true" for k, v in cv.vnc_sources(s).items()), 60)
        until("tmux", lambda: "main1" in tmux("ls"))

        # focus follows the gaze, and holds between the screens
        seq = []
        for where in ("left", "ahead", "right", "ahead", "left"):
            s = look(where)
            seq.append((where, int(s["focus"])))
        result["focus"] = seq
        want = [("left", TERM), ("ahead", TERM), ("right", DESK), ("ahead", DESK), ("left", TERM)]
        print(f"focus as the head turns: {seq} (want {want})")
        ok &= seq == want

        # typing reaches the terminal in view: a command, arrows inside it, and Ctrl+U
        type_text("echo abc")
        for _ in range(3):
            cr.shell("input keyevent KEYCODE_DPAD_LEFT")
        type_text("X")
        cr.shell("input keyevent KEYCODE_ENTER")
        until("the command's output in tmux", lambda: "Xabc" in pane())
        type_text("garbage")
        cr.shell("input keycombination KEYCODE_CTRL_LEFT KEYCODE_U")
        type_text("echo cleared")
        cr.shell("input keyevent KEYCODE_ENTER")
        until("Ctrl+U to clear the line", lambda: "cleared" in pane())
        term_ok = "Xabc" in pane() and "cleared" in pane() and not any("garbage" in ln for ln in pane())
        result["terminal"] = [ln for ln in pane() if ln][-6:]
        print(f"terminal: {result['terminal']}")
        ok &= term_ok

        # and the VNC desktop once the head turns right
        look("right")
        type_text("hello desk")
        cr.shell("input keyevent KEYCODE_ENTER")
        got = until("the line on the VNC desktop", lambda: typed().strip() or None)
        result["vnc_typed"] = got
        print(f"typed into the xterm on the VNC desktop: {got!r}")
        ok &= got == "hello desk"
        s = cr.status()
        result["input"] = next(ln for ln in s["lines"] if ln.startswith("input "))
        # nothing typed reached the screen out of view
        ok &= "hello desk" not in "\n".join(pane())

        time.sleep(1)
        shot = cr.screenshot(cr.status(), (1920, 1080))
        cv.write_png(out / "glasses.png", shot)
        print(f"screenshot with the desktop outlined: {out / 'glasses.png'}")

        # the trackpad: a drag moves the VNC pointer (from the monitor's centre, gain 2)
        x0, y0, x1, y1 = trackpad_bounds()
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        cr.shell(f"input swipe {cx} {cy} {cx + 100} {cy + 50} 400")
        time.sleep(1)
        xy = docker("exec", "-e", "DISPLAY=:1", VNC, "xdotool", "getmouselocation").split()[:2]
        px, py = int(xy[0][2:]), int(xy[1][2:])
        result["pointer_after_drag"] = [px, py]
        print(f"VNC pointer after a 100x50 drag: {px},{py} (from 960,540 at gain 2: about 1160,640)")
        ok &= abs(px - 1160) <= 20 and abs(py - 640) <= 20
        # far to the left: past the monitor's edge, onto the terminal
        for _ in range(3):
            cr.shell(f"input swipe {cx + 300} {cy} {cx - 300} {cy} 300")
        s = cr.status()
        result["after_handoff"] = {"focus": s["focus"], "handoffs": s["handoffs"]}
        print(f"after dragging left past the edge: focus {s['focusName']}, hand-offs {s['handoffs']}")
        ok &= int(s["focus"]) == TERM and int(s["handoffs"]) >= 1
    finally:
        for n in (VNC, SSH):
            docker("rm", "-f", n, check=False)
    result["pass"] = bool(ok)
    (out / "results.json").write_text(json.dumps(result, indent=1))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

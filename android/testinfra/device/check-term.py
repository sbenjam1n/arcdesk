#!/usr/bin/env python3
"""Execution plan 5.7 (part of rung C-5): tmux over SSH renders and scrolls smoothly in the emulator.

Starts the SSH test server in Docker (`android/testinfra/ssh`, with tmux) on this machine. The app
gets two terminal screens side by side, both `ssh:box`, in front of a test-pattern screen farther
away; the host's startup command is `tmux -u new -A -s main{n}`, so each terminal has its own tmux
session. The emulator reaches the container at 10.0.2.2. Checks:
  - host keys (index SSH-07): with no trusted key the app refuses the server and shows its
    fingerprint, which must be the server's own; once trusted it is remembered (the last restart
    passes no fingerprint and still connects);
  - login with the app's own key (generated on first use, its public key shown in the status and
    installed on the server here);
  - several sessions as several screens (SSH-05): two shells, tmux sessions main1 and main2;
  - the text drawn (SSH-03): bold, italic, underline, colours, box drawing, wide characters and
    accents; each terminal's text equals tmux's own copy of the pane (`capture-pane`);
  - see-through (SSH-04): the default background is clear, so the pattern behind shows through it;
  - scrolling: lines at about 60 a second for --seconds (while `top` refreshes the other terminal),
    then a flood (`seq` of 200,000 lines). The frame rate stays within 90% of idle (the mean of an
    idle window before and one after: the emulator's rate wanders on its own), the terminals' GL
    time stays within 4 ms a frame, and the text has caught up with tmux within 2 s of each ending.

A screenshot of the glasses' display goes to --out.

  .venv/bin/python android/testinfra/device/check-term.py --out /tmp/c57      # from the repo root
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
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
NAME = "arcdesk-term-c5"
PORT = 2223
SESSIONS = {1: "main1", 2: "main2"}     # screen index -> tmux session (screen 0 is the pattern behind)


def docker(*args: str, check: bool = True) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True, check=check).stdout


def tmux(*args: str) -> str:
    return docker("exec", "-u", "arcdesk", NAME, "tmux", *args)


def terms(s: dict) -> dict[int, dict]:
    """The status's term= lines, by screen index."""
    out = {}
    for ln in s["lines"]:
        if ln.startswith("term="):
            d = dict(p.split("=", 1) for p in ln.split(" ") if "=" in p)
            out[int(d["term"])] = d
    return out


def start(extras: str = "") -> None:
    cr.shell(f"am force-stop {PKG}")
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true {extras}")


def dump() -> dict[int, list[str]]:
    """Each terminal's text, as the app has it."""
    cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez termDump true --es sshTrust {TRUST}")
    time.sleep(0.5)
    return {i: cr.shell(f"run-as {PKG} cat files/term-{i}.txt").split("\n")[:-1] for i in SESSIONS}


def pane(session: str) -> list[str]:
    return tmux("capture-pane", "-p", "-t", session).split("\n")[:-1]


def matches(i: int, text: list[str]) -> tuple[bool, list[str], list[str]]:
    """The terminal's rows above tmux's status line, against tmux's copy of the pane."""
    want = [ln.rstrip() for ln in pane(SESSIONS[i])]
    have = [ln.rstrip() for ln in text[:len(want)]]
    return have == want, have, want


def caught_up(which: tuple[int, ...] = tuple(SESSIONS), seconds: float = 10) -> float:
    """Seconds until terminals [which] show what tmux shows: when the look that found them equal began
    (each look takes about a second, most of it adb). Raises after [seconds]."""
    t0 = time.time()
    while time.time() - t0 < seconds:
        t = time.time()
        d = dump()
        if all(matches(i, d[i])[0] for i in which):
            return t - t0
        time.sleep(0.2)
    d = dump()
    for i in which:
        ok, have, want = matches(i, d[i])
        if not ok:
            print(f"terminal {i} differs from tmux:\n  app:  {have[-5:]}\n  tmux: {want[-5:]}")
    raise SystemExit("the terminals did not catch up with tmux")


def window(seconds: float) -> dict:
    """Frames a second, and the first terminal's draws, rows drawn and GL time over [seconds]."""
    ta, a = cv.stamped()
    time.sleep(seconds)
    tb, b = cv.stamped()
    frames = int(b["frames"]) - int(a["frames"])
    ta_, tb_ = terms(a), terms(b)
    draws = sum(int(tb_[i]["draws"]) - int(ta_[i]["draws"]) for i in SESSIONS)
    ms = sum(float(tb_[i]["drawMs"]) - float(ta_[i]["drawMs"]) for i in SESSIONS)
    lay = sum(float(tb_[i]["layoutMs"]) - float(ta_[i]["layoutMs"]) for i in SESSIONS)
    wait = sum(float(tb_[i]["waitMs"]) - float(ta_[i]["waitMs"]) for i in SESSIONS)
    fed = sum(int(tb_[i]["fed"]) - int(ta_[i]["fed"]) for i in SESSIONS)
    return {"fps": frames / (tb - ta), "frames": frames, "draws": draws, "fed_bytes": fed,
            "gl_ms_per_frame": ms / max(1, frames), "ms_per_draw": ms / max(1, draws),
            "layout_ms_per_draw": lay / max(1, draws), "wait_ms_per_draw": wait / max(1, draws)}


TRUST = ""


def main() -> int:
    global TRUST
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", required=True)
    ap.add_argument("--seconds", type=float, default=10, help="for each frame-rate window")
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
    docker("rm", "-f", NAME, check=False)
    docker("run", "--rm", "-d", "--name", NAME, "-p", f"127.0.0.1:{PORT}:22", "arcdesk-ssh-test")
    try:
        for _ in range(100):
            if subprocess.run(["docker", "exec", NAME, "bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/22"], capture_output=True).returncode == 0:
                break
            time.sleep(0.2)
        fps = {t: docker("exec", NAME, "ssh-keygen", "-lf", f"/etc/ssh/ssh_host_{t}_key.pub").split()[1] for t in ("ed25519", "ecdsa", "rsa")}
        TRUST = ",".join(fps.values())
        cfg = json.loads((cr.REPO / "testdata/config/triple_follow.json").read_text())
        base = cfg["screens"][1]
        cfg["mode"] = "anchored"
        cfg["screens"] = [
            base | {"name": "Back", "source": "virtual", "yaw": 0, "distance": 3.0, "width": 2.4, "opacity": 0.5},
            base | {"name": "Term 1", "source": "ssh:box", "yaw": -10.5, "width": 0.55},
            base | {"name": "Term 2", "source": "ssh:box", "yaw": 10.5, "width": 0.55},
        ]
        cfg["hosts"] = [{"id": "box", "kind": "ssh", "address": "10.0.2.2", "port": PORT, "user": "arcdesk",
                         "command": "tmux -u new -A -s main{n}"}]
        (out / "config.json").write_text(json.dumps(cfg, indent=1))
        # a clean app: secrets and host keys from other checks (a stored password for "box") must not count
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.shell(f"run-as {PKG} rm -f files/ssh/known_hosts")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.adb("emu", "multidisplay", "add", "1", "1920", "1080", "240", "0")
        time.sleep(2)
        cr.shell("svc power stayon true")
        cr.shell("input keyevent KEYCODE_WAKEUP")

        # 1. no trusted host key: refused, with the server's fingerprint shown; the app's key appears
        start()
        s = cv.wait("the host key question", lambda s: "sshAsk" in s and "sshKey" in s and s.get("sshHost") == "box"
                    and "state=Failed" in " ".join(ln for ln in s["lines"] if ln.startswith("sshHost=")), 60)
        asked = [ln.split("=", 1)[1].split(",") for ln in s["lines"] if ln.startswith("sshAsk=")]
        result["asked"] = asked
        ok &= bool(asked) and all(x[2] in fps.values() for x in asked)
        print(f"refused an unknown host key, showing {asked[0][1]} {asked[0][2]} (the server's: {asked[0][2] in fps.values()})")
        key = f"{s['sshKeyType']} {s['sshKey']} arcdesk"
        result["app_key"] = s["sshKeyFingerprint"]
        docker("exec", NAME, "sh", "-c", f"echo '{key}' >> /home/arcdesk/.ssh/authorized_keys && "
               "chown arcdesk:arcdesk /home/arcdesk/.ssh/authorized_keys && chmod 600 /home/arcdesk/.ssh/authorized_keys")

        # 2. trusted, logged in with the app's key: two shells, two tmux sessions
        start(f"--es sshTrust {TRUST}")
        s = cv.wait("both terminals", lambda s: len(terms(s)) == 2 and all(t["open"] == "true" and int(t["fed"]) > 0 for t in terms(s).values()), 60)
        for _ in range(50):
            ls = tmux("ls", "-F", "#{session_name} #{session_attached} #{window_width}x#{window_height}")
            if all(n in ls for n in SESSIONS.values()):
                break
            time.sleep(0.2)
        result["tmux"] = ls.split("\n")[:-1]
        result["terms"] = {i: {k: t[k] for k in ("grid", "texture", "cell", "fontPx")} for i, t in terms(s).items()}
        print(f"tmux sessions: {result['tmux']}; terminals: {result['terms']}")
        ok &= all(f"{n} 1 " in ls for n in SESSIONS.values())

        # 3. what is drawn: styles, colours, box drawing, wide characters, accents
        demo = ("clear; printf '\\033[1mbold\\033[0m \\033[3mitalic\\033[0m \\033[4munderline\\033[0m \\033[9mstrike\\033[0m "
                "\\033[31mred \\033[32mgreen \\033[34mblue \\033[43;30m on yellow \\033[0m\\n'; "
                "printf '\\u250c\\u2500\\u2500\\u2500\\u252c\\u2500\\u2500\\u2500\\u2510\\n\\u2502 ab\\u2502 cd\\u2502\\n"
                "\\u2514\\u2500\\u2500\\u2500\\u2534\\u2500\\u2500\\u2500\\u2518\\n'; "
                "printf 'wide: \\u65e5\\u672c\\u8a9e ok   accents: caf\\u00e9 na\\u00efve   blocks: \\u2588\\u2593\\u2592\\u2591\\n'; "
                "seq -f 'line %g of the terminal' 1 6")
        tmux("send-keys", "-t", "main1", demo, "Enter")
        tmux("send-keys", "-t", "main2", "clear; echo 'second session (main2)'; uname -sr", "Enter")
        time.sleep(1.5)
        result["catch_up_s"] = {"demo": round(caught_up(), 2)}
        text = dump()
        (out / "term1.txt").write_text("\n".join(text[1]) + "\n")
        (out / "term2.txt").write_text("\n".join(text[2]) + "\n")
        print("terminal 1 (as the app has it):\n  " + "\n  ".join(ln for ln in text[1][:12]))
        time.sleep(1)
        shot = cr.screenshot(cr.status(), (1920, 1080))
        cv.write_png(out / "glasses.png", shot)
        # see-through: below the second terminal's few lines its background is clear, and the pattern shows
        patch = shot[560:620, 1300:1580, :3].astype(float)
        result["see_through_mean"] = round(float(patch.mean()), 1)
        ok &= patch.mean() > 10
        print(f"screenshot {out / 'glasses.png'}; behind the second terminal's empty rows: mean {result['see_through_mean']}")

        # 4. scrolling. The emulator's frame rate wanders on its own, so the busy windows are compared
        # with the mean of an idle window before and one after the steady scrolling.
        idle = window(a.seconds)
        tmux("send-keys", "-t", "main1",
             f"clear; timeout {a.seconds + 2:.0f} bash -c 'i=0; while :; do i=$((i+1)); "
             "echo \"scrolling line $i: the quick brown fox jumps over the lazy dog\"; sleep 0.015; done'", "Enter")
        tmux("send-keys", "-t", "main2", "clear; top -d 0.5", "Enter")
        time.sleep(1)
        steady = window(a.seconds)
        for _ in range(100):           # until the loop ends
            if pane("main1")[-1].startswith("arcdesk@"):
                break
            time.sleep(0.5)
        result["catch_up_s"]["steady"] = round(caught_up((1,)), 2)     # the second terminal's top never stops
        tmux("send-keys", "-t", "main2", "q", "")
        time.sleep(1)
        result["catch_up_s"]["after_top"] = round(caught_up(), 2)
        idle2 = window(a.seconds)
        tmux("send-keys", "-t", "main1", "clear; seq 1 200000", "Enter")
        flood = window(min(a.seconds, 5))
        for _ in range(120):
            if pane("main1")[-1].startswith("arcdesk@") or pane("main1")[-2].strip() == "200000":
                break
            time.sleep(0.5)
        result["catch_up_s"]["flood"] = round(caught_up((1,)), 2)
        result["windows"] = {"idle": idle, "steady": steady, "idle2": idle2, "flood": flood}
        for k, w in result["windows"].items():
            print(f"{k}: {w['fps']:.2f} fps, {w['draws']} terminal draws, {w['fed_bytes'] / 1e3:.0f} kB in, "
                  f"GL thread {w['gl_ms_per_frame']:.2f} ms a frame ({w['ms_per_draw']:.2f} ms a draw, {w['layout_ms_per_draw']:.2f} of it layout, {w['wait_ms_per_draw']:.2f} waiting for the terminal)")
        base = (idle["fps"] + idle2["fps"]) / 2
        result["idle_fps"] = round(base, 2)
        ok &= steady["fps"] >= 0.9 * base and flood["fps"] >= 0.9 * base
        ok &= steady["draws"] >= steady["frames"] * 0.5            # the scrolling is drawn as it comes, not in bursts
        ok &= steady["gl_ms_per_frame"] <= 4 and flood["gl_ms_per_frame"] <= 4
        ok &= all(v <= 2 for v in result["catch_up_s"].values())
        print(f"caught up with tmux after: {result['catch_up_s']} s")

        # 5. the host key is remembered: no fingerprint passed, and it connects
        start()
        s = cv.wait("a reconnect with the remembered key", lambda s: len(terms(s)) == 2 and all(t["open"] == "true" for t in terms(s).values()), 60)
        result["remembered"] = "sshAsk" not in s
        ok &= result["remembered"]
        print(f"reconnected with the remembered host key: {result['remembered']}")
    finally:
        docker("rm", "-f", NAME, check=False)
    result["pass"] = bool(ok)
    (out / "results.json").write_text(json.dumps(result, indent=1))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

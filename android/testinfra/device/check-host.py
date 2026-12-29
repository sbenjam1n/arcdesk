#!/usr/bin/env python3
"""Execution plan 11.5 (rung C-10): `arcdesk host --preset triple` lays itself out on the phone.

Starts a computer running `arcdesk host` in Docker (`android/testinfra/host`: Xorg with the dummy
driver, ArcDesk from this repo, x11vnc, OpenSSH on 127.0.0.1:2224 of this machine). Each of its
displays shows one colour: red, green and blue for Left, Center and Right. The layout API and
the VNC servers listen on the container's own 127.0.0.1, so the emulator reaches them only through
its SSH connection to 10.0.2.2:2224. The app starts with that SSH host and one test screen.
Checks:
  - before the computer has the app's key, "Its screens" on the Hosts tab says the login failed;
  - with the key, one tap: the screens are the host's displays, named and placed as its layout
    has them (nothing set up by hand), each over VNC through the SSH host (address 127.0.0.1 of the
    computer, which only the tunnel reaches), and each texture holds exactly its display's colour
    (CRC of the pixels read back from the GPU). The time from the tap is reported;
  - the config keeps the made VNC hosts (via_ssh, the ports of the layout);
  - with hosting stopped, the tap says nothing answers;
  - with `arcdesk host --preset stack` started instead, the tap gives its two screens and replaces
    the three VNC hosts made before.

  .venv/bin/python android/testinfra/device/check-host.py --out /tmp/c115      # from the repo root; needs Docker
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import sys
import time
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent


def _load(name: str, file: str):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


cp = _load("check_panel", "check-panel.py")
cw = _load("check_workspace", "check-workspace.py")
cv = _load("check_vnc", "check-vnc.py")
cr = cp.cr
PKG = cr.PKG
REPO = cr.REPO
docker = cp.docker
NAME, IMAGE, SSH_PORT = "arcdesk-c10", "arcdesk-host-test", 2224
COLOURS = [(255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 0)]


def solid_crc(w: int, h: int, rgb: tuple) -> str:
    """The app's texture digest of a w x h image of one colour: CRC-32 over RGB, row by row."""
    row = bytes(rgb) * w
    c = 0
    for _ in range(h):
        c = zlib.crc32(row, c)
    return f"{c:08x}"


def layout() -> dict:
    return json.loads(docker("exec", NAME, "cat", "/tmp/host.json"))


def mode_d(s: dict) -> dict:
    return cw.line(s, "modeD=")


def vnc_lines(s: dict) -> dict:
    out = {}
    for ln in s["lines"]:
        if ln.startswith("vnc="):
            kv = dict(p.split("=", 1) for p in ln.split() if "=" in p)
            out[kv["vnc"]] = kv
    return out


def want_screens(lay: dict) -> list[dict]:
    return [{"name": d["name"], "source": f"vnc:desk-{d['name'].lower()}", "yaw": float(d["yaw"]), "pitch": float(d["pitch"]),
             "width": float(d["width"])} for d in lay["displays"]]


SPLIT: dict = {}        # when each part was first true, after the tap
TRACE = "--trace" in sys.argv


def shown(s: dict, want: list[dict]) -> bool:
    """The host's screens are placed, connected through the tunnel, and drawn."""
    v, src = vnc_lines(s), cw.sources(s)
    ids = [w["source"].split(":", 1)[1] for w in want]
    parts = {
        "ssh": cw.line(s, "sshHost=desk ").get("state") == "Connected",
        "layout": mode_d(s).get("modeD") == "applied" and cw.placed(s, want),
        "vnc": all(v.get(i, {}).get("connected") == "true" for i in ids),
        "drawn": all(int(src.get(w["name"], {}).get("uploads", "0")) > 0 and src.get(w["name"], {}).get("settled") == "true" for w in want),
    }
    for k, ok in parts.items():
        if ok and k not in SPLIT:
            SPLIT[k] = time.time()
    if TRACE:
        print(f"    {time.time() - SPLIT.get('t0', time.time()):5.1f}s presentation={s.get('presentation')} frames={s.get('frames')} "
              + " ".join(f"{w['name']}:{src.get(w['name'], {}).get('uploads', '-')}/{src.get(w['name'], {}).get('settled', '-')}" for w in want)
              + " " + " ".join(f"{k}={int(v)}" for k, v in parts.items()))
    return all(parts.values())


def split(t0: float) -> str:
    return ", ".join(f"{k} {SPLIT[k] - t0:.1f}" for k in ("ssh", "layout", "vnc", "drawn") if k in SPLIT)


def tap_layout() -> float:
    views = cp.ui(tab="hosts", show="host.desk.layout")
    t = time.time()
    cp.tap(views, "host.desk.layout")
    return t


def host_pid() -> str:
    return docker("exec", NAME, "sh", "-c", 'for p in /proc/[0-9]*; do tr "\\0" " " < $p/cmdline 2>/dev/null | '
                  'grep -q "arcdesk[ ]host" && echo ${p#/proc/}; done; true').strip()     # [ ]: not this shell


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c115"))
    ap.add_argument("--trace", action="store_true", help="print the status while waiting for the screens")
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

    docker("build", "-q", "-t", "arcdesk-linux-test", str(REPO / "tests/linux"))
    docker("build", "-q", "-t", IMAGE, str(HERE.parent / "host"))
    docker("rm", "-f", NAME, check=False)
    docker("run", "--rm", "-d", "--name", NAME, "-p", f"127.0.0.1:{SSH_PORT}:22", "-v", f"{REPO}:/src:ro", IMAGE)
    try:
        lay = None
        for _ in range(100):
            try:
                lay = layout()
                break
            except Exception:
                time.sleep(0.2)
        assert lay, "no /tmp/host.json in the container: " + docker("exec", NAME, "cat", "/tmp/host.log", check=False)
        print("the computer:", ", ".join(f"{d['name']} yaw {d['yaw']} on {d['vnc_port']}" for d in lay["displays"]))
        check("the computer serves three displays", [d["vnc_port"] for d in lay["displays"]] == [5901, 5902, 5903],
              [d["name"] for d in lay["displays"]])
        trust = ",".join(docker("exec", NAME, "ssh-keygen", "-lf", f"/etc/ssh/ssh_host_{t}_key.pub").split()[1]
                         for t in ("ed25519", "ecdsa", "rsa"))
        page = {"name": "Page", "source": "test", "yaw": 0.0, "pitch": 0.0, "width": 1.2, "distance": 1.6}
        cfg = {"mode": "anchored", "screens": [page],
               "hosts": [{"id": "desk", "kind": "ssh", "address": "10.0.2.2", "port": SSH_PORT, "user": "arcdesk"}]}
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --es sshTrust {trust} --es tab hosts")
        cw.until("the test screen", lambda s: s if cw.placed(s, [page]) and "frames" in s else None, 30)

        # without the app's key on the computer, the login is refused
        tap_layout()
        s, _ = cw.until("the refused login", lambda s: s if mode_d(s).get("modeD") == "failed" else None, 60)
        check("without the key it says so", "sshKey" in s, mode_d(s).get("modeDNote", "-"))
        key = f"{s['sshKeyType']} {s['sshKey']} arcdesk"
        docker("exec", NAME, "sh", "-c", f"echo '{key}' > /home/arcdesk/.ssh/authorized_keys && "
               "chown arcdesk:arcdesk /home/arcdesk/.ssh/authorized_keys && chmod 600 /home/arcdesk/.ssh/authorized_keys")

        # one tap: the host's screens, where it puts them, through the tunnel
        want = want_screens(lay)
        SPLIT.clear()
        t0 = SPLIT["t0"] = tap_layout()
        s, _ = cw.until("the host's screens", lambda s: s if shown(s, want) else None, 90)
        took = time.time() - t0
        v = vnc_lines(s)
        for i, x in sorted(v.items()):
            print(f"  {i}: " + " ".join(f"{k}={x.get(k)}" for k in ("connects", "updates", "rects", "mb", "waits", "waitMs", "timeouts", "decodeMs", "copyMs")))
        check("one tap lays out the host's screens", cw.placed(s, want),
              ", ".join(f"{w['name']} yaw {w['yaw']:g}" for w in want) + f"; {took:.1f} s from the tap ({split(t0)})")
        addrs = {i: v[i]["address"] for i in sorted(v)}
        check("each over VNC through the SSH host", all(a == f"127.0.0.1:{p}" for a, p in
              zip((v[f"desk-{d['name'].lower()}"]["address"] for d in lay["displays"]), (d["vnc_port"] for d in lay["displays"])))
              and all(x["fb"] == "1920x1080" for x in v.values()), addrs)
        stored = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        made = [h for h in stored["hosts"] if h["id"] != "desk"]
        check("the config keeps the made VNC hosts", [(h["id"], h.get("via_ssh"), h.get("port")) for h in made] ==
              [(f"desk-{d['name'].lower()}", "desk", d["vnc_port"]) for d in lay["displays"]], [h["id"] for h in made])
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez digest true")
        s, _ = cw.until("the digests", lambda s: s if all("digest" in cw.sources(s).get(w["name"], {}) for w in want) else None, 20)
        got = {w["name"]: cw.sources(s)[w["name"]]["digest"] for w in want}
        exp = {w["name"]: solid_crc(1920, 1080, COLOURS[i]) for i, w in enumerate(want)}
        check("each screen shows its own display's pixels", got == exp, f"app {got}, expected {exp}")
        shot = cr.screenshot(cr.status(), (1920, 1080))
        cv.write_png(args.out / "glasses.png", shot)
        cp.ui(tab="hosts", show="host.desk.state")      # the SSH host's line says how "Its screens" went
        (args.out / "phone-hosts.png").write_bytes(cr.adb("exec-out", "screencap", "-p"))
        result["took_s"] = round(took, 1)

        # hosting stopped: nothing answers
        pid = host_pid()
        docker("exec", NAME, "kill", "-TERM", *pid.split())
        for _ in range(100):
            if not host_pid():
                break
            time.sleep(0.1)
        tap_layout()
        s, _ = cw.until("the failed fetch", lambda s: s if mode_d(s).get("modeD") == "failed" else None, 60)
        note = mode_d(s).get("modeDNote", "-")
        check("with hosting stopped it says nothing answers", "arcdesk_host" in note, note)

        # another layout replaces this one
        docker("exec", NAME, "bash", "/host.sh", "stack")
        lay2 = layout()
        want2 = want_screens(lay2)
        SPLIT.clear()
        t0 = SPLIT["t0"] = tap_layout()
        s, _ = cw.until("the stack's screens", lambda s: s if shown(s, want2) else None, 90)
        stored = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        ids = [h["id"] for h in stored["hosts"]]
        check("another layout replaces it", cw.placed(s, want2) and ids == ["desk", "desk-top", "desk-bottom"],
              f"{[w['name'] for w in want2]}, hosts {ids}; {time.time() - t0:.1f} s ({split(t0)})")
        cr.shell(f"am start -n {PKG}/.MainActivity --ez start true --ez digest true")
        s, _ = cw.until("the digests", lambda s: s if all("digest" in cw.sources(s).get(w["name"], {}) for w in want2) else None, 20)
        got = {w["name"]: cw.sources(s)[w["name"]]["digest"] for w in want2}
        exp = {w["name"]: solid_crc(1920, 1080, COLOURS[i]) for i, w in enumerate(want2)}
        check("and shows them", got == exp, got)
    finally:
        (args.out / "host.log").write_text(docker("exec", NAME, "cat", "/tmp/host.log", check=False) or "")
        docker("rm", "-f", NAME, check=False)
        cr.shell(f"am force-stop {PKG}")
    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

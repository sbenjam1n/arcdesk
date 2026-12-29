#!/usr/bin/env python3
"""Execution plan 9.4: a workspace restores in one tap.

Starts the VNC test desktop and the SSH test server in Docker, and serves a notes page from this
machine. The config has two workspaces:
  - "Desk": the desktop over VNC on three screens (`vnc:xvnc#0` to `#2`), a terminal over SSH under
    the middle one, and the notes page to the right;
  - "Reading": one test screen.
The app starts on "Reading". Checks:
  - the panel has a button for each, "Reading" shown as open;
  - one tap on "Desk": its five screens are where the workspace has them, the VNC server makes three
    monitors and each screen shows its own, the terminal's shell runs, and the page loads. The time
    from the tap until all of that is reported;
  - one tap on "Reading": the connections close;
  - "Desk" again: it all comes back;
  - the layout saved from the panel under a name typed into its field is kept in the config;
  - after a restart the open workspace is still open, and connects.

  .venv/bin/python android/testinfra/device/check-workspace.py --out /tmp/c94     # from the repo root; needs Docker
"""
from __future__ import annotations

import argparse
import http.server
import importlib.util
import json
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
cp = _load("check_panel", "check-panel.py")
cr = cp.cr
PKG = cr.PKG
docker = ci.docker
VNC, SSH = "arcdesk-ws-vnc", "arcdesk-ws-ssh"
VNC_PORT, SSH_PORT = 5901, 2223
DESK_NAMES = ["Left", "Center", "Right", "Shell", "Notes"]

PAGE = """<!doctype html><html><head><title>Notes</title></head>
<body style="background:#204060;color:white;font:40px sans-serif;margin:40px">
<h1>Notes</h1><p>One tap brought this back.</p></body></html>"""


def workspaces(url: str) -> list[dict]:
    base = {"distance": 1.6, "pitch": 0.0, "curvature": 0.0}
    desk = [base | {"name": n, "source": f"vnc:xvnc#{i}", "yaw": y, "width": 1.0}
            for i, (n, y) in enumerate([("Left", -38.0), ("Center", 0.0), ("Right", 38.0)])]
    desk += [base | {"name": "Shell", "source": "ssh:box", "yaw": 0.0, "pitch": -30.0, "width": 0.8},
             base | {"name": "Notes", "source": f"web:{url}", "yaw": 76.0, "width": 0.8}]
    return [{"name": "Desk", "mode": "anchored", "screens": desk},
            {"name": "Reading", "screens": [base | {"name": "Page", "source": "test", "yaw": 0.0, "width": 1.2}]}]


def screens(s: dict) -> list[dict]:
    out = []
    for ln in s["lines"]:
        if ln.startswith("screen="):
            kv = dict(p.split("=", 1) for p in ln.split() if "=" in p)
            out.append(kv)
    return out


def sources(s: dict) -> dict:
    out = {}
    for ln in s["lines"]:
        if ln.startswith("source "):
            p = ln.split()
            out[p[1]] = dict(x.split("=", 1) for x in p[3:] if "=" in x)
    return out


def line(s: dict, start: str) -> dict:
    ln = next((x for x in s["lines"] if x.startswith(start)), None)
    return {} if ln is None else dict(p.split("=", 1) for p in ln.split() if "=" in p)


def placed(s: dict, want: list[dict]) -> bool:
    got = screens(s)
    return len(got) == len(want) and all(
        g["name"] == w["name"] and g["source"] == w["source"] and abs(float(g["yaw"]) - w["yaw"]) < 1e-6
        and abs(float(g["pitch"]) - w["pitch"]) < 1e-6 and abs(float(g["width"]) - w["width"]) < 1e-6
        for g, w in zip(got, want))


def parts(s: dict, want: list[dict]) -> dict:
    """Which parts of "Desk" are back."""
    vnc = line(s, "vnc=xvnc ")
    mons = vnc.get("monitors", "-").split(",")
    term = line(s, "term=")
    web = line(s, "web ")
    src = sources(s)
    return {
        "screens": placed(s, want),
        "vnc": vnc.get("connected") == "true" and len(mons) == 3 and "-" not in mons
        and all(int(src.get(n, {}).get("uploads", "0")) > 0 for n in ("Left", "Center", "Right")),
        "ssh": term.get("open") == "true" and int(term.get("drawn", "0")) > 0,
        "web": int(web.get("webLoads", "0")) >= 1 and web.get("webProgress") == "100",
    }


FIRST: dict = {}       # when each part was first back, in the current wait


def restored(s: dict, want: list[dict]) -> dict | None:
    """What "Desk" being back means, or None while it isn't yet."""
    p = parts(s, want)
    for k, v in p.items():
        if v and k not in FIRST:
            FIRST[k] = time.time()
    if not all(p.values()):
        return None
    vnc = line(s, "vnc=xvnc ")
    term = line(s, "term=")
    web = line(s, "web ")
    src = sources(s)
    return {"monitors": vnc["monitors"], "fb": vnc.get("fb"), "term": f"shells {term.get('shells')}, drawn {term.get('drawn')}",
            "web": web.get("webTitle"), "uploads": {n: src[n]["uploads"] for n in ("Left", "Center", "Right")}}


def until(what: str, ok, seconds: float = 60):
    FIRST.clear()
    t0 = time.time()
    FIRST["t0"] = t0
    s = {}
    while time.time() - t0 < seconds:
        s = cr.status()
        r = ok(s)
        if r:
            return r, time.time() - t0
        time.sleep(0.25)
    raise SystemExit(f"timed out waiting for {what}:\n" + "\n".join(s.get("lines", [])))


def split() -> str:
    """When each part was back, after the tap (seconds)."""
    t0 = FIRST.get("t0", 0)
    return ", ".join(f"{k} {FIRST[k] - t0:.1f}" for k in ("screens", "vnc", "ssh", "web") if k in FIRST)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", type=Path, default=Path("/tmp/c94"))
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

    site = Path(tempfile.mkdtemp())
    (site / "index.html").write_text(PAGE)

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def __init__(self, *a, **k):
            super().__init__(*a, directory=str(site), **k)

        def log_message(self, *a):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Quiet)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://10.0.2.2:{server.server_address[1]}/index.html"

    for n in (VNC, SSH):
        docker("rm", "-f", n, check=False)
    docker("run", "--rm", "-d", "--name", VNC, "-p", f"127.0.0.1:{VNC_PORT}:{VNC_PORT}", "-e", "SECURITY=none", "arcdesk-vnc-test")
    docker("run", "--rm", "-d", "--name", SSH, "-p", f"127.0.0.1:{SSH_PORT}:22", "arcdesk-ssh-test")
    try:
        time.sleep(2)
        trust = ",".join(docker("exec", SSH, "ssh-keygen", "-lf", f"/etc/ssh/ssh_host_{t}_key.pub").split()[1]
                         for t in ("ed25519", "ecdsa", "rsa"))
        spaces = workspaces(url)
        desk, reading = spaces[0]["screens"], spaces[1]["screens"]
        cfg = {"mode": "anchored", "screens": desk, "workspaces": spaces,
               "hosts": [{"id": "box", "kind": "ssh", "address": "10.0.2.2", "port": SSH_PORT, "user": "arcdesk"},
                         {"id": "xvnc", "kind": "vnc", "address": "10.0.2.2", "port": VNC_PORT, "security": "none"}]}
        start = f"am start -n {PKG}/.MainActivity --ez start true --es sshTrust {trust} --es tab panel"

        # a clean app; its SSH key goes on the server first (a start on "Desk" makes it)
        cr.shell(f"am force-stop {PKG}")
        cr.shell(f"pm clear {PKG}")
        cr.shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")     # Android 13 and later only
        cr.shell(f"run-as {PKG} mkdir -p files")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg).encode())
        cr.shell(start)
        s, _ = until("the app's key", lambda s: s if "sshKey" in s else None)
        key = f"{s['sshKeyType']} {s['sshKey']} arcdesk"
        docker("exec", SSH, "sh", "-c", f"echo '{key}' >> /home/arcdesk/.ssh/authorized_keys && "
               "chown arcdesk:arcdesk /home/arcdesk/.ssh/authorized_keys && chmod 600 /home/arcdesk/.ssh/authorized_keys")

        # the app starts on "Reading"
        cr.shell(f"am force-stop {PKG}")
        cr.adb("shell", f"run-as {PKG} sh -c 'cat > files/config.json'", stdin=json.dumps(cfg | {"screens": reading}).encode())
        cr.shell(start)
        until("Reading", lambda s: s if placed(s, reading) and "frames" in s else None, 30)
        views = cp.ui(tab="panel")
        open_ = cr.status().get("workspace")
        check("the panel has a button for each workspace, Reading open", "workspace.Desk" in views and "workspace.Reading" in views
              and open_ == "Reading", f"{', '.join(sorted(v for v in views if v.startswith('workspace.')))}; open: {open_}")

        # one tap: "Desk" with all its connections
        cp.tap(views, "workspace.Desk")
        got, took = until("Desk", lambda s: restored(s, desk), 90)
        cp.cv.write_png(args.out / "desk.png", cr.screenshot(cr.status(), (1920, 1080)))
        check("one tap restores Desk: VNC triple, SSH and the web page, where they were", cr.status().get("workspace") == "Desk",
              f"in {took:.1f} s ({split()}): monitors {got['monitors']} ({got['fb']}), each screen updated {got['uploads']}; "
              f"terminal {got['term']}; page \"{got['web']}\"")

        # "Reading": the connections close
        views = cp.ui(tab="panel")
        cp.tap(views, "workspace.Reading")
        _, took = until("Reading again", lambda s: s if placed(s, reading) and not line(s, "vnc=") and not line(s, "term=")
                        and not line(s, "web ") else None, 30)
        check("one tap on Reading closes them", True, f"in {took:.1f} s: one test screen; no VNC, terminal or web page")

        # and "Desk" once more
        views = cp.ui(tab="panel")
        cp.tap(views, "workspace.Desk")
        got, took = until("Desk again", lambda s: restored(s, desk), 90)
        check("Desk comes back again", True, f"in {took:.1f} s ({split()}): monitors {got['monitors']}; terminal {got['term']}")

        # a layout saved under a typed name is kept
        views = cp.ui(tab="panel", show="workspace.name")
        cp.tap(views, "workspace.name")
        time.sleep(0.5)
        cr.shell("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")     # it holds the open one's name: replace it
        cr.shell("input keyevent KEYCODE_DEL")
        cr.shell("input text Mine")
        cr.shell("input keyevent KEYCODE_BACK")          # the keyboard away
        time.sleep(0.5)
        views = cp.ui(tab="panel", show="workspace.save")
        cp.tap(views, "workspace.save")
        time.sleep(1.0)
        saved = json.loads(cr.shell(f"run-as {PKG} cat files/config.json"))
        names = [w["name"] for w in saved.get("workspaces", [])]
        mine = next((w for w in saved.get("workspaces", []) if w["name"] == "Mine"), None)
        check("a layout saved under a typed name is kept", mine is not None and [sc["name"] for sc in mine["screens"]] == DESK_NAMES,
              f"workspaces {names}; Mine has {[sc['name'] for sc in mine['screens']] if mine else '-'}")

        # after a restart "Desk" is still open, and connects
        cr.shell(f"am force-stop {PKG}")
        cr.shell(start)
        got, took = until("Desk after a restart", lambda s: restored(s, desk), 90)
        views = cp.ui(tab="panel")
        check("after a restart the workspace is still open, and connects", "workspace.Mine" in views,
              f"in {took:.1f} s ({split()}); the panel has {', '.join(sorted(v for v in views if v.startswith('workspace.') and v[10:] not in ('name', 'save', 'remove')))}")
    finally:
        for n in (VNC, SSH):
            docker("rm", "-f", n, check=False)
        server.shutdown()

    (args.out / "result.json").write_text(json.dumps(result, indent=2))
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())

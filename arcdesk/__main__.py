"""ArcDesk command line.

  arcdesk                      run (same as `arcdesk run`)
  arcdesk run [options]        start the virtual monitor environment
  arcdesk probe                check the glasses: device info, IMU rate, buttons
  arcdesk displays             list displays as ArcDesk sees them
  arcdesk ctl <action>         control a running instance (recenter, mode, toggle, ...)
  arcdesk init [--preset P]    write a config file you can edit
"""
from __future__ import annotations

import argparse
import json
import logging
import math
import sys
import time

from . import __version__
from . import config as cfgmod


def _setup_logging(verbose: bool) -> None:
    logging.basicConfig(level=logging.DEBUG if verbose else logging.INFO,
                        format="%(asctime)s %(levelname).1s %(name)s: %(message)s", datefmt="%H:%M:%S")


def cmd_run(a) -> int:
    cfg = cfgmod.load(a.config)
    if a.preset:
        cfgmod.apply_preset(cfg, a.preset)
    if a.tracker:
        cfg.tracker = a.tracker
    if a.mode:
        cfg.mode = a.mode
    if a.port:
        cfg.control_port = a.port
    if a.source:
        for s in cfg.screens:
            s.source = a.source
    if a.no_unmirror:
        cfg.unmirror = False
    from .app import App
    app = App(cfg, preview=a.preview, config_path=a.config, snapshot=a.snapshot,
              snapshot_after=a.snapshot_after, run_for=a.run_for)
    return app.run()


def cmd_probe(a) -> int:
    from .devices import detect
    found = detect()
    if not found:
        print("No supported glasses found over USB (RayNeo 1bbb:af50, XREAL 3318:*).")
        print("Linux: install the udev rule (scripts/install-linux.sh) and replug.")
        return 1
    for kind, desc in found:
        print(f"found {kind}: {desc}")
    from .fusion import OrientationFilter
    from .devices import create
    filt = OrientationFilter()
    events = []
    cfg = cfgmod.load(a.config)
    dev = create(found[0][0], filt.update, lambda n, d: events.append((n, d)), cfg)
    dev.start()
    t0 = time.time()
    print("streaming IMU for", a.seconds, "s — move your head / press the glasses' buttons")
    try:
        while time.time() - t0 < a.seconds:
            time.sleep(0.25)
            st = filt.state
            from .math3d import q_yaw_pitch_roll
            y, p, r = (math.degrees(v) for v in q_yaw_pitch_roll(st.q))
            extra = ""
            if hasattr(dev, "proximity"):
                extra = f" prox {dev.proximity:7.0f} temp {dev.temperature:5.1f}C"
            sys.stdout.write(f"\r{filt.rate_hz:6.1f} Hz  yaw {-y:7.2f}  pitch {p:7.2f}  roll {r:7.2f}"
                             f"  rest {'Y' if st.at_rest else 'n'}{extra}   ")
            sys.stdout.flush()
            while events:
                n, d = events.pop(0)
                print(f"\n  event: {n} {d}")
    except KeyboardInterrupt:
        pass
    print()
    print("device:", json.dumps(dev.status()))
    print("gyro bias (deg/s):", [round(math.degrees(b), 4) for b in filt.bias])
    dev.stop()
    return 0


def cmd_displays(a) -> int:
    if sys.platform == "darwin":
        from . import native_mac
        native_mac.app_init(True)
        for d in native_mac.list_displays():
            flags = [k for k in ("is_main", "is_builtin") if d[k]]
            if d["mirror_of"]:
                flags.append(f"mirrors {d['mirror_of']}")
            print(f"{d['id']:>10}  {d['name']:<24} {d['pixel_w']}x{d['pixel_h']}@{d['refresh']:.0f}  "
                  f"at {d['x']},{d['y']}  {' '.join(flags)}")
    else:
        from .displays.linux import list_monitors
        for m in list_monitors():
            print(m)
    import glfw
    if glfw.init():
        print("GLFW monitors:", [glfw.get_monitor_name(m).decode() if isinstance(glfw.get_monitor_name(m), bytes)
                                 else glfw.get_monitor_name(m) for m in glfw.get_monitors()])
        glfw.terminate()
    return 0


def cmd_ctl(a) -> int:
    from .control.server import client
    body = None
    if a.action == "set":
        body = {}
        for kv in a.args:
            k, v = kv.split("=", 1)
            try:
                body[k] = json.loads(v)
            except ValueError:
                body[k] = v
    try:
        print(json.dumps(client(a.action, port=a.port, body=body), indent=2))
    except OSError as e:
        print(f"ArcDesk is not running on port {a.port} ({e})", file=sys.stderr)
        return 1
    return 0


def cmd_restore(a) -> int:
    if sys.platform == "darwin":
        from .displays.macos import restore_saved_configuration
        restore_saved_configuration()
        print("display configuration restored to your saved System Settings")
    else:
        from .displays.linux import restore
        restore()
        print("removed ArcDesk virtual monitors")
    return 0


def cmd_init(a) -> int:
    cfg = cfgmod.Config()
    if a.preset:
        cfgmod.apply_preset(cfg, a.preset)
    path = cfgmod.save(cfg, a.config)
    print("wrote", path)
    return 0


def main(argv=None) -> int:
    p = argparse.ArgumentParser(prog="arcdesk", description="Virtual monitors for display glasses.")
    p.add_argument("--version", action="version", version=__version__)
    p.add_argument("-v", "--verbose", action="store_true")
    p.add_argument("--config", help="config file (default ~/.config/arcdesk/config.json)")
    sub = p.add_subparsers(dest="cmd")

    r = sub.add_parser("run", help="start ArcDesk")
    r.add_argument("--preview", action="store_true", help="render into a normal window (no glasses display)")
    r.add_argument("--preset", choices=list(cfgmod.PRESETS), help="screen layout preset")
    r.add_argument("--tracker", help="auto | rayneo | xreal | sim:sweep | sim:mouse | sim:still")
    r.add_argument("--mode", choices=["anchored", "follow", "locked"])
    r.add_argument("--source", help="override every screen's source (virtual | test | display:<name>)")
    r.add_argument("--port", type=int, help="control panel port")
    r.add_argument("--no-unmirror", action="store_true", help="leave display mirroring alone")
    r.add_argument("--snapshot", help="write a PNG of the rendered view (debug)")
    r.add_argument("--snapshot-after", type=float, default=3.0)
    r.add_argument("--run-for", type=float, default=0.0, help="quit after N seconds (debug)")
    r.set_defaults(fn=cmd_run)

    pr = sub.add_parser("probe", help="check the glasses")
    pr.add_argument("--seconds", type=float, default=10)
    pr.set_defaults(fn=cmd_probe)

    d = sub.add_parser("displays", help="list displays")
    d.set_defaults(fn=cmd_displays)

    c = sub.add_parser("ctl", help="control a running ArcDesk")
    c.add_argument("action", help="recenter | mode | toggle | zoom_in | zoom_out | closer | farther | save | quit "
                                  "| status | config | preset:<name> | set key=value ...")
    c.add_argument("args", nargs="*")
    c.add_argument("--port", type=int, default=7700)
    c.set_defaults(fn=cmd_ctl)

    rs = sub.add_parser("restore", help="undo display changes (after a crash)")
    rs.set_defaults(fn=cmd_restore)

    i = sub.add_parser("init", help="write a default config file")
    i.add_argument("--preset", choices=list(cfgmod.PRESETS))
    i.set_defaults(fn=cmd_init)

    a = p.parse_args(argv)
    _setup_logging(a.verbose)
    if not a.cmd:
        a = p.parse_args(["run"] + (argv or sys.argv[1:]))
        _setup_logging(a.verbose)
    return a.fn(a)


if __name__ == "__main__":
    sys.exit(main())

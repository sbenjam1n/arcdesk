"""ArcDesk command line.

  arcdesk                      run (same as `arcdesk run`)
  arcdesk run [options]        start the virtual monitor environment
  arcdesk probe                check the glasses: device info, IMU rate, buttons
  arcdesk record FILE          record head tracking to a file (.adim or .jsonl)
  arcdesk imu-bridge           stream live head tracking over TCP (Android emulator, tools)
  arcdesk render-replay FILE   render a recording offscreen, frame by frame (snapshot tests)
  arcdesk displays             list displays as ArcDesk sees them
  arcdesk ctl <action>         control a running instance (recenter, mode, toggle, ...)
  arcdesk init [--preset P]    write a config file you can edit
  arcdesk host [--preset P]    virtual displays for the phone to show, put back on exit
"""
from __future__ import annotations

import argparse
import json
import logging
import math
import sys
import time
from pathlib import Path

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
    if a.stereo:
        cfg.stereo = True
    from .app import App
    app = App(cfg, preview=a.preview, config_path=a.config, snapshot=a.snapshot,
              snapshot_after=a.snapshot_after, run_for=a.run_for)
    return app.run()


def cmd_render_replay(a) -> int:
    cfg = cfgmod.load(a.config) if a.config else cfgmod.Config()
    if a.preset:
        cfgmod.apply_preset(cfg, a.preset)
    if a.mode:
        cfg.mode = a.mode
    try:
        w, h = (int(v) for v in a.size.lower().split("x"))
    except ValueError:
        print(f"--size: expected WxH, got {a.size!r}", file=sys.stderr)
        return 2
    from .render.replay_render import render_replay
    m = render_replay(cfg, a.file, a.out, every=a.every, fps=a.fps, size=(w, h), png=not a.no_png)
    print(f"{len(m['frames'])} frames of {m['seconds']} s ({m['mode']}, {len(m['screens'])} screens) in {a.out}")
    return 0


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


def _tracker_meta(dev, kind: str, cfg) -> dict:
    import datetime
    st = dev.status()
    return {"device": st.get("model") or st.get("name") or kind, "tracker": kind,
            "imu_axes": cfg.imu_axes or "x,y,z", "arcdesk": __version__,
            "created": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds")}


def _open_tracker(a, cfg, on_sample, on_event=None):
    from .devices import create, detect
    kind = a.tracker or cfg.tracker
    if kind == "auto":
        found = detect()
        if not found:
            print("No supported glasses found over USB; use --tracker sim:sweep to test without them.",
                  file=sys.stderr)
            return None, kind
        kind = found[0][0]
    return create(kind, on_sample, on_event or (lambda n, d: None), cfg), kind


def cmd_record(a) -> int:
    from . import adim
    cfg = cfgmod.load(a.config)
    state = {"t": 0, "n": 0, "w": None, "last_clock": 0.0}

    def on_sample(s):
        w = state["w"]
        if w is None:
            return
        state["t"] += int(round(s.dt * 1e9))
        w.imu(state["t"], s.gyro, s.accel)
        state["n"] += 1
        now = time.monotonic()
        if now - state["last_clock"] >= 1.0:
            state["last_clock"] = now
            w.write(adim.CLOCK, state["t"], time.monotonic_ns())

    dev, kind = _open_tracker(a, cfg, on_sample)
    if dev is None:
        return 1
    dev.start()
    t_wait = time.time()
    while not dev.connected and time.time() - t_wait < 5:
        time.sleep(0.05)
    state["w"] = adim.Writer(a.file, _tracker_meta(dev, kind, cfg))
    print(f"recording {kind} to {a.file} for {a.seconds:g} s (Ctrl+C to stop early)")
    t0 = time.time()
    try:
        while time.time() - t0 < a.seconds:
            time.sleep(0.25)
            sys.stdout.write(f"\r{time.time() - t0:6.1f} s  {state['n']:7d} samples   ")
            sys.stdout.flush()
    except KeyboardInterrupt:
        pass
    dev.stop()
    w, state["w"] = state["w"], None
    w.close()
    print(f"\nwrote {state['n']} samples to {a.file}")
    return 0 if state["n"] else 1


def cmd_imu_bridge(a) -> int:
    from .bridge import ImuBridge
    cfg = cfgmod.load(a.config)
    bridge = ImuBridge(a.host, a.port)
    dev, kind = _open_tracker(a, cfg, bridge.on_sample)
    if dev is None:
        return 1
    bridge.meta.update(_tracker_meta(dev, kind, cfg))
    if a.host not in ("127.0.0.1", "localhost", "::1"):
        print("warning: the bridge is unauthenticated; anyone on this network can read your head motion",
              file=sys.stderr)
    port = bridge.start()
    dev.start()
    print(f"IMU bridge: {kind} on {a.host}:{port}   (Android emulator: adb reverse tcp:{port} tcp:{port})")
    t0 = time.time()
    try:
        while not a.seconds or time.time() - t0 < a.seconds:
            time.sleep(0.5)
            sys.stdout.write(f"\r{bridge.sent:8d} samples sent   {bridge.clients} client(s)   ")
            sys.stdout.flush()
    except KeyboardInterrupt:
        pass
    print()
    dev.stop()
    bridge.stop()
    return 0


def axes_from_poses(up_level, up_down, gyro_pitch_integral=None):
    """Work out the IMU axis remap from two still poses.

    up_level: mean accelerometer (raw axes) while looking straight ahead.
    up_down:  mean accelerometer while looking down ~30-60 degrees.
    Returns (spec, report). spec is an `imu_axes` string such that remapped
    axes are x right, y up, z towards the face.
    """
    import numpy as np
    a = np.asarray(up_level, float)
    b = np.asarray(up_down, float)
    iy = int(np.argmax(np.abs(a)))
    ey = np.zeros(3)
    ey[iy] = np.sign(a[iy])
    d = b - a
    d[iy] = 0.0
    iz = int(np.argmax(np.abs(d)))
    ez = np.zeros(3)
    ez[iz] = np.sign(d[iz])        # looking down tips gravity towards the face (+z)
    ex = np.cross(ey, ez)
    names = "xyz"

    def spec_of(v):
        i = int(np.argmax(np.abs(v)))
        return ("-" if v[i] < 0 else "") + names[i]

    spec = ",".join(spec_of(v) for v in (ex, ey, ez))
    tilt = math.degrees(math.acos(max(-1.0, min(1.0, float(a @ b) / (np.linalg.norm(a) * np.linalg.norm(b))))))
    report = {"up_axis": spec_of(ey), "towards_face_axis": spec_of(ez), "tilt_deg": round(tilt, 1)}
    if gyro_pitch_integral is not None:
        # pitch-down is a negative rotation about +x in the remapped frame
        gx = float(np.asarray(gyro_pitch_integral) @ ex)
        report["gyro_pitch_deg"] = round(math.degrees(gx), 1)
        report["gyro_consistent"] = gx < 0 and abs(abs(math.degrees(gx)) - tilt) < max(10.0, 0.4 * tilt)
    return spec, report


def cmd_calibrate(a) -> int:
    """Interactive: find how the IMU is mounted (axis signs/order)."""
    import numpy as np
    from .devices import create, detect
    found = detect()
    if not found:
        print("No supported glasses found.")
        return 1
    cfg = cfgmod.load(a.config)
    cfg.imu_axes = "x,y,z"
    samples = []
    dev = create(found[0][0], samples.append, lambda n, d: None, cfg)
    dev.start()

    def still_mean(prompt):
        input(prompt + "  [Enter when ready, then hold still]")
        samples.clear()
        time.sleep(2.0)
        acc = np.array([s.accel for s in samples[-400:]])
        gyr = np.array([s.gyro for s in samples[-400:]])
        if len(acc) < 50:
            raise SystemExit("no IMU data; is the device connected?")
        if np.linalg.norm(gyr.std(axis=0)) > 0.05:
            print("  (some motion detected; result may be less accurate)")
        return acc.mean(axis=0), gyr.mean(axis=0)

    try:
        level, bias = still_mean("1/2  Put the glasses on and look straight ahead at the horizon.")
        print("2/2  Now slowly look DOWN at your keyboard (about 45 degrees) and hold.")
        input("     [Enter to start recording the movement]")
        samples.clear()
        time.sleep(3.0)
        rec = list(samples)
        down = np.array([s.accel for s in rec[-300:]]).mean(axis=0)
        integ = sum((np.array(s.gyro) - bias) * s.dt for s in rec)
    finally:
        dev.stop()
    spec, report = axes_from_poses(level, down, integ)
    print("result:", json.dumps(report))
    print(f"imu_axes = {spec!r}")
    if report.get("gyro_consistent") is False:
        print("WARNING: gyro does not agree with the accelerometer; repeat slowly, or report your model.")
    if a.save:
        cfg2 = cfgmod.load(a.config)
        cfg2.imu_axes = "" if spec == "x,y,z" else spec
        print("saved to", cfgmod.save(cfg2, a.config))
    else:
        print("run again with --save to store it, or put it in the config as \"imu_axes\".")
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


def cmd_host(a) -> int:
    cfg = cfgmod.load(a.config)
    if a.preset:
        cfgmod.apply_preset(cfg, a.preset)
    if a.arrange:
        cfg.arrange = a.arrange
    if a.port:
        cfg.control_port = a.port
    from .host import run
    return run(cfg, run_for=a.run_for, json_path=a.json, serve=not a.no_api, vnc=not a.no_vnc, vnc_port=a.vnc_port)


def cmd_init(a) -> int:
    target = Path(a.config) if a.config else cfgmod.CONFIG_PATH
    if target.exists() and not a.force:
        print(f"{target} already exists (use --force to overwrite)", file=sys.stderr)
        return 1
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
    r.add_argument("--tracker", help="auto | rayneo | xreal | sim:sweep | sim:mouse | sim:still | replay:<file>")
    r.add_argument("--mode", choices=["anchored", "follow", "locked"])
    r.add_argument("--source", help="override every screen's source (virtual | test | display:<name>)")
    r.add_argument("--port", type=int, help="control panel port")
    r.add_argument("--no-unmirror", action="store_true", help="leave display mirroring alone")
    r.add_argument("--stereo", action="store_true",
                   help="side-by-side 3D: switches the glasses to 3840x1080 and renders one view per eye")
    r.add_argument("--snapshot", help="write a PNG of the rendered view (debug)")
    r.add_argument("--snapshot-after", type=float, default=3.0)
    r.add_argument("--run-for", type=float, default=0.0, help="quit after N seconds (debug)")
    r.set_defaults(fn=cmd_run)

    pr = sub.add_parser("probe", help="check the glasses")
    pr.add_argument("--seconds", type=float, default=10)
    pr.set_defaults(fn=cmd_probe)

    cal = sub.add_parser("calibrate", help="work out how the IMU is mounted (interactive)")
    cal.add_argument("--save", action="store_true")
    cal.set_defaults(fn=cmd_calibrate)

    rec = sub.add_parser("record", help="record head tracking to a file (.adim, or .jsonl for text)")
    rec.add_argument("file")
    rec.add_argument("--seconds", type=float, default=10)
    rec.add_argument("--tracker", help="auto | rayneo | xreal | sim:sweep | replay:<file>")
    rec.set_defaults(fn=cmd_record)

    br = sub.add_parser("imu-bridge", help="stream live head tracking over TCP (ADIM format)")
    br.add_argument("--port", type=int, default=7701)
    br.add_argument("--host", default="127.0.0.1", help="listen address (default: this machine only)")
    br.add_argument("--tracker", help="auto | rayneo | xreal | sim:sweep | replay:<file>")
    br.add_argument("--seconds", type=float, default=0, help="stop after N seconds (default: run until Ctrl+C)")
    br.set_defaults(fn=cmd_imu_bridge)

    rr = sub.add_parser("render-replay", help="render a recording offscreen on its own clock (deterministic)")
    rr.add_argument("file", help=".adim or .jsonl recording")
    rr.add_argument("--out", required=True, help="directory for the frames and manifest.json")
    rr.add_argument("--every", type=float, default=0.5, help="seconds of recording between saved frames")
    rr.add_argument("--fps", type=float, default=60.0, help="frame rate the session is played at")
    rr.add_argument("--size", default="1280x720", help="frame size; 2.5 times wider than high renders side by side")
    rr.add_argument("--preset", choices=list(cfgmod.PRESETS), help="screen layout preset")
    rr.add_argument("--mode", choices=["anchored", "follow", "locked"])
    rr.add_argument("--no-png", action="store_true", help="manifest only")
    rr.set_defaults(fn=cmd_render_replay)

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

    h = sub.add_parser("host", help="make virtual displays for the phone to show (no glasses needed)")
    h.add_argument("--preset", choices=list(cfgmod.PRESETS), help="screen layout preset")
    h.add_argument("--arrange", choices=["above", "below", "left", "right"], help="where the displays go on the desktop")
    h.add_argument("--json", help="write the layout (displays and where they float) to this file")
    h.add_argument("--run-for", type=float, default=0.0, help="put the displays back after N seconds")
    h.add_argument("--port", type=int, help="port of the layout API, GET /api/host (default: the control port, 7700)")
    h.add_argument("--no-api", action="store_true", help="don't serve the layout")
    h.add_argument("--vnc-port", type=int, default=5901, help="X11: the first display's VNC port (the next ones follow)")
    h.add_argument("--no-vnc", action="store_true", help="X11: don't start a VNC server for each display")
    h.set_defaults(fn=cmd_host)

    i = sub.add_parser("init", help="write a default config file")
    i.add_argument("--preset", choices=list(cfgmod.PRESETS))
    i.add_argument("--force", action="store_true", help="overwrite an existing config")
    i.set_defaults(fn=cmd_init)

    a = p.parse_args(argv)
    _setup_logging(a.verbose)
    if not a.cmd:
        a = p.parse_args(["run"] + (argv or sys.argv[1:]))
        _setup_logging(a.verbose)
    return a.fn(a)


if __name__ == "__main__":
    sys.exit(main())

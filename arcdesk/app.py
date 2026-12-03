"""ArcDesk main loop: tracker -> fusion -> pose -> renderer, plus controls."""
from __future__ import annotations

import logging
import math
import queue
import signal
import sys
import time

from . import config as cfgmod
from .config import Config
from .devices import create as create_device
from .fusion import OrientationFilter
from .pose import PoseController

log = logging.getLogger("arcdesk")


def make_display_manager(cfg: Config, preview: bool = False):
    if sys.platform == "darwin":
        from .displays.macos import MacDisplays
        return MacDisplays(cfg, preview)
    if sys.platform.startswith("linux"):
        from .displays.linux import LinuxDisplays
        return LinuxDisplays(cfg, preview)
    from .displays.generic import GenericDisplays
    return GenericDisplays(cfg)


class App:
    def __init__(self, cfg: Config, preview: bool = False, config_path=None, snapshot: str | None = None,
                 snapshot_after: float = 3.0, run_for: float = 0.0):
        self.cfg = cfg
        self.preview = preview
        self.config_path = config_path
        self.snapshot = snapshot
        self.snapshot_after = snapshot_after
        self.run_for = run_for
        self.commands: queue.Queue = queue.Queue()
        self.running = True
        self.started = time.perf_counter()
        self.events = []

        self.filter = OrientationFilter()
        self.pose = PoseController(cfg, self.filter)
        self.device = create_device(cfg.tracker, self.filter.update, self._on_device_event, cfg)
        # gyro bias remembered per device type, so the first seconds are stable too
        calib = cfgmod.load_calibration().get(self.device.name, {})
        self.had_calibration = isinstance(calib, dict) and "gyro_bias" in calib
        if self.had_calibration:
            self.filter.bias = [float(v) for v in calib["gyro_bias"]]
        self.displays = make_display_manager(cfg, preview)
        self.renderer = None
        self.server = None
        self.hotkeys = None
        self._initial_recenter_done = False

    # --------------------------------------------------------------- events
    def _on_device_event(self, name: str, data: dict) -> None:
        """Called from the tracker thread."""
        self.events.append((time.time(), name, data))
        del self.events[:-50]
        action = self.cfg.buttons.get(name)
        if action:
            self.post(action)
        if name in ("wake", "worn"):
            self.commands.put(("recenter_later", 0.8))
        if name == "connected":
            self.commands.put(("recenter_later", 1.0))
            if self.cfg.stereo:
                self.device.set_stereo(True)

    def post(self, action: str, *args) -> None:
        """Thread-safe: queue an action for the main thread."""
        self.commands.put((action, *args))

    def _handle(self, cmd) -> None:
        action, *args = cmd
        r = self.renderer
        if action == "recenter":
            self.pose.recenter()
            r.flash()
        elif action == "recenter_later":
            self.pose.recenter(delay=args[0] if args else 0.8)
        elif action == "mode":
            m = self.pose.cycle_mode() if not args else self._set_mode(args[0])
            log.info("mode: %s", m)
            r.flash()
        elif action == "toggle":
            r.hidden = not r.hidden
        elif action in ("zoom_in", "zoom_out"):
            f = 1.1 if action == "zoom_in" else 1 / 1.1
            for s in self.cfg.screens:
                s.width *= f
        elif action in ("closer", "farther"):
            f = 1 / 1.1 if action == "closer" else 1.1
            for s in self.cfg.screens:
                s.distance *= f
                s.width *= f   # keep the same apparent size: pure depth change
        elif action == "apply":
            self.apply_config(args[0])
        elif action == "save":
            path = cfgmod.save(self.cfg, self.config_path)
            log.info("saved %s", path)
        elif action == "stereo":
            self.cfg.stereo = (not self.cfg.stereo) if not args else bool(args[0])
            self.device.set_stereo(self.cfg.stereo)
            log.info("stereo 3D %s", "on" if self.cfg.stereo else "off")
        elif action == "quit":
            self.running = False
        else:
            log.warning("unknown action %r", action)

    def _set_mode(self, mode: str) -> str:
        if mode in ("anchored", "follow", "locked"):
            self.cfg.mode = mode
            if mode != "locked":
                self.pose.recenter()
        return self.cfg.mode

    def apply_config(self, new: dict) -> None:
        """Apply a (partial) config dict live. Screens are rebuilt when their sources change."""
        old_sources = [(s.name, s.source, s.width_px, s.height_px, s.hidpi, s.refresh) for s in self.cfg.screens]
        merged = self.cfg.to_dict()
        for k, v in new.items():
            merged[k] = v
        cfg = Config.from_dict(merged)
        # mutate in place so every component sees the change
        for f in cfg.__dataclass_fields__:
            setattr(self.cfg, f, getattr(cfg, f))
        new_sources = [(s.name, s.source, s.width_px, s.height_px, s.hidpi, s.refresh) for s in self.cfg.screens]
        if new_sources != old_sources:
            self._build_screens()
        else:
            # same sources: just re-point the views at the new ScreenConfig objects
            for sv, sc in zip(self.renderer.screens, self.cfg.screens):
                sv.cfg = sc

    def _build_screens(self) -> None:
        old = {sv.cfg.name: sv for sv in (self.renderer.screens if self.renderer else [])}
        if hasattr(self.displays, "teardown_unused"):
            for sv in old.values():
                sv.source.close()
            self.displays.teardown_unused(self.cfg.screens)
        pairs = self.displays.setup(self.cfg.screens)
        self.renderer.set_screens(pairs)

    # ----------------------------------------------------------------- state
    def status(self) -> dict:
        st = self.filter.state
        yaw, pitch, roll = (0, 0, 0)
        try:
            from .math3d import q_yaw_pitch_roll
            yaw, pitch, roll = (math.degrees(a) for a in q_yaw_pitch_roll(self.pose._last or st.q))
        except Exception:
            pass
        r = self.renderer
        return {
            "tracker": self.device.status(),
            "imu_rate": round(self.filter.rate_hz, 1),
            "calibrated": st.calibrated,
            "at_rest": st.at_rest,
            "gyro_bias_dps": [round(math.degrees(b), 4) for b in self.filter.bias],
            "head": {"yaw": round(-yaw, 2), "pitch": round(pitch, 2), "roll": round(roll, 2)},
            "mode": self.cfg.mode,
            "following": self.pose.following,
            "fps": round(r.fps, 1) if r else 0,
            "render_ms": round(r._render_ms, 2) if r and r.paced else None,
            "render_size": list(r.size) if r else None,
            "glasses_display": r.monitor_name if r else None,
            "preview": r.preview if r else self.preview,
            "hidden": r.hidden if r else False,
            "screens": [sv.source.status() | {"name": sv.cfg.name} for sv in (r.screens if r else [])],
            "events": [{"t": t, "name": n, **d} for t, n, d in self.events[-10:]],
            "uptime": round(time.perf_counter() - self.started, 1),
        }

    # ------------------------------------------------------------------- run
    def run(self) -> int:
        from .render.renderer import Renderer

        signal.signal(signal.SIGINT, lambda *a: self.post("quit"))
        signal.signal(signal.SIGTERM, lambda *a: self.post("quit"))

        self.device.start()
        pairs = self.displays.setup(self.cfg.screens)
        names = self.displays.glasses_names() if hasattr(self.displays, "glasses_names") else []
        psize = (1920, 540) if self.cfg.stereo else (1280, 720)   # preview SBS at half scale
        self.renderer = Renderer(self.cfg, preview=self.preview, preview_size=psize, monitor_names=names)
        self.renderer.open()
        self.renderer.set_screens(pairs)
        self._wire_inputs()

        try:
            from .control.server import ControlServer
            self.server = ControlServer(self, self.cfg.control_host, self.cfg.control_port)
            self.server.start()
        except OSError as e:
            log.warning("control panel unavailable: %s", e)

        snapshot_done = False
        last_bias_save = time.perf_counter()
        loop_start = time.perf_counter()
        last_monitor_check = loop_start
        try:
            while self.running and not self.renderer.should_close():
                self.renderer.poll()
                self._poll_hotkeys()
                while True:
                    try:
                        cmd = self.commands.get_nowait()
                    except queue.Empty:
                        break
                    try:
                        self._handle(cmd)
                    except Exception:
                        log.exception("command %r failed", cmd)

                now = time.perf_counter()
                if hasattr(self.displays, "watchdog") and self.displays.watchdog(time.monotonic()):
                    self.renderer.poll()
                    self.renderer.reposition()
                if now - last_monitor_check > 1.0:
                    last_monitor_check = now
                    self.renderer.check_monitor()
                st = self.filter.state
                if not self._initial_recenter_done and self.filter.samples > 200:
                    self.pose.recenter()
                    self._initial_recenter_done = True

                hud = {
                    "tracker_lost": not self.device.connected or now - st.t_host > 0.5,
                    "following": self.pose.following,
                }
                if not self.filter.bias_from_rest and not self.had_calibration and self.device.connected:
                    hud["calibrating"] = min(1.0, self.filter._rest_time / self.filter.rest_window_s)

                self.renderer.wait_frame()
                now = time.perf_counter()
                q_view = self.pose.view(now)
                cap = None
                if self.snapshot and not snapshot_done and now - loop_start > self.snapshot_after:
                    cap, snapshot_done = self.snapshot, True
                self.renderer.draw(q_view, hud, capture_path=cap)
                if cap:
                    log.info("snapshot written to %s", cap)

                if self.filter.bias_from_rest and now - last_bias_save > 30:
                    self._save_calibration()
                    last_bias_save = now
                if self.run_for and now - loop_start > self.run_for:
                    break
        finally:
            self.shutdown()
        return 0

    def _wire_inputs(self) -> None:
        r = self.renderer
        dev = self.device
        if getattr(dev, "motion", None) == "mouse":
            def on_mouse(u, v):
                dev.target_yaw = math.radians((0.5 - u) * 120)
                dev.target_pitch = math.radians((0.5 - v) * 70)
            r.on_mouse = on_mouse

        import glfw
        keymap = {glfw.KEY_SPACE: "recenter", glfw.KEY_R: "recenter", glfw.KEY_M: "mode",
                  glfw.KEY_H: "toggle", glfw.KEY_EQUAL: "zoom_in", glfw.KEY_MINUS: "zoom_out",
                  glfw.KEY_RIGHT_BRACKET: "closer", glfw.KEY_LEFT_BRACKET: "farther",
                  glfw.KEY_ESCAPE: "quit", glfw.KEY_Q: "quit", glfw.KEY_S: "save"}
        r.on_key = lambda key, mods: keymap.get(key) and self.post(keymap[key])

        try:
            from .hotkeys import Hotkeys
            self.hotkeys = Hotkeys(self.cfg.hotkeys, self.post)
            self.hotkeys.start()
        except Exception as e:
            log.warning("global hotkeys unavailable: %s", e)

    def _poll_hotkeys(self) -> None:
        if self.hotkeys:
            self.hotkeys.poll()

    def _save_calibration(self) -> None:
        key = self.device.name
        if key.startswith("sim"):
            return
        data = cfgmod.load_calibration()
        data = {k: v for k, v in data.items() if isinstance(v, dict)}  # drop old flat format
        data[key] = {"gyro_bias": list(self.filter.bias)}
        cfgmod.save_calibration(data)

    def shutdown(self) -> None:
        log.info("shutting down")
        if self.filter.bias_from_rest:
            self._save_calibration()
        for part in (self.server, self.hotkeys):
            try:
                part and part.stop()
            except Exception:
                pass
        if self.cfg.stereo:
            self.device.set_stereo(False)   # leave the glasses in normal 2D mode
            time.sleep(0.1)
        try:
            self.device.stop()
        except Exception:
            pass
        if self.renderer:
            self.renderer.close()
        try:
            self.displays.close()
        except Exception:
            log.exception("display cleanup failed")

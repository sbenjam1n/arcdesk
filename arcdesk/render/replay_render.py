"""Render a recorded head-tracking session offscreen, on the recording's own clock.

`arcdesk render-replay FILE --out DIR` feeds the recording through the same filter and pose
controller as `arcdesk run`, frame by frame at a fixed rate, and renders every screen of the
config as a test pattern. Nothing depends on wall-clock time, so two runs on the same machine give
the same pixels: the snapshot test (execution plan 2.2) checks exactly that. The frames, and a
manifest with each frame's time, head orientation and SHA-256 of its pixels, go to DIR.
"""
from __future__ import annotations

import hashlib
import json
import logging
import math
from pathlib import Path

from .. import adim
from ..config import Config
from ..fusion import ImuSample, OrientationFilter
from ..math3d import q_yaw_pitch_roll
from ..pose import PoseController

log = logging.getLogger("arcdesk.replay_render")

T0 = 1.0          # the recording starts at this host time (0 means "no sample yet" to the filter)


def replay_views(cfg: Config, samples: list, fps: float = 60.0):
    """Play IMU `samples` through the filter and pose controller on the recording's own clock, `fps`
    steps a second, yielding (step, seconds since the start, view quaternion, following) for every
    step. This loop is what the Android app's ReplayDriver ports (execution plan 5.4): keep the two in
    step; testdata/golden/sim_golden.replay.json pins it (scripts/make_golden.py)."""
    times, t = [], T0
    for i, s in enumerate(samples):
        if i:
            t += s.dt
        times.append(t)
    duration = times[-1] - T0
    filt = OrientationFilter()
    pose = PoseController(cfg, filt)
    fed = 0
    recentered = False
    for k in range(int(math.floor(duration * fps + 1e-9)) + 1):
        now = T0 + k / fps
        while fed < len(samples) and times[fed] <= now + 1e-9:
            s = samples[fed]
            filt.update(ImuSample(gyro=s.gyro, accel=s.accel, dt=s.dt, t_host=times[fed]))
            fed += 1
        if not recentered and filt.samples > 200:      # as App.run does
            pose.recenter()
            recentered = True
        q = pose.view(now)                              # every step: follow mode integrates over steps
        yield k, now - T0, q, pose.following


def render_replay(cfg: Config, recording: str, out_dir: str, every: float = 0.5, fps: float = 60.0,
                  size=(1280, 720), png: bool = True) -> dict:
    """Render `recording` and write the frames taken every `every` seconds to `out_dir`.
    Returns the manifest (also written as manifest.json)."""
    from ..capture.testpattern import TestPattern
    from .renderer import Renderer

    meta, frames = adim.read(recording)
    samples = list(adim.imu_samples(frames))
    if not samples:
        raise ValueError(f"{recording}: no IMU samples")
    duration = sum(s.dt for s in samples[1:])
    clock = [0.0]
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)

    r = Renderer(cfg, preview=True, preview_size=tuple(size), offscreen=True)
    r.open()
    shots = []
    try:
        r.set_screens([(s, TestPattern(s.width_px, s.height_px, label=s.name, clock=lambda: clock[0]))
                       for s in cfg.screens])
        step = max(1, int(round(every * fps)))
        for k, t, q, following in replay_views(cfg, samples, fps):
            if k % step:
                continue
            clock[0] = t
            r.draw(q, {"following": following}, capture=True)
            img = r.last_capture
            name = f"frame_{k:05d}.png"
            if png:
                from .renderer import write_png
                write_png(str(out / name), img)
            yaw, pitch, roll = (math.degrees(a) for a in q_yaw_pitch_roll(q))
            shots.append({"frame": k, "t": round(t, 6), "file": name if png else None,
                          "yaw": round(yaw, 3), "pitch": round(pitch, 3), "roll": round(roll, 3),
                          "following": following, "sha256": hashlib.sha256(img.tobytes()).hexdigest()})
    finally:
        r.close()
    manifest = {"recording": Path(recording).name, "device": meta.get("device"), "fps": fps, "every": every,
                "size": list(size), "mode": cfg.mode, "screens": [s.name for s in cfg.screens],
                "samples": len(samples), "seconds": round(duration, 3), "frames": shots}
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1) + "\n")
    log.info("rendered %d frames of %s (%.1f s) to %s", len(shots), recording, duration, out)
    return manifest

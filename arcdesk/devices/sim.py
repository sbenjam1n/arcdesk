"""Simulated head tracker (no glasses needed).

Modes:
  still  - head does not move
  sweep  - slow scripted look-around (good for demos and screenshots)
  mouse  - the renderer feeds yaw/pitch from the mouse (see renderer)
"""
from __future__ import annotations

import math
import time

from ..fusion import G, ImuSample
from .base import TrackingDevice


class Simulated(TrackingDevice):
    name = "simulated"

    def __init__(self, *a, motion: str = "sweep", rate: float = 500.0, **kw):
        super().__init__(*a, **kw)
        self.motion = motion
        self.rate = rate
        self.target_yaw = 0.0    # used by "mouse" mode (radians)
        self.target_pitch = 0.0
        self.info = {"model": f"simulated ({motion})"}

    def _angles(self, t: float):
        if self.motion == "sweep":
            return (math.radians(25) * math.sin(t * 0.35),
                    math.radians(8) * math.sin(t * 0.23))
        if self.motion == "mouse":
            return self.target_yaw, self.target_pitch
        return 0.0, 0.0

    def _run(self) -> None:
        self.connected = True
        self._event("connected", **self.info)
        dt = 1.0 / self.rate
        t0 = time.perf_counter()
        prev = self._angles(0.0)
        n = 0
        while not self._stop.is_set():
            n += 1
            target = t0 + n * dt
            delay = target - time.perf_counter()
            if delay > 0:
                time.sleep(delay)
            t = n * dt
            yaw, pitch = self._angles(t)
            dyaw, dpitch = (yaw - prev[0]) / dt, (pitch - prev[1]) / dt
            prev = (yaw, pitch)
            # body-frame angular velocity for yaw (world y) then pitch (body x)
            wy_body = (0.0, dyaw * math.cos(pitch), -dyaw * math.sin(pitch))
            gyro = (dpitch + wy_body[0], wy_body[1], wy_body[2])
            # gravity reaction ("up") expressed in the body frame
            accel = (0.0, G * math.cos(pitch), -G * math.sin(pitch))
            self._emit_sample(ImuSample(gyro=gyro, accel=accel, dt=dt, t_host=time.perf_counter()))
        self.connected = False

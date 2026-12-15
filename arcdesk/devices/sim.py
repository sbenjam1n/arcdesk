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
        if self.motion == "mouse":
            return self.target_yaw, self.target_pitch
        return angles(self.motion, t)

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
            gyro, accel = imu_from_motion(prev, (yaw, pitch), dt)
            prev = (yaw, pitch)
            self._emit_sample(ImuSample(gyro=gyro, accel=accel, dt=dt, t_host=time.perf_counter()))
        self.connected = False


def angles(motion: str, t: float):
    """Scripted head yaw/pitch (radians) at time t for the simulator's motions."""
    if motion == "sweep":
        return (math.radians(25) * math.sin(t * 0.35),
                math.radians(8) * math.sin(t * 0.23))
    if motion == "golden":
        # still 2 s, then a look-around with a fast turn, then still again (for golden tests)
        if t < 2.0 or t > 9.0:
            t = 2.0 if t < 2.0 else 9.0
        u = t - 2.0
        yaw = math.radians(40) * math.sin(u * 0.9) * (1 - math.cos(u * 2 * math.pi / 7)) / 2
        pitch = math.radians(12) * math.sin(u * 1.3) * (1 - math.cos(u * 2 * math.pi / 7)) / 2
        return yaw, pitch
    return 0.0, 0.0


def imu_from_motion(prev, cur, dt):
    """Body-frame gyro and accelerometer readings for a yaw-then-pitch head motion step."""
    yaw, pitch = cur
    dyaw, dpitch = (yaw - prev[0]) / dt, (pitch - prev[1]) / dt
    # body-frame angular velocity for yaw (world y) then pitch (body x)
    wy_body = (0.0, dyaw * math.cos(pitch), -dyaw * math.sin(pitch))
    gyro = (dpitch + wy_body[0], wy_body[1], wy_body[2])
    # gravity reaction ("up") expressed in the body frame
    accel = (0.0, G * math.cos(pitch), -G * math.sin(pitch))
    return gyro, accel


def generate(motion: str = "golden", seconds: float = 11.0, rate: float = 500.0,
             bias_dps=(0.4, -0.3, 0.2), noise_dps: float = 0.05, accel_noise: float = 0.02,
             seed: int = 1):
    """Deterministic, non-real-time IMU samples (with gyro bias and noise), for tests and fixtures."""
    import random
    rnd = random.Random(seed)
    dt = 1.0 / rate
    bias = tuple(math.radians(b) for b in bias_dps)
    sd = math.radians(noise_dps)
    prev = angles(motion, 0.0)
    for n in range(1, int(seconds * rate) + 1):
        t = n * dt
        cur = angles(motion, t)
        gyro, accel = imu_from_motion(prev, cur, dt)
        prev = cur
        gyro = tuple(g + b + rnd.gauss(0.0, sd) for g, b in zip(gyro, bias))
        accel = tuple(a + rnd.gauss(0.0, accel_noise) for a in accel)
        yield ImuSample(gyro=gyro, accel=accel, dt=dt, t_host=t)

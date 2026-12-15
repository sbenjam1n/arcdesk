"""Replay a recorded head-tracking session (.adim or .jsonl) as if the glasses were attached.

Use `--tracker replay:<file>` with `arcdesk run`; record one with `arcdesk record`.
"""
from __future__ import annotations

import logging
import time

from .. import adim
from ..fusion import ImuSample
from .base import TrackingDevice

log = logging.getLogger("arcdesk.replay")


class Replay(TrackingDevice):
    name = "replay"

    def __init__(self, *a, path: str, loop: bool = True, speed: float = 1.0, **kw):
        super().__init__(*a, **kw)
        self.path = path
        self.loop = loop
        self.speed = speed
        self.meta, frames = adim.read(path)
        self.samples = list(adim.imu_samples(frames))
        if not self.samples:
            raise ValueError(f"{path}: no IMU samples")
        dur = sum(s.dt for s in self.samples[1:])
        self.info = {"model": f"replay of {self.meta.get('device', 'a recording')}",
                     "samples": len(self.samples), "seconds": round(dur, 2), "file": path}
        self.finished = False

    def _run(self) -> None:
        self.connected = True
        self._event("connected", **self.info)
        while not self._stop.is_set():
            t0 = time.perf_counter()
            t = 0.0
            for s in self.samples:
                if self._stop.is_set():
                    break
                t += s.dt
                if self.speed > 0:
                    delay = t0 + t / self.speed - time.perf_counter()
                    if delay > 0:
                        time.sleep(delay)
                self._emit_sample(ImuSample(gyro=s.gyro, accel=s.accel, dt=s.dt, t_host=time.perf_counter()))
            if not self.loop:
                break
        self.finished = True
        self.connected = False

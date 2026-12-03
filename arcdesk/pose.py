"""Turns filtered head orientation into the view used for rendering.

Modes
  anchored  screens stay put in the room; look around them (recenter on demand)
  follow    screens stay put until you look more than `follow_threshold` away,
            then glide back in front of you (great for walking / lying down)
  locked    screens are fixed to your head (like the glasses without ArcDesk,
            but with your own size / distance / curvature)
"""
from __future__ import annotations

import math
import time

from .config import Config
from .fusion import OrientationFilter
from .math3d import (IDENTITY, q_angle, q_conj, q_from_yaw_pitch_roll, q_mul, q_slerp,
                     q_yaw_pitch_roll)

MODES = ("anchored", "follow", "locked")


class PoseController:
    def __init__(self, cfg: Config, filt: OrientationFilter):
        self.cfg = cfg
        self.filt = filt
        self.ref = IDENTITY
        self.following = False
        self._last = None
        self._last_t = None
        self._recenter_at = None   # deferred recenter (host time)
        self.recenters = 0

    def _level(self, q):
        yaw, pitch, _ = q_yaw_pitch_roll(q)
        return q_from_yaw_pitch_roll(yaw, pitch if self.cfg.recenter_pitch else 0.0, 0.0)

    def recenter(self, delay: float = 0.0) -> None:
        if delay > 0:
            self._recenter_at = time.perf_counter() + delay
            return
        self.ref = self._level(self.filt.state.q)
        self._last = None
        self.following = False
        self.recenters += 1

    def cycle_mode(self) -> str:
        i = MODES.index(self.cfg.mode) if self.cfg.mode in MODES else 0
        self.cfg.mode = MODES[(i + 1) % len(MODES)]
        if self.cfg.mode != "locked":
            self.recenter()
        return self.cfg.mode

    def view(self, now: float | None = None):
        now = time.perf_counter() if now is None else now
        dt = 0.0 if self._last_t is None else min(0.1, now - self._last_t)
        self._last_t = now
        if self._recenter_at is not None and now >= self._recenter_at:
            self._recenter_at = None
            self.recenter()

        if self.cfg.mode == "locked":
            self.following = False
            return IDENTITY

        q = self.filt.predict(now, self.cfg.predict_ms / 1000.0)

        if self.cfg.mode == "follow":
            target = self._level(q)
            ang = math.degrees(q_angle(self.ref, target))
            if ang > self.cfg.follow_threshold:
                self.following = True
            if self.following:
                k = 1.0 - math.exp(-self.cfg.follow_speed * dt)
                self.ref = q_slerp(self.ref, target, k)
                if ang < 1.0:
                    self.following = False
        else:
            self.following = False

        q_rel = q_mul(q_conj(self.ref), q)

        # soft dead-zone against micro tremor / sensor noise
        j = math.radians(self.cfg.jitter_deg)
        if j > 0 and self._last is not None:
            a = q_angle(self._last, q_rel)
            if a < 2 * j:
                q_rel = q_slerp(self._last, q_rel, (a / (2 * j)) ** 2)
        self._last = q_rel
        return q_rel

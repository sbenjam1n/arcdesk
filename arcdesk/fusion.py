"""Head orientation from a 6-axis IMU.

A Mahony-style complementary filter:
  * gyro integration (body-frame angular velocity, bias-corrected),
  * gravity correction for pitch/roll while the accelerometer reads ~1 g,
  * gyro bias learned at rest (startup + any time the head holds still),
  * constant-velocity prediction to hide motion-to-photon latency.

Yaw is free (no magnetometer); the scene is anchored by "recentering", which
stores the current yaw as the reference.
"""
from __future__ import annotations

import math
import threading
import time
from collections import deque
from dataclasses import dataclass

from .math3d import IDENTITY, q_mul, q_norm, q_from_rotvec, q_rotate, q_conj

G = 9.80665


@dataclass
class ImuSample:
    gyro: tuple          # rad/s, body frame (x right, y up, z back)
    accel: tuple         # m/s^2, body frame (reads +g on the "up" axis at rest)
    dt: float            # seconds since previous sample (device clock)
    t_host: float        # time.perf_counter() when received
    temperature: float = float("nan")
    proximity: float = float("nan")


@dataclass
class FilterState:
    q: tuple = IDENTITY          # body -> world
    omega: tuple = (0.0, 0.0, 0.0)  # bias-corrected gyro, body frame, rad/s
    t_host: float = 0.0
    calibrated: bool = False
    at_rest: bool = False


def _shortest_arc(a, b):
    """Quaternion rotating unit vector a onto unit vector b."""
    ax, ay, az = a
    bx, by, bz = b
    d = ax * bx + ay * by + az * bz
    if d < -0.999999:
        # opposite: rotate 180 deg about any orthogonal axis
        ox, oy, oz = (1.0, 0.0, 0.0) if abs(ax) < 0.9 else (0.0, 1.0, 0.0)
        cx, cy, cz = ay * oz - az * oy, az * ox - ax * oz, ax * oy - ay * ox
        return q_norm((0.0, cx, cy, cz))
    cx, cy, cz = ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx
    return q_norm((1.0 + d, cx, cy, cz))


class OrientationFilter:
    def __init__(
        self,
        kp: float = 0.6,
        kp_startup: float = 8.0,
        accel_gate: float = 0.6,          # m/s^2 deviation from 1 g still trusted
        startup_seconds: float = 1.5,
        rest_gyro_dps: float = 2.0,
        rest_window_s: float = 0.8,
        max_bias_step_dps: float = 0.6,
        rest_drift_dps: float = 0.3,
        initial_bias=(0.0, 0.0, 0.0),
    ):
        self.kp = kp
        self.kp_startup = kp_startup
        self.accel_gate = accel_gate
        self.startup_seconds = startup_seconds
        self.rest_gyro = math.radians(rest_gyro_dps)
        self.rest_window_s = rest_window_s
        self.max_bias_step = math.radians(max_bias_step_dps)
        self.rest_drift = math.radians(rest_drift_dps)

        self.bias = list(initial_bias)
        self.bias_from_rest = False
        self._q = IDENTITY
        self._initialized = False
        self._elapsed = 0.0
        self._rest_buf = deque()
        self._rest_time = 0.0
        self._lp_gyro = None
        self._lock = threading.Lock()
        self.state = FilterState()
        self.samples = 0
        self.rate_hz = 0.0
        self._rate_t0 = None
        self._rate_n = 0

    # ------------------------------------------------------------------ input
    def update(self, s: ImuSample) -> None:
        gx, gy, gz = s.gyro
        ax, ay, az = s.accel
        an = math.sqrt(ax * ax + ay * ay + az * az)
        self.samples += 1
        self._track_rate(s.t_host)

        if not self._initialized:
            if an < 1e-3:
                return
            # Align measured "up" with world +y; yaw starts at 0 relative to body -z.
            up_body = (ax / an, ay / an, az / an)
            q0 = _shortest_arc(up_body, (0.0, 1.0, 0.0))
            self._q = q0
            self._initialized = True
            self._publish(s, (0.0, 0.0, 0.0))
            return

        dt = s.dt
        if not (0.0 <= dt <= 0.05):
            dt = 0.002
        self._elapsed += dt

        self._learn_bias(s, an, dt)

        wx, wy, wz = gx - self.bias[0], gy - self.bias[1], gz - self.bias[2]
        omega = (wx, wy, wz)

        # Gravity correction: rotate estimate so predicted "up" in body frame
        # matches the measured acceleration direction.
        ex = ey = ez = 0.0
        if an > 1e-3 and abs(an - G) < self.accel_gate:
            mx, my, mz = ax / an, ay / an, az / an
            vx, vy, vz = q_rotate(q_conj(self._q), (0.0, 1.0, 0.0))
            ex, ey, ez = my * vz - mz * vy, mz * vx - mx * vz, mx * vy - my * vx
        kp = self.kp_startup if self._elapsed < self.startup_seconds else self.kp
        cx, cy, cz = wx + kp * ex, wy + kp * ey, wz + kp * ez

        if dt > 0:
            self._q = q_norm(q_mul(self._q, q_from_rotvec(cx * dt, cy * dt, cz * dt)))
        self._publish(s, omega)

    def _publish(self, s: ImuSample, omega) -> None:
        self.state = FilterState(
            q=self._q,
            omega=omega,
            t_host=s.t_host,
            calibrated=self.bias_from_rest or self._elapsed >= self.startup_seconds,
            at_rest=self._rest_time > 0.25,
        )

    def _track_rate(self, t: float) -> None:
        if self._rate_t0 is None:
            self._rate_t0, self._rate_n = t, 0
            return
        self._rate_n += 1
        if t - self._rate_t0 >= 1.0:
            self.rate_hz = self._rate_n / (t - self._rate_t0)
            self._rate_t0, self._rate_n = t, 0

    # ----------------------------------------------------------- bias at rest
    def _learn_bias(self, s: ImuSample, an: float, dt: float) -> None:
        g = s.gyro
        if self._lp_gyro is None:
            self._lp_gyro = list(g)
        a = min(1.0, dt / 0.25)
        for i in range(3):
            self._lp_gyro[i] += a * (g[i] - self._lp_gyro[i])
        dev = math.sqrt(sum((g[i] - self._lp_gyro[i]) ** 2 for i in range(3)))
        mag = math.sqrt(sum((g[i] - self.bias[i]) ** 2 for i in range(3)))
        still = dev < self.rest_gyro and mag < 2 * self.rest_gyro and abs(an - G) < 0.5
        if not still:
            self._rest_buf.clear()
            self._rest_time = 0.0
            return
        self._rest_buf.append(g)
        self._rest_time += dt
        if self._rest_time < self.rest_window_s:
            return
        n = len(self._rest_buf)
        h = n // 2
        buf = list(self._rest_buf)
        older = [sum(v[i] for v in buf[:h]) / h for i in range(3)]
        newer = [sum(v[i] for v in buf[h:]) / (n - h) for i in range(3)]
        mean = [(older[i] * h + newer[i] * (n - h)) / n for i in range(3)]
        step = math.sqrt(sum((mean[i] - self.bias[i]) ** 2 for i in range(3)))
        # A head at rest reads a constant (the bias): the window's halves agree. A turn slowing down or
        # speeding up, such as the end of a sweep, passes the tests above but not this one (plan 1.12).
        drift = math.sqrt(sum((newer[i] - older[i]) ** 2 for i in range(3)))
        first = not self.bias_from_rest
        if drift < self.rest_drift and (first or step < self.max_bias_step):
            alpha = 1.0 if first else 0.3
            for i in range(3):
                self.bias[i] += alpha * (mean[i] - self.bias[i])
            self.bias_from_rest = True
        # keep a sliding window: drop the older half
        for _ in range(n // 2):
            self._rest_buf.popleft()
        self._rest_time = self.rest_window_s / 2

    # ----------------------------------------------------------------- output
    def predict(self, at: float | None = None, extra: float = 0.0) -> tuple:
        """Orientation extrapolated to host time `at` (+ extra seconds)."""
        st = self.state
        if at is None:
            at = time.perf_counter()
        dt = max(0.0, min(0.1, at - st.t_host)) + extra if st.t_host else 0.0
        if dt <= 0:
            return st.q
        wx, wy, wz = st.omega
        return q_norm(q_mul(st.q, q_from_rotvec(wx * dt, wy * dt, wz * dt)))

    def reset(self) -> None:
        self._initialized = False
        self._elapsed = 0.0

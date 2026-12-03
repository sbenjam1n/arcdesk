"""Small quaternion / matrix helpers.

Quaternions are (w, x, y, z) tuples and rotate vectors from the *body* frame to
the *world* frame: v_world = q * v_body * q^-1.

Frames used everywhere in ArcDesk (same as OpenGL camera space):
    x -> right, y -> up, z -> towards the viewer (you look down -z).
"""
from __future__ import annotations

import math

import numpy as np

Quat = tuple  # (w, x, y, z)

IDENTITY: Quat = (1.0, 0.0, 0.0, 0.0)


def q_mul(a: Quat, b: Quat) -> Quat:
    aw, ax, ay, az = a
    bw, bx, by, bz = b
    return (
        aw * bw - ax * bx - ay * by - az * bz,
        aw * bx + ax * bw + ay * bz - az * by,
        aw * by - ax * bz + ay * bw + az * bx,
        aw * bz + ax * by - ay * bx + az * bw,
    )


def q_conj(q: Quat) -> Quat:
    return (q[0], -q[1], -q[2], -q[3])


def q_norm(q: Quat) -> Quat:
    n = math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
    if n < 1e-12:
        return IDENTITY
    return (q[0] / n, q[1] / n, q[2] / n, q[3] / n)


def q_from_axis_angle(axis, angle: float) -> Quat:
    ax, ay, az = axis
    n = math.sqrt(ax * ax + ay * ay + az * az)
    if n < 1e-12:
        return IDENTITY
    s = math.sin(angle / 2) / n
    return (math.cos(angle / 2), ax * s, ay * s, az * s)


def q_from_rotvec(wx: float, wy: float, wz: float) -> Quat:
    """Quaternion for a rotation vector (axis * angle, radians)."""
    angle = math.sqrt(wx * wx + wy * wy + wz * wz)
    if angle < 1e-9:
        return q_norm((1.0, wx / 2, wy / 2, wz / 2))
    s = math.sin(angle / 2) / angle
    return (math.cos(angle / 2), wx * s, wy * s, wz * s)


def q_rotate(q: Quat, v) -> tuple:
    """Rotate vector v by quaternion q."""
    w, x, y, z = q
    vx, vy, vz = v
    # t = 2 * cross(q.xyz, v)
    tx = 2 * (y * vz - z * vy)
    ty = 2 * (z * vx - x * vz)
    tz = 2 * (x * vy - y * vx)
    return (
        vx + w * tx + (y * tz - z * ty),
        vy + w * ty + (z * tx - x * tz),
        vz + w * tz + (x * ty - y * tx),
    )


def q_slerp(a: Quat, b: Quat, t: float) -> Quat:
    dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
    if dot < 0:
        b = (-b[0], -b[1], -b[2], -b[3])
        dot = -dot
    if dot > 0.9995:
        return q_norm(tuple(a[i] + t * (b[i] - a[i]) for i in range(4)))
    th0 = math.acos(dot)
    th = th0 * t
    s0 = math.cos(th) - dot * math.sin(th) / math.sin(th0)
    s1 = math.sin(th) / math.sin(th0)
    return tuple(s0 * a[i] + s1 * b[i] for i in range(4))


def q_angle(a: Quat, b: Quat) -> float:
    """Angle (radians) of the rotation taking a to b."""
    dot = abs(a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3])
    return 2 * math.acos(min(1.0, dot))


def q_yaw_pitch_roll(q: Quat) -> tuple:
    """Decompose into yaw (about +y), pitch (about +x), roll (about +z), radians.

    Order: q = yaw * pitch * roll (intrinsic Y-X-Z), the usual head convention.
    """
    w, x, y, z = q
    # forward vector (-z) and up vector in world
    fx, fy, fz = q_rotate(q, (0.0, 0.0, -1.0))
    yaw = math.atan2(-fx, -fz)
    pitch = math.asin(max(-1.0, min(1.0, fy)))
    ux, uy, uz = q_rotate(q, (0.0, 1.0, 0.0))
    # remove yaw & pitch, measure remaining rotation about forward axis
    q_yp = q_mul(q_from_axis_angle((0, 1, 0), yaw), q_from_axis_angle((1, 0, 0), pitch))
    rx, ry, rz = q_rotate(q_conj(q_yp), (ux, uy, uz))
    roll = math.atan2(-rx, ry)
    return yaw, pitch, roll


def q_from_yaw_pitch_roll(yaw: float, pitch: float, roll: float = 0.0) -> Quat:
    return q_mul(
        q_mul(q_from_axis_angle((0, 1, 0), yaw), q_from_axis_angle((1, 0, 0), pitch)),
        q_from_axis_angle((0, 0, 1), roll),
    )


def q_yaw_only(q: Quat) -> Quat:
    yaw, _, _ = q_yaw_pitch_roll(q)
    return q_from_axis_angle((0, 1, 0), yaw)


def q_to_mat4(q: Quat) -> np.ndarray:
    w, x, y, z = q
    m = np.identity(4, dtype=np.float32)
    m[0, 0] = 1 - 2 * (y * y + z * z)
    m[0, 1] = 2 * (x * y - z * w)
    m[0, 2] = 2 * (x * z + y * w)
    m[1, 0] = 2 * (x * y + z * w)
    m[1, 1] = 1 - 2 * (x * x + z * z)
    m[1, 2] = 2 * (y * z - x * w)
    m[2, 0] = 2 * (x * z - y * w)
    m[2, 1] = 2 * (y * z + x * w)
    m[2, 2] = 1 - 2 * (x * x + y * y)
    return m


def translate(x: float, y: float, z: float) -> np.ndarray:
    m = np.identity(4, dtype=np.float32)
    m[0, 3], m[1, 3], m[2, 3] = x, y, z
    return m


def scale(x: float, y: float, z: float = 1.0) -> np.ndarray:
    return np.diag([x, y, z, 1.0]).astype(np.float32)


def perspective(fovy_rad: float, aspect: float, near: float, far: float) -> np.ndarray:
    f = 1.0 / math.tan(fovy_rad / 2)
    m = np.zeros((4, 4), dtype=np.float32)
    m[0, 0] = f / aspect
    m[1, 1] = f
    m[2, 2] = (far + near) / (near - far)
    m[2, 3] = 2 * far * near / (near - far)
    m[3, 2] = -1.0
    return m


def off_axis(left: float, right: float, bottom: float, top: float, near: float, far: float) -> np.ndarray:
    """glFrustum-style projection (used for stereo eye offsets)."""
    m = np.zeros((4, 4), dtype=np.float32)
    m[0, 0] = 2 * near / (right - left)
    m[1, 1] = 2 * near / (top - bottom)
    m[0, 2] = (right + left) / (right - left)
    m[1, 2] = (top + bottom) / (top - bottom)
    m[2, 2] = -(far + near) / (far - near)
    m[2, 3] = -2 * far * near / (far - near)
    m[3, 2] = -1.0
    return m


def fov_from_diagonal(diag_deg: float, aspect: float) -> tuple:
    """Return (horizontal, vertical) FOV in degrees from a diagonal FOV."""
    d = math.tan(math.radians(diag_deg) / 2)
    # tan(h/2) = d * a / sqrt(1 + a^2)
    th = d * aspect / math.sqrt(1 + aspect * aspect)
    tv = d / math.sqrt(1 + aspect * aspect)
    return math.degrees(2 * math.atan(th)), math.degrees(2 * math.atan(tv))

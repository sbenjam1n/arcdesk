"""Unit tests for the platform-independent core (run: python -m pytest tests)."""
import json
import math
from pathlib import Path
import time
import urllib.request

import numpy as np
import pytest

from arcdesk import config as C
from arcdesk.fusion import G, ImuSample, OrientationFilter
from arcdesk.math3d import (IDENTITY, fov_from_diagonal, q_angle, q_from_axis_angle, q_from_yaw_pitch_roll,
                            q_mul, q_rotate, q_to_mat4, q_yaw_pitch_roll)
from arcdesk.pose import PoseController

DEG = math.pi / 180

# Real frames captured from the RayNeo glasses (lying upside down on a desk),
# shared with the Android app's tests (testdata/README.md).
TESTDATA = Path(__file__).resolve().parent.parent / "testdata"
IMU_FRAME = bytes.fromhex((TESTDATA / "rayneo" / "imu_frame.hex").read_text().strip())
INFO_FRAME = bytes.fromhex((TESTDATA / "rayneo" / "info_frame.hex").read_text().strip())


# ----------------------------------------------------------------------- math
def test_quaternion_matches_matrix():
    q = q_from_yaw_pitch_roll(0.3, -0.2, 0.1)
    v = (0.2, -0.5, 0.9)
    a = np.array(q_rotate(q, v))
    b = (q_to_mat4(q) @ np.array([*v, 1.0]))[:3]
    assert np.allclose(a, b, atol=1e-6)


def test_yaw_pitch_roll_roundtrip():
    for ypr in [(0.4, 0.2, -0.1), (-1.2, -0.5, 0.3), (2.5, 0.0, 0.0)]:
        got = q_yaw_pitch_roll(q_from_yaw_pitch_roll(*ypr))
        assert np.allclose(got, ypr, atol=1e-6)


def test_positive_yaw_turns_left():
    # +angle about +y turns the forward vector (-z) towards -x (left)
    fwd = q_rotate(q_from_axis_angle((0, 1, 0), 0.5), (0, 0, -1))
    assert fwd[0] < 0


def test_fov_from_diagonal():
    h, v = fov_from_diagonal(46.0, 16 / 9)
    assert 40 < h < 41.5 and 23 < v < 24.5


# --------------------------------------------------------------------- fusion
def synth(filt, seconds, gyro_fn, accel_fn=None, rate=500.0, bias=(0, 0, 0), t0=0.0):
    """Feed the filter with exact samples. gyro_fn(t) -> body rad/s; accel from the current truth."""
    dt = 1.0 / rate
    n = int(seconds * rate)
    for i in range(n):
        t = t0 + i * dt
        g = gyro_fn(t)
        a = accel_fn(t) if accel_fn else (0.0, G, 0.0)
        filt.update(ImuSample(gyro=(g[0] + bias[0], g[1] + bias[1], g[2] + bias[2]), accel=a, dt=dt,
                              t_host=time.perf_counter()))
    return t0 + n * dt


def test_yaw_integration():
    f = OrientationFilter()
    t = synth(f, 1.0, lambda t: (0, 0, 0))                 # settle / calibrate at rest
    y0 = q_yaw_pitch_roll(f.state.q)[0]
    synth(f, 2.0, lambda t: (0, 30 * DEG, 0), t0=t)          # 30 deg/s left for 2 s
    y1 = q_yaw_pitch_roll(f.state.q)[0]
    assert abs(math.degrees(y1 - y0) - 60.0) < 0.5


def test_gravity_correction_converges_not_diverges():
    """Start level, then the accelerometer says we're pitched up 20 deg with no rotation:
    the estimate must move towards +20 deg (checks the sign of the correction)."""
    f = OrientationFilter(kp=2.0)
    synth(f, 0.5, lambda t: (0, 0, 0))
    p = 20 * DEG
    up_body = (0.0, G * math.cos(p), -G * math.sin(p))     # gravity reaction when pitched up
    synth(f, 6.0, lambda t: (0, 0, 0), accel_fn=lambda t: up_body)
    pitch = math.degrees(q_yaw_pitch_roll(f.state.q)[1])
    assert abs(pitch - 20.0) < 1.0, pitch


def test_initial_alignment_from_gravity():
    f = OrientationFilter()
    # glasses upside down (like the captured frame): gravity reaction on -y
    synth(f, 0.2, lambda t: (0, 0, 0), accel_fn=lambda t: (0.0, -G, 0.0))
    up_world = q_rotate(f.state.q, (0, -1, 0))  # body -y should point to world up
    assert up_world[1] > 0.99


def test_gyro_bias_learned_at_rest():
    bias = (0.4 * DEG, -0.3 * DEG, 0.25 * DEG)
    f = OrientationFilter()
    t = synth(f, 3.0, lambda t: (0, 0, 0), bias=bias)
    assert f.bias_from_rest
    assert np.allclose(f.bias, bias, atol=0.02 * DEG)
    y0 = q_yaw_pitch_roll(f.state.q)[0]
    synth(f, 20.0, lambda t: (0, 0, 0), bias=bias, t0=t)
    drift = abs(math.degrees(q_yaw_pitch_roll(f.state.q)[0] - y0))
    assert drift < 0.2, drift


def test_slow_turn_not_absorbed_as_bias():
    f = OrientationFilter()
    t = synth(f, 2.0, lambda t: (0, 0, 0))
    synth(f, 4.0, lambda t: (0, 3 * DEG, 0), t0=t)   # 3 deg/s: real motion, not bias
    assert abs(math.degrees(f.bias[1])) < 0.1


def _sweep_error(t0: float, seconds: float = 30.0, bias_dps=(0.0, 0.0, 0.0), hold_after: float | None = None,
                 rate: float = 500.0):
    """Joins the simulator's sweep at t0 and follows it: the largest yaw and pitch error (deg) against
    the true motion, and the filter. With `hold_after`, the head holds still from then on."""
    from arcdesk.devices.sim import angles, imu_from_motion
    def at(t):
        return angles("sweep", min(t, hold_after) if hold_after is not None else t)
    f = OrientationFilter()
    dt = 1.0 / rate
    b = [x * DEG for x in bias_dps]
    yaw0 = at(t0)[0]
    prev = at(t0)
    worst = 0.0
    for n in range(1, int(seconds * rate) + 1):
        t = t0 + n * dt
        cur = at(t)
        gyro, accel = imu_from_motion(prev, cur, dt)
        prev = cur
        f.update(ImuSample(gyro=tuple(g + bb for g, bb in zip(gyro, b)), accel=accel, dt=dt, t_host=n * dt))
        if n * dt < 1.5:                      # the startup's gravity alignment
            continue
        yaw, pitch, _ = q_yaw_pitch_roll(f.state.q)
        worst = max(worst, abs(math.degrees(yaw - (cur[0] - yaw0))), abs(math.degrees(pitch - cur[1])))
    return worst, f


@pytest.mark.parametrize("t0", [0.0, 2.0, 4.0, 4.4, 5.0, 6.0, 9.0, 13.5])
def test_sweep_joined_mid_turn_is_followed(t0):
    """Plan 1.12: the sweep slows at each end. A slowing turn is not a head at rest, and its rate
    must not be learned as gyro bias."""
    worst, f = _sweep_error(t0)
    assert worst < 2.0, (t0, worst, [math.degrees(x) for x in f.bias])


def test_bias_learned_when_the_head_stops_after_a_sweep():
    bias = (0.4, -0.3, 0.2)
    _, f = _sweep_error(4.4, seconds=12.0, bias_dps=bias, hold_after=4.4 + 8.0)
    assert f.bias_from_rest
    assert np.allclose(f.bias, [x * DEG for x in bias], atol=0.03 * DEG), [math.degrees(x) for x in f.bias]


def test_bias_learned_at_rest_through_gyro_noise():
    """The window-halves test (plan 1.12) must not stop a noisy gyro at rest from being learned."""
    import random
    rnd = random.Random(7)
    bias = (0.4 * DEG, -0.3 * DEG, 0.25 * DEG)
    f = OrientationFilter()
    sd = 0.5 * DEG                                  # per sample at 500 Hz: several times a MEMS gyro's
    for n in range(1, 1501):
        f.update(ImuSample(gyro=tuple(b + rnd.gauss(0.0, sd) for b in bias), accel=(0.0, G, 0.0), dt=0.002, t_host=n * 0.002))
    assert f.bias_from_rest
    assert np.allclose(f.bias, bias, atol=0.1 * DEG), [math.degrees(x) for x in f.bias]


def test_prediction_extrapolates():
    f = OrientationFilter()
    synth(f, 1.0, lambda t: (0, 0, 0))
    synth(f, 0.5, lambda t: (0, 100 * DEG, 0), t0=1.0)
    q_now = f.state.q
    q_pred = f.predict(at=f.state.t_host, extra=0.02)
    assert abs(math.degrees(q_angle(q_now, q_pred)) - 2.0) < 0.1


# ------------------------------------------------------------------- RayNeo
def test_rayneo_imu_frame():
    from arcdesk.devices.rayneo import RayNeo
    got = []
    dev = RayNeo(got.append, None)
    assert len(IMU_FRAME) == 64
    dev._handle(IMU_FRAME, 0.0)
    assert len(got) == 1
    s = got[0]
    assert np.allclose(s.accel, (-0.30758, -9.18859, -3.57011), atol=1e-3)
    assert abs(dev.temperature - 22.84) < 0.01
    assert dev.proximity == 468.0
    assert all(abs(v) < 0.01 for v in s.gyro)   # at rest, rad/s


def test_rayneo_tick_wraparound():
    from arcdesk.devices.rayneo import RayNeo
    got = []
    dev = RayNeo(got.append, None)
    f1 = bytearray(IMU_FRAME)
    f1[40:44] = (0xFFFFFFF0).to_bytes(4, "little")
    f2 = bytearray(IMU_FRAME)
    f2[40:44] = (0x00000004).to_bytes(4, "little")
    dev._handle(bytes(f1), 0.0)
    dev._handle(bytes(f2), 0.0)
    assert abs(got[1].dt - 20 / 10000) < 1e-9


def test_rayneo_info_and_buttons():
    from arcdesk.devices.rayneo import RayNeo
    events = []
    dev = RayNeo(lambda s: None, lambda n, d: events.append(n))
    dev._handle(INFO_FRAME, 0.0)
    assert dev.info.get("firmware") == "Feb 18 2025"
    sleep = bytearray(64)
    sleep[0], sleep[1], sleep[8] = 0x99, 0xC8, 0x41
    dev._handle(bytes(sleep), 0.0)
    assert events[-1] == "sleep"


def test_axis_remap():
    from arcdesk.devices.base import parse_axes, remap
    ax = parse_axes("-y,x,z")
    assert remap((1, 2, 3), ax) == (-2, 1, 3)
    with pytest.raises(ValueError):
        parse_axes("x,x,z")


# --------------------------------------------------------------------- config
def test_config_roundtrip(tmp_path):
    cfg = C.Config()
    C.apply_preset(cfg, "triple")
    p = C.save(cfg, tmp_path / "c.json")
    back = C.load(p)
    assert [s.yaw for s in back.screens] == [-38, 0, 38]
    assert back.to_dict() == cfg.to_dict()


def test_config_ignores_unknown_keys():
    cfg = C.Config.from_dict({"mode": "follow", "bogus": 1, "screens": [{"name": "A", "nope": 2}]})
    assert cfg.mode == "follow" and cfg.screens[0].name == "A"


# ----------------------------------------------------------------------- pose
class _FakeFilter:
    def __init__(self, q):
        from arcdesk.fusion import FilterState
        self.state = FilterState(q=q, t_host=time.perf_counter())

    def predict(self, at=None, extra=0.0):
        return self.state.q


def test_pose_recenter_and_modes():
    cfg = C.Config(jitter_deg=0)
    q = q_from_yaw_pitch_roll(0.7, 0.1, 0.0)
    pc = PoseController(cfg, _FakeFilter(q))
    pc.recenter()
    assert q_angle(pc.view(), IDENTITY) < 1e-6
    cfg.mode = "locked"
    assert pc.view() == IDENTITY
    cfg.mode = "anchored"
    pc.filt.state.q = q_mul(q, q_from_axis_angle((0, 1, 0), 0.3))
    assert abs(q_angle(pc.view(), IDENTITY) - 0.3) < 1e-6


def test_follow_mode_catches_up():
    cfg = C.Config(mode="follow", jitter_deg=0, follow_threshold=10, follow_speed=5)
    pc = PoseController(cfg, _FakeFilter(IDENTITY))
    pc.recenter()
    pc.filt.state.q = q_from_yaw_pitch_roll(40 * DEG, 0, 0)
    t = time.perf_counter()
    for i in range(300):
        v = pc.view(t + i / 60)
    assert math.degrees(q_angle(v, IDENTITY)) < 2.0


# ----------------------------------------------------------------------- mesh
def test_screen_mesh_curvature():
    from arcdesk.render.gl import screen_mesh
    flat = screen_mesh(1.0, 0.5625, 0.0, 1.6)
    assert np.isclose(flat[:, 0].max() - flat[:, 0].min(), 1.0)
    curved = screen_mesh(1.0, 0.5625, 1.0, 1.6)
    d = np.hypot(curved[:, 0], curved[:, 2] - 1.6)   # distance to the viewer after translate(-1.6)
    assert np.allclose(d, 1.6, atol=1e-5)


# -------------------------------------------------------------------- linux helpers
XRANDR = """Screen 0: minimum 8 x 8, current 3840 x 1080, maximum 32767 x 32767
eDP-1 connected primary 1920x1080+0+0 (normal left inverted right x axis y axis) 344mm x 194mm
   1920x1080     60.02*+
DP-1 connected 1920x1080+1920+0 (normal left inverted right x axis y axis) 0mm x 0mm
   1920x1080    120.00*+  60.00
HDMI-1 disconnected (normal left inverted right x axis y axis)
VIRTUAL1 disconnected (normal left inverted right x axis y axis)
"""


def test_parse_xrandr():
    from arcdesk.displays.linux import parse_xrandr
    info = parse_xrandr(XRANDR)
    assert info["screen"] == (3840, 1080)
    outs = {o["name"]: o for o in info["outputs"]}
    assert outs["eDP-1"]["primary"] and outs["eDP-1"]["geometry"] == (1920, 1080, 0, 0)
    assert outs["DP-1"]["geometry"] == (1920, 1080, 1920, 0)
    assert not outs["VIRTUAL1"]["connected"]


def test_edid_name():
    from arcdesk.displays.linux import edid_name
    e = bytearray(128)
    e[0:8] = b"\x00\xff\xff\xff\xff\xff\xff\x00"
    e[8], e[9] = 0x50, 0x6C            # "TCL"
    e[54:59] = b"\x00\x00\x00\xfc\x00"
    e[59:72] = b"SmartGlasses\n"
    assert edid_name(bytes(e)) == "TCL SmartGlasses"


# ------------------------------------------------------------------- control
class _FakeApp:
    def __init__(self):
        self.cfg = C.Config()
        self.posted = []

    def post(self, *a):
        self.posted.append(a)

    def status(self):
        return {"ok": True}


def test_control_server_security_and_actions():
    from arcdesk.control.server import ControlServer
    app = _FakeApp()
    srv = ControlServer(app, "127.0.0.1", 0)
    port = srv.httpd.server_address[1]
    srv.start()
    base = f"http://127.0.0.1:{port}"
    assert json.loads(urllib.request.urlopen(base + "/api/status").read()) == {"ok": True}
    # not hosting: no layout
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(base + "/api/host")
    assert e.value.code == 404
    # POST without the custom header is refused (blocks drive-by form posts)
    req = urllib.request.Request(base + "/api/action/recenter", data=b"{}", method="POST")
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(req)
    assert e.value.code == 403
    req = urllib.request.Request(base + "/api/action/recenter", data=b"{}", method="POST",
                                 headers={"X-ArcDesk": "1"})
    assert json.loads(urllib.request.urlopen(req).read())["ok"]
    assert ("recenter",) in app.posted
    # foreign Host header (DNS rebinding) is refused
    req = urllib.request.Request(base + "/api/status", headers={"Host": "evil.example:80"})
    with pytest.raises(urllib.error.HTTPError):
        urllib.request.urlopen(req)
    srv.stop()


def test_host_api_security():
    """GET /api/host while hosting (Android plan 11.2): local only, read-only, no panel."""
    from arcdesk.control.server import ControlServer
    from arcdesk.host import HostApi
    api = HostApi(C.apply_preset(C.Config(), "triple"))
    api.layout = {"platform": "x11", "displays": [{"name": "Left", "x": 1920, "vnc_port": None}]}
    srv = ControlServer(api, "127.0.0.1", 0)
    assert srv.httpd.server_address[0] == "127.0.0.1"         # this machine only (the default control_host)
    assert C.Config().control_host == "127.0.0.1"
    srv.start()
    base = f"http://127.0.0.1:{srv.httpd.server_address[1]}"
    try:
        with urllib.request.urlopen(base + "/api/host") as r:
            assert json.loads(r.read()) == api.layout
            assert r.headers.get("Access-Control-Allow-Origin") is None      # no page elsewhere may read it
            assert r.headers.get("Cache-Control") == "no-store"
        assert json.loads(urllib.request.urlopen(base + "/api/status").read()) == {"hosting": True, "displays": 1}
        # DNS rebinding: a foreign Host header is refused, for the layout too
        for path in ("/api/host", "/api/status", "/api/config"):
            req = urllib.request.Request(base + path, headers={"Host": "evil.example:80"})
            with pytest.raises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(req)
            assert e.value.code == 403
        # no panel, and no actions even with the header
        with pytest.raises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(base + "/")
        assert e.value.code == 404
        for path in ("/api/action/quit", "/api/config", "/api/preset/single"):
            req = urllib.request.Request(base + path, data=b"{}", method="POST", headers={"X-ArcDesk": "1"})
            with pytest.raises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(req)
            assert e.value.code == 405
            req = urllib.request.Request(base + path, data=b"{}", method="POST")
            with pytest.raises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(req)
            assert e.value.code == 403
    finally:
        srv.stop()


# ------------------------------------------------------------- axis calibration
def test_axes_from_poses_identity_and_rotated():
    from arcdesk.__main__ import axes_from_poses
    p = -45 * DEG
    level = (0.0, G, 0.0)
    down = (0.0, G * math.cos(p), -G * math.sin(p))
    spec, rep = axes_from_poses(level, down, (p, 0.0, 0.0))
    assert spec == "x,y,z" and rep["gyro_consistent"]
    # a device whose raw axes are (raw_x = -y_true, raw_y = x_true, raw_z = z_true)
    def raw(v):
        return (-v[1], v[0], v[2])
    spec, rep = axes_from_poses(raw(level), raw(down), raw((p, 0.0, 0.0)))
    from arcdesk.devices.base import parse_axes, remap
    ax = parse_axes(spec)
    assert np.allclose(remap(raw(down), ax), down, atol=1e-9)
    assert rep["gyro_consistent"]


def test_xreal_packet_roundtrip():
    import struct
    import zlib
    from arcdesk.devices.xreal import build_command, parse_imu
    cmd = build_command(0x19, b"\x01")
    assert cmd[0] == 0xAA and len(cmd) == 64
    assert struct.unpack_from("<I", cmd, 1)[0] == zlib.crc32(cmd[5:5 + 4]) & 0xFFFFFFFF
    pkt = bytearray(64)
    pkt[0:2] = b"\x01\x02"
    struct.pack_into("<Q", pkt, 4, 123456789)
    struct.pack_into("<hi", pkt, 12, 1, 1000)        # gyro: raw/1000 deg/s
    for i, v in enumerate((1500, -2500, 0)):
        pkt[18 + 3 * i:21 + 3 * i] = (v & 0xFFFFFF).to_bytes(3, "little")
    struct.pack_into("<hi", pkt, 27, 1, 8192)        # accel: raw/8192 g
    for i, v in enumerate((0, 8192, -4096)):
        pkt[33 + 3 * i:36 + 3 * i] = (v & 0xFFFFFF).to_bytes(3, "little")
    ts, g, a = parse_imu(bytes(pkt))
    assert ts == 123456789
    assert np.allclose(g, (1.5, -2.5, 0.0)) and np.allclose(a, (0.0, 1.0, -0.5))

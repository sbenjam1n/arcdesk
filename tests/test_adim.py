"""ADIM sample format, recording/replay, the IMU bridge and the golden fixtures."""
import json
import socket
import time
from pathlib import Path

import pytest

from arcdesk import adim
from arcdesk.bridge import ImuBridge
from arcdesk.devices.replay import Replay
from arcdesk.devices.sim import generate
from arcdesk.fusion import ImuSample

ROOT = Path(__file__).resolve().parent.parent
REC = ROOT / "testdata" / "recordings" / "sim_golden.adim"
GOLD = ROOT / "testdata" / "golden" / "sim_golden.filter.jsonl"


def _write(path, n=50):
    with adim.Writer(path, {"device": "test"}) as w:
        t = 0
        for s in generate("golden", seconds=n / 500, seed=3):
            t += round(s.dt * 1e9)
            w.imu(t, s.gyro, s.accel)
        w.write(adim.CLOCK, t, 123456789)
    return t


def test_binary_and_jsonl_read_back_identically(tmp_path):
    _write(tmp_path / "a.adim")
    _write(tmp_path / "a.jsonl")
    m1, f1 = adim.read(tmp_path / "a.adim")
    m2, f2 = adim.read(tmp_path / "a.jsonl")
    assert m1["device"] == m2["device"] == "test"
    assert m1["axes"].startswith("x right")
    assert f1 == f2
    assert [f.name for f in f1[-2:]] == ["imu", "clock"]


def test_incremental_decoder_byte_by_byte_and_unknown_kinds():
    data = adim.encode_header({"device": "x"})
    data += adim.imu_frame(2_000_000, (0.1, 0.2, 0.3), (0.0, 9.8, 0.0))
    data += bytes([99, 3]) + (5).to_bytes(8, "little") + b"abc"      # unknown kind: skipped
    data += adim.encode_frame(adim.PONG, 7, 11, 22)
    d = adim.Decoder()
    frames = []
    for b in data:
        frames += d.feed(bytes([b]))
    assert d.meta["device"] == "x"
    assert [f.kind for f in frames] == [adim.IMU, adim.PONG]
    assert frames[0].values[4] == pytest.approx(9.8, abs=1e-5)
    assert frames[1].values == (11, 22)


def test_bad_magic_rejected():
    with pytest.raises(ValueError):
        adim.Decoder().feed(b"NOPE" + bytes(20))


def test_imu_samples_use_device_time():
    frames = [adim.Frame(adim.IMU, 2_000_000, (0,) * 6), adim.Frame(adim.CLOCK, 2_000_000, (1,)),
              adim.Frame(adim.IMU, 5_000_000, (0,) * 6)]
    s = list(adim.imu_samples(frames))
    assert len(s) == 2 and s[1].dt == pytest.approx(0.003) and s[1].t_host == pytest.approx(0.005)


def test_replay_tracker_plays_every_sample(tmp_path):
    _write(tmp_path / "r.adim", n=100)
    got = []
    r = Replay(got.append, path=str(tmp_path / "r.adim"), loop=False, speed=0)
    r.start()
    for _ in range(100):
        if r.finished:
            break
        time.sleep(0.01)
    r.stop()
    assert r.finished and len(got) == 100
    assert got[0].dt == pytest.approx(0.002)


def test_record_command_with_simulator(tmp_path):
    from arcdesk.__main__ import main
    out = tmp_path / "rec.adim"
    assert main(["record", str(out), "--seconds", "0.3", "--tracker", "sim:still"]) == 0
    meta, frames = adim.read(out)
    assert meta["tracker"] == "sim:still" and meta["imu_axes"] == "x,y,z"
    imu = [f for f in frames if f.kind == adim.IMU]
    assert len(imu) > 50
    assert all(b.t_ns > a.t_ns for a, b in zip(imu, imu[1:]))


def test_bridge_streams_and_answers_pings():
    br = ImuBridge("127.0.0.1", 0, {"device": "test"})
    port = br.start()
    try:
        c = socket.create_connection(("127.0.0.1", port), timeout=2)
        for _ in range(100):
            if br.clients:
                break
            time.sleep(0.01)
        assert br.clients == 1
        for _ in range(5):
            br.on_sample(ImuSample(gyro=(0.0, 0.1, 0.0), accel=(0.0, 9.8, 0.0), dt=0.002, t_host=0.0))
        c.sendall(adim.encode_frame(adim.PING, 0, 42))
        d = adim.Decoder()
        frames = []
        deadline = time.time() + 2
        while time.time() < deadline and not any(f.kind == adim.PONG for f in frames):
            frames += d.feed(c.recv(4096))
        assert d.meta["device"] == "test"
        imu = [f for f in frames if f.kind == adim.IMU]
        assert [f.t_ns for f in imu] == [2_000_000, 4_000_000, 6_000_000, 8_000_000, 10_000_000]
        pong = [f for f in frames if f.kind == adim.PONG][0]
        assert pong.values[0] == 42
        c.close()
    finally:
        br.stop()


def test_golden_fixture_matches_python_filter():
    """The committed golden outputs must match today's filter (else re-run scripts/make_golden.py
    and port the change to android/core)."""
    import importlib.util
    spec = importlib.util.spec_from_file_location("make_golden", ROOT / "scripts" / "make_golden.py")
    mg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mg)
    _, frames = adim.read(REC)
    lines = GOLD.read_text().splitlines()
    expected = [json.loads(x) for x in lines[1:]]
    got = list(mg.filter_outputs(frames))
    assert len(got) == len(expected)
    for g, e in zip(got, expected):
        assert g["i"] == e["i"]
        # component-wise (q_angle's acos is too coarse near identity for this check)
        assert max(abs(a - b) for a, b in zip(g["q"], e["q"])) < 1e-12
        assert max(abs(a - b) for a, b in zip(g["pred"], e["pred"])) < 1e-12
    # and the filter learned the simulated gyro bias (0.4, -0.3, 0.2 deg/s)
    import math
    assert [round(math.degrees(b), 2) for b in expected[-1]["bias"]] == [0.4, -0.3, 0.2]


def test_replay_golden_matches_the_replay_loop():
    """testdata/golden/sim_golden.replay.json must match today's replay loop (render-replay's), which
    the Android ReplayDriver reproduces (android/core FixtureTest). Else re-run scripts/make_golden.py
    and port the change."""
    import importlib.util
    spec = importlib.util.spec_from_file_location("make_golden", ROOT / "scripts" / "make_golden.py")
    mg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mg)
    _, frames = adim.read(REC)
    expected = json.loads((ROOT / "testdata" / "golden" / "sim_golden.replay.json").read_text())
    got = mg.replay_outputs(frames)
    assert got.keys() == expected.keys() and got["configs"].keys() == expected["configs"].keys()
    for name, e in expected["configs"].items():
        g = got["configs"][name]
        assert g["mode"] == e["mode"] and len(g["steps"]) == len(e["steps"])
        for gs, es in zip(g["steps"], e["steps"]):
            assert gs["k"] == es["k"] and gs["following"] == es["following"]
            # 1e-9, not 1e-12: math libraries differ in the last bits between platforms (macOS made
            # the file; CI runs Linux, 2e-12 apart), and the pose builds on hundreds of steps
            assert max(abs(a - b) for a, b in zip(gs["q"], es["q"])) < 1e-9
    # the recording looks around (about 25 degrees either way) and follow mode moves the scene
    assert any(s["following"] for s in expected["configs"]["triple_follow.json"]["steps"])
    assert not any(s["following"] for s in expected["configs"]["default.json"]["steps"])


def test_crosslang_fixture_is_what_the_writer_produces(tmp_path):
    """testdata/recordings/crosslang.adim is also reproduced byte for byte by the Kotlin writer
    (android/core FixtureTest), so files written by either language read back identically in both."""
    import importlib.util
    spec = importlib.util.spec_from_file_location("make_golden", ROOT / "scripts" / "make_golden.py")
    mg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mg)
    mg.CROSS = tmp_path / "c.adim"
    mg.write_crosslang()
    assert (tmp_path / "c.adim").read_bytes() == (ROOT / "testdata" / "recordings" / "crosslang.adim").read_bytes()
    meta, frames = adim.read(ROOT / "testdata" / "recordings" / "crosslang.adim")
    assert meta["device"] == "crosslang" and [f.kind for f in frames] == [1, 1, 4, 2, 3]


def test_bridge_loopback_latency_mt13():
    """MT-13 on loopback: a ping's round trip through the bridge stays under 10 ms at p95,
    while samples stream at 500 Hz."""
    import threading
    br = ImuBridge("127.0.0.1", 0)
    port = br.start()
    stop = threading.Event()

    def stream():
        while not stop.is_set():
            br.on_sample(ImuSample(gyro=(0.0, 0.0, 0.0), accel=(0.0, 9.8, 0.0), dt=0.002, t_host=0.0))
            time.sleep(0.002)

    try:
        c = socket.create_connection(("127.0.0.1", port), timeout=2)
        c.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        threading.Thread(target=stream, daemon=True).start()
        d = adim.Decoder()
        rtts = []
        for i in range(60):
            t0 = time.monotonic_ns()
            c.sendall(adim.encode_frame(adim.PING, 0, t0))
            got = None
            while got is None:
                for f in d.feed(c.recv(65536)):
                    if f.kind == adim.PONG and f.values[0] == t0:
                        got = f
            rtts.append((time.monotonic_ns() - t0) / 1e6)
        rtts.sort()
        p95 = rtts[int(0.95 * len(rtts)) - 1]
        assert p95 < 10.0, rtts
        c.close()
    finally:
        stop.set()
        br.stop()

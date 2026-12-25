"""Snapshot test for replay rendering (execution plan 2.2).

`arcdesk render-replay` plays a recording through the filter, the pose controller and the renderer
on the recording's own clock. Two runs must give the same pixels, frame for frame. It needs an
OpenGL context: on a desktop that is the display; CI runs it under Xvfb with Mesa and sets
ARCDESK_REQUIRE_GL=1, so a missing context fails there instead of skipping.
"""
from __future__ import annotations

import json
import os
import struct
import subprocess
import sys
import zlib
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
RECORDING = ROOT / "testdata" / "recordings" / "sim_golden.adim"   # still, a look-around, still (11 s)
CONFIG = ROOT / "testdata" / "config" / "triple_follow.json"         # three screens, follow mode


def render(out: Path, *extra: str) -> dict:
    cmd = [sys.executable, "-m", "arcdesk", "--config", str(CONFIG), "render-replay", str(RECORDING),
           "--out", str(out), *extra]
    p = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=300)
    if p.returncode != 0:
        no_gl = any(s in p.stderr for s in ("GLFW", "OpenGL context", "display", "DISPLAY"))
        if no_gl and not os.environ.get("ARCDESK_REQUIRE_GL"):
            pytest.skip("no OpenGL context here (CI runs this under Xvfb)")
        raise AssertionError(f"render-replay failed ({p.returncode}):\n{p.stderr[-3000:]}")
    return json.loads((out / "manifest.json").read_text())


def read_png(path: Path):
    """Our own write_png's output: 8-bit RGBA, filter 0 on every row."""
    data = path.read_bytes()
    pos, idat, w, h = 8, b"", 0, 0
    while pos < len(data):
        n, tag = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if tag == b"IHDR":
            w, h = struct.unpack(">II", body[:8])
        elif tag == b"IDAT":
            idat += body
        pos += 12 + n
    raw = zlib.decompress(idat)
    rows = [raw[y * (4 * w + 1) + 1:(y + 1) * (4 * w + 1)] for y in range(h)]
    return w, h, rows


def test_a_replayed_session_renders_identically_across_two_runs(tmp_path):
    a = render(tmp_path / "a")
    b = render(tmp_path / "b", "--no-png")
    assert a["seconds"] == pytest.approx(11.0, abs=0.01)
    assert len(a["frames"]) == 22                                   # every 0.5 s
    for fa, fb in zip(a["frames"], b["frames"]):
        assert (fa["frame"], fa["sha256"], fa["yaw"], fa["pitch"]) == (fb["frame"], fb["sha256"], fb["yaw"], fb["pitch"]), \
            f"frame {fa['frame']} ({fa['t']} s) differs between runs"
    assert len(a["frames"]) == len(b["frames"])

    # the session itself: still, a look-around that follow mode catches up with, still again
    yaws = [f["yaw"] for f in a["frames"]]
    assert max(abs(y) for y in yaws[:4]) < 1.0
    assert max(yaws) > 10 and min(yaws) < -10
    assert any(f["following"] for f in a["frames"]) and not a["frames"][-1]["following"]

    # and the picture shows the screens: the first frame looks straight at the centre screen
    w, h, rows = read_png(tmp_path / "a" / a["frames"][0]["file"])
    assert (w, h) == (1280, 720)
    mid = rows[h // 2]
    lit = sum(1 for x in range(w) if mid[4 * x] + mid[4 * x + 1] + mid[4 * x + 2] > 60)
    assert lit > w // 2, f"only {lit} of {w} pixels lit across the middle of the first frame"

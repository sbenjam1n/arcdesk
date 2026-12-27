"""The HUD's rectangles are drawn exactly once.

The HUD quad is a flat array of 8 floats (4 vertices). Mesh used to count len(data), 8, so each
rectangle was drawn from 8 vertices: the last 4 read past the end of the vertex buffer (undefined;
drivers that return zeros drew one triangle of every rectangle twice, so translucent HUD parts blended
unevenly along the diagonal). The Android renderer port (execution plan 5.2) showed it. A single
0.8-alpha layer over black is 204; two layers are 245.

Runs offscreen in a subprocess, like test_replay_render; skips without OpenGL unless
ARCDESK_REQUIRE_GL is set (CI).
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]

SCRIPT = r"""
import json, time
from arcdesk.config import Config
from arcdesk.math3d import IDENTITY
from arcdesk.render.renderer import Renderer
r = Renderer(Config(), preview=True, preview_size=(1920, 1080), offscreen=True)
r.open()
try:
    r.set_screens([])
    r.flash_until = time.perf_counter() + 3600
    r.draw(IDENTITY, {"following": True}, capture=True)
    img = r.last_capture
    print(json.dumps({
        "bar_top": img[65, 110, :3].tolist(),       # top-left bracket, top row (the old code drew it twice here)
        "bar_bottom": img[68, 150, :3].tolist(),    # its bottom row
        "corner": img[66, 97, :3].tolist(),         # where the bracket's two bars overlap
        "follow": img[1062, 960, :3].tolist(),      # the follow indicator (0.8 alpha, cyan), rows 1061-1063
    }))
finally:
    r.close()
"""


def test_hud_rectangles_are_drawn_once():
    p = subprocess.run([sys.executable, "-c", SCRIPT], cwd=ROOT, capture_output=True, text=True, timeout=120)
    if p.returncode != 0:
        no_gl = any(s in p.stderr for s in ("GLFW", "OpenGL context", "display", "DISPLAY"))
        if no_gl and not os.environ.get("ARCDESK_REQUIRE_GL"):
            pytest.skip("no OpenGL context here (CI runs this under Xvfb)")
        raise AssertionError(p.stderr[-3000:])
    px = json.loads(p.stdout.strip().splitlines()[-1])
    assert px["bar_top"] == [204, 204, 204]
    assert px["bar_bottom"] == [204, 204, 204]
    assert px["corner"] == [245, 245, 245]          # two bars overlap there: exactly two layers
    assert px["follow"] == [51, 204, 255]           # (0.2, 0.8, 1.0) at alpha 0.8 over black once; twice: (61, 245, 255)

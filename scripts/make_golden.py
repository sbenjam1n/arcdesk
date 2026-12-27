#!/usr/bin/env python3
"""Regenerate the golden head-tracking fixtures shared by the desktop and Android tests.

  testdata/recordings/sim_golden.adim     deterministic simulated head motion (bias + noise)
  testdata/golden/sim_golden.filter.jsonl  what arcdesk.fusion makes of it, every 10th sample
  testdata/recordings/crosslang.adim       a few frames the Kotlin writer must reproduce byte for byte
  testdata/golden/sim_golden.replay.json   the recording played through filter and pose at 60 steps a
                                           second (render-replay's loop), anchored and follow: the
                                           view quaternion every 6th step

The Android core's golden test (android/core) must reproduce the .jsonl from the .adim.
tests/test_adim.py fails if the Python filter no longer matches the committed .jsonl:
re-run this script, and port the same change to the Kotlin filter.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from arcdesk import adim  # noqa: E402
from arcdesk.devices.sim import generate  # noqa: E402
from arcdesk.fusion import OrientationFilter  # noqa: E402

REC = ROOT / "testdata" / "recordings" / "sim_golden.adim"
REPLAY = ROOT / "testdata" / "golden" / "sim_golden.replay.json"
REPLAY_EVERY = 6
REPLAY_CONFIGS = ["default.json", "triple_follow.json"]
GOLD = ROOT / "testdata" / "golden" / "sim_golden.filter.jsonl"
PREDICT_S = 0.016
EVERY = 10


def filter_outputs(frames):
    """Run the recording through the filter; yield one record every EVERY samples (and the last)."""
    f = OrientationFilter()
    samples = list(adim.imu_samples(frames))
    for i, s in enumerate(samples):
        f.update(s)
        if i % EVERY == 0 or i == len(samples) - 1:
            st = f.state
            yield {"i": i, "t": round(s.t_host * 1e9),
                   "q": list(st.q), "pred": list(f.predict(at=s.t_host, extra=PREDICT_S)),
                   "bias": list(f.bias), "calibrated": st.calibrated, "at_rest": st.at_rest}


CROSS = ROOT / "testdata" / "recordings" / "crosslang.adim"


def crosslang_frames():
    """A tiny, fully specified stream that the Kotlin writer must reproduce byte for byte."""
    yield adim.IMU, 2_000_000, (0.01, -0.02, 0.03, 0.1, 9.8, -0.2)
    yield adim.IMU, 4_000_000, (0.5, 0.25, -0.125, 0.0, 9.80665, 0.0)
    yield adim.CLOCK, 4_000_000, (1_234_567_890_123,)
    yield adim.ORIENTATION, 6_000_000, (1.0, 0.0, 0.0, 0.0, 0.75)
    yield adim.POSITION, 6_000_000, (0.01, -0.02, 0.5, 0.5)


def write_crosslang() -> None:
    with adim.Writer(CROSS, {"device": "crosslang"}) as w:
        for kind, t, vals in crosslang_frames():
            w.write(kind, t, *vals)


def replay_outputs(frames) -> dict:
    from arcdesk import config as cfgmod
    from arcdesk.render.replay_render import replay_views
    samples = list(adim.imu_samples(frames))
    out = {"source": REC.name, "fps": 60.0, "every": REPLAY_EVERY, "configs": {}}
    for name in REPLAY_CONFIGS:
        cfg = cfgmod.load(str(ROOT / "testdata" / "config" / name))
        steps = [{"k": k, "q": list(q), "following": f}
                 for k, _t, q, f in replay_views(cfg, samples, 60.0) if k % REPLAY_EVERY == 0]
        out["configs"][name] = {"mode": cfg.mode, "steps": steps}
    return out


def main() -> None:
    write_crosslang()
    REC.parent.mkdir(parents=True, exist_ok=True)
    GOLD.parent.mkdir(parents=True, exist_ok=True)
    meta = {"device": "simulated (golden)", "generator": "arcdesk.devices.sim.generate",
            "params": {"motion": "golden", "seconds": 11, "rate": 500, "bias_dps": [0.4, -0.3, 0.2],
                       "noise_dps": 0.05, "accel_noise": 0.02, "seed": 1}}
    with adim.Writer(REC, meta) as w:
        t = 0
        for s in generate("golden", seconds=11, rate=500, seed=1):
            t += round(s.dt * 1e9)
            w.imu(t, s.gyro, s.accel)
    _, frames = adim.read(REC)          # read back: float32-rounded, exactly what other readers see
    with open(GOLD, "w") as g:
        g.write(json.dumps({"source": REC.name, "every": EVERY, "predict_s": PREDICT_S,
                            "filter": "arcdesk.fusion.OrientationFilter() defaults"}) + "\n")
        n = 0
        for rec in filter_outputs(frames):
            g.write(json.dumps(rec) + "\n")
            n += 1
    REPLAY.write_text(json.dumps(replay_outputs(frames)) + "\n")
    print(f"wrote {REC.relative_to(ROOT)} ({REC.stat().st_size} bytes), {GOLD.relative_to(ROOT)} ({n} records)"
          f" and {REPLAY.relative_to(ROOT)}")


if __name__ == "__main__":
    main()

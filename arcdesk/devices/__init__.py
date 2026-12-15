"""Head-tracking device discovery."""
from __future__ import annotations

import logging

log = logging.getLogger("arcdesk.device")


def detect() -> list:
    """Return a list of (kind, description) for attached supported glasses."""
    found = []
    try:
        from . import rayneo
        for d in rayneo.find():
            found.append(("rayneo", f"{d.get('manufacturer_string')} {d.get('product_string')} "
                                    f"{d['vendor_id']:04x}:{d['product_id']:04x}"))
    except Exception as e:  # hidapi missing etc.
        log.debug("rayneo probe failed: %s", e)
    try:
        from . import xreal
        for d in xreal.find():
            found.append(("xreal", f"XREAL {d.get('product_string')} {d['vendor_id']:04x}:{d['product_id']:04x}"))
    except Exception as e:
        log.debug("xreal probe failed: %s", e)
    return found


def create(kind: str, on_sample, on_event, cfg):
    """Instantiate a tracker. kind: auto | rayneo | xreal | sim[:sweep|still|mouse] | replay:<file>."""
    if kind == "auto":
        found = detect()
        kind = found[0][0] if found else "rayneo"  # rayneo reader waits for hot-plug
        log.info("tracker: %s", found[0][1] if found else "no glasses yet, waiting for RayNeo hot-plug")
    if kind.startswith("replay:"):
        from .replay import Replay
        return Replay(on_sample, on_event, path=kind.split(":", 1)[1])
    if kind.startswith("sim"):
        from .sim import Simulated
        motion = kind.split(":", 1)[1] if ":" in kind else "sweep"
        return Simulated(on_sample, on_event, motion=motion)
    if kind == "rayneo":
        from .rayneo import RayNeo
        return RayNeo(on_sample, on_event, axes=cfg.imu_axes or "x,y,z",
                      worn_threshold=cfg.worn_threshold)
    if kind == "xreal":
        from .xreal import XrealAir
        return XrealAir(on_sample, on_event, axes=cfg.imu_axes or "x,y,z")
    raise ValueError(f"unknown tracker {kind!r}")

"""Configuration (JSON, ~/.config/arcdesk/config.json) and live-editable state."""
from __future__ import annotations

import copy
import json
import logging
import os
from dataclasses import asdict, dataclass, field, fields
from pathlib import Path

log = logging.getLogger("arcdesk.config")


def config_dir() -> Path:
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.join(os.path.expanduser("~"), ".config")
    return Path(base) / "arcdesk"


CONFIG_PATH = config_dir() / "config.json"
CALIBRATION_PATH = config_dir() / "calibration.json"


@dataclass
class ScreenConfig:
    """One floating screen."""

    name: str = "Screen 1"
    # What to show:
    #   "virtual"            create a new virtual display (macOS: CGVirtualDisplay,
    #                        Linux: xrandr virtual monitor / Wayland portal)
    #   "display:<match>"    an existing display, by name substring or numeric id
    #   "test"               built-in test pattern
    source: str = "virtual"
    width_px: int = 1920          # virtual display resolution
    height_px: int = 1080
    hidpi: bool = False           # macOS: 2x backing store (sharper text, more GPU)
    refresh: int = 60             # capture / virtual display refresh rate
    # Where it floats, relative to the recentered forward direction:
    yaw: float = 0.0              # degrees, + = right
    pitch: float = 0.0            # degrees, + = up
    roll: float = 0.0             # degrees
    distance: float = 1.6         # metres from your eyes
    width: float = 1.0            # metres (height follows the aspect ratio)
    curvature: float = 0.0        # 0 = flat ... 1 = cylinder centred on you
    opacity: float = 1.0
    enabled: bool = True


@dataclass
class Config:
    tracker: str = "auto"                 # auto | rayneo | xreal | sim[:sweep|still|mouse]
    imu_axes: str = ""                    # optional axis remap, e.g. "-x,y,-z"
    worn_threshold: float = 0.0           # proximity value meaning "on the head" (0 = ignore)
    display_match: str = "SmartGlasses|RayNeo|TCL|XREAL|Air|nreal"  # how to find the glasses display
    fov_diagonal: float = 46.0            # degrees, RayNeo Air 2/3s ~ 46, XREAL Air ~ 46-52
    mode: str = "anchored"                # anchored | follow | locked
    follow_threshold: float = 18.0        # degrees before the scene starts following
    follow_speed: float = 2.5             # 1/s, how fast follow mode catches up
    recenter_pitch: bool = True           # recenter also levels pitch to where you look
    predict_ms: float = 16.0              # head-motion look-ahead
    jitter_deg: float = 0.03              # soft dead-zone for micro tremor (0 = off)
    sharpen: float = 0.2                  # text sharpening when the screen is minified
    present: str = "auto"                 # macOS: auto/layer (Core Animation, full refresh) | gl (buffer swaps)
    stereo: bool = False                  # side-by-side 3D (glasses switched to 3840x1080)
    ipd_mm: float = 63.0
    arrange: str = "auto"                 # virtual displays: auto | above | left | right | below
                                          # (auto: above on macOS, right on Linux/X11)
    unmirror: bool = True                 # turn off mirroring of the glasses while running
    control_host: str = "127.0.0.1"
    control_port: int = 7700
    hotkeys: dict = field(default_factory=lambda: {
        "recenter": "ctrl+alt+space",
        "mode": "ctrl+alt+m",
        "zoom_in": "ctrl+alt+=",
        "zoom_out": "ctrl+alt+-",
        "closer": "ctrl+alt+]",
        "farther": "ctrl+alt+[",
        "toggle": "ctrl+alt+h",
    })
    buttons: dict = field(default_factory=lambda: {
        # glasses button -> action (see `arcdesk probe` to discover your buttons)
        "button": "recenter",
        "wheel_double": "mode",
    })
    screens: list = field(default_factory=lambda: [ScreenConfig()])

    # ------------------------------------------------------------- helpers
    @classmethod
    def from_dict(cls, d: dict) -> "Config":
        known = {f.name for f in fields(cls)}
        kw = {k: v for k, v in d.items() if k in known and k != "screens"}
        cfg = cls(**kw)
        if "screens" in d:
            sk = {f.name for f in fields(ScreenConfig)}
            cfg.screens = [ScreenConfig(**{k: v for k, v in s.items() if k in sk}) for s in d["screens"]]
        unknown = set(d) - known
        if unknown:
            log.warning("ignoring unknown config keys: %s", ", ".join(sorted(unknown)))
        return cfg

    def to_dict(self) -> dict:
        return asdict(self)

    def copy(self) -> "Config":
        return copy.deepcopy(self)


def load(path: Path | None = None) -> Config:
    path = Path(path) if path else CONFIG_PATH
    if path.exists():
        try:
            return Config.from_dict(json.loads(path.read_text()))
        except Exception as e:
            log.error("could not read %s (%s); using defaults", path, e)
    return Config()


def save(cfg: Config, path: Path | None = None) -> Path:
    path = Path(path) if path else CONFIG_PATH
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(cfg.to_dict(), indent=2))
    tmp.replace(path)
    return path


def load_calibration() -> dict:
    try:
        return json.loads(CALIBRATION_PATH.read_text())
    except Exception:
        return {}


def save_calibration(data: dict) -> None:
    try:
        CALIBRATION_PATH.parent.mkdir(parents=True, exist_ok=True)
        CALIBRATION_PATH.write_text(json.dumps(data, indent=2))
    except Exception as e:
        log.debug("calibration not saved: %s", e)


PRESETS = {
    # name: list of screen dicts (merged over ScreenConfig defaults)
    "single": [dict(name="Main", width_px=1920, height_px=1080, width=1.0, distance=1.6)],
    "big": [dict(name="Cinema", width_px=1920, height_px=1080, width=2.6, distance=2.6, curvature=0.3)],
    "ultrawide": [dict(name="Ultrawide", width_px=3840, height_px=1080, width=2.4, distance=1.5, curvature=1.0)],
    "triple": [
        dict(name="Left", width_px=1920, height_px=1080, yaw=-38, width=1.0, distance=1.6),
        dict(name="Center", width_px=1920, height_px=1080, yaw=0, width=1.0, distance=1.6),
        dict(name="Right", width_px=1920, height_px=1080, yaw=38, width=1.0, distance=1.6),
    ],
    "stack": [
        dict(name="Top", width_px=1920, height_px=1080, pitch=17, width=1.0, distance=1.7),
        dict(name="Bottom", width_px=1920, height_px=1080, pitch=-15, width=1.0, distance=1.6),
    ],
    "mirror": [dict(name="Mirror", source="display:main", width=1.0, distance=1.6)],
    "test": [dict(name="Test", source="test", width=1.0, distance=1.6)],
}


def apply_preset(cfg: Config, name: str) -> Config:
    if name not in PRESETS:
        raise KeyError(f"unknown preset {name!r}; choose from {', '.join(PRESETS)}")
    cfg.screens = [ScreenConfig(**s) for s in PRESETS[name]]
    return cfg

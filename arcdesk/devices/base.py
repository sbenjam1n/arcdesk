"""Common interface for head-tracking devices."""
from __future__ import annotations

import logging
import threading
from typing import Callable, Optional

from ..fusion import ImuSample

log = logging.getLogger("arcdesk.device")

SampleCallback = Callable[[ImuSample], None]
EventCallback = Callable[[str, dict], None]


def parse_axes(spec: str):
    """Parse an axis remap like "x,y,z" or "-y,x,z" into [(index, sign), ...]."""
    out = []
    for part in spec.replace(" ", "").split(","):
        sign = -1.0 if part.startswith("-") else 1.0
        name = part.lstrip("+-")
        out.append(("xyz".index(name), sign))
    if len(out) != 3 or sorted(i for i, _ in out) != [0, 1, 2]:
        raise ValueError(f"bad axis spec {spec!r}")
    return out


def remap(v, axes):
    return tuple(v[i] * s for i, s in axes)


class TrackingDevice:
    """Base class: subclasses run a reader thread and call self._emit_sample."""

    name = "device"

    def __init__(self, on_sample: SampleCallback, on_event: Optional[EventCallback] = None,
                 axes: str = "x,y,z"):
        self.on_sample = on_sample
        self.on_event = on_event or (lambda name, data: None)
        self.axes = parse_axes(axes)
        self.connected = False
        self.info: dict = {}
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, name=f"{self.name}-reader", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2)

    def _run(self) -> None:  # pragma: no cover - abstract
        raise NotImplementedError

    def _emit_sample(self, s: ImuSample) -> None:
        s.gyro = remap(s.gyro, self.axes)
        s.accel = remap(s.accel, self.axes)
        self.on_sample(s)

    def _event(self, name: str, **data) -> None:
        log.info("device event: %s %s", name, data or "")
        try:
            self.on_event(name, data)
        except Exception:  # never let a callback kill the reader
            log.exception("event callback failed")

    # optional capabilities -------------------------------------------------
    def set_stereo(self, on: bool) -> bool:
        return False

    def set_refresh(self, hz: int) -> bool:
        return False

    def status(self) -> dict:
        return {"name": self.name, "connected": self.connected, **self.info}

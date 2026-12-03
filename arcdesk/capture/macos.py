"""macOS ScreenCaptureKit source (zero-copy IOSurface -> GL_TEXTURE_RECTANGLE)."""
from __future__ import annotations

import logging

from .. import native_mac
from ..render.gl import GL, make_texture
from .base import Source

log = logging.getLogger("arcdesk.capture")


class MacDisplay(Source):
    name = "macos-display"
    target = GL.GL_TEXTURE_RECTANGLE

    def __init__(self, display_id: int, width: int = 0, height: int = 0, fps: int = 60, cursor: bool = True,
                 label: str = ""):
        super().__init__()
        self.display_id = display_id
        self.label = label or f"display {display_id}"
        self._want = (width, height, fps, cursor)
        self.size = (width or 1920, height or 1080)
        self.cap = None
        self._retry_at = 0.0

    def gl_init(self) -> None:
        self.texture = make_texture(GL.GL_TEXTURE_RECTANGLE)
        self._start()

    def _start(self) -> None:
        w, h, fps, cursor = self._want
        try:
            self.cap = native_mac.Capture(self.display_id, w, h, fps, cursor)
            self.error = None
            log.info("capturing %s (%s)", self.label, self.display_id)
        except RuntimeError as e:
            self.error = str(e)
            log.error("%s", e)

    def update(self) -> bool:
        if self.cap is None:
            import time
            now = time.monotonic()
            if now > self._retry_at:
                self._retry_at = now + 3
                self._start()
            return False
        ok, new = self.cap.bind(self.texture)
        if ok == -2:  # stream failed / died (display removed, permission revoked...)
            self.cap.close()
            self.cap = None
            self.error = "capture failed (Screen Recording permission? display gone?) - retrying"
            log.warning("%s: %s", self.label, self.error)
            return False
        if ok == 1:
            self.size = self.cap.size
            if new:
                self.frames += 1
        return bool(new)

    def close(self) -> None:
        if self.cap:
            self.cap.close()
            self.cap = None

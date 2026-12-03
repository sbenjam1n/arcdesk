"""Frame sources: something that keeps a GL texture filled with pixels."""
from __future__ import annotations

from ..render.gl import GL


class Source:
    """Lifecycle: created off-GL, `gl_init()` + `update()` on the render thread."""

    name = "source"
    target = GL.GL_TEXTURE_2D
    swap_rb = False          # texture holds BGRA uploaded as RGBA

    def __init__(self):
        self.texture = 0
        self.size = (16, 9)
        self.frames = 0
        self.error: str | None = None
        self.cursor = None   # optional (texture, x, y, w, h) software cursor in source pixels

    @property
    def aspect(self) -> float:
        w, h = self.size
        return w / h if h else 16 / 9

    def gl_init(self) -> None:
        pass

    def update(self) -> bool:
        """Refresh the texture; return True if a new frame arrived."""
        return False

    def close(self) -> None:
        pass

    def status(self) -> dict:
        return {"source": self.name, "size": list(self.size), "frames": self.frames, "error": self.error}

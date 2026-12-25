"""Built-in test pattern (sharpness gratings, grid, colour bars, moving marker)."""
from __future__ import annotations

import math
import time

import numpy as np

from ..render.gl import GL, make_texture
from .base import Source

# 5x7 bitmap glyphs for a few labels (no font dependency)
_GLYPHS = {
    "A": "01110100011000111111100011000110001", "R": "11110100011000111110101001001010001",
    "C": "01110100011000010000100001000101110", "D": "11110100011000110001100011000111110",
    "E": "11111100001000011110100001000011111", "S": "01111100001000001110000010000111110",
    "K": "10001100101010011000101001001010001", "T": "11111001000010000100001000010000100",
    "0": "01110100011001110101110011000101110", "1": "00100011000010000100001000010001110",
    "2": "01110100010000100010001000100011111", "3": "11110000010000101110000010000111110",
    "4": "00010001100101010010111110001000010", "5": "11111100001111000001000011000101110",
    "6": "00110010001000011110100011000101110", "7": "11111000010001000100010000100001000",
    "8": "01110100011000101110100011000101110", "9": "01110100011000101111000010001001100",
    "X": "10001100010101000100010101000110001", "P": "11110100011000111110100001000010000",
    "I": "01110001000010000100001000010001110", "N": "10001110011010110011100011000110001",
    "M": "10001110111010110101100011000110001", "O": "01110100011000110001100011000101110",
    "U": "10001100011000110001100011000101110", "L": "10000100001000010000100001000011111",
    "H": "10001100011000111111100011000110001", "G": "01110100011000010111100011000101111",
    "W": "10001100011000110101101011010101010", "B": "11110100011000111110100011000111110",
    "F": "11111100001000011110100001000010000", "Y": "10001100010101000100001000010000100",
    "Q": "01110100011000110001101011001001101", "J": "00111000100001000010000101001001100",
    "V": "10001100011000110001100010101000100", "Z": "11111000010001000100010001000011111",
    " ": "00000000000000000000000000000000000", "-": "00000000000000011111000000000000000",
    ":": "00000001000010000000001000010000000", ".": "00000000000000000000000000110001100",
    "@": "01110100011011110101101111000001110", "/": "00001000100001000100010001000010000",
}


def draw_text(img: np.ndarray, x: int, y: int, text: str, scale: int, color) -> None:
    for ch in text.upper():
        g = _GLYPHS.get(ch, _GLYPHS[" "])
        for r in range(7):
            for c in range(5):
                if g[r * 5 + c] == "1":
                    img[y + r * scale:y + (r + 1) * scale, x + c * scale:x + (c + 1) * scale, :3] = color
        x += 6 * scale


def make_pattern(w: int, h: int, label: str = "ARCDESK") -> np.ndarray:
    img = np.zeros((h, w, 4), dtype=np.uint8)
    img[..., 3] = 255
    yy, xx = np.mgrid[0:h, 0:w]
    # dark blue gradient background
    img[..., 0] = 18
    img[..., 1] = (24 + 30 * yy / h).astype(np.uint8)
    img[..., 2] = (48 + 60 * xx / w).astype(np.uint8)
    # grid every 120 px
    grid = ((xx % 120) == 0) | ((yy % 120) == 0)
    img[grid, :3] = (70, 90, 120)
    # border
    img[:4, :, :3] = 255
    img[-4:, :, :3] = 255
    img[:, :4, :3] = 255
    img[:, -4:, :3] = 255
    # colour bars
    bars = [(255, 255, 255), (255, 255, 0), (0, 255, 255), (0, 255, 0), (255, 0, 255), (255, 0, 0), (0, 0, 255)]
    bw = w // 2 // len(bars)
    for i, col in enumerate(bars):
        img[h - 160:h - 40, w // 4 + i * bw:w // 4 + (i + 1) * bw, :3] = col
    # sharpness gratings: 1, 2, 3, 4 px line pairs
    gx, gy = 60, 200
    for k, period in enumerate((2, 4, 6, 8)):
        x0 = gx + k * 170
        patch = ((xx[gy:gy + 150, x0:x0 + 150] // (period // 2)) % 2 == 0)
        img[gy:gy + 150, x0:x0 + 150, :3] = np.where(patch[..., None], 255, 0)
        patch = ((yy[gy + 170:gy + 320, x0:x0 + 150] // (period // 2)) % 2 == 0)
        img[gy + 170:gy + 320, x0:x0 + 150, :3] = np.where(patch[..., None], 255, 0)
    # circles
    cx, cy = int(w * 0.75), int(h * 0.42)
    r = np.hypot(xx - cx, yy - cy)
    for rad in (60, 120, 180, 240):
        img[np.abs(r - rad) < 1.5, :3] = (255, 200, 80)
    img[(np.abs(xx - cx) < 1) & (r < 250), :3] = (255, 200, 80)
    img[(np.abs(yy - cy) < 1) & (r < 250), :3] = (255, 200, 80)
    draw_text(img, 60, 60, label, 10, (255, 255, 255))
    draw_text(img, 60, 560, f"{w}X{h}", 6, (180, 220, 255))
    draw_text(img, 60, 640, "THE QUICK BROWN FOX 0123456789", 3, (230, 230, 230))
    draw_text(img, 60, 680, "THE QUICK BROWN FOX 0123456789", 2, (230, 230, 230))
    draw_text(img, 60, 710, "THE QUICK BROWN FOX 0123456789", 1, (230, 230, 230))
    return img


class TestPattern(Source):
    name = "test"

    def __init__(self, width: int = 1920, height: int = 1080, label: str = "ARCDESK", clock=None):
        """clock: seconds for the moving marker; by default the time since creation. A replay
        passes the recording's own time, so the picture does not depend on how fast it runs."""
        super().__init__()
        self.size = (width, height)
        self.label = label
        self._img = make_pattern(width, height, label)
        self._t0 = time.perf_counter()
        self._clock = clock or (lambda: time.perf_counter() - self._t0)

    def gl_init(self) -> None:
        w, h = self.size
        self.texture = make_texture(GL.GL_TEXTURE_2D)
        GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1)
        GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, w, h, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, self._img)

    def update(self) -> bool:
        # moving marker along the top so you can see frames are live
        w, h = self.size
        t = self._clock()
        x = int((math.sin(t * 1.3) * 0.5 + 0.5) * (w - 200)) + 100
        strip = self._img[16:40].copy()
        strip[:, max(0, x - 40):x + 40, :3] = (255, 80, 80)
        GL.glBindTexture(GL.GL_TEXTURE_2D, self.texture)
        GL.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 16, w, 24, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, strip)
        self.frames += 1
        return True

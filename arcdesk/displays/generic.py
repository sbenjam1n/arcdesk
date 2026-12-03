"""Fallback display manager: test patterns only (unsupported platforms / --no-capture)."""
from __future__ import annotations

from ..capture.testpattern import TestPattern


class GenericDisplays:
    def __init__(self, cfg):
        self.cfg = cfg

    def setup(self, screens):
        return [(s, TestPattern(s.width_px, s.height_px, label=s.name)) for s in screens]

    def close(self):
        pass

"""GLFW window on the glasses + scene of floating screens."""
from __future__ import annotations

import logging
import math
import re
import struct
import sys
import time
import zlib

import glfw
import numpy as np

from ..config import Config, ScreenConfig
from ..math3d import (fov_from_diagonal, perspective, q_conj, q_from_yaw_pitch_roll,
                      q_to_mat4, translate)
from .gl import (FLAT_FS, FLAT_VS, GL, SCREEN_FS, SCREEN_VS, Mesh, Uniforms, compile_program,
                 screen_mesh)

log = logging.getLogger("arcdesk.render")


def write_png(path: str, rgba: np.ndarray) -> None:
    h, w = rgba.shape[:2]
    raw = b"".join(b"\x00" + rgba[y].tobytes() for y in range(h))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


class ScreenView:
    """A source placed in the world."""

    def __init__(self, cfg: ScreenConfig, source):
        self.cfg = cfg
        self.source = source
        self.mesh: Mesh | None = None
        self._key = None

    def mesh_key(self):
        c = self.cfg
        return (round(c.width, 4), round(self.source.aspect, 4), round(c.curvature, 3), round(c.distance, 3))

    def ensure_mesh(self) -> None:
        key = self.mesh_key()
        if key == self._key and self.mesh:
            return
        c = self.cfg
        data = screen_mesh(c.width, c.width / self.source.aspect, c.curvature, c.distance)
        if self.mesh is None:
            self.mesh = Mesh(data, 5, [(0, 3), (1, 2)])
        else:
            self.mesh.update(data)
        self._key = key

    def model(self) -> np.ndarray:
        c = self.cfg
        q = q_from_yaw_pitch_roll(math.radians(-c.yaw), math.radians(c.pitch), math.radians(c.roll))
        return q_to_mat4(q) @ translate(0.0, 0.0, -c.distance)


class Renderer:
    def __init__(self, cfg: Config, preview: bool = False, preview_size=(1280, 720), monitor_names=None,
                 offscreen: bool = False):
        """offscreen: no visible window and no display pacing; frames go to a framebuffer object of
        preview_size and come back through draw(capture=True) (replay rendering, tests)."""
        self.cfg = cfg
        self.offscreen = offscreen
        self.fbo = None
        self.last_capture = None
        self.monitor_names = list(monitor_names or [])
        self.preview = preview
        self.preview_size = preview_size
        self.window = None
        self.monitor_name = None
        self.screens: list[ScreenView] = []
        self.size = (0, 0)
        self.hidden = False
        self.flash_until = 0.0
        self.frame_times = []
        self.fps = 0.0
        self.layer_present = False
        self._last_frame = time.perf_counter()
        self.on_mouse = None
        self.on_key = None

    # ----------------------------------------------------------------- window
    def find_monitor(self):
        """The glasses: by exact output name (from EDID), by name pattern, or as the
        only secondary monitor with a glasses-like mode (1920x1080 / 3840x1080)."""
        pat = re.compile(self.cfg.display_match, re.I) if self.cfg.display_match else None
        mons = glfw.get_monitors() or []
        named = []
        for m in mons:
            name = glfw.get_monitor_name(m)
            name = name.decode() if isinstance(name, bytes) else str(name)
            named.append((m, name))
        for m, name in named:
            if name in self.monitor_names:
                return m, name
        for m, name in named:
            if pat and pat.search(name):
                return m, name
        import ctypes
        addr = lambda m: ctypes.cast(m, ctypes.c_void_p).value  # noqa: E731
        primary = addr(glfw.get_primary_monitor())
        cands = []
        for m, name in named:
            mode = glfw.get_video_mode(m)
            if addr(m) != primary and (mode.size.width, mode.size.height) in ((1920, 1080), (3840, 1080)):
                cands.append((m, name))
        if len(named) >= 2 and len(cands) == 1:
            log.info("assuming %s is the glasses (only secondary 1080p monitor)", cands[0][1])
            return cands[0]
        log.info("monitors: %s (no match for %r)", [n for _, n in named], self.cfg.display_match)
        return None, None

    def open(self) -> None:
        if not glfw.init():
            raise RuntimeError("GLFW init failed")
        glfw.window_hint(glfw.CONTEXT_VERSION_MAJOR, 4 if sys.platform == "darwin" else 3)
        glfw.window_hint(glfw.CONTEXT_VERSION_MINOR, 1 if sys.platform == "darwin" else 3)
        glfw.window_hint(glfw.OPENGL_PROFILE, glfw.OPENGL_CORE_PROFILE)
        glfw.window_hint(glfw.OPENGL_FORWARD_COMPAT, True)
        glfw.window_hint(glfw.DOUBLEBUFFER, True)
        if sys.platform == "darwin":
            glfw.window_hint(glfw.COCOA_RETINA_FRAMEBUFFER, False)
            glfw.window_hint(glfw.COCOA_GRAPHICS_SWITCHING, True)

        if self.offscreen:
            self._open_offscreen()
            return
        monitor, name = (None, None) if self.preview else self.find_monitor()
        if monitor is not None:
            mode = glfw.get_video_mode(monitor)
            x, y = glfw.get_monitor_pos(monitor)
            w, h = mode.size.width, mode.size.height
            glfw.window_hint(glfw.DECORATED, False)
            glfw.window_hint(glfw.FLOATING, True)
            glfw.window_hint(glfw.AUTO_ICONIFY, False)
            glfw.window_hint(glfw.FOCUSED, False)
            glfw.window_hint(glfw.FOCUS_ON_SHOW, False)
            glfw.window_hint(glfw.RESIZABLE, False)
            glfw.window_hint(glfw.REFRESH_RATE, mode.refresh_rate)
            fullscreen = sys.platform.startswith("linux")
            self.window = glfw.create_window(w, h, "ArcDesk", monitor if fullscreen else None, None)
            if not self.window:
                raise RuntimeError("could not create window")
            if not fullscreen:
                glfw.set_window_pos(self.window, x, y)
                glfw.set_window_size(self.window, w, h)
            self.monitor_name = name
            log.info("rendering on %s (%dx%d@%dHz at %d,%d)", name, w, h, mode.refresh_rate, x, y)
            if sys.platform == "darwin":
                from .. import native_mac
                native_mac.window_overlay(glfw.get_cocoa_window(self.window), ignore_mouse=True)
            else:
                glfw.set_input_mode(self.window, glfw.CURSOR, glfw.CURSOR_HIDDEN)
        else:
            self.preview = True
            w, h = self.preview_size
            self.window = glfw.create_window(w, h, "ArcDesk preview (glasses not found)", None, None)
            if not self.window:
                raise RuntimeError("could not create window")
            log.info("glasses display not found: opened a %dx%d preview window", w, h)

        glfw.make_context_current(self.window)
        self._setup_pacing(monitor)
        self._setup_present()
        glfw.set_cursor_pos_callback(self.window, self._mouse)
        glfw.set_key_callback(self.window, self._key)
        self._gl_init()

    def _open_offscreen(self) -> None:
        self.preview = True
        w, h = self.preview_size
        glfw.window_hint(glfw.VISIBLE, False)
        self.window = glfw.create_window(w, h, "ArcDesk (offscreen)", None, None)
        if not self.window:
            raise RuntimeError("could not create an OpenGL context")
        glfw.make_context_current(self.window)
        self.paced = False
        self.layer_present = False
        self._gl_init()
        # render into our own framebuffer: a hidden window's may have no pixels behind it
        self.fbo = GL.glGenFramebuffers(1)
        self._fbo_color = GL.glGenRenderbuffers(1)
        GL.glBindRenderbuffer(GL.GL_RENDERBUFFER, self._fbo_color)
        GL.glRenderbufferStorage(GL.GL_RENDERBUFFER, GL.GL_RGBA8, w, h)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, self.fbo)
        GL.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_RENDERBUFFER, self._fbo_color)
        if GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER) != GL.GL_FRAMEBUFFER_COMPLETE:
            raise RuntimeError("offscreen framebuffer incomplete")
        log.info("rendering offscreen at %dx%d", w, h)

    def _setup_present(self) -> None:
        """macOS: present through a Core Animation layer instead of swapping GL buffers.
        GL swaps are paced by the *main* display, so with a 60 Hz laptop panel as main the
        120 Hz glasses would only get ~60 uneven frames per second."""
        self.layer_present = False
        if sys.platform != "darwin" or self.preview or self.cfg.present == "gl":
            return
        from .. import native_mac
        fbw, fbh = glfw.get_framebuffer_size(self.window)
        if native_mac.present_init(glfw.get_cocoa_window(self.window), fbw, fbh):
            self.layer_present = True
            log.info("presenting through a Core Animation layer")
        else:
            log.warning("layer presentation unavailable; using GL buffer swaps")

    def _setup_pacing(self, monitor) -> None:
        """macOS: pace with a CVDisplayLink on the glasses (OpenGL vsync there is
        unreliable, ~60-85 fps on a 120 Hz panel). Elsewhere: plain vsync."""
        self.paced = False
        if sys.platform == "darwin":
            from .. import native_mac
            mon = monitor or glfw.get_primary_monitor()
            try:
                did = glfw.get_cocoa_monitor(mon)
                if did and native_mac.vsync_start(did):
                    glfw.swap_interval(0)
                    self.paced = True
                    self._render_ms = 2.0
                    log.info("frame pacing: display link on display %s (%.1f Hz)", did,
                             1.0 / max(1e-3, native_mac.vsync_period()))
                    return
            except Exception as e:
                log.debug("display link unavailable: %s", e)
        glfw.swap_interval(1)

    def wait_frame(self):
        """Block until just before the next vsync; returns its time (or None)."""
        if not self.paced:
            return None
        from .. import native_mac
        lead = min(0.008, max(0.002, (self._render_ms + 1.5) / 1000.0))
        t = native_mac.vsync_wait(lead)
        self._frame_start = time.perf_counter()
        return t or None

    def check_monitor(self) -> bool:
        """Follow mode changes of the glasses (e.g. 2D 1920x1080 <-> 3D 3840x1080)."""
        if self.preview or not self.window:
            return False
        monitor, _ = self.find_monitor()
        if monitor is None:
            return False
        mode = glfw.get_video_mode(monitor)
        x, y = glfw.get_monitor_pos(monitor)
        wx, wy = glfw.get_window_pos(self.window)
        ww, wh = glfw.get_window_size(self.window)
        if (mode.size.width, mode.size.height, x, y) != (ww, wh, wx, wy):
            log.info("glasses display changed to %dx%d at %d,%d; moving the view there",
                     mode.size.width, mode.size.height, x, y)
            self.reposition()
            return True
        return False

    def reposition(self) -> None:
        """Follow the glasses display after the desktop arrangement changed."""
        if self.preview or not self.window:
            return
        monitor, name = self.find_monitor()
        if monitor is None:
            return
        mode = glfw.get_video_mode(monitor)
        x, y = glfw.get_monitor_pos(monitor)
        glfw.set_window_pos(self.window, x, y)
        glfw.set_window_size(self.window, mode.size.width, mode.size.height)
        if getattr(self, "paced", False):
            self._setup_pacing(monitor)
        log.info("window moved to %s at %d,%d", name, x, y)

    def _mouse(self, win, x, y):
        if self.on_mouse:
            w, h = glfw.get_window_size(win)
            self.on_mouse(x / max(1, w), y / max(1, h))

    def _key(self, win, key, scancode, action, mods):
        if action == glfw.PRESS and self.on_key:
            self.on_key(key, mods)

    def _gl_init(self) -> None:
        self.prog = compile_program(SCREEN_VS, SCREEN_FS)
        self.u = Uniforms(self.prog)
        self.flat = compile_program(FLAT_VS, FLAT_FS)
        self.uf = Uniforms(self.flat)
        quad = np.array([0, 0, 1, 0, 0, 1, 1, 1], dtype=np.float32)
        self.quad = Mesh(quad, 2, [(0, 2)])
        GL.glUseProgram(self.prog)
        GL.glUniform1i(self.u["u_texr"], 0)
        GL.glUniform1i(self.u["u_tex2"], 1)
        GL.glUniform1i(self.u["u_cursor"], 2)
        GL.glDisable(GL.GL_DEPTH_TEST)
        GL.glEnable(GL.GL_BLEND)
        GL.glBlendFunc(GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA)
        log.info("OpenGL %s on %s", GL.glGetString(GL.GL_VERSION).decode(),
                 GL.glGetString(GL.GL_RENDERER).decode())

    # ----------------------------------------------------------------- scene
    def set_screens(self, pairs) -> None:
        """pairs: list of (ScreenConfig, Source). Sources get gl_init() here."""
        for sv in self.screens:
            if sv.mesh:
                sv.mesh.delete()
        self.screens = []
        for cfg, src in pairs:
            if not src.texture:
                GL.glActiveTexture(GL.GL_TEXTURE0 if src.target == GL.GL_TEXTURE_RECTANGLE else GL.GL_TEXTURE1)
                src.gl_init()
            self.screens.append(ScreenView(cfg, src))

    def poll(self) -> None:
        glfw.poll_events()

    def should_close(self) -> bool:
        return bool(glfw.window_should_close(self.window))

    def flash(self) -> None:
        self.flash_until = time.perf_counter() + 0.35

    # ----------------------------------------------------------------- frame
    def draw(self, q_view, hud: dict | None = None, capture_path: str | None = None, capture: bool = False) -> None:
        """q_view: head orientation relative to the scene reference (body -> scene). With
        capture_path the frame is written there as a PNG; with either, it is kept in last_capture
        (RGBA, top row first)."""
        if self.offscreen:
            fbw, fbh = self.preview_size
            GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, self.fbo)
        else:
            fbw, fbh = glfw.get_framebuffer_size(self.window)
        self.size = (fbw, fbh)
        if self.layer_present:
            from .. import native_mac
            if not native_mac.present_begin(fbw, fbh):
                log.warning("layer presentation failed; falling back to GL buffer swaps")
                self.layer_present = False
                GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        GL.glViewport(0, 0, fbw, fbh)
        GL.glClearColor(0.0, 0.0, 0.0, 1.0)
        GL.glClear(GL.GL_COLOR_BUFFER_BIT)

        # pull new frames from all sources (cheap when nothing changed)
        for sv in self.screens:
            src = sv.source
            GL.glActiveTexture(GL.GL_TEXTURE0 if src.target == GL.GL_TEXTURE_RECTANGLE else GL.GL_TEXTURE1)
            try:
                src.update()
            except Exception as e:  # a broken source must not kill the renderer
                src.error = str(e)
                log.exception("source update failed")

        if not self.hidden:
            view = q_to_mat4(q_conj(q_view))
            if self.cfg.stereo and fbw >= 2.5 * fbh:   # glasses in 3840x1080 side-by-side mode
                half = fbw // 2
                ipd = self.cfg.ipd_mm / 1000.0
                for i, eye in enumerate((-1, 1)):
                    GL.glViewport(i * half, 0, half, fbh)
                    self._draw_scene(translate(-eye * ipd / 2, 0, 0) @ view, half / fbh)
                GL.glViewport(0, 0, fbw, fbh)
            else:
                self._draw_scene(view, fbw / fbh)
        self._draw_hud(hud or {})

        if capture_path or capture:
            GL.glPixelStorei(GL.GL_PACK_ALIGNMENT, 1)
            data = GL.glReadPixels(0, 0, fbw, fbh, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE)
            img = np.frombuffer(data, dtype=np.uint8).reshape(fbh, fbw, 4)[::-1]
            self.last_capture = img
            if capture_path:
                write_png(capture_path, img)

        if self.offscreen:
            GL.glFinish()
        elif self.layer_present:
            from .. import native_mac
            native_mac.present_end()
        else:
            glfw.swap_buffers(self.window)
        now = time.perf_counter()
        if self.paced and getattr(self, "_frame_start", None):
            dt_ms = (now - self._frame_start) * 1000.0
            self._render_ms += 0.05 * (dt_ms - self._render_ms)
        self.frame_times.append(now - self._last_frame)
        self._last_frame = now
        if len(self.frame_times) >= 60:
            self.fps = len(self.frame_times) / sum(self.frame_times)
            self.frame_times.clear()

    def _draw_scene(self, view: np.ndarray, aspect: float) -> None:
        _, vfov = fov_from_diagonal(self.cfg.fov_diagonal, aspect)
        proj = perspective(math.radians(vfov), aspect, 0.05, 200.0)
        pv = proj @ view
        GL.glUseProgram(self.prog)
        GL.glUniform1f(self.u["u_sharpen"], self.cfg.sharpen)
        order = sorted((sv for sv in self.screens if sv.cfg.enabled), key=lambda s: -s.cfg.distance)
        for sv in order:
            src = sv.source
            if not src.texture:
                continue
            sv.ensure_mesh()
            mvp = (pv @ sv.model()).astype(np.float32)
            GL.glUniformMatrix4fv(self.u["u_mvp"], 1, GL.GL_TRUE, mvp)
            rect = src.target == GL.GL_TEXTURE_RECTANGLE
            GL.glActiveTexture(GL.GL_TEXTURE0 if rect else GL.GL_TEXTURE1)
            GL.glBindTexture(src.target, src.texture)
            GL.glUniform1i(self.u["u_rect"], 1 if rect else 0)
            GL.glUniform2f(self.u["u_size"], float(src.size[0]), float(src.size[1]))
            GL.glUniform1f(self.u["u_opacity"], sv.cfg.opacity)
            GL.glUniform1f(self.u["u_bright"], 1.0)
            GL.glUniform1i(self.u["u_swap_rb"], 1 if src.swap_rb else 0)
            cur = src.cursor
            if cur:
                ctex, cx, cy, cw, ch = cur
                GL.glActiveTexture(GL.GL_TEXTURE2)
                GL.glBindTexture(GL.GL_TEXTURE_2D, ctex)
                GL.glUniform1i(self.u["u_has_cursor"], 1)
                GL.glUniform4f(self.u["u_cursor_rect"], cx, cy, cw, ch)
            else:
                GL.glUniform1i(self.u["u_has_cursor"], 0)
            sv.mesh.draw()

    def _rect(self, x, y, w, h, color) -> None:
        GL.glUniform4f(self.uf["u_rect"], x, y, w, h)
        GL.glUniform4f(self.uf["u_color"], *color)
        self.quad.draw()

    def _draw_hud(self, hud: dict) -> None:
        GL.glUseProgram(self.flat)
        fbw, fbh = self.size
        px, py = 2.0 / fbw, 2.0 / fbh
        # calibration progress bar (keep still)
        prog = hud.get("calibrating")
        if prog is not None and prog < 1.0:
            w = 0.5
            self._rect(-w / 2, -0.82, w, 10 * py, (0.15, 0.15, 0.15, 1))
            self._rect(-w / 2, -0.82, w * prog, 10 * py, (1.0, 0.6, 0.1, 1))
        # tracker missing: small red dot, top-left
        if hud.get("tracker_lost"):
            self._rect(-0.97, 0.93, 14 * px, 14 * py, (0.9, 0.1, 0.1, 1))
        # recenter flash: corner brackets
        if time.perf_counter() < self.flash_until:
            a = 0.8
            L, T = 60 * px, 4 * py
            Lh, Tw = 60 * py, 4 * px
            for sx in (-1, 1):
                for sy in (-1, 1):
                    x0 = sx * 0.9 - (L if sx > 0 else 0)
                    y0 = sy * 0.88 - (T if sy > 0 else 0)
                    self._rect(x0, y0, L, T, (a, a, a, a))
                    xv = sx * 0.9 - (Tw if sx > 0 else 0)
                    yv = sy * 0.88 - (Lh if sy > 0 else 0)
                    self._rect(xv, yv, Tw, Lh, (a, a, a, a))
        # follow-mode indicator: thin cyan line at bottom when the scene is moving
        if hud.get("following"):
            self._rect(-0.05, -0.97, 0.1, 3 * py, (0.2, 0.8, 1.0, 0.8))

    def close(self) -> None:
        if getattr(self, "paced", False):
            from .. import native_mac
            native_mac.vsync_stop()
        if getattr(self, "layer_present", False):
            from .. import native_mac
            native_mac.present_close()
            self.layer_present = False
        for sv in self.screens:
            try:
                sv.source.close()
            except Exception:
                pass
        if self.window:
            glfw.destroy_window(self.window)
            self.window = None
        glfw.terminate()

"""X11 screen capture: MIT-SHM (XShmGetImage) of a root-window region, plus the
mouse cursor via XFixes (X never includes the cursor in captured pixels).

Runs in its own thread with its own X connection; the GL thread uploads the
newest frame (BGRA) with glTexSubImage2D.
"""
from __future__ import annotations

import ctypes as C
import ctypes.util
import logging
import os
import threading
import time

import numpy as np

from ..render.gl import GL, make_texture
from .base import Source

log = logging.getLogger("arcdesk.x11")


class XImage(C.Structure):
    _fields_ = [("width", C.c_int), ("height", C.c_int), ("xoffset", C.c_int), ("format", C.c_int),
                ("data", C.c_void_p), ("byte_order", C.c_int), ("bitmap_unit", C.c_int),
                ("bitmap_bit_order", C.c_int), ("bitmap_pad", C.c_int), ("depth", C.c_int),
                ("bytes_per_line", C.c_int), ("bits_per_pixel", C.c_int), ("red_mask", C.c_ulong),
                ("green_mask", C.c_ulong), ("blue_mask", C.c_ulong), ("obdata", C.c_void_p)]


class XShmSegmentInfo(C.Structure):
    _fields_ = [("shmseg", C.c_ulong), ("shmid", C.c_int), ("shmaddr", C.c_void_p), ("readOnly", C.c_int)]


class XFixesCursorImage(C.Structure):
    _fields_ = [("x", C.c_short), ("y", C.c_short), ("width", C.c_ushort), ("height", C.c_ushort),
                ("xhot", C.c_ushort), ("yhot", C.c_ushort), ("cursor_serial", C.c_ulong),
                ("pixels", C.POINTER(C.c_ulong)), ("atom", C.c_ulong), ("name", C.c_char_p)]


ZPixmap = 2
ALL_PLANES = 0xFFFFFFFFFFFFFFFF if C.sizeof(C.c_ulong) == 8 else 0xFFFFFFFF


def _libs():
    x11 = C.CDLL(ctypes.util.find_library("X11") or "libX11.so.6")
    xext = C.CDLL(ctypes.util.find_library("Xext") or "libXext.so.6")
    try:
        xfixes = C.CDLL(ctypes.util.find_library("Xfixes") or "libXfixes.so.3")
    except OSError:
        xfixes = None
    libc = C.CDLL(ctypes.util.find_library("c") or "libc.so.6", use_errno=True)

    x11.XOpenDisplay.restype = C.c_void_p
    x11.XOpenDisplay.argtypes = [C.c_char_p]
    x11.XCloseDisplay.argtypes = [C.c_void_p]
    x11.XDefaultRootWindow.restype = C.c_ulong
    x11.XDefaultRootWindow.argtypes = [C.c_void_p]
    x11.XDefaultScreen.argtypes = [C.c_void_p]
    x11.XDefaultVisual.restype = C.c_void_p
    x11.XDefaultVisual.argtypes = [C.c_void_p, C.c_int]
    x11.XDefaultDepth.argtypes = [C.c_void_p, C.c_int]
    x11.XGetImage.restype = C.POINTER(XImage)
    x11.XGetImage.argtypes = [C.c_void_p, C.c_ulong, C.c_int, C.c_int, C.c_uint, C.c_uint, C.c_ulong, C.c_int]
    x11.XDestroyImage = None  # macro; we free via XFree on data + struct
    x11.XFree.argtypes = [C.c_void_p]
    x11.XSync.argtypes = [C.c_void_p, C.c_int]

    xext.XShmQueryExtension.argtypes = [C.c_void_p]
    xext.XShmCreateImage.restype = C.POINTER(XImage)
    xext.XShmCreateImage.argtypes = [C.c_void_p, C.c_void_p, C.c_uint, C.c_int, C.c_void_p,
                                     C.POINTER(XShmSegmentInfo), C.c_uint, C.c_uint]
    xext.XShmAttach.argtypes = [C.c_void_p, C.POINTER(XShmSegmentInfo)]
    xext.XShmDetach.argtypes = [C.c_void_p, C.POINTER(XShmSegmentInfo)]
    xext.XShmGetImage.argtypes = [C.c_void_p, C.c_ulong, C.POINTER(XImage), C.c_int, C.c_int, C.c_ulong]

    libc.shmget.argtypes = [C.c_int, C.c_size_t, C.c_int]
    libc.shmat.restype = C.c_void_p
    libc.shmat.argtypes = [C.c_int, C.c_void_p, C.c_int]
    libc.shmdt.argtypes = [C.c_void_p]
    libc.shmctl.argtypes = [C.c_int, C.c_int, C.c_void_p]

    if xfixes:
        xfixes.XFixesGetCursorImage.restype = C.POINTER(XFixesCursorImage)
        xfixes.XFixesGetCursorImage.argtypes = [C.c_void_p]
    return x11, xext, xfixes, libc


class X11Region(Source):
    """Capture region (x, y, w, h) of the X screen at `fps`."""

    name = "x11"

    def __init__(self, x: int, y: int, w: int, h: int, fps: int = 60, cursor: bool = True, label: str = ""):
        super().__init__()
        self.rect = (x, y, w, h)
        self.size = (w, h)
        self.fps = fps
        self.want_cursor = cursor
        self.label = label or f"x11 {w}x{h}+{x}+{y}"
        self._lock = threading.Lock()
        self._frame = None          # numpy (h, w, 4) BGRA, newest
        self._seq = 0
        self._uploaded = 0
        self._cursor_img = None     # (serial, rgba array)
        self._cursor_pos = None     # (x, y, w, h) in region pixels
        self._cursor_serial_uploaded = None
        self._cursor_tex = 0
        self._stop = threading.Event()
        self._thread = threading.Thread(target=self._run, daemon=True, name="x11-capture")
        self._thread.start()

    # ------------------------------------------------------------ capture thread
    def _run(self) -> None:
        try:
            x11, xext, xfixes, libc = _libs()
        except OSError as e:
            self.error = f"X11 libraries missing: {e}"
            log.error(self.error)
            return
        dpy = x11.XOpenDisplay(None)
        if not dpy:
            self.error = "cannot open X display (DISPLAY not set?)"
            log.error(self.error)
            return
        root = x11.XDefaultRootWindow(dpy)
        scr = x11.XDefaultScreen(dpy)
        x, y, w, h = self.rect
        shm = None
        img = None
        use_shm = bool(xext.XShmQueryExtension(dpy)) and not os.environ.get("ARCDESK_NO_SHM")
        if use_shm:
            shm = XShmSegmentInfo()
            img = xext.XShmCreateImage(dpy, x11.XDefaultVisual(dpy, scr), x11.XDefaultDepth(dpy, scr), ZPixmap,
                                       None, C.byref(shm), w, h)
            if not img:
                use_shm = False
            else:
                size = img.contents.bytes_per_line * h
                shm.shmid = libc.shmget(0, size, 0o1000 | 0o600)  # IPC_PRIVATE, IPC_CREAT
                shm.shmaddr = libc.shmat(shm.shmid, None, 0)
                img.contents.data = shm.shmaddr
                shm.readOnly = 0
                if not xext.XShmAttach(dpy, C.byref(shm)):
                    use_shm = False
                x11.XSync(dpy, 0)
                libc.shmctl(shm.shmid, 0, None)  # IPC_RMID: freed once everyone detaches
        log.info("X11 capture %s (%s)", self.label, "MIT-SHM" if use_shm else "XGetImage")
        period = 1.0 / max(1, self.fps)
        nxt = time.perf_counter()
        try:
            while not self._stop.is_set():
                if use_shm:
                    ok = xext.XShmGetImage(dpy, root, img, x, y, ALL_PLANES)
                    src = img.contents
                else:
                    gi = x11.XGetImage(dpy, root, x, y, w, h, ALL_PLANES, ZPixmap)
                    ok = bool(gi)
                    src = gi.contents if gi else None
                if ok and src is not None:
                    bpl = src.bytes_per_line
                    buf = (C.c_ubyte * (bpl * h)).from_address(src.data)
                    arr = np.frombuffer(buf, dtype=np.uint8).reshape(h, bpl // 4, 4)[:, :w].copy()
                    if not use_shm:
                        x11.XFree(src.data)
                        x11.XFree(C.cast(gi, C.c_void_p))
                    with self._lock:
                        self._frame = arr
                        self._seq += 1
                    self.error = None
                if xfixes and self.want_cursor:
                    self._grab_cursor(xfixes, x11, dpy, x, y)
                nxt += period
                delay = nxt - time.perf_counter()
                if delay > 0:
                    time.sleep(delay)
                else:
                    nxt = time.perf_counter()
        finally:
            if shm is not None and use_shm:
                xext.XShmDetach(dpy, C.byref(shm))
                libc.shmdt(shm.shmaddr)
            x11.XCloseDisplay(dpy)

    def _grab_cursor(self, xfixes, x11, dpy, rx: int, ry: int) -> None:
        ci = xfixes.XFixesGetCursorImage(dpy)
        if not ci:
            return
        c = ci.contents
        cw, ch = c.width, c.height
        if self._cursor_img is None or self._cursor_img[0] != c.cursor_serial:
            px = np.ctypeslib.as_array(c.pixels, shape=(cw * ch,)).astype(np.uint64) & 0xFFFFFFFF
            argb = px.astype(np.uint32)
            rgba = np.empty((ch, cw, 4), dtype=np.uint8)
            a = (argb >> 24) & 0xFF
            r = (argb >> 16) & 0xFF
            g = (argb >> 8) & 0xFF
            b = argb & 0xFF
            # XFixes gives premultiplied ARGB; un-premultiply for straight alpha blending
            with np.errstate(divide="ignore", invalid="ignore"):
                af = np.where(a > 0, 255.0 / a, 0)
            rgba[..., 0] = np.clip(r * af, 0, 255).reshape(ch, cw)
            rgba[..., 1] = np.clip(g * af, 0, 255).reshape(ch, cw)
            rgba[..., 2] = np.clip(b * af, 0, 255).reshape(ch, cw)
            rgba[..., 3] = a.reshape(ch, cw)
            self._cursor_img = (c.cursor_serial, rgba)
        self._cursor_pos = (c.x - c.xhot - rx, c.y - c.yhot - ry, cw, ch)
        x11.XFree(C.cast(ci, C.c_void_p))

    # ---------------------------------------------------------------- GL side
    def gl_init(self) -> None:
        w, h = self.size
        self.texture = make_texture(GL.GL_TEXTURE_2D)
        GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, w, h, 0, GL.GL_BGRA, GL.GL_UNSIGNED_BYTE, None)
        self._cursor_tex = make_texture(GL.GL_TEXTURE_2D)

    def update(self) -> bool:
        with self._lock:
            frame, seq = self._frame, self._seq
        new = False
        if frame is not None and seq != self._uploaded:
            h, w = frame.shape[:2]
            GL.glBindTexture(GL.GL_TEXTURE_2D, self.texture)
            GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4)
            GL.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, w, h, GL.GL_BGRA, GL.GL_UNSIGNED_BYTE, frame)
            self._uploaded = seq
            self.frames += 1
            new = True
        ci, pos = self._cursor_img, self._cursor_pos
        if ci is not None and pos is not None:
            serial, rgba = ci
            if serial != self._cursor_serial_uploaded:
                GL.glActiveTexture(GL.GL_TEXTURE2)
                GL.glBindTexture(GL.GL_TEXTURE_2D, self._cursor_tex)
                GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1)
                GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, rgba.shape[1], rgba.shape[0], 0, GL.GL_RGBA,
                                GL.GL_UNSIGNED_BYTE, rgba)
                GL.glActiveTexture(GL.GL_TEXTURE1)
                self._cursor_serial_uploaded = serial
            cx, cy, cw, ch = pos
            w, h = self.size
            visible = -cw < cx < w and -ch < cy < h
            self.cursor = (self._cursor_tex, float(cx), float(cy), float(cw), float(ch)) if visible else None
        return new

    def close(self) -> None:
        self._stop.set()
        self._thread.join(timeout=1)

"""ctypes bindings for the macOS helper (native/macos/arcdesk_mac.m)."""
from __future__ import annotations

import ctypes as C
import logging
import os
import subprocess
import sys
from pathlib import Path

log = logging.getLogger("arcdesk.mac")

_LIB = None
HERE = Path(__file__).resolve().parent
DYLIB = HERE / "_native" / "libarcdesk_mac.dylib"
SOURCE = HERE.parent / "native" / "macos" / "arcdesk_mac.m"


class DisplayInfo(C.Structure):
    _fields_ = [
        ("id", C.c_uint32),
        ("x", C.c_int32), ("y", C.c_int32), ("w", C.c_int32), ("h", C.c_int32),
        ("pixel_w", C.c_int32), ("pixel_h", C.c_int32),
        ("refresh", C.c_double),
        ("is_main", C.c_int32), ("is_builtin", C.c_int32), ("is_virtual_ours", C.c_int32),
        ("mirror_of", C.c_int32), ("in_mirror_set", C.c_int32),
        ("vendor", C.c_uint32), ("model", C.c_uint32),
        ("name", C.c_char * 128),
    ]

    def as_dict(self) -> dict:
        return {f: (getattr(self, f).decode() if f == "name" else getattr(self, f)) for f, _ in self._fields_}


def _build() -> bool:
    script = HERE.parent / "native" / "macos" / "build.sh"
    if not script.exists():
        return False
    log.info("building macOS helper (one time)...")
    r = subprocess.run(["bash", str(script)], capture_output=True, text=True)
    if r.returncode != 0:
        log.error("helper build failed:\n%s", r.stderr[-2000:])
        return False
    return True


def lib():
    global _LIB
    if _LIB is not None:
        return _LIB
    if sys.platform != "darwin":
        raise RuntimeError("macOS helper requested on non-macOS platform")
    stale = SOURCE.exists() and DYLIB.exists() and SOURCE.stat().st_mtime > DYLIB.stat().st_mtime
    if not DYLIB.exists() or stale:
        if not _build() and not DYLIB.exists():
            raise RuntimeError("macOS helper library missing; run native/macos/build.sh "
                               "(needs `xcode-select --install`)")
    L = C.CDLL(str(DYLIB))
    L.ad_app_init.argtypes = [C.c_int]
    L.ad_pump.argtypes = [C.c_double]
    L.ad_screen_capture_access.argtypes = [C.c_int]
    L.ad_screen_capture_access.restype = C.c_int
    L.ad_vd_create.argtypes = [C.c_char_p, C.c_int, C.c_int, C.c_double, C.c_int, C.c_uint32, C.c_double]
    L.ad_vd_create.restype = C.c_uint32
    L.ad_vd_destroy.argtypes = [C.c_uint32]
    L.ad_vd_destroy.restype = C.c_int
    L.ad_display_list.argtypes = [C.POINTER(DisplayInfo), C.c_int]
    L.ad_display_list.restype = C.c_int
    L.ad_display_configure.argtypes = [C.POINTER(C.c_uint32), C.POINTER(C.c_int32), C.POINTER(C.c_int32), C.c_int]
    L.ad_display_configure.restype = C.c_int
    L.ad_display_unmirror_many.argtypes = [C.POINTER(C.c_uint32), C.c_int]
    L.ad_display_unmirror_many.restype = C.c_int
    L.ad_present_init.argtypes = [C.c_void_p, C.c_int, C.c_int]
    L.ad_present_init.restype = C.c_int
    L.ad_present_begin.argtypes = [C.c_int, C.c_int]
    L.ad_present_begin.restype = C.c_uint
    L.ad_present_busy_count.restype = C.c_uint64
    L.ad_display_mirror.argtypes = [C.c_uint32, C.c_uint32]
    L.ad_display_mirror.restype = C.c_int
    L.ad_display_set_mode.argtypes = [C.c_uint32, C.c_int, C.c_int, C.c_int, C.c_double]
    L.ad_display_set_mode.restype = C.c_int
    L.ad_cursor_pos.argtypes = [C.POINTER(C.c_double), C.POINTER(C.c_double)]
    L.ad_cursor_warp.argtypes = [C.c_double, C.c_double]
    L.ad_cap_start.argtypes = [C.c_uint32, C.c_int, C.c_int, C.c_int, C.c_int]
    L.ad_cap_start.restype = C.c_void_p
    L.ad_cap_bind.argtypes = [C.c_void_p, C.c_uint32, C.POINTER(C.c_int), C.POINTER(C.c_int), C.POINTER(C.c_uint64)]
    L.ad_cap_bind.restype = C.c_int
    L.ad_cap_stop.argtypes = [C.c_void_p]
    L.ad_cap_copy.argtypes = [C.c_void_p, C.c_void_p, C.c_size_t, C.c_int, C.POINTER(C.c_int), C.POINTER(C.c_int),
                              C.POINTER(C.c_uint64)]
    L.ad_cap_copy.restype = C.c_int
    L.ad_cap_state.argtypes = [C.c_void_p]
    L.ad_cap_state.restype = C.c_int
    L.ad_hotkey_register.argtypes = [C.c_uint32, C.c_uint32, C.c_int]
    L.ad_hotkey_register.restype = C.c_int
    L.ad_hotkey_poll.restype = C.c_int
    L.ad_window_overlay.argtypes = [C.c_void_p, C.c_int]
    L.ad_window_frame.argtypes = [C.c_void_p, C.c_double, C.c_double, C.c_double, C.c_double]
    L.ad_now.restype = C.c_double
    L.ad_vsync_start.argtypes = [C.c_uint32]
    L.ad_vsync_start.restype = C.c_int
    L.ad_vsync_period.restype = C.c_double
    L.ad_vsync_wait.argtypes = [C.c_double]
    L.ad_vsync_wait.restype = C.c_double
    _LIB = L
    return L


# --------------------------------------------------------------------- displays
def list_displays() -> list[dict]:
    arr = (DisplayInfo * 32)()
    n = lib().ad_display_list(arr, 32)
    return [arr[i].as_dict() for i in range(max(0, n))]


def configure_origins(origins: dict) -> bool:
    ids = list(origins)
    n = len(ids)
    a = (C.c_uint32 * n)(*ids)
    xs = (C.c_int32 * n)(*[int(origins[i][0]) for i in ids])
    ys = (C.c_int32 * n)(*[int(origins[i][1]) for i in ids])
    return bool(lib().ad_display_configure(a, xs, ys, n))


def unmirror(display_id: int) -> bool:
    return bool(lib().ad_display_mirror(display_id, 0))


def unmirror_many(ids) -> bool:
    ids = list(ids)
    return bool(lib().ad_display_unmirror_many((C.c_uint32 * len(ids))(*ids), len(ids)))


def mirror(display_id: int, master: int) -> bool:
    return bool(lib().ad_display_mirror(display_id, master))


def set_mode(display_id: int, width: int, height: int, hidpi: bool, hz: float = 0) -> bool:
    return bool(lib().ad_display_set_mode(display_id, width, height, 1 if hidpi else 0, hz))


def cursor_pos() -> tuple:
    x, y = C.c_double(), C.c_double()
    lib().ad_cursor_pos(C.byref(x), C.byref(y))
    return x.value, y.value


class VirtualDisplay:
    def __init__(self, name: str, width: int, height: int, hz: float = 60, hidpi: bool = False,
                 serial: int = 1, ppi: float = 110):
        self.width, self.height, self.hidpi = width, height, hidpi
        self.id = lib().ad_vd_create(name.encode(), width, height, float(hz), 1 if hidpi else 0, serial, ppi)
        if not self.id:
            raise RuntimeError("could not create a virtual display (macOS 12.3+ required)")
        if hidpi:
            set_mode(self.id, width, height, True, hz)

    def close(self) -> None:
        if self.id:
            lib().ad_vd_destroy(self.id)
            self.id = 0


# ---------------------------------------------------------------------- capture
class Capture:
    def __init__(self, display_id: int, width: int = 0, height: int = 0, fps: int = 60, cursor: bool = True):
        self.handle = lib().ad_cap_start(display_id, width, height, fps, 1 if cursor else 0)
        if not self.handle:
            raise RuntimeError("ScreenCaptureKit unavailable (macOS 12.3+ required)")
        self.size = (width, height)
        self.seq = 0
        self.copied = 0                  # the sequence number of the last frame copy() returned

    def bind(self, tex: int):
        """Bind the newest frame into GL_TEXTURE_RECTANGLE `tex`. Returns (ok, new_frame)."""
        w, h, seq = C.c_int(), C.c_int(), C.c_uint64()
        r = lib().ad_cap_bind(self.handle, tex, C.byref(w), C.byref(h), C.byref(seq))
        if r <= 0:
            return r, False
        new = seq.value != self.seq
        self.seq = seq.value
        self.size = (w.value, h.value)
        return 1, new

    def copy(self, out) -> int:
        """Copy the newest frame into `out`, a C-contiguous uint8 array of h x w x 4 (BGRA), if it is
        newer than the last one copied. Returns 1 copied, 0 nothing new, -2 failed, -3 `out` is the
        wrong size; `size` is then the frame's (width, height)."""
        w, h, seq = C.c_int(), C.c_int(), C.c_uint64(self.copied)
        hh, ww = out.shape[:2]
        r = lib().ad_cap_copy(self.handle, out.ctypes.data, out.nbytes, ww * 4, C.byref(w), C.byref(h), C.byref(seq))
        if r == 1 and (w.value, h.value) != (ww, hh):
            r = -3                       # a smaller frame would leave stale rows
        if r in (1, -3):
            self.size = (w.value, h.value)
        if r == 1:
            self.copied = seq.value
        return r

    def state(self) -> int:
        """0 starting, 1 running, 2 failed, 3 stopped."""
        return lib().ad_cap_state(self.handle) if self.handle else 3

    def close(self) -> None:
        if self.handle:
            lib().ad_cap_stop(self.handle)
            self.handle = None


# ------------------------------------------------------------------ frame pacing
def vsync_start(display_id: int) -> bool:
    return bool(lib().ad_vsync_start(display_id))


def vsync_wait(lead: float) -> float:
    """Sleep until `lead` s before the next vsync; returns the vsync time (perf_counter clock)."""
    return lib().ad_vsync_wait(lead)


def vsync_period() -> float:
    return lib().ad_vsync_period()


def vsync_stop() -> None:
    lib().ad_vsync_stop()


# ---------------------------------------------------------------------- hotkeys
# Carbon virtual key codes (ANSI layout)
KEYCODES = {
    "a": 0, "s": 1, "d": 2, "f": 3, "h": 4, "g": 5, "z": 6, "x": 7, "c": 8, "v": 9, "b": 11, "q": 12,
    "w": 13, "e": 14, "r": 15, "y": 16, "t": 17, "1": 18, "2": 19, "3": 20, "4": 21, "6": 22, "5": 23,
    "=": 24, "9": 25, "7": 26, "-": 27, "8": 28, "0": 29, "]": 30, "o": 31, "u": 32, "[": 33, "i": 34,
    "p": 35, "return": 36, "l": 37, "j": 38, "'": 39, "k": 40, ";": 41, "\\": 42, ",": 43, "/": 44,
    "n": 45, "m": 46, ".": 47, "tab": 48, "space": 49, "`": 50, "escape": 53,
    "left": 123, "right": 124, "down": 125, "up": 126,
    "f1": 122, "f2": 120, "f3": 99, "f4": 118, "f5": 96, "f6": 97, "f7": 98, "f8": 100,
}
MODS = {"cmd": 1, "command": 1, "super": 1, "shift": 2, "alt": 4, "option": 4, "opt": 4, "ctrl": 8, "control": 8}


def register_hotkey(spec: str, ident: int) -> bool:
    parts = [p.strip().lower() for p in spec.replace(" ", "").split("+") if p.strip()]
    if not parts:
        return False
    key = parts[-1]
    if key == "" and spec.endswith("+"):
        key = "="
    mods = 0
    for p in parts[:-1]:
        if p not in MODS:
            log.warning("unknown modifier %r in hotkey %r", p, spec)
            return False
        mods |= MODS[p]
    if key not in KEYCODES:
        log.warning("unknown key %r in hotkey %r", key, spec)
        return False
    return bool(lib().ad_hotkey_register(KEYCODES[key], mods, ident))


def poll_hotkey() -> int:
    return lib().ad_hotkey_poll()


def app_init(accessory: bool = True) -> None:
    lib().ad_app_init(1 if accessory else 0)


def window_overlay(nswindow_ptr: int, ignore_mouse: bool = True) -> None:
    lib().ad_window_overlay(C.c_void_p(nswindow_ptr), 1 if ignore_mouse else 0)


def screen_capture_access(request: bool = False) -> bool:
    return bool(lib().ad_screen_capture_access(1 if request else 0))


if __name__ == "__main__":  # quick manual check
    logging.basicConfig(level=logging.INFO)
    os.environ.setdefault("ARCDESK_NATIVE_DEBUG", "1")
    for d in list_displays():
        print(d)


# ------------------------------------------------------------- layer presentation
def present_init(nswindow, pixel_w: int, pixel_h: int) -> bool:
    return bool(lib().ad_present_init(nswindow, pixel_w, pixel_h))


def present_begin(pixel_w: int, pixel_h: int) -> int:
    """Bind the next free IOSurface framebuffer; returns its FBO id (0 on failure)."""
    return int(lib().ad_present_begin(pixel_w, pixel_h))


def present_end() -> None:
    lib().ad_present_end()


def present_busy_count() -> int:
    return int(lib().ad_present_busy_count())


def present_close() -> None:
    lib().ad_present_close()

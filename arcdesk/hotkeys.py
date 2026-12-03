"""Global hotkeys.

macOS : Carbon RegisterEventHotKey via the native helper (no permission prompt).
Linux : X11 XGrabKey on the root window (works on X11 and for XWayland-focused
        apps only; on Wayland use your compositor's shortcut settings to run
        `arcdesk ctl <action>` instead).
"""
from __future__ import annotations

import ctypes
import ctypes.util
import logging
import sys
import threading

log = logging.getLogger("arcdesk.hotkeys")


class Hotkeys:
    def __init__(self, mapping: dict, post):
        self.mapping = mapping            # action -> "ctrl+alt+space"
        self.post = post
        self.actions: dict[int, str] = {}
        self._impl = None

    def start(self) -> None:
        if sys.platform == "darwin":
            from . import native_mac
            for i, (action, spec) in enumerate(self.mapping.items()):
                if spec and native_mac.register_hotkey(spec, i + 1):
                    self.actions[i + 1] = action
                elif spec:
                    log.warning("could not register hotkey %s for %s", spec, action)
            log.info("hotkeys: %s", ", ".join(f"{s}={a}" for a, s in self.mapping.items() if s))
        elif sys.platform.startswith("linux"):
            self._impl = X11Hotkeys(self.mapping, self.post)
            self._impl.start()

    def poll(self) -> None:
        if sys.platform == "darwin":
            from . import native_mac
            while True:
                i = native_mac.poll_hotkey()
                if i < 0:
                    break
                if i in self.actions:
                    self.post(self.actions[i])

    def stop(self) -> None:
        if self._impl:
            self._impl.stop()


# ----------------------------------------------------------------------------- X11
class _XKeyEvent(ctypes.Structure):
    _fields_ = [("type", ctypes.c_int), ("serial", ctypes.c_ulong), ("send_event", ctypes.c_int),
                ("display", ctypes.c_void_p), ("window", ctypes.c_ulong), ("root", ctypes.c_ulong),
                ("subwindow", ctypes.c_ulong), ("time", ctypes.c_ulong), ("x", ctypes.c_int),
                ("y", ctypes.c_int), ("x_root", ctypes.c_int), ("y_root", ctypes.c_int),
                ("state", ctypes.c_uint), ("keycode", ctypes.c_uint), ("same_screen", ctypes.c_int)]


class _XEvent(ctypes.Union):
    _fields_ = [("type", ctypes.c_int), ("xkey", _XKeyEvent), ("pad", ctypes.c_long * 24)]


X11_KEYSYMS = {"space": "space", "=": "equal", "-": "minus", "]": "bracketright", "[": "bracketleft",
               "return": "Return", "escape": "Escape", "left": "Left", "right": "Right", "up": "Up",
               "down": "Down", "tab": "Tab"}
X11_MODS = {"shift": 1 << 0, "ctrl": 1 << 2, "control": 1 << 2, "alt": 1 << 3, "option": 1 << 3,
            "super": 1 << 6, "cmd": 1 << 6, "win": 1 << 6}
LOCK_VARIANTS = (0, 1 << 1, 1 << 4, (1 << 1) | (1 << 4))  # CapsLock, NumLock


class X11Hotkeys:
    def __init__(self, mapping: dict, post):
        self.mapping = mapping
        self.post = post
        self._stop = threading.Event()
        self._thread = None

    def start(self) -> None:
        import os
        if not os.environ.get("DISPLAY"):
            log.info("no X11 display: global hotkeys disabled (use `arcdesk ctl`)")
            return
        self._thread = threading.Thread(target=self._run, daemon=True, name="x11-hotkeys")
        self._thread.start()

    def _run(self) -> None:
        x = ctypes.CDLL(ctypes.util.find_library("X11") or "libX11.so.6")
        x.XOpenDisplay.restype = ctypes.c_void_p
        x.XOpenDisplay.argtypes = [ctypes.c_char_p]
        x.XDefaultRootWindow.restype = ctypes.c_ulong
        x.XDefaultRootWindow.argtypes = [ctypes.c_void_p]
        x.XStringToKeysym.restype = ctypes.c_ulong
        x.XStringToKeysym.argtypes = [ctypes.c_char_p]
        x.XKeysymToKeycode.restype = ctypes.c_ubyte
        x.XKeysymToKeycode.argtypes = [ctypes.c_void_p, ctypes.c_ulong]
        x.XGrabKey.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_uint, ctypes.c_ulong, ctypes.c_int,
                               ctypes.c_int, ctypes.c_int]
        x.XPending.argtypes = [ctypes.c_void_p]
        x.XNextEvent.argtypes = [ctypes.c_void_p, ctypes.POINTER(_XEvent)]
        x.XSelectInput.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_long]
        x.XFlush.argtypes = [ctypes.c_void_p]
        d = x.XOpenDisplay(None)
        if not d:
            return
        root = x.XDefaultRootWindow(d)
        table = {}
        for action, spec in self.mapping.items():
            if not spec:
                continue
            parts = [p for p in spec.lower().replace(" ", "").split("+") if p]
            key = parts[-1]
            mods = 0
            for p in parts[:-1]:
                mods |= X11_MODS.get(p, 0)
            sym = x.XStringToKeysym(X11_KEYSYMS.get(key, key).encode())
            code = x.XKeysymToKeycode(d, sym)
            if not code:
                continue
            for extra in LOCK_VARIANTS:
                x.XGrabKey(d, code, mods | extra, root, 1, 1, 1)  # GrabModeAsync
            table[(code, mods)] = action
        x.XSelectInput(d, root, 1 << 0)  # KeyPressMask
        x.XFlush(d)
        ev = _XEvent()
        import time
        while not self._stop.is_set():
            while x.XPending(d):
                x.XNextEvent(d, ctypes.byref(ev))
                if ev.type == 2:  # KeyPress
                    k = (ev.xkey.keycode, ev.xkey.state & ~(LOCK_VARIANTS[3]) & 0xFF)
                    if k in table:
                        self.post(table[k])
            time.sleep(0.02)

    def stop(self) -> None:
        self._stop.set()

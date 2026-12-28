"""Serving `arcdesk host`'s displays on macOS (Android execution plan 11.3, index R§10).

macOS Screen Sharing has no port per display: it serves one framebuffer of the whole desktop on
5900 (spike S4, plan 2.4). So ArcDesk serves each display itself, as on X11 (11.4):

- `rfb_server.Server` on 127.0.0.1, ports from 5901, fed by ScreenCaptureKit (the desktop's own
  capture), which runs only while a client is connected.
- No password, this machine only: the phone's SSH tunnel is the access control.
- Pointer and keys are posted as Quartz events. That needs the Accessibility permission for the
  program running `arcdesk host` (System Settings > Privacy & Security > Accessibility); without
  it macOS drops them, and hosting says so once.
"""
from __future__ import annotations

import logging
import threading
import time

import numpy as np

from . import native_mac, rfb_server
from .serve_x11 import port_free

log = logging.getLogger("arcdesk.host")


class MacFeed(rfb_server.FrameFeed):
    """One display's frames from ScreenCaptureKit, captured only while a client watches."""

    def __init__(self, display_id: int, width: int, height: int, fps: int = 30):
        super().__init__(width, height)
        self.display_id, self.fps = display_id, fps
        self.running = False
        self.thread: threading.Thread | None = None
        self.frames = 0

    def start(self) -> None:
        with self.cv:
            self.frame = None                   # a new client gets a fresh frame, not the last session's
        self.running = True
        self.thread = threading.Thread(target=self.loop, name=f"capture-{self.display_id}", daemon=True)
        self.thread.start()

    def stop(self) -> None:
        self.running = False
        if self.thread:
            self.thread.join(5)
            self.thread = None

    def loop(self) -> None:
        cap = native_mac.Capture(self.display_id, 0, 0, self.fps, True)
        w, h = self.size
        buf = np.empty((h, w, 4), np.uint8)
        try:
            while self.running:
                r = cap.copy(buf)
                if r == 1:
                    self.publish(buf)
                    self.frames += 1
                    buf = np.empty_like(buf)    # published frames are never written again
                elif r == -3:
                    w, h = cap.size
                    buf = np.empty((h, w, 4), np.uint8)
                elif r == -2:
                    log.warning("capture of display %d stopped (display gone? Screen Recording permission?); "
                                "retrying", self.display_id)
                    cap.close()
                    time.sleep(1)
                    cap = native_mac.Capture(self.display_id, 0, 0, self.fps, True)
                else:
                    time.sleep(0.5 / self.fps)
        finally:
            cap.close()


# X11 keysyms to macOS virtual key codes (US layout); True: the symbol needs Shift on that key.
_KEYS: dict[int, tuple[int, bool]] = {}


def _keys() -> dict[int, tuple[int, bool]]:
    if _KEYS:
        return _KEYS
    plain = {"a": 0x00, "s": 0x01, "d": 0x02, "f": 0x03, "h": 0x04, "g": 0x05, "z": 0x06, "x": 0x07, "c": 0x08,
             "v": 0x09, "b": 0x0B, "q": 0x0C, "w": 0x0D, "e": 0x0E, "r": 0x0F, "y": 0x10, "t": 0x11, "1": 0x12,
             "2": 0x13, "3": 0x14, "4": 0x15, "6": 0x16, "5": 0x17, "=": 0x18, "9": 0x19, "7": 0x1A, "-": 0x1B,
             "8": 0x1C, "0": 0x1D, "]": 0x1E, "o": 0x1F, "u": 0x20, "[": 0x21, "i": 0x22, "p": 0x23, "l": 0x25,
             "j": 0x26, "'": 0x27, "k": 0x28, ";": 0x29, "\\": 0x2A, ",": 0x2B, "/": 0x2C, "n": 0x2D, "m": 0x2E,
             ".": 0x2F, " ": 0x31, "`": 0x32}
    shifted = dict(zip("!@#$%^&*()_+{}|:\"<>?~", "1234567890-=[]\\;',./`"))
    for ch, code in plain.items():
        _KEYS[ord(ch)] = (code, False)
        if ch.isalpha():
            _KEYS[ord(ch.upper())] = (code, True)
    for ch, base in shifted.items():
        _KEYS[ord(ch)] = (plain[base], True)
    special = {0xFF08: 0x33, 0xFF09: 0x30, 0xFF0D: 0x24, 0xFF1B: 0x35, 0xFFFF: 0x75, 0xFF50: 0x73, 0xFF51: 0x7B,
               0xFF52: 0x7E, 0xFF53: 0x7C, 0xFF54: 0x7D, 0xFF55: 0x74, 0xFF56: 0x79, 0xFF57: 0x77, 0xFF8D: 0x4C,
               0xFFBE: 0x7A, 0xFFBF: 0x78, 0xFFC0: 0x63, 0xFFC1: 0x76, 0xFFC2: 0x60, 0xFFC3: 0x61, 0xFFC4: 0x62,
               0xFFC5: 0x64, 0xFFC6: 0x65, 0xFFC7: 0x6D, 0xFFC8: 0x67, 0xFFC9: 0x6F, 0xFFE5: 0x39}
    for sym, code in special.items():
        _KEYS[sym] = (code, False)
    return _KEYS


# modifier keysyms: (key code, the Quartz flag it sets)
_MODS = {0xFFE1: (0x38, 1 << 17), 0xFFE2: (0x3C, 1 << 17),          # Shift
         0xFFE3: (0x3B, 1 << 18), 0xFFE4: (0x3E, 1 << 18),          # Control
         0xFFE9: (0x3A, 1 << 19), 0xFFEA: (0x3D, 1 << 19),          # Alt: Option
         0xFE03: (0x3D, 1 << 19),                                   # AltGr: Option
         0xFFE7: (0x37, 1 << 20), 0xFFE8: (0x36, 1 << 20),          # Meta: Command
         0xFFEB: (0x37, 1 << 20), 0xFFEC: (0x36, 1 << 20)}          # Super: Command
SHIFT = 1 << 17


def keysym_text(keysym: int) -> str | None:
    """The character a keysym types when no key code is known (Latin-1, or Unicode keysyms)."""
    if 0x20 <= keysym <= 0x7E or 0xA0 <= keysym <= 0xFF:
        return chr(keysym)
    if keysym & 0xFF000000 == 0x01000000:
        return chr(keysym & 0x00FFFFFF)
    return None


class MacInput(rfb_server.Input):
    """Posts the client's pointer and keys as Quartz events on one display.

    `post` (for tests) receives each event instead of `CGEventPost`."""

    def __init__(self, display_id: int, feed: rfb_server.FrameFeed, post=None):
        import Quartz as Q
        self.Q = Q
        self.display_id, self.feed = display_id, feed
        self.post = post or (lambda ev: Q.CGEventPost(Q.kCGHIDEventTap, ev))
        self.buttons = 0
        self.flags = 0
        self.held: dict[int, int] = {}          # modifier keysyms held -> flag
        self.last_down = (0.0, -1, (0.0, 0.0))  # time, button, place: for double clicks
        self.clicks = 1
        self.warned = False

    def _check(self) -> None:
        if not self.warned:
            self.warned = True
            if not self.Q.CGPreflightPostEventAccess():
                log.warning("the phone's pointer and keys need the Accessibility permission for this program "
                            "(System Settings > Privacy & Security > Accessibility); macOS drops them until then")

    def place(self, x: int, y: int) -> tuple[float, float]:
        """Framebuffer pixels to global points."""
        b = self.Q.CGDisplayBounds(self.display_id)
        w, h = self.feed.size
        return (b.origin.x + (x + 0.5) * b.size.width / w, b.origin.y + (y + 0.5) * b.size.height / h)

    def pointer(self, buttons: int, x: int, y: int) -> None:
        Q = self.Q
        self._check()
        p = self.place(x, y)
        changed = buttons ^ self.buttons
        kinds = ((0, Q.kCGEventLeftMouseDown, Q.kCGEventLeftMouseUp, Q.kCGMouseButtonLeft),
                 (2, Q.kCGEventRightMouseDown, Q.kCGEventRightMouseUp, Q.kCGMouseButtonRight),
                 (1, Q.kCGEventOtherMouseDown, Q.kCGEventOtherMouseUp, Q.kCGMouseButtonCenter))
        pressed = False
        for bit, down, up, button in kinds:
            if changed & (1 << bit):
                pressed = True
                is_down = bool(buttons & (1 << bit))
                if is_down:
                    t, b, (px, py) = self.last_down
                    near = abs(px - p[0]) < 5 and abs(py - p[1]) < 5
                    self.clicks = self.clicks + 1 if b == bit and near and time.monotonic() - t < 0.5 else 1
                    self.last_down = (time.monotonic(), bit, p)
                ev = Q.CGEventCreateMouseEvent(None, down if is_down else up, p, button)
                Q.CGEventSetIntegerValueField(ev, Q.kCGMouseEventClickState, self.clicks)
                Q.CGEventSetFlags(ev, self.flags)
                self.post(ev)
        if not pressed and not changed & 0b1111000:
            if buttons & 1:
                kind, button = Q.kCGEventLeftMouseDragged, Q.kCGMouseButtonLeft
            elif buttons & 4:
                kind, button = Q.kCGEventRightMouseDragged, Q.kCGMouseButtonRight
            elif buttons & 2:
                kind, button = Q.kCGEventOtherMouseDragged, Q.kCGMouseButtonCenter
            else:
                kind, button = Q.kCGEventMouseMoved, Q.kCGMouseButtonLeft
            ev = Q.CGEventCreateMouseEvent(None, kind, p, button)
            Q.CGEventSetFlags(ev, self.flags)
            self.post(ev)
        for bit, dy, dx in ((3, 1, 0), (4, -1, 0), (5, 0, 1), (6, 0, -1)):     # wheel: up, down, left, right
            if buttons & ~self.buttons & (1 << bit):
                self.post(Q.CGEventCreateScrollWheelEvent(None, Q.kCGScrollEventUnitLine, 2, dy, dx))
        self.buttons = buttons

    def key(self, down: bool, keysym: int) -> None:
        Q = self.Q
        self._check()
        if keysym in _MODS:
            code, flag = _MODS[keysym]
            if down:
                self.held[keysym] = flag
            else:
                self.held.pop(keysym, None)
            self.flags = 0
            for f in self.held.values():
                self.flags |= f
            ev = Q.CGEventCreateKeyboardEvent(None, code, down)
            Q.CGEventSetFlags(ev, self.flags)
            self.post(ev)
            return
        known = _keys().get(keysym)
        if known:
            code, shift = known
            ev = Q.CGEventCreateKeyboardEvent(None, code, down)
            Q.CGEventSetFlags(ev, self.flags | (SHIFT if shift else 0))
            self.post(ev)
            return
        text = keysym_text(keysym)
        if text and down:                       # anything else types its character
            for d in (True, False):
                ev = Q.CGEventCreateKeyboardEvent(None, 0, d)
                Q.CGEventKeyboardSetUnicodeString(ev, len(text.encode("utf-16-le")) // 2, text)
                self.post(ev)


def pixel_size(display_id: int) -> tuple[int, int]:
    import Quartz as Q
    m = Q.CGDisplayCopyDisplayMode(display_id)
    return Q.CGDisplayModeGetPixelWidth(m), Q.CGDisplayModeGetPixelHeight(m)


class MacVnc:
    """`arcdesk host`'s VNC servers on macOS: one per display, as `serve_x11.X11Vnc` on X11."""

    def __init__(self, base_port: int = 5901, fps: int = 30):
        self.base_port, self.fps = base_port, fps
        self.servers: list[rfb_server.Server] = []

    def start(self, displays: list[dict]) -> dict[str, int]:
        """Serves each display (name, display); returns name -> port. Raises RuntimeError, with
        nothing left running, when a port is taken or Screen Recording isn't allowed."""
        ports = {d["name"]: self.base_port + i for i, d in enumerate(displays)}
        busy = [p for p in ports.values() if not port_free(p)]
        if busy:
            raise RuntimeError(f"VNC port(s) {busy} already in use; choose another --vnc-port")
        if not native_mac.screen_capture_access(request=False):
            raise RuntimeError("serving the displays needs the Screen Recording permission for this program "
                               "(System Settings > Privacy & Security > Screen Recording); or use --no-vnc")
        try:
            for d in displays:
                w, h = pixel_size(d["display"])
                feed = MacFeed(d["display"], w, h, self.fps)
                self.servers.append(rfb_server.Server(feed, f"ArcDesk {d['name']}", ports[d["name"]],
                                                      MacInput(d["display"], feed)))
                log.info("serving %s on 127.0.0.1:%d (%dx%d)", d["name"], ports[d["name"]], w, h)
        except BaseException:
            self.stop()
            raise
        return ports

    def stop(self) -> None:
        for s in self.servers:
            s.stop()
            s.feed.stop()
        self.servers.clear()

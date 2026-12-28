"""A small RFB (VNC) server for `arcdesk host` (Android execution plan 11.3, index R§10).

Platform-neutral: a `FrameFeed` supplies frames (BGRA numpy arrays) and an `Input` applies the
client's pointer and key events. `serve_mac` feeds it from ScreenCaptureKit, because macOS Screen
Sharing has no port per display (spike S4, plan 2.4).

- RFB 3.8, 3.7 and 3.3, security None. It listens on 127.0.0.1 only: the phone's SSH tunnel is the
  access control, as with x11vnc on X11 (11.4).
- An update carries the 64x64 tiles that changed since the client's last one, merged into
  rectangles, as ZRLE (solid or raw tiles), Zlib or Raw: the first of these the client lists.
- Any true-colour pixel format of 8, 16 or 32 bits. DesktopSize when the display's size changes.
"""
from __future__ import annotations

import itertools
import logging
import socket
import struct
import threading
import zlib
from dataclasses import dataclass

import numpy as np

log = logging.getLogger("arcdesk.rfb")

TILE = 64
RAW, ZLIB, ZRLE = 0, 6, 16
DESKTOP_SIZE = -223
SUPPORTED = (ZRLE, ZLIB, RAW)
MAX_CUT_TEXT = 1 << 20


@dataclass(frozen=True)
class PixelFormat:
    bpp: int = 32
    depth: int = 24
    big_endian: bool = False
    true_colour: bool = True
    rmax: int = 255
    gmax: int = 255
    bmax: int = 255
    rshift: int = 16
    gshift: int = 8
    bshift: int = 0

    def pack(self) -> bytes:
        return struct.pack(">BBBBHHHBBB3x", self.bpp, self.depth, int(self.big_endian), int(self.true_colour),
                           self.rmax, self.gmax, self.bmax, self.rshift, self.gshift, self.bshift)

    @classmethod
    def unpack(cls, b: bytes) -> "PixelFormat":
        v = struct.unpack(">BBBBHHHBBB3x", b)
        return cls(v[0], v[1], bool(v[2]), bool(v[3]), *v[4:])

    @property
    def native(self) -> bool:
        """The frames' own layout (BGRA in memory): no conversion needed."""
        return (self.bpp, self.big_endian, self.rmax, self.gmax, self.bmax, self.rshift, self.gshift, self.bshift) \
            == (32, False, 255, 255, 255, 16, 8, 0)

    def check(self) -> str | None:
        """Why this server can't send the format, or None."""
        if not self.true_colour:
            return "colour maps are not supported"
        if self.bpp not in (8, 16, 32):
            return f"{self.bpp} bits per pixel is not supported"
        for m, s in ((self.rmax, self.rshift), (self.gmax, self.gshift), (self.bmax, self.bshift)):
            if m == 0 or m & (m + 1) or (m << s) >= (1 << self.bpp):
                return "a colour channel does not fit the pixel"
        return None

    def pixels(self, bgra: np.ndarray) -> np.ndarray:
        """`bgra` (h x w x 4) as an h x w x bytes-per-pixel uint8 array in this format."""
        if self.native:
            return bgra
        c = [bgra[..., i].astype(np.uint32) for i in (2, 1, 0)]
        v = np.zeros(bgra.shape[:2], np.uint32)
        for ch, m, s in zip(c, (self.rmax, self.gmax, self.bmax), (self.rshift, self.gshift, self.bshift)):
            v |= ((ch * m + 127) // 255) << s
        dt = {8: np.dtype("u1"), 16: np.dtype(">u2" if self.big_endian else "<u2"),
              32: np.dtype(">u4" if self.big_endian else "<u4")}[self.bpp]
        return v.astype(dt).view(np.uint8).reshape(*bgra.shape[:2], self.bpp // 8)

    def cpixel_bytes(self) -> slice:
        """ZRLE's compressed pixel: which bytes of each pixel to send (3 of 4 when the colours fit)."""
        if self.bpp == 32 and self.depth <= 24:
            top = max(m << s for m, s in ((self.rmax, self.rshift), (self.gmax, self.gshift), (self.bmax, self.bshift)))
            low = min(s for s in (self.rshift, self.gshift, self.bshift))
            if top < (1 << 24):          # the colours sit in the least significant three bytes
                return slice(1, 4) if self.big_endian else slice(0, 3)
            if low >= 8:                 # ... or in the most significant three
                return slice(0, 3) if self.big_endian else slice(1, 4)
        return slice(0, self.bpp // 8)


SERVER_FORMAT = PixelFormat()


class FrameFeed:
    """The frames of one display. A published frame is never changed afterwards: each new frame is a
    new array, so a client can keep the last one it was sent and compare against it."""

    def __init__(self, width: int, height: int):
        self.size = (width, height)
        self.seq = 0
        self.frame: np.ndarray | None = None
        self.cv = threading.Condition()
        self.clients = 0

    def publish(self, frame: np.ndarray) -> None:
        with self.cv:
            self.frame = frame
            self.size = (frame.shape[1], frame.shape[0])
            self.seq += 1
            self.cv.notify_all()

    def latest(self) -> tuple[int, np.ndarray | None]:
        with self.cv:
            return self.seq, self.frame

    def attach(self) -> None:
        """A client connected; the first one starts the feed (the capture runs only while watched)."""
        with self.cv:
            self.clients += 1
            first = self.clients == 1
        if first:
            self.start()

    def detach(self) -> None:
        with self.cv:
            self.clients -= 1
            last = self.clients == 0
        if last:
            self.stop()

    def start(self) -> None:
        pass

    def stop(self) -> None:
        pass


class Input:
    """Where the client's input goes; this one drops it."""

    def pointer(self, buttons: int, x: int, y: int) -> None:
        pass

    def key(self, down: bool, keysym: int) -> None:
        pass


def dirty_rects(a: np.ndarray, b: np.ndarray, x0: int, y0: int, x1: int, y1: int) -> list[tuple[int, int, int, int]]:
    """The 64x64 tiles of the region (x0, y0)-(x1, y1) where frames `a` and `b` (h x w x 4) differ,
    merged into rectangles (x, y, w, h): runs along each tile row, then equal runs down."""
    if x1 <= x0 or y1 <= y0:
        return []
    d = (a[y0:y1, x0:x1].view(np.uint32) != b[y0:y1, x0:x1].view(np.uint32))[..., 0]
    th, tw = -(-(y1 - y0) // TILE), -(-(x1 - x0) // TILE)
    pad = np.zeros((th * TILE, tw * TILE), bool)
    pad[:d.shape[0], :d.shape[1]] = d
    grid = pad.reshape(th, TILE, tw, TILE).any(axis=(1, 3))
    rects, open_ = [], {}
    for r in range(th):
        row, runs, c = grid[r], [], 0
        while c < tw:
            if row[c]:
                start = c
                while c < tw and row[c]:
                    c += 1
                runs.append((start, c))
            else:
                c += 1
        nxt = {}
        for run in runs:
            if run in open_:
                rect = open_.pop(run)
                rect[3] += 1
            else:
                rect = [run[0], r, run[1] - run[0], 1]
            nxt[run] = rect
        rects += open_.values()
        open_ = nxt
    rects += open_.values()
    out = []
    for c, r, w, h in rects:
        x, y = x0 + c * TILE, y0 + r * TILE
        out.append((x, y, min(w * TILE, x1 - x), min(h * TILE, y1 - y)))
    return sorted(out, key=lambda t: (t[1], t[0]))


def recv_exact(s: socket.socket, n: int) -> bytes:
    b = bytearray()
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c:
            raise EOFError
        b += c
    return bytes(b)


class Connection:
    """One client: the reader thread handles its messages and input, the sender thread its updates."""

    def __init__(self, server: "Server", sock: socket.socket, peer):
        self.server, self.sock, self.peer = server, sock, peer
        self.pf = SERVER_FORMAT
        self.encoding = RAW
        self.desktop_size = False
        self.request: tuple[int, bool, int, int, int, int] | None = None   # (id, incremental, x, y, w, h)
        self.ids = itertools.count(1)
        self.size: tuple[int, int] = server.feed.size
        self.last: np.ndarray | None = None          # the client's view, as last sent
        self.sent_seq = -1
        self.cv = threading.Condition()
        self.closed = False
        self.zlib = zlib.compressobj(1)
        self.zrle = zlib.compressobj(1)
        self.updates = 0
        self.bytes = 0

    def start(self) -> None:
        threading.Thread(target=self.read_loop, name=f"rfb-{self.server.port}-read", daemon=True).start()

    def close(self) -> None:
        with self.cv:
            if self.closed:
                return
            self.closed = True
            self.cv.notify_all()
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.sock.close()

    # ------------------------------------------------------------------ handshake and messages
    def handshake(self) -> None:
        s = self.sock
        s.sendall(b"RFB 003.008\n")
        v = recv_exact(s, 12)
        if not v.startswith(b"RFB 003."):
            raise ValueError(f"not an RFB client ({v!r})")
        minor = int(v[8:11])
        if minor >= 7:
            s.sendall(bytes([1, 1]))                # one security type: None
            if recv_exact(s, 1)[0] != 1:
                raise ValueError("the client chose a security type that wasn't offered")
            if minor >= 8:
                s.sendall(struct.pack(">I", 0))
        else:
            s.sendall(struct.pack(">I", 1))
        recv_exact(s, 1)                            # ClientInit: shared or not, all are shared here
        name = self.server.name.encode()
        w, h = self.size
        s.sendall(struct.pack(">HH", w, h) + SERVER_FORMAT.pack() + struct.pack(">I", len(name)) + name)

    def read_loop(self) -> None:
        feed = self.server.feed
        feed.attach()
        sender = None
        try:
            with feed.cv:                               # the first frame gives the real size (HiDPI)
                feed.cv.wait_for(lambda: feed.frame is not None, 3.0)
                self.size = feed.size
            self.handshake()
            sender = threading.Thread(target=self.send_loop, name=f"rfb-{self.server.port}-send", daemon=True)
            sender.start()
            s = self.sock
            while not self.closed:
                kind = recv_exact(s, 1)[0]
                if kind == 0:
                    pf = PixelFormat.unpack(recv_exact(s, 19)[3:])
                    why = pf.check()
                    if why:
                        raise ValueError(f"pixel format: {why}")
                    with self.cv:
                        self.pf, self.last = pf, None
                elif kind == 2:
                    n = struct.unpack(">xH", recv_exact(s, 3))[0]
                    encs = struct.unpack(f">{n}i", recv_exact(s, 4 * n))
                    with self.cv:
                        self.encoding = next((e for e in encs if e in SUPPORTED), RAW)
                        self.desktop_size = DESKTOP_SIZE in encs
                elif kind == 3:
                    inc, x, y, w, h = struct.unpack(">BHHHH", recv_exact(s, 9))
                    with self.cv:
                        self.request = (next(self.ids), bool(inc), x, y, w, h)
                        self.cv.notify_all()
                    with feed.cv:
                        feed.cv.notify_all()            # a sender waiting for a frame takes the new request
                elif kind == 4:
                    down, key = struct.unpack(">B2xI", recv_exact(s, 7))
                    self.server.input.key(bool(down), key)
                elif kind == 5:
                    buttons, x, y = struct.unpack(">BHH", recv_exact(s, 5))
                    w, h = self.size
                    self.server.input.pointer(buttons, min(x, w - 1), min(y, h - 1))
                elif kind == 6:
                    n = struct.unpack(">3xI", recv_exact(s, 7))[0]
                    if n > MAX_CUT_TEXT:
                        raise ValueError("clipboard text too long")
                    recv_exact(s, n)                # the clipboard isn't shared yet
                else:
                    raise ValueError(f"unknown client message {kind}")
        except (EOFError, OSError):
            pass
        except Exception as e:                      # noqa: BLE001 - a bad client only loses its connection
            log.warning("VNC client %s on port %d: %s", self.peer, self.server.port, e)
        finally:
            self.close()
            if sender:
                sender.join(5)
            feed.detach()
            self.server.forget(self)

    # ------------------------------------------------------------------ updates
    def send_loop(self) -> None:
        feed = self.server.feed
        try:
            while True:
                with self.cv:
                    while not self.closed and self.request is None:
                        self.cv.wait()
                    if self.closed:
                        return
                    req = self.request
                    rid, inc, x, y, w, h = req
                    pf, enc, ds = self.pf, self.encoding, self.desktop_size
                with feed.cv:
                    while not self.closed and self.request is req and (
                            feed.frame is None or (inc and self.last is not None and feed.seq == self.sent_seq)):
                        feed.cv.wait(0.5)
                    seq, frame = feed.seq, feed.frame
                if self.closed:
                    return
                if self.request is not req:
                    continue                        # a newer request came in while waiting
                msg = self.update(frame, seq, inc, x, y, w, h, pf, enc, ds)
                if msg is None:
                    continue                        # nothing changed in the region: wait for the next frame
                self.sock.sendall(msg)
                self.updates += 1
                self.bytes += len(msg)
                with self.cv:
                    if self.request is req:         # not a newer one that came in meanwhile
                        self.request = None
        except OSError:
            pass
        finally:
            self.close()

    def update(self, frame: np.ndarray, seq: int, inc: bool, x: int, y: int, w: int, h: int,
               pf: PixelFormat, enc: int, ds: bool) -> bytes | None:
        """One FramebufferUpdate for the request, or None when an incremental one has nothing to send."""
        fh, fw = frame.shape[:2]
        rects = []
        if (fw, fh) != self.size:
            if not ds:
                raise OSError("the display changed size and the client doesn't take DesktopSize")
            self.size, self.last = (fw, fh), None
            rects.append(struct.pack(">HHHHi", 0, 0, fw, fh, DESKTOP_SIZE))
            x, y, w, h, inc = 0, 0, fw, fh, False
        x0, y0 = min(x, fw), min(y, fh)
        x1, y1 = min(x + w, fw), min(y + h, fh)
        self.sent_seq = seq
        if inc and self.last is not None:
            areas = dirty_rects(frame, self.last, x0, y0, x1, y1)
            if not areas and not rects:
                return None
        else:
            areas = [(x0, y0, x1 - x0, y1 - y0)] if x1 > x0 and y1 > y0 else []
        for r in areas:
            rects.append(self.encode(frame, *r, pf, enc))
        if (x0, y0, x1, y1) == (0, 0, fw, fh) or self.last is None:
            self.last = frame if (x0, y0, x1, y1) == (0, 0, fw, fh) else None
        else:
            view = self.last.copy()
            view[y0:y1, x0:x1] = frame[y0:y1, x0:x1]
            self.last = view
        return struct.pack(">BxH", 0, len(rects)) + b"".join(rects)

    def encode(self, frame: np.ndarray, x: int, y: int, w: int, h: int, pf: PixelFormat, enc: int) -> bytes:
        head = struct.pack(">HHHHi", x, y, w, h, enc)
        px = pf.pixels(frame[y:y + h, x:x + w])
        if enc == RAW:
            return head + px.tobytes()
        if enc == ZLIB:
            data = self.zlib.compress(px.tobytes()) + self.zlib.flush(zlib.Z_SYNC_FLUSH)
            return head + struct.pack(">I", len(data)) + data
        cp = pf.cpixel_bytes()
        words = frame[y:y + h, x:x + w].view(np.uint32)[..., 0]
        parts = []
        for ty in range(0, h, TILE):
            for tx in range(0, w, TILE):
                t = words[ty:ty + TILE, tx:tx + TILE]
                tile = px[ty:ty + TILE, tx:tx + TILE, cp]
                if (t == t.flat[0]).all():
                    parts.append(b"\x01" + tile[0, 0].tobytes())
                else:
                    parts.append(b"\x00" + tile.tobytes())
        data = self.zrle.compress(b"".join(parts)) + self.zrle.flush(zlib.Z_SYNC_FLUSH)
        return head + struct.pack(">I", len(data)) + data


class Server:
    """Serves one feed on 127.0.0.1:`port` until `stop()`."""

    def __init__(self, feed: FrameFeed, name: str, port: int, input: Input | None = None,
                 host: str = "127.0.0.1", max_clients: int = 4):
        self.feed, self.name, self.port = feed, name, port
        self.input = input or Input()
        self.max_clients = max_clients
        self.conns: list[Connection] = []
        self.lock = threading.Lock()
        self.sock = socket.socket()
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            self.sock.bind((host, port))
        except OSError:
            self.sock.close()
            raise
        self.sock.listen(4)
        self.running = True
        self.thread = threading.Thread(target=self.accept_loop, name=f"rfb-{port}", daemon=True)
        self.thread.start()

    def accept_loop(self) -> None:
        while self.running:
            try:
                sock, peer = self.sock.accept()
            except OSError:
                return
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            with self.lock:
                if not self.running or len(self.conns) >= self.max_clients:
                    sock.close()
                    continue
                c = Connection(self, sock, peer)
                self.conns.append(c)
            c.start()

    def forget(self, c: Connection) -> None:
        with self.lock:
            if c in self.conns:
                self.conns.remove(c)

    def stop(self) -> None:
        self.running = False
        try:
            self.sock.shutdown(socket.SHUT_RDWR)    # Linux: close() alone doesn't wake accept(), and the port stays taken
        except OSError:
            pass                                    # macOS: ENOTCONN on a listening socket; close() wakes accept()
        try:
            self.sock.close()
        except OSError:
            pass
        with self.lock:
            conns = list(self.conns)
        for c in conns:
            c.close()
        self.thread.join(5)

"""The RFB server behind `arcdesk host` on macOS (Android execution plan 11.3), on any platform:
a scripted feed, and a small client here that decodes what it sends."""
import socket
import struct
import threading
import time
import zlib

import numpy as np
import pytest

from arcdesk import rfb_server as rs


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def frame(w=200, h=150, seed=1) -> np.ndarray:
    """Flat areas (solid ZRLE tiles) and noise (raw tiles); alpha 255 as ScreenCaptureKit gives."""
    rnd = np.random.default_rng(seed)
    f = np.zeros((h, w, 4), np.uint8)
    f[..., 3] = 255
    f[: h // 2, :, :3] = (30, 60, 90)
    f[h // 2:, :, :3] = rnd.integers(0, 256, (h - h // 2, w, 3), dtype=np.uint8)
    return f


class Client:
    def __init__(self, port, version=b"RFB 003.008\n", encodings=(rs.ZRLE, rs.ZLIB, rs.RAW), pf=None):
        self.s = socket.create_connection(("127.0.0.1", port), timeout=10)
        assert self.recv(12) == b"RFB 003.008\n"
        self.s.sendall(version)
        if version >= b"RFB 003.007\n":
            n = self.recv(1)[0]
            assert list(self.recv(n)) == [1]
            self.s.sendall(b"\x01")
            if version >= b"RFB 003.008\n":
                assert self.recv(4) == b"\0\0\0\0"
        else:
            assert struct.unpack(">I", self.recv(4))[0] == 1
        self.s.sendall(b"\x01")
        self.w, self.h = struct.unpack(">HH", self.recv(4))
        self.pf = rs.PixelFormat.unpack(self.recv(16))
        self.name = self.recv(struct.unpack(">I", self.recv(4))[0]).decode()
        if pf:
            self.s.sendall(b"\0\0\0\0" + pf.pack())
            self.pf = pf
        self.s.sendall(struct.pack(">BxH", 2, len(encodings)) + b"".join(struct.pack(">i", e) for e in encodings))
        self.fb = np.zeros((self.h, self.w, self.pf.bpp // 8), np.uint8)
        self.zlib, self.zrle = zlib.decompressobj(), zlib.decompressobj()

    def recv(self, n):
        b = bytearray()
        while len(b) < n:
            c = self.s.recv(n - len(b))
            if not c:
                raise EOFError
            b += c
        return bytes(b)

    def request(self, incremental=True, x=0, y=0, w=None, h=None):
        self.s.sendall(struct.pack(">BBHHHH", 3, int(incremental), x, y, w or self.w, h or self.h))

    def update(self):
        """Read one FramebufferUpdate into fb; returns its rectangles (x, y, w, h, encoding)."""
        assert self.recv(1) == b"\0"
        n = struct.unpack(">xH", self.recv(3))[0]
        rects = []
        bpp = self.pf.bpp // 8
        cp = self.pf.cpixel_bytes()
        for _ in range(n):
            x, y, w, h, enc = struct.unpack(">HHHHi", self.recv(12))
            rects.append((x, y, w, h, enc))
            if enc == rs.DESKTOP_SIZE:
                self.w, self.h = w, h
                self.fb = np.zeros((h, w, bpp), np.uint8)
            elif enc == rs.RAW:
                self.fb[y:y + h, x:x + w] = np.frombuffer(self.recv(w * h * bpp), np.uint8).reshape(h, w, bpp)
            elif enc == rs.ZLIB:
                data = self.zlib.decompress(self.recv(struct.unpack(">I", self.recv(4))[0]))
                self.fb[y:y + h, x:x + w] = np.frombuffer(data, np.uint8).reshape(h, w, bpp)
            elif enc == rs.ZRLE:
                data = memoryview(self.zrle.decompress(self.recv(struct.unpack(">I", self.recv(4))[0])))
                k = cp.stop - cp.start
                pos = 0
                for ty in range(0, h, rs.TILE):
                    for tx in range(0, w, rs.TILE):
                        th, tw = min(rs.TILE, h - ty), min(rs.TILE, w - tx)
                        sub = data[pos]
                        pos += 1
                        dst = self.fb[y + ty:y + ty + th, x + tx:x + tx + tw]
                        if sub == 1:
                            dst[..., cp] = np.frombuffer(data[pos:pos + k], np.uint8)
                            pos += k
                        else:
                            assert sub == 0
                            dst[..., cp] = np.frombuffer(data[pos:pos + th * tw * k], np.uint8).reshape(th, tw, k)
                            pos += th * tw * k
                assert pos == len(data)
            else:
                raise AssertionError(f"encoding {enc}")
        return rects

    def close(self):
        self.s.close()


class Recorder(rs.Input):
    def __init__(self):
        self.events = []

    def pointer(self, buttons, x, y):
        self.events.append(("pointer", buttons, x, y))

    def key(self, down, keysym):
        self.events.append(("key", down, keysym))


@pytest.fixture
def served():
    started = []

    def make(f=None, input=None):
        feed = rs.FrameFeed(200, 150)
        feed.publish(frame() if f is None else f)
        srv = rs.Server(feed, "ArcDesk Test", free_port(), input)
        started.append(srv)
        return feed, srv

    yield make
    for srv in started:
        srv.stop()


def rgb(fb):
    """A native-format client buffer as the feed's BGR."""
    return fb[..., :3]


@pytest.mark.parametrize("enc", [rs.ZRLE, rs.ZLIB, rs.RAW])
def test_a_full_frame_arrives_exactly_in_each_encoding(served, enc):
    feed, srv = served()
    c = Client(srv.port, encodings=(enc,))
    assert (c.w, c.h, c.name) == (200, 150, "ArcDesk Test")
    c.request(incremental=False)
    rects = c.update()
    assert [r[4] for r in rects] == [enc]
    assert np.array_equal(rgb(c.fb), feed.frame[..., :3])
    c.close()


def test_the_first_encoding_the_client_lists_that_the_server_has_is_used(served):
    _, srv = served()
    c = Client(srv.port, encodings=(7, rs.ZLIB, rs.ZRLE))       # Tight first: not served
    c.request(incremental=False)
    assert c.update()[0][4] == rs.ZLIB
    c.close()


def test_an_incremental_update_carries_only_the_changed_tiles(served):
    feed, srv = served()
    c = Client(srv.port)
    c.request(incremental=False)
    c.update()
    f = feed.frame.copy()
    f[10:20, 130:140, :3] = 255                       # inside the tile at column 2, row 0
    feed.publish(f)
    c.request()
    rects = c.update()
    assert [r[:4] for r in rects] == [(128, 0, 64, 64)]
    assert np.array_equal(rgb(c.fb), f[..., :3])
    c.close()


def test_nothing_is_sent_until_something_changes(served):
    feed, srv = served()
    c = Client(srv.port)
    c.request(incremental=False)
    c.update()
    feed.publish(feed.frame.copy())                   # a new frame with the same pixels
    c.request()
    c.s.settimeout(0.4)
    with pytest.raises(socket.timeout):
        c.recv(1)
    c.s.settimeout(10)
    f = feed.frame.copy()
    f[140:150, 190:200, :3] = 0
    feed.publish(f)
    assert [r[:4] for r in c.update()] == [(128, 128, 72, 22)]
    assert np.array_equal(rgb(c.fb), f[..., :3])
    c.close()


def test_back_to_back_requests_are_all_answered(served):
    feed, srv = served()
    c = Client(srv.port)
    c.request(incremental=False)
    c.update()
    f = feed.frame
    for i in range(60):
        f = f.copy()
        f[i % 150, (7 * i) % 200, :3] = (i, 255 - i, 7)
        feed.publish(f)
        c.request()
        c.update()
    assert np.array_equal(rgb(c.fb), f[..., :3])
    c.close()


@pytest.mark.parametrize("pf", [
    rs.PixelFormat(16, 16, True, True, 31, 63, 31, 11, 5, 0),       # RGB565, big-endian
    rs.PixelFormat(8, 8, False, True, 7, 7, 3, 0, 3, 6),             # BGR233
    rs.PixelFormat(32, 24, True, True, 255, 255, 255, 0, 8, 16),     # ABGR, big-endian
])
@pytest.mark.parametrize("enc", [rs.ZRLE, rs.RAW])
def test_other_pixel_formats_are_converted(served, pf, enc):
    feed, srv = served()
    c = Client(srv.port, encodings=(enc,), pf=pf)
    c.request(incremental=False)
    c.update()
    assert np.array_equal(c.fb, pf.pixels(feed.frame))
    # and the conversion itself, for one colour
    px = pf.pixels(np.array([[[0, 128, 255, 255]]], np.uint8)).tobytes()   # B, G, R = 0, 128, 255
    v = int.from_bytes(px, "big" if pf.big_endian else "little")
    assert ((v >> pf.rshift) & pf.rmax, (v >> pf.gshift) & pf.gmax, (v >> pf.bshift) & pf.bmax) == \
        (pf.rmax, (128 * pf.gmax + 127) // 255, 0)
    c.close()


def test_a_colour_map_format_closes_the_connection(served):
    _, srv = served()
    c = Client(srv.port, pf=rs.PixelFormat(8, 8, False, False, 0, 0, 0, 0, 0, 0))
    with pytest.raises((EOFError, ConnectionResetError, BrokenPipeError)):    # closed before or after the request
        c.request(incremental=False)
        c.update()


@pytest.mark.parametrize("version", [b"RFB 003.003\n", b"RFB 003.007\n"])
def test_older_clients_connect(served, version):
    feed, srv = served()
    c = Client(srv.port, version=version)
    c.request(incremental=False)
    c.update()
    assert np.array_equal(rgb(c.fb), feed.frame[..., :3])
    c.close()


def test_pointer_and_keys_reach_the_input(served):
    rec = Recorder()
    _, srv = served(input=rec)
    c = Client(srv.port)
    c.s.sendall(struct.pack(">BBHH", 5, 1, 10, 20) + struct.pack(">BBHH", 5, 0, 5000, 5000)
                + struct.pack(">BB2xI", 4, 1, 0x61) + struct.pack(">BB2xI", 4, 0, 0x61)
                + struct.pack(">B3xI", 6, 3) + b"abc")
    end = time.time() + 5
    while len(rec.events) < 4 and time.time() < end:
        time.sleep(0.01)
    assert rec.events == [("pointer", 1, 10, 20), ("pointer", 0, 199, 149), ("key", True, 0x61), ("key", False, 0x61)]
    c.close()


def test_a_new_size_is_announced_to_clients_that_take_desktop_size(served):
    feed, srv = served()
    c = Client(srv.port, encodings=(rs.ZRLE, rs.DESKTOP_SIZE))
    old = Client(srv.port, encodings=(rs.ZRLE,))
    for x in (c, old):
        x.request(incremental=False)
        x.update()
    bigger = frame(260, 170, seed=2)
    feed.publish(bigger)
    c.request()
    rects = c.update()
    assert rects[0] == (0, 0, 260, 170, rs.DESKTOP_SIZE)
    assert np.array_equal(rgb(c.fb), bigger[..., :3])
    old.request()
    with pytest.raises((EOFError, ConnectionResetError)):
        old.update()
    c.close()


def test_a_client_starts_the_feed_and_the_last_one_stops_it(served):
    calls = []

    class Feed(rs.FrameFeed):
        def start(self):
            calls.append("start")

        def stop(self):
            calls.append("stop")

    feed = Feed(200, 150)
    feed.publish(frame())
    srv = rs.Server(feed, "x", free_port())
    try:
        a, b = Client(srv.port), Client(srv.port)
        assert calls == ["start"]
        a.close()
        b.close()
        end = time.time() + 5
        while calls != ["start", "stop"] and time.time() < end:
            time.sleep(0.01)
        assert calls == ["start", "stop"]
    finally:
        srv.stop()


def test_stopping_closes_clients_and_frees_the_port(served):
    _, srv = served()
    c = Client(srv.port)
    srv.stop()
    with pytest.raises((EOFError, ConnectionResetError, OSError)):
        c.request(incremental=False)
        c.update()
    again = rs.Server(rs.FrameFeed(1, 1), "again", srv.port)    # nothing holds the port
    again.stop()


def test_it_listens_on_this_machine_only(served):
    _, srv = served()
    assert srv.sock.getsockname()[0] == "127.0.0.1"


def test_dirty_rectangles_merge_runs_and_rows():
    a = np.zeros((300, 300, 4), np.uint8)
    b = a.copy()
    b[0, 0] = 1                     # tile (0, 0)
    b[0, 70] = 1                    # tile (1, 0): one run with the first
    b[100, 0] = 1                   # tile (0, 1)
    b[100, 70] = 1                  # tile (1, 1): the same run, so it merges down
    b[299, 299] = 1                 # the clipped corner tile
    assert rs.dirty_rects(a, b, 0, 0, 300, 300) == [(0, 0, 128, 128), (256, 256, 44, 44)]
    assert rs.dirty_rects(a, a, 0, 0, 300, 300) == []
    assert rs.dirty_rects(a, b, 64, 64, 300, 300) == [(64, 64, 64, 64), (256, 256, 44, 44)]


def test_threads_end_with_the_server(served):
    before = threading.active_count()
    _, srv = served()
    c = Client(srv.port)
    c.request(incremental=False)
    c.update()
    srv.stop()
    c.close()
    end = time.time() + 5
    while threading.active_count() > before and time.time() < end:
        time.sleep(0.01)
    assert threading.active_count() <= before

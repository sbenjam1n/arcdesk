"""XREAL (Nreal) Air family: IMU over the vendor HID interface. EXPERIMENTAL.

Protocol as documented by the open-source nrealAirLinuxDriver / ar-drivers-rs
projects (not verified on hardware by ArcDesk's author — if the scene moves
the wrong way, run `arcdesk calibrate`, which works out the axis mapping).

  VID 0x3318; IMU on HID interface 3.
  host -> glasses: AA <crc32 le> <len le16> <msgid> <data...>
                   crc32 over (len, msgid, data); len = 3 + len(data)
                   msgid 0x19 data 01 = start IMU stream (00 = stop)
  glasses -> host IMU packet (64 bytes, ~1000 Hz):
     0  01 02 signature          2  temperature (2)
     4  u64 timestamp (ns)       12 gyro  multiplier (i16) + divisor (i32) + x,y,z (i24)
     27 accel multiplier (i16) + divisor (i32) + x,y,z (i24)
     42 mag (ignored)
  gyro  = raw * mult / div  [deg/s]
  accel = raw * mult / div  [g]
"""
from __future__ import annotations

import logging
import math
import struct
import threading
import time
import zlib

from ..fusion import G, ImuSample
from .base import TrackingDevice

log = logging.getLogger("arcdesk.xreal")

VID = 0x3318
PIDS = {0x0424: "Air", 0x0428: "Air 2", 0x0432: "Air 2 Pro", 0x0426: "Air 2 Ultra", 0x0435: "One"}
IMU_INTERFACE = 3
MSG_START_IMU = 0x19
DEG = math.pi / 180.0


def find():
    import hid
    return [d for d in hid.enumerate(VID, 0) if d.get("interface_number") == IMU_INTERFACE]


def build_command(msgid: int, data: bytes) -> bytes:
    body = struct.pack("<HB", 3 + len(data), msgid) + data
    crc = zlib.crc32(body) & 0xFFFFFFFF
    pkt = b"\xaa" + struct.pack("<I", crc) + body
    return pkt + bytes(64 - len(pkt))


def _i24(b: bytes, o: int) -> int:
    v = b[o] | (b[o + 1] << 8) | (b[o + 2] << 16)
    return v - (1 << 24) if v & 0x800000 else v


def parse_imu(b: bytes):
    """Returns (timestamp_ns, gyro_dps xyz, accel_g xyz) or None."""
    if len(b) < 64 or b[0] != 0x01 or b[1] != 0x02:
        return None
    ts = struct.unpack_from("<Q", b, 4)[0]
    gm, gd = struct.unpack_from("<hi", b, 12)
    am, ad = struct.unpack_from("<hi", b, 27)
    if gd == 0 or ad == 0:
        return None
    gyro = tuple(_i24(b, 18 + 3 * i) * gm / gd for i in range(3))
    accel = tuple(_i24(b, 33 + 3 * i) * am / ad for i in range(3))
    return ts, gyro, accel


class XrealAir(TrackingDevice):
    name = "xreal"

    def __init__(self, *a, **kw):
        super().__init__(*a, **kw)
        self._dev = None
        self._lock = threading.Lock()
        self._last_ts = None

    def _run(self) -> None:
        import hid
        while not self._stop.is_set():
            devs = find()
            if not devs:
                self.connected = False
                self._stop.wait(1.0)
                continue
            d = hid.device()
            try:
                d.open_path(devs[0]["path"])
            except OSError as e:
                log.warning("cannot open XREAL IMU (%s); on Linux install the udev rule", e)
                self._stop.wait(2.0)
                continue
            self.info = {"model": "XREAL " + PIDS.get(devs[0]["product_id"], hex(devs[0]["product_id"])),
                         "experimental": True}
            with self._lock:
                self._dev = d
            d.write(b"\x00" + build_command(MSG_START_IMU, b"\x01"))
            self.connected = True
            self._event("connected", **self.info)
            last = time.perf_counter()
            try:
                while not self._stop.is_set():
                    r = d.read(64, 200)
                    now = time.perf_counter()
                    if not r:
                        if now - last > 1.5:
                            d.write(b"\x00" + build_command(MSG_START_IMU, b"\x01"))
                            last = now
                        continue
                    p = parse_imu(bytes(r))
                    if p is None:
                        continue
                    last = now
                    ts, g, a = p
                    dt = 0.001 if self._last_ts is None else max(0.0, (ts - self._last_ts) / 1e9)
                    self._last_ts = ts
                    self._emit_sample(ImuSample(gyro=tuple(v * DEG for v in g), accel=tuple(v * G for v in a),
                                                dt=dt, t_host=now))
            except (OSError, ValueError) as e:
                log.info("XREAL read error (%s); reconnecting", e)
            finally:
                with self._lock:
                    try:
                        if self._stop.is_set():
                            d.write(b"\x00" + build_command(MSG_START_IMU, b"\x00"))
                        d.close()
                    except Exception:
                        pass
                    self._dev = None
                self.connected = False
                self._event("disconnected")

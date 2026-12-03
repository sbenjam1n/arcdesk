"""RayNeo (TCL) Air-series glasses: vendor HID protocol.

USB VID 0x1BBB / PID 0xAF50 (Air 2 / 2s / 3s / 3s Pro / 4 Pro share it).
One vendor HID interface (usage page 0xFF00), 64-byte reports, no report IDs.

  host -> glasses : 66 <cmd> <value> <payload...>        (zero padded to 64)
  glasses -> host : 99 <type> ...

  cmd 0x00 device info   0x01 IMU on    0x02 IMU off
      0x06 3D SBS mode   0x07 2D mode   0x20 60 Hz    0x21 120 Hz

  type 0x65 IMU frame (little endian):
      4  float[3] accel m/s^2       16 float[3] gyro deg/s
      28 float temperature C        32,36,52 float magnetometer
      40 u32 tick (100 us)          44 float proximity   48 float light
  type 0xC8 ack / notification; byte 8 is the code
      (0x41 sleep, 0x42 wake, 0x49/0x59 button, 0x51/0x52 volume,
       0x09 brightness, 0x54 wheel press, 0x57 wheel long, 0x22 wheel double)

Body axes: x right, y up, z towards the face (reads ~+9.8 on y when level).
Protocol notes cross-checked with verncat/RayNeo-Air-3S-Pro-OpenVR,
Fuut4/rayneo-pin and MegaBadCoder/hovera (all MIT) and verified on an
Air-series unit (firmware "Feb 18 2025", 500 Hz IMU).
"""
from __future__ import annotations

import logging
import math
import re
import struct
import threading
import time

from ..fusion import ImuSample
from .base import TrackingDevice

log = logging.getLogger("arcdesk.rayneo")

VID = 0x1BBB
PIDS = (0xAF50,)

CMD_INFO, CMD_IMU_ON, CMD_IMU_OFF = 0x00, 0x01, 0x02
CMD_3D, CMD_2D = 0x06, 0x07
CMD_60HZ, CMD_120HZ = 0x20, 0x21

TYPE_IMU, TYPE_ACK = 0x65, 0xC8
NOTIFY = {
    0x41: "sleep",
    0x42: "wake",
    0x49: "button",
    0x59: "button",
    0x51: "volume_down",
    0x52: "volume_up",
    0x09: "brightness",
    0x54: "wheel",
    0x57: "wheel_long",
    0x22: "wheel_double",
}
DEG = math.pi / 180.0


def find():
    import hid
    out = []
    for d in hid.enumerate(VID, 0):
        if d["product_id"] in PIDS or d.get("usage_page") == 0xFF00:
            out.append(d)
    return out


class RayNeo(TrackingDevice):
    name = "rayneo"

    def __init__(self, *a, worn_threshold: float = 8000.0, **kw):
        super().__init__(*a, **kw)
        self._dev = None
        self._wlock = threading.Lock()
        self._last_tick = None
        self.worn_threshold = worn_threshold
        self.worn = None
        self.proximity = float("nan")
        self.temperature = float("nan")

    # ----------------------------------------------------------- commands
    def send(self, cmd: int, value: int = 0, payload: bytes = b"") -> bool:
        frame = bytes([0x66, cmd & 0xFF, value & 0xFF]) + payload[:61]
        frame += bytes(64 - len(frame))
        with self._wlock:
            if self._dev is None:
                return False
            try:
                # hidapi wants the report id (0) first when there are none
                return self._dev.write(b"\x00" + frame) > 0
            except Exception as e:
                log.warning("write failed: %s", e)
                return False

    def set_stereo(self, on: bool) -> bool:
        return self.send(CMD_3D if on else CMD_2D)

    def set_refresh(self, hz: int) -> bool:
        return self.send(CMD_120HZ if hz >= 90 else CMD_60HZ)

    # ------------------------------------------------------------- reader
    def _open(self):
        import hid
        devs = find()
        if not devs:
            return None
        d = hid.device()
        d.open_path(devs[0]["path"])
        d.set_nonblocking(False)
        self.info = {
            "model": "RayNeo " + (devs[0].get("product_string") or "glasses"),
            "manufacturer": devs[0].get("manufacturer_string"),
            "pid": hex(devs[0]["product_id"]),
        }
        return d

    def _run(self) -> None:
        backoff = 0.5
        while not self._stop.is_set():
            try:
                dev = self._open()
            except Exception as e:
                log.debug("open failed: %s", e)
                dev = None
            if dev is None:
                if self.connected:
                    self.connected = False
                    self._event("disconnected")
                self._stop.wait(backoff)
                backoff = min(3.0, backoff * 1.5)
                continue
            backoff = 0.5
            with self._wlock:
                self._dev = dev
            self.connected = True
            self._last_tick = None
            self.send(CMD_INFO)
            self.send(CMD_IMU_ON)
            self._event("connected", **self.info)
            last_data = time.perf_counter()
            try:
                while not self._stop.is_set():
                    r = dev.read(64, 200)
                    now = time.perf_counter()
                    if not r:
                        if now - last_data > 1.5:
                            # IMU went quiet (sleep / replug): poke it again
                            self.send(CMD_IMU_ON)
                            last_data = now
                        continue
                    last_data = now
                    self._handle(bytes(r), now)
            except (OSError, IOError, ValueError) as e:
                log.info("glasses read error (%s); reconnecting", e)
            finally:
                with self._wlock:
                    if self._stop.is_set():
                        try:
                            dev.write(b"\x00" + bytes([0x66, CMD_IMU_OFF]) + bytes(62))
                        except Exception:
                            pass
                    try:
                        dev.close()
                    except Exception:
                        pass
                    self._dev = None
                self.connected = False
                self._event("disconnected")

    def _handle(self, b: bytes, now: float) -> None:
        if len(b) < 64 or b[0] != 0x99:
            return
        kind = b[1]
        if kind == TYPE_IMU:
            ax, ay, az, gx, gy, gz, temp = struct.unpack_from("<7f", b, 4)
            tick, prox = struct.unpack_from("<If", b, 40)
            if self._last_tick is None:
                dt = 0.002
            else:
                dt = ((tick - self._last_tick) & 0xFFFFFFFF) / 10000.0
            self._last_tick = tick
            self.temperature = temp
            self.proximity = prox
            self._update_worn(prox)
            self._emit_sample(ImuSample(
                gyro=(gx * DEG, gy * DEG, gz * DEG),
                accel=(ax, ay, az),
                dt=dt, t_host=now, temperature=temp, proximity=prox))
        elif kind == TYPE_ACK:
            code = b[8]
            if code in NOTIFY:
                self._event(NOTIFY[code], code=code)
            elif code == CMD_INFO and not self.info.get("firmware"):
                self._parse_info(b)
            else:
                log.debug("ack 0x%02x: %s", code, b[:24].hex())

    def _parse_info(self, b: bytes) -> None:
        text = b[4:].decode("ascii", "replace")
        m = re.search(r"[A-Z][a-z]{2} +\d{1,2} \d{4}", text)
        if m:
            self.info["firmware"] = m.group(0)
        words = re.findall(r"[A-Za-z0-9]{4,}", text)
        if words:
            self.info["ids"] = words[:3]

    def _update_worn(self, prox: float) -> None:
        if not self.worn_threshold or math.isnan(prox):
            return
        worn = prox >= self.worn_threshold
        if worn != self.worn:
            prev, self.worn = self.worn, worn
            if prev is not None:
                self._event("worn" if worn else "removed", proximity=prox)

    def status(self) -> dict:
        st = super().status()
        st.update(temperature=round(self.temperature, 1) if not math.isnan(self.temperature) else None,
                  proximity=self.proximity if not math.isnan(self.proximity) else None,
                  worn=self.worn)
        return st

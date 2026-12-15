"""ADIM: ArcDesk's head-tracking sample format (recordings, the IMU bridge, add-on sensors).

Spec: docs/adim-format.md. Shared with the Android app (android/core), so keep the two in step.

  header  "ADIM" u16 version u16 flags u32 meta_len  meta (UTF-8 JSON)
  frame   u8 kind  u8 payload_len  u64 t_device_ns  payload
          1 imu          6 x f32   gyro xyz rad/s, accel xyz m/s^2   (body: x right, y up, z towards the face)
          2 orientation  5 x f32   quaternion w x y z, confidence
          3 position     4 x f32   x y z metres, confidence
          4 clock        u64       sender's monotonic clock (ns) at t_device_ns
          5 ping         u64       client clock (ns)                (bridge: client -> server)
          6 pong         2 x u64   client clock echoed, server clock (bridge: server -> client)
  all little-endian; unknown kinds are skipped using payload_len.
"""
from __future__ import annotations

import json
import struct
from dataclasses import dataclass
from typing import Iterable, Iterator, List, Optional, Tuple

MAGIC = b"ADIM"
VERSION = 1

IMU, ORIENTATION, POSITION, CLOCK, PING, PONG = 1, 2, 3, 4, 5, 6
KIND_NAMES = {IMU: "imu", ORIENTATION: "orientation", POSITION: "position",
              CLOCK: "clock", PING: "ping", PONG: "pong"}
_PAYLOAD = {IMU: "<6f", ORIENTATION: "<5f", POSITION: "<4f", CLOCK: "<Q", PING: "<Q", PONG: "<QQ"}
_HEAD = struct.Struct("<4sHHI")
_FRAME = struct.Struct("<BBQ")

DEFAULT_META = {
    "axes": "x right, y up, z towards the face",
    "units": {"gyro": "rad/s", "accel": "m/s^2", "position": "m", "time": "ns"},
}


@dataclass(frozen=True)
class Frame:
    kind: int
    t_ns: int
    values: tuple

    @property
    def name(self) -> str:
        return KIND_NAMES.get(self.kind, f"kind{self.kind}")


def encode_header(meta: Optional[dict] = None, flags: int = 0) -> bytes:
    m = dict(DEFAULT_META)
    m.update(meta or {})
    blob = json.dumps(m, separators=(",", ":"), sort_keys=True).encode()
    return _HEAD.pack(MAGIC, VERSION, flags, len(blob)) + blob


def encode_frame(kind: int, t_ns: int, *values) -> bytes:
    fmt = _PAYLOAD[kind]
    payload = struct.pack(fmt, *values)
    return _FRAME.pack(kind, len(payload), int(t_ns)) + payload


def imu_frame(t_ns: int, gyro, accel) -> bytes:
    return encode_frame(IMU, t_ns, *gyro, *accel)


class Decoder:
    """Incremental decoder: feed() bytes as they arrive, get back complete frames.

    The header must come first; `meta` is set once it has been read.
    """

    def __init__(self) -> None:
        self._buf = bytearray()
        self.meta: Optional[dict] = None
        self.version: Optional[int] = None
        self.flags = 0

    def feed(self, data: bytes) -> List[Frame]:
        self._buf += data
        out: List[Frame] = []
        if self.meta is None:
            if len(self._buf) < _HEAD.size:
                return out
            magic, version, flags, n = _HEAD.unpack_from(self._buf)
            if magic != MAGIC:
                raise ValueError("not an ADIM stream (bad magic)")
            if version > VERSION:
                raise ValueError(f"ADIM version {version} is newer than supported ({VERSION})")
            if len(self._buf) < _HEAD.size + n:
                return out
            self.meta = json.loads(bytes(self._buf[_HEAD.size:_HEAD.size + n]).decode())
            self.version, self.flags = version, flags
            del self._buf[:_HEAD.size + n]
        pos = 0
        while len(self._buf) - pos >= _FRAME.size:
            kind, plen, t_ns = _FRAME.unpack_from(self._buf, pos)
            end = pos + _FRAME.size + plen
            if end > len(self._buf):
                break
            fmt = _PAYLOAD.get(kind)
            if fmt is not None and struct.calcsize(fmt) == plen:
                out.append(Frame(kind, t_ns, struct.unpack_from(fmt, self._buf, pos + _FRAME.size)))
            # unknown kind or unexpected size: skip it (forward compatibility)
            pos = end
        del self._buf[:pos]
        return out


def read(path) -> Tuple[dict, List[Frame]]:
    """Read a whole .adim (binary) or .jsonl recording."""
    path = str(path)
    if path.endswith(".jsonl"):
        return read_jsonl(path)
    d = Decoder()
    with open(path, "rb") as f:
        frames = d.feed(f.read())
    if d.meta is None:
        raise ValueError(f"{path}: truncated ADIM header")
    return d.meta, frames


class Writer:
    """Write a recording; binary by default, JSON lines if the name ends in .jsonl."""

    def __init__(self, path, meta: Optional[dict] = None):
        self.path = str(path)
        self.jsonl = self.path.endswith(".jsonl")
        self._f = open(self.path, "w" if self.jsonl else "wb")
        if self.jsonl:
            m = dict(DEFAULT_META)
            m.update(meta or {})
            self._f.write(json.dumps({"adim": VERSION, "meta": m}, sort_keys=True) + "\n")
        else:
            self._f.write(encode_header(meta))
        self.count = 0

    def write(self, kind: int, t_ns: int, *values) -> None:
        if self.jsonl:
            self._f.write(json.dumps({"k": KIND_NAMES[kind], "t": int(t_ns),
                                      "v": [float(v) if kind in (IMU, ORIENTATION, POSITION) else int(v)
                                            for v in values]}) + "\n")
        else:
            self._f.write(encode_frame(kind, t_ns, *values))
        self.count += 1

    def imu(self, t_ns: int, gyro, accel) -> None:
        self.write(IMU, t_ns, *gyro, *accel)

    def close(self) -> None:
        self._f.close()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()


def read_jsonl(path) -> Tuple[dict, List[Frame]]:
    names = {v: k for k, v in KIND_NAMES.items()}
    meta: dict = {}
    frames: List[Frame] = []
    with open(path) as f:
        for i, line in enumerate(f):
            line = line.strip()
            if not line:
                continue
            o = json.loads(line)
            if i == 0 and "adim" in o:
                meta = o.get("meta", {})
                continue
            kind = names[o["k"]]
            vals = tuple(o["v"])
            if kind in (IMU, ORIENTATION, POSITION):
                # same precision as the binary form, so both read back identically
                vals = struct.unpack(_PAYLOAD[kind], struct.pack(_PAYLOAD[kind], *vals))
            frames.append(Frame(kind, int(o["t"]), vals))
    return meta, frames


def imu_samples(frames: Iterable[Frame], nominal_dt: float = 0.002) -> Iterator:
    """IMU frames -> fusion.ImuSample, with dt from device timestamps and t_host on the device clock."""
    from .fusion import ImuSample
    prev = None
    for fr in frames:
        if fr.kind != IMU:
            continue
        dt = nominal_dt if prev is None else (fr.t_ns - prev) / 1e9
        prev = fr.t_ns
        v = fr.values
        yield ImuSample(gyro=(v[0], v[1], v[2]), accel=(v[3], v[4], v[5]), dt=dt, t_host=fr.t_ns / 1e9)

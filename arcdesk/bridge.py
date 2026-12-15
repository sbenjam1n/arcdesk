"""Stream live head-tracking samples to other programs (the Android app in the emulator, tests).

`arcdesk imu-bridge` serves an ADIM stream (docs/adim-format.md) over TCP:
  * the header, then one IMU frame per sample on the device clock,
  * a clock frame about once a second (device time <-> this machine's monotonic clock),
  * a pong for every ping a client sends, so clients can measure round-trip time and clock offset.

For the Android emulator: `adb reverse tcp:7701 tcp:7701`, then the app connects to 127.0.0.1:7701.
"""
from __future__ import annotations

import logging
import socket
import threading
import time
from typing import List, Optional

from . import adim
from .fusion import ImuSample

log = logging.getLogger("arcdesk.bridge")


class ImuBridge:
    def __init__(self, host: str = "127.0.0.1", port: int = 7701, meta: Optional[dict] = None):
        self.host, self.port = host, port
        self.meta = dict(meta or {})
        self._clients: List[socket.socket] = []
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._srv: Optional[socket.socket] = None
        self._t_dev_ns = 0
        self._last_clock = 0.0
        self.sent = 0

    # ------------------------------------------------------------ lifecycle
    def start(self) -> int:
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((self.host, self.port))
        srv.listen(4)
        srv.settimeout(0.2)
        self._srv = srv
        self.port = srv.getsockname()[1]
        threading.Thread(target=self._accept_loop, name="imu-bridge-accept", daemon=True).start()
        log.info("IMU bridge on %s:%d", self.host, self.port)
        return self.port

    def stop(self) -> None:
        self._stop.set()
        with self._lock:
            for c in self._clients:
                try:
                    c.close()
                except OSError:
                    pass
            self._clients.clear()
        if self._srv:
            self._srv.close()

    @property
    def clients(self) -> int:
        with self._lock:
            return len(self._clients)

    # ------------------------------------------------------------ networking
    def _accept_loop(self) -> None:
        while not self._stop.is_set():
            try:
                conn, addr = self._srv.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            conn.settimeout(1.0)
            try:
                conn.sendall(adim.encode_header(self.meta) + self._clock_frame())
            except OSError:
                conn.close()
                continue
            with self._lock:
                self._clients.append(conn)
            log.info("bridge client connected: %s:%d", *addr[:2])
            threading.Thread(target=self._client_reader, args=(conn,), name="imu-bridge-client",
                             daemon=True).start()

    def _client_reader(self, conn: socket.socket) -> None:
        """Answer pings; anything else from the client is ignored."""
        buf = bytearray()
        while not self._stop.is_set():
            try:
                data = conn.recv(4096)
            except socket.timeout:
                continue
            except OSError:
                break
            if not data:
                break
            buf += data
            while len(buf) >= 18:            # frame header (10) + ping payload (8)
                kind, plen = buf[0], buf[1]
                if len(buf) < 10 + plen:
                    break
                if kind == adim.PING and plen == 8:
                    client_ns = int.from_bytes(buf[10:18], "little")
                    self._send(conn, adim.encode_frame(adim.PONG, self._t_dev_ns, client_ns, time.monotonic_ns()))
                del buf[:10 + plen]
        self._drop(conn)

    def _send(self, conn: socket.socket, data: bytes) -> bool:
        try:
            conn.sendall(data)
            return True
        except OSError:
            self._drop(conn)
            return False

    def _drop(self, conn: socket.socket) -> None:
        with self._lock:
            if conn in self._clients:
                self._clients.remove(conn)
                log.info("bridge client disconnected")
        try:
            conn.close()
        except OSError:
            pass

    def _clock_frame(self) -> bytes:
        return adim.encode_frame(adim.CLOCK, self._t_dev_ns, time.monotonic_ns())

    # ------------------------------------------------------------ samples
    def on_sample(self, s: ImuSample) -> None:
        """Tracker callback (reader thread)."""
        self._t_dev_ns += int(round(s.dt * 1e9))
        data = adim.imu_frame(self._t_dev_ns, s.gyro, s.accel)
        now = time.monotonic()
        if now - self._last_clock >= 1.0:
            self._last_clock = now
            data += self._clock_frame()
        with self._lock:
            clients = list(self._clients)
        for c in clients:
            self._send(c, data)
        self.sent += 1

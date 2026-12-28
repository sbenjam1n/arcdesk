"""Probe macOS Screen Sharing for execution plan 2.4 (spike S4): what does it serve?

Run on the Mac, with or without `arcdesk host` running. It:
  1. reads the greeting on 127.0.0.1:5900 (protocol version, security types);
  2. logs in with the VNC password (security type 2, "VNC viewers may control screen with
     password"), read from a login-Keychain item and never printed;
  3. checks which of 5901-5910 answer while that session is open;
  4. asks for the ExtendedDesktopSize screen list;
  5. samples the whole framebuffer (every 16th row and pixel) into thumb.png and prints a map,
     one cell per 128x128 pixels: '#' where any sample is not black.

Save the password once:  security add-generic-password -a "$USER" -s VNC -w
Remove it afterwards:    security delete-generic-password -s VNC
Usage: python scripts/probe_screen_sharing.py [--out DIR] [--service VNC] [--account $USER]
"""
from __future__ import annotations

import argparse
import getpass
import socket
import struct
import subprocess
import sys
import time
import zlib
from pathlib import Path

HOST, PORT = "127.0.0.1", 5900


def recv_exact(s: socket.socket, n: int) -> bytes:
    b = bytearray()
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c:
            raise EOFError(f"closed after {len(b)} of {n} bytes")
        b += c
    return bytes(b)


def keychain_password(service: str, account: str) -> bytes:
    r = subprocess.run(["security", "find-generic-password", "-s", service, "-a", account, "-w"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        sys.exit(f"no login-Keychain item for service {service!r}, account {account!r}")
    return r.stdout.rstrip("\n").encode("latin-1")


def vnc_response(password: bytes, challenge: bytes) -> bytes:
    """RFB type 2: DES-ECB of the challenge, keyed by the password with each byte's bits reversed."""
    key = bytes(int(f"{b:08b}"[::-1], 2) for b in (password + bytes(8))[:8])
    # The system LibreSSL still has DES; Homebrew's OpenSSL 3 moved it to a legacy provider.
    r = subprocess.run(["/usr/bin/openssl", "enc", "-des-ecb", "-nopad", "-K", key.hex()],
                       input=challenge, capture_output=True)
    if r.returncode != 0 or len(r.stdout) != 16:
        sys.exit("DES with /usr/bin/openssl failed: " + r.stderr.decode(errors="replace")[:200])
    return r.stdout


def open_ports(first: int = 5901, last: int = 5910) -> list[int]:
    found = []
    for p in range(first, last + 1):
        try:
            socket.create_connection((HOST, p), timeout=0.5).close()
            found.append(p)
        except OSError:
            pass
    return found


def write_png(path: Path, w: int, h: int, rows: list[bytes]) -> None:
    def chunk(t: bytes, d: bytes) -> bytes:
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(b"".join(b"\x00" + r for r in rows), 6))
                     + chunk(b"IEND", b""))


class Session:
    def __init__(self, password: bytes):
        self.s = s = socket.create_connection((HOST, PORT), timeout=45)
        self.version = recv_exact(s, 12)
        s.sendall(b"RFB 003.008\n")
        self.types = list(recv_exact(s, recv_exact(s, 1)[0]))
        if 2 not in self.types:
            sys.exit(f"no VNC password login offered (security types {self.types})")
        s.sendall(bytes([2]))
        s.sendall(vnc_response(password, recv_exact(s, 16)))
        if struct.unpack(">I", recv_exact(s, 4))[0] != 0:
            n = struct.unpack(">I", recv_exact(s, 4))[0]
            sys.exit(f"login refused: {recv_exact(s, n).decode(errors='replace')}")
        s.sendall(b"\x01")  # shared
        self.w, self.h = struct.unpack(">HH", recv_exact(s, 4))
        recv_exact(s, 16)
        self.name = recv_exact(s, struct.unpack(">I", recv_exact(s, 4))[0]).decode(errors="replace")
        # 32-bit little-endian true colour (blue, green, red, pad), and Raw only.
        s.sendall(struct.pack(">BxxxBBBBHHHBBBxxx", 0, 32, 24, 0, 1, 255, 255, 255, 16, 8, 0))
        encodings = [0, -308, -223]  # Raw, ExtendedDesktopSize, DesktopSize
        s.sendall(struct.pack(">BxH", 2, len(encodings)) + b"".join(struct.pack(">i", e) for e in encodings))
        self.screens: list[tuple] | None = None

    def region(self, x: int, y: int, w: int, h: int) -> bytes:
        """One non-incremental update of a region, as BGRX bytes."""
        s = self.s
        s.sendall(struct.pack(">BBHHHH", 3, 0, x, y, w, h))
        buf, got = bytearray(w * h * 4), 0
        while got < w * h:
            kind = recv_exact(s, 1)[0]
            if kind == 2:  # bell
                continue
            if kind == 3:  # cut text
                recv_exact(s, 3)
                recv_exact(s, struct.unpack(">I", recv_exact(s, 4))[0])
                continue
            if kind != 0:
                raise RuntimeError(f"unexpected server message {kind}")
            for _ in range(struct.unpack(">xH", recv_exact(s, 3))[0]):
                rx, ry, rw, rh, enc = struct.unpack(">HHHHi", recv_exact(s, 12))
                if enc == 0:
                    data = recv_exact(s, rw * rh * 4)
                    for row in range(rh):
                        o = ((ry - y + row) * w + (rx - x)) * 4
                        buf[o:o + rw * 4] = data[row * rw * 4:(row + 1) * rw * 4]
                    got += rw * rh
                elif enc == -308:
                    n = recv_exact(s, 4)[0]
                    self.screens = [struct.unpack(">IHHHHI", recv_exact(s, 16)) for _ in range(n)]
                elif enc == -223:
                    self.w, self.h = rw, rh
                else:
                    raise RuntimeError(f"unexpected encoding {enc}")
        return bytes(buf)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--out", default=".", help="where to write thumb.png")
    ap.add_argument("--service", default="VNC", help="login-Keychain item's service")
    ap.add_argument("--account", default=getpass.getuser(), help="login-Keychain item's account")
    a = ap.parse_args()

    v = Session(keychain_password(a.service, a.account))
    print(f"greeting {v.version.decode().strip()}, security types {v.types}")
    print(f"logged in: framebuffer {v.w}x{v.h}, desktop name {v.name!r}")
    print("ports 5901-5910 answering while logged in:", open_ports() or "none")

    v.region(0, 0, 16, 16)
    if v.screens:
        print(f"ExtendedDesktopSize: {len(v.screens)} screens")
        for sid, x, y, w, h, _ in v.screens:
            print(f"  screen {sid:#x} at {x},{y} size {w}x{h}")
    else:
        print("no ExtendedDesktopSize screen list")

    t0 = time.time()
    rows = []
    for y in range(0, v.h, 16):
        line = v.region(0, y, v.w, 1)
        rows.append(bytes(c for k in range(0, v.w * 4, 64) for c in (line[k + 2], line[k + 1], line[k])))
    v.s.close()
    tw = len(rows[0]) // 3
    out = Path(a.out) / "thumb.png"
    write_png(out, tw, len(rows), rows)
    lit = sum(1 for r in rows for k in range(0, len(r), 3) if any(r[k:k + 3]))
    print(f"sampled {tw}x{len(rows)} pixels in {time.time() - t0:.1f}s: {lit} not black; saved {out}")
    for cy in range(0, len(rows), 8):
        cells = "".join(
            "#" if any(any(rows[yy][xx * 3:xx * 3 + 3]) for yy in range(cy, min(cy + 8, len(rows)))
                       for xx in range(cx, min(cx + 8, tw))) else "."
            for cx in range(0, tw, 8))
        print(f"{cy * 16:5d} {cells}")


if __name__ == "__main__":
    main()

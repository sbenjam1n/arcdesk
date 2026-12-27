"""Linux displays: virtual monitors + capture, X11 and Wayland.

X11
  * virtual monitor = a real VIRTUAL* RandR output if the driver has one (intel,
    some modesetting setups), otherwise the screen framebuffer is enlarged and a
    RandR 1.5 monitor is declared on the new area (`xrandr --fb` + `--setmonitor`;
    the classic "VNC second screen" trick). Window managers maximize/snap to it.
  * capture = MIT-SHM of that region + XFixes cursor.
  * everything is undone on exit (`arcdesk restore` after a crash).
Wayland
  * virtual monitor + capture = xdg-desktop-portal ScreenCast, VIRTUAL source
    (GNOME 44+, KDE Plasma 6+), streamed over PipeWire.
"""
from __future__ import annotations

import glob
import json
import logging
import os
import re
import shutil
import subprocess

from ..capture.testpattern import TestPattern
from ..config import Config, ScreenConfig, config_dir

log = logging.getLogger("arcdesk.displays")
STATE = config_dir() / "x11-restore.json"


def session_type() -> str:
    if os.environ.get("WAYLAND_DISPLAY") and os.environ.get("XDG_SESSION_TYPE", "wayland") != "x11":
        return "wayland"
    if os.environ.get("DISPLAY"):
        return "x11"
    return "none"


# ------------------------------------------------------------------ EDID helpers
def edid_name(edid: bytes) -> str:
    """Monitor name (descriptor 0xFC) + manufacturer id from an EDID blob."""
    if len(edid) < 128:
        return ""
    m = (edid[8] << 8) | edid[9]
    mfg = "".join(chr(((m >> s) & 0x1F) + 64) for s in (10, 5, 0))
    name = ""
    for off in (54, 72, 90, 108):
        d = edid[off:off + 18]
        if d[0] == 0 and d[1] == 0 and d[3] == 0xFC:
            name = d[5:18].split(b"\n")[0].decode("ascii", "replace").strip()
    return f"{mfg} {name}".strip()


def sysfs_connectors() -> dict:
    """connector name (e.g. DP-1) -> EDID description, for connected outputs."""
    out = {}
    for path in glob.glob("/sys/class/drm/card*-*/edid"):
        try:
            data = open(path, "rb").read()
        except OSError:
            continue
        if not data:
            continue
        conn = os.path.basename(os.path.dirname(path)).split("-", 1)[1]
        out[conn] = edid_name(data)
    return out


# ----------------------------------------------------------------- xrandr helpers
def xrandr(*args: str, check: bool = True) -> str:
    if not shutil.which("xrandr"):
        raise RuntimeError("xrandr not found (install x11-xserver-utils / xorg-xrandr)")
    r = subprocess.run(["xrandr", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f"xrandr {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout


_GEOM = re.compile(r"(\d+)x(\d+)\+(-?\d+)\+(-?\d+)")


def parse_xrandr(text: str) -> dict:
    """Parse `xrandr --query --verbose` (or plain --query) output."""
    info = {"screen": None, "max": None, "outputs": []}
    cur = None
    edid_hex = None
    for line in text.splitlines():
        m = re.match(r"Screen \d+: minimum .*current (\d+) x (\d+), maximum (\d+) x (\d+)", line)
        if m:
            info["screen"] = (int(m[1]), int(m[2]))
            info["max"] = (int(m[3]), int(m[4]))
            continue
        m = re.match(r"^(\S+) (connected|disconnected)( primary)?\s*(.*)$", line)
        if m:
            cur = {"name": m[1], "connected": m[2] == "connected", "primary": bool(m[3]), "geometry": None,
                   "edid": "", "modes": []}
            g = _GEOM.search(m[4] or "")
            if g:
                cur["geometry"] = tuple(int(v) for v in g.groups())  # w, h, x, y
            info["outputs"].append(cur)
            edid_hex = None
            continue
        if cur is None:
            continue
        s = line.strip()
        if s.startswith("EDID:"):
            edid_hex = ""
            continue
        if edid_hex is not None:
            if re.fullmatch(r"[0-9a-fA-F]{32}", s):
                edid_hex += s
                continue
            if edid_hex:
                cur["edid"] = edid_name(bytes.fromhex(edid_hex))
            edid_hex = None
        m = re.match(r"^\s{2,3}(\d+)x(\d+)", line)
        if m and not line.startswith("    "):
            cur["modes"].append((int(m[1]), int(m[2])))
    if cur is not None and edid_hex:
        cur["edid"] = edid_name(bytes.fromhex(edid_hex))
    return info


def list_monitors() -> list[dict]:
    st = session_type()
    if st == "x11":
        info = parse_xrandr(xrandr("--query", "--verbose"))
        return [o for o in info["outputs"] if o["connected"]]
    return [{"name": k, "edid": v} for k, v in sysfs_connectors().items()]


def cvt_modeline(w: int, h: int, hz: float) -> tuple[str, list[str]]:
    name = f"arcdesk_{w}x{h}"
    if shutil.which("cvt"):
        out = subprocess.run(["cvt", "-r", str(w), str(h), str(int(hz))], capture_output=True, text=True).stdout
        m = re.search(r'Modeline\s+"[^"]+"\s+(.*)', out)
        if m:
            return name, m[1].split()
    # CVT reduced blanking v1 approximation
    hblank, vfront, vsync, vback_min = 160, 3, 5, 6
    htotal = w + hblank
    vtotal = h + vfront + vsync + max(vback_min, 25)
    clock = htotal * vtotal * hz / 1e6
    return name, [f"{clock:.2f}", str(w), str(w + 48), str(w + 80), str(htotal),
                  str(h), str(h + vfront), str(h + vfront + vsync), str(vtotal), "+hsync", "-vsync"]


# ------------------------------------------------------------------------ manager
class LinuxDisplays:
    def __init__(self, cfg: Config, preview: bool = False):
        self.cfg = cfg
        self.preview = preview
        self.kind = session_type()
        self.created_monitors: list[str] = []
        self.created_outputs: list[tuple[str, str]] = []  # (output, mode name)
        self.saved: dict | None = None
        self.glasses: dict | None = None
        self.made: dict[str, str] = {}    # virtual screen name -> the RandR monitor or output showing it

    # --------------------------------------------------------------- queries
    def glasses_names(self) -> list[str]:
        """Output names that look like the glasses (for picking the GLFW monitor)."""
        pat = re.compile(self.cfg.display_match, re.I)
        names = []
        try:
            for m in list_monitors():
                if pat.search(m.get("edid") or "") or pat.search(m["name"]):
                    names.append(m["name"])
        except Exception as e:
            log.debug("monitor query failed: %s", e)
        for conn, desc in sysfs_connectors().items():
            if pat.search(desc) and conn not in names:
                names.append(conn)
        return names

    # ----------------------------------------------------------------- setup
    def setup(self, screens: list[ScreenConfig]) -> list:
        if self.kind == "wayland":
            return self._setup_wayland(screens)
        if self.kind == "x11":
            return self._setup_x11(screens)
        log.warning("no graphical session found; showing test patterns")
        return [(s, TestPattern(s.width_px, s.height_px, label=s.name)) for s in screens]

    def _setup_wayland(self, screens):
        from ..capture import portal
        if not portal.available():
            log.error("Wayland capture needs PyGObject + GStreamer pipewiresrc "
                      "(e.g. `sudo apt install python3-gi gstreamer1.0-pipewire gir1.2-gstreamer-1.0`). "
                      "Or log in to an X11 session. Showing test patterns.")
            return [(s, TestPattern(s.width_px, s.height_px, label=s.name)) for s in screens]
        pairs = []
        for i, s in enumerate(screens):
            if s.source == "virtual":
                src = portal.PortalScreen(portal.SOURCE_VIRTUAL, s.width_px, s.height_px, s.refresh,
                                          key=f"virtual-{i + 1}", label=s.name)
            elif s.source.startswith("display:"):
                src = portal.PortalScreen(portal.SOURCE_MONITOR, key=f"monitor-{s.source[8:]}", label=s.name)
            else:
                src = TestPattern(s.width_px, s.height_px, label=s.name)
            pairs.append((s, src))
        return pairs

    def _setup_x11(self, screens):
        from ..capture.x11 import X11Region
        info = parse_xrandr(xrandr("--query", "--verbose"))
        self._remember(info)
        pat = re.compile(self.cfg.display_match, re.I)
        active = [o for o in info["outputs"] if o["connected"] and o["geometry"]]
        self.glasses = next((o for o in active if pat.search(o["edid"] or "") or pat.search(o["name"])), None)
        if self.glasses:
            log.info("glasses output: %s (%s)", self.glasses["name"], self.glasses["edid"])

        rects = self._create_virtual_x11(info, [s for s in screens if s.source == "virtual"])
        pairs = []
        for s in screens:
            if s.source == "virtual" and s.name in rects:
                x, y, w, h = rects[s.name]
                pairs.append((s, X11Region(x, y, w, h, s.refresh, True, s.name)))
            elif s.source.startswith("display:"):
                o = self._match_output(s.source[8:], active)
                if o:
                    w, h, x, y = o["geometry"]
                    pairs.append((s, X11Region(x, y, w, h, s.refresh, True, o["name"])))
                else:
                    log.error("no output matches %r", s.source)
                    pairs.append((s, TestPattern(label="NO DISPLAY")))
            else:
                pairs.append((s, TestPattern(s.width_px, s.height_px, label=s.name)))
        return pairs

    def create_virtual(self, screens: list[ScreenConfig]) -> dict[str, tuple[str, tuple]]:
        """`arcdesk host` (11.1): only the virtual monitors, no capture. Returns screen name ->
        (monitor or output name, (x, y, w, h)); raises RuntimeError when the desktop can't grow."""
        if self.kind != "x11":
            raise RuntimeError(f"virtual monitors need an X11 session (this one is {self.kind}); "
                               "on Wayland a screencast portal makes them only while capturing")
        info = parse_xrandr(xrandr("--query", "--verbose"))
        self._remember(info)
        pat = re.compile(self.cfg.display_match, re.I)
        active = [o for o in info["outputs"] if o["connected"] and o["geometry"]]
        self.glasses = next((o for o in active if pat.search(o["edid"] or "") or pat.search(o["name"])), None)
        rects = self._create_virtual_x11(info, screens)
        missing = [s.name for s in screens if s.name not in self.made]
        if missing:
            self.close()
            raise RuntimeError(f"could not make virtual monitors for {', '.join(missing)} (see the log)")
        return {s.name: (self.made[s.name], tuple(rects[s.name])) for s in screens}

    def _match_output(self, spec: str, outputs):
        spec = spec.lower()
        others = [o for o in outputs if o is not self.glasses]
        for o in others:
            if spec in ("main", "primary") and o["primary"]:
                return o
            if spec in o["name"].lower() or (o["edid"] and spec in o["edid"].lower()):
                return o
        if spec in ("main", "primary") and others:
            return others[0]
        return None

    def _remember(self, info) -> None:
        if self.saved is not None:
            return
        self.saved = {
            "fb": info["screen"],
            "outputs": {o["name"]: o["geometry"] for o in info["outputs"] if o["geometry"]},
        }
        try:
            STATE.parent.mkdir(parents=True, exist_ok=True)
            STATE.write_text(json.dumps(self.saved))
        except OSError:
            pass

    def _create_virtual_x11(self, info, vscreens) -> dict:
        """Create virtual monitors; returns name -> (x, y, w, h) in root coordinates."""
        if not vscreens:
            return {}
        active = [o for o in info["outputs"] if o["connected"] and o["geometry"]]
        real = [o for o in active if o is not self.glasses]
        virt_outputs = [o for o in info["outputs"] if o["name"].upper().startswith("VIRTUAL") and not o["geometry"]]

        # Layout in a scratch coordinate system, then normalize to >= 0.
        if real:
            left = min(o["geometry"][2] for o in real)
            top = min(o["geometry"][3] for o in real)
            right = max(o["geometry"][2] + o["geometry"][0] for o in real)
            bottom = max(o["geometry"][3] + o["geometry"][1] for o in real)
            prim = next((o for o in real if o["primary"]), real[0])
            pw, _ph, px, py = prim["geometry"]
        else:
            left = top = 0
            right, bottom = info["screen"]
            px = py = 0
            pw = right
        pos = {o["name"]: (o["geometry"][2], o["geometry"][3]) for o in real}
        total_w = sum(s.width_px for s in vscreens)
        # "right" needs no change to your real outputs; above/left move them
        mode = self.cfg.arrange if self.cfg.arrange != "auto" else "right"
        rects = {}
        off = 0
        for s in sorted(vscreens, key=lambda s: s.yaw):
            if mode == "above":
                x, y = px + pw // 2 - total_w // 2 + off, top - s.height_px
            elif mode == "below":
                x, y = px + pw // 2 - total_w // 2 + off, bottom
            elif mode == "left":
                x, y = left - total_w + off, py
            else:  # right
                x, y = right + off, py
            rects[s.name] = [x, y, s.width_px, s.height_px]
            off += s.width_px
        minx = min([p[0] for p in pos.values()] + [r[0] for r in rects.values()] + [0])
        miny = min([p[1] for p in pos.values()] + [r[1] for r in rects.values()] + [0])
        for k in pos:
            pos[k] = (pos[k][0] - minx, pos[k][1] - miny)
        for r in rects.values():
            r[0] -= minx
            r[1] -= miny
        ext_r = max([pos[o["name"]][0] + o["geometry"][0] for o in real] + [r[0] + r[2] for r in rects.values()])
        ext_b = max([pos[o["name"]][1] + o["geometry"][1] for o in real] + [r[1] + r[3] for r in rects.values()])
        if self.glasses:
            gw, gh = self.glasses["geometry"][:2]
            pos[self.glasses["name"]] = (ext_r, ext_b)   # out of the way, diagonal corner
            fb = (ext_r + gw, ext_b + gh)
        else:
            fb = (ext_r, ext_b)
        if info["max"] and (fb[0] > info["max"][0] or fb[1] > info["max"][1]):
            log.warning("desktop %dx%d exceeds the GPU maximum %s; virtual screens may fail", *fb, info["max"])

        # 1) real VIRTUAL outputs if the driver offers them
        use_outputs = len(virt_outputs) >= len(vscreens) and not os.environ.get("ARCDESK_NO_VIRTUAL_OUTPUT")
        args = ["--fb", f"{fb[0]}x{fb[1]}"]
        if self.glasses:
            gx, gy = pos[self.glasses["name"]]
            args += ["--output", self.glasses["name"], "--pos", f"{gx}x{gy}"]
        for o in real:
            args += ["--output", o["name"], "--pos", f"{pos[o['name']][0]}x{pos[o['name']][1]}"]
        if use_outputs:
            for s, vo in zip(sorted(vscreens, key=lambda s: s.yaw), virt_outputs):
                name, line = cvt_modeline(s.width_px, s.height_px, s.refresh)
                xrandr("--newmode", name, *line, check=False)
                xrandr("--addmode", vo["name"], name, check=False)
                x, y, w, h = rects[s.name]
                args += ["--output", vo["name"], "--mode", name, "--pos", f"{x}x{y}"]
                self.created_outputs.append((vo["name"], name))
                self.made[s.name] = vo["name"]
            log.info("using RandR outputs %s", [v for v, _ in self.created_outputs])
        try:
            xrandr(*args)
        except RuntimeError as e:
            log.error("could not extend the desktop for virtual monitors: %s", e)
            log.error("falling back to mirroring the primary monitor (see README: Linux/X11 notes)")
            for out, mode in self.created_outputs:
                xrandr("--delmode", out, mode, check=False)
                xrandr("--rmmode", mode, check=False)
            self.created_outputs.clear()
            self.made.clear()
            prim = next((o for o in real if o["primary"]), real[0] if real else None)
            if prim is None:
                return {}
            w, h, x, y = prim["geometry"]
            return {s.name: (x, y, w, h) for s in vscreens}
        if not use_outputs:
            for i, s in enumerate(sorted(vscreens, key=lambda s: s.yaw)):
                x, y, w, h = rects[s.name]
                mname = f"ArcDesk-{i + 1}"
                mmw, mmh = int(w * 25.4 / 110), int(h * 25.4 / 110)
                xrandr("--delmonitor", mname, check=False)
                try:
                    xrandr("--setmonitor", mname, f"{w}/{mmw}x{h}/{mmh}+{x}+{y}", "none")
                    self.created_monitors.append(mname)
                    self.made[s.name] = mname
                except RuntimeError as e:
                    log.error("%s", e)
            log.info("virtual monitors %s on a %dx%d desktop", self.created_monitors, *fb)
        return {k: tuple(v) for k, v in rects.items()}

    def teardown_unused(self, screens) -> None:
        # simplest correct approach on X11: rebuild everything
        self.close()
        self.saved = None

    def close(self) -> None:
        if self.kind != "x11":
            return
        try:
            for m in self.created_monitors:
                xrandr("--delmonitor", m, check=False)
            for out, mode in self.created_outputs:
                xrandr("--output", out, "--off", check=False)
                xrandr("--delmode", out, mode, check=False)
                xrandr("--rmmode", mode, check=False)
            if self.saved:
                _restore_layout(self.saved)
            changed = bool(self.created_monitors or self.created_outputs or self.saved)
            self.created_monitors.clear()
            self.created_outputs.clear()
            self.made.clear()
            STATE.unlink(missing_ok=True)
            if changed:
                log.info("X11 display layout restored")
        except Exception as e:
            log.error("restoring the X11 layout failed: %s (try `arcdesk restore`)", e)


def _restore_layout(saved: dict) -> None:
    args = []
    for name, g in saved.get("outputs", {}).items():
        if g:
            args += ["--output", name, "--pos", f"{g[2]}x{g[3]}"]
    if args:
        xrandr(*args, check=False)
    if saved.get("fb"):
        xrandr("--fb", f"{saved['fb'][0]}x{saved['fb'][1]}", check=False)


def restore() -> None:
    """`arcdesk restore`: remove ArcDesk monitors/modes and put outputs back."""
    if session_type() != "x11":
        return
    out = xrandr("--listmonitors", check=False)
    for m in re.findall(r"(ArcDesk-\d+)", out):
        xrandr("--delmonitor", m, check=False)
    info = parse_xrandr(xrandr("--query", check=False))
    for o in info["outputs"]:
        if o["name"].upper().startswith("VIRTUAL") and o["geometry"]:
            xrandr("--output", o["name"], "--off", check=False)
    try:
        saved = json.loads(STATE.read_text())
        _restore_layout(saved)
        STATE.unlink()
    except Exception:
        pass

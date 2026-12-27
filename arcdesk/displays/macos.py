"""macOS: create virtual displays, find existing ones, arrange the desktop.

All arrangement changes use kCGConfigureForAppOnly, so macOS puts your display
setup (mirroring, positions, main display) back automatically when ArcDesk
quits, even if it crashes.
"""
from __future__ import annotations

import logging
import re
import time

from .. import native_mac
from ..capture.macos import MacDisplay
from ..capture.testpattern import TestPattern
from ..config import Config, ScreenConfig

log = logging.getLogger("arcdesk.displays")


def _marker():
    from ..config import config_dir
    return config_dir() / "display-restore-needed"


def restore_saved_configuration() -> None:
    """Put back the display setup saved in System Settings (mirroring etc.)."""
    native_mac.lib().ad_display_restore()
    try:
        _marker().unlink()
    except FileNotFoundError:
        pass


class MacDisplays:
    def __init__(self, cfg: Config, preview: bool = False):
        self.cfg = cfg
        self.preview = preview
        self.changed = False
        self._watch_next = 0.0
        self._rearranged = 0
        self.on_rearranged = None
        self.virtual: dict[str, native_mac.VirtualDisplay] = {}   # screen name -> vd
        self.glasses_id = None

    # ------------------------------------------------------------------ query
    def displays(self) -> list[dict]:
        return native_mac.list_displays()

    def find_glasses(self, displays=None):
        displays = displays or self.displays()
        pat = re.compile(self.cfg.display_match, re.I)
        for d in displays:
            if not d["is_virtual_ours"] and pat.search(d["name"]):
                return d
        # fallback: EDID vendor of RayNeo panels seen in the wild ("TCL"/0x506C)
        for d in displays:
            if d["vendor"] == 0x506C:
                return d
        return None

    def _match_display(self, spec: str, displays):
        spec = spec.strip().lower()
        for d in displays:
            if d["is_virtual_ours"] or d["id"] == self.glasses_id:
                continue
            if spec == "main" and d["is_main"]:
                return d
            if spec in ("builtin", "built-in", "internal") and d["is_builtin"]:
                return d
            if spec.isdigit() and d["id"] == int(spec):
                return d
            if spec and spec in d["name"].lower():
                return d
        if spec == "main":  # main may be the glasses; take the built-in instead
            for d in displays:
                if d["is_builtin"]:
                    return d
        return None

    # ------------------------------------------------------------------ setup
    def setup(self, screens: list[ScreenConfig]) -> list:
        native_mac.app_init(accessory=True)
        if _marker().exists() and not self.changed:
            log.info("restoring display configuration left over from a previous run")
            restore_saved_configuration()
            time.sleep(1.0)
        if not native_mac.screen_capture_access(request=False):
            log.warning("Screen Recording permission missing: macOS will ask now. Grant it to your "
                        "terminal (System Settings > Privacy & Security > Screen Recording) and restart.")
            native_mac.screen_capture_access(request=True)
        displays = self.displays()
        g = self.find_glasses(displays)
        self.glasses_id = g["id"] if g else None
        if g:
            log.info("glasses display: %s (id %s, %dx%d@%.0fHz)", g["name"], g["id"], g["pixel_w"],
                     g["pixel_h"], g["refresh"])
        pairs = []
        for i, sc in enumerate(screens):
            pairs.append((sc, self._make_source(sc, i, displays)))
        if self.virtual or not self.preview:
            self.arrange()
        return pairs

    def _make_source(self, sc: ScreenConfig, index: int, displays):
        src = sc.source.strip()
        if src == "virtual":
            vd = self.virtual.get(sc.name)
            if vd is None:
                vd = native_mac.VirtualDisplay(f"ArcDesk {sc.name}", sc.width_px, sc.height_px,
                                               sc.refresh, sc.hidpi, serial=index + 1)
                self.virtual[sc.name] = vd
                log.info("virtual display '%s' %dx%d%s -> id %d", sc.name, sc.width_px, sc.height_px,
                         " HiDPI" if sc.hidpi else "", vd.id)
            scale = 2 if sc.hidpi else 1
            return MacDisplay(vd.id, sc.width_px * scale, sc.height_px * scale, sc.refresh, True, sc.name)
        if src.startswith("display:"):
            d = self._match_display(src.split(":", 1)[1], displays)
            if d is None:
                log.error("no display matches %r; showing a test pattern", src)
                return TestPattern(label="NO DISPLAY")
            return MacDisplay(d["id"], d["pixel_w"], d["pixel_h"], sc.refresh, True, d["name"])
        return TestPattern(sc.width_px, sc.height_px, label=sc.name)

    def create_virtual(self, screens: list[ScreenConfig]) -> dict[str, tuple[int, tuple]]:
        """`arcdesk host` (11.1): only the virtual displays, arranged, with no capture (so no Screen
        Recording permission). Returns screen name -> (display id, (x, y, w, h) in points)."""
        native_mac.app_init(accessory=True)
        if _marker().exists() and not self.changed:
            log.info("restoring display configuration left over from a previous run")
            restore_saved_configuration()
            time.sleep(1.0)
        g = self.find_glasses()
        self.glasses_id = g["id"] if g else None
        for i, sc in enumerate(screens):
            self.virtual[sc.name] = native_mac.VirtualDisplay(f"ArcDesk {sc.name}", sc.width_px, sc.height_px,
                                                              sc.refresh, sc.hidpi, serial=i + 1)
        self.arrange()
        by_id = {d["id"]: d for d in self._settle(min_wait=0.3)}
        out = {}
        for name, vd in self.virtual.items():
            d = by_id.get(vd.id)
            if d is None:
                self.close()
                raise RuntimeError(f"the virtual display for {name} did not appear")
            out[name] = (vd.id, (d["x"], d["y"], d["w"], d["h"]))
        return out

    def teardown_unused(self, screens: list[ScreenConfig]) -> None:
        keep = {s.name for s in screens if s.source == "virtual"}
        for name in list(self.virtual):
            if name not in keep:
                self.virtual.pop(name).close()

    # -------------------------------------------------------------- arrange
    def _settle(self, min_wait: float = 0.6, max_wait: float = 4.0) -> list[dict]:
        """Wait until the display configuration stops changing (new virtual displays
        join the mirror set ~0.5 s after creation when mirroring is on)."""
        t0 = time.monotonic()
        prev = None
        ours = {vd.id for vd in self.virtual.values()}
        while True:
            native_mac.lib().ad_pump(0.05)
            cur = self.displays()
            key = sorted((d["id"], d["mirror_of"], d["x"], d["y"], d["w"], d["is_main"]) for d in cur)
            waited = time.monotonic() - t0
            # new virtual displays start out 1x1 before their mode is applied
            ready = all(any(d["id"] == i and d["w"] > 1 for d in cur) for i in ours)
            if key == prev and ready and waited >= min_wait:
                return cur
            if waited >= max_wait:
                return cur
            prev = key
            time.sleep(0.2)

    def arrange(self) -> None:
        displays = self._settle()
        ours = {vd.id for vd in self.virtual.values()}
        g = self.find_glasses(displays)
        gid = g["id"] if g else None

        if self.cfg.unmirror:
            for attempt in range(4):
                mirrored = [d for d in displays if d["mirror_of"] and (
                    d["id"] in ours or d["id"] == gid or d["mirror_of"] in ours or d["mirror_of"] == gid)]
                if not mirrored:
                    break
                native_mac.unmirror_many(d["id"] for d in mirrored)
                log.info("un-mirrored %s for this session", ", ".join(d["name"] for d in mirrored))
                displays = self._settle(min_wait=0.8)

        by_id = {d["id"]: d for d in displays}
        others = [d for d in displays if d["id"] not in ours and d["id"] != gid and not d["mirror_of"]]
        ordered_virtual = [vd.id for name, vd in sorted(
            self.virtual.items(), key=lambda kv: self._yaw_of(kv[0]))]
        ordered_virtual = [i for i in ordered_virtual if i in by_id]

        # main display: built-in, else first other, else first virtual
        main = next((d for d in others if d["is_builtin"]), None) or (others[0] if others else None)
        if main is None and ordered_virtual:
            main = by_id[ordered_virtual[0]]
        if main is None:
            return

        origins = {}
        dx, dy = -main["x"], -main["y"]
        for d in others:
            origins[d["id"]] = (d["x"] + dx, d["y"] + dy)
        origins[main["id"]] = (0, 0)
        # bounding box of the "real" desktop
        if others:
            left = min(o[0] for o in origins.values())
            top = min(o[1] for o in origins.values())
            right = max(origins[d["id"]][0] + d["w"] for d in others)
            bottom = max(origins[d["id"]][1] + d["h"] for d in others)
        else:
            left = top = 0
            right, bottom = main["w"], main["h"]

        vds = [by_id[i] for i in ordered_virtual if i != main["id"]]
        total_w = sum(d["w"] for d in vds)
        mode = self.cfg.arrange if self.cfg.arrange != "auto" else "above"
        if mode == "above":
            x = int(main["w"] / 2 - total_w / 2)
            for d in vds:
                origins[d["id"]] = (x, top - d["h"])
                x += d["w"]
        elif mode == "below":
            x = int(main["w"] / 2 - total_w / 2)
            for d in vds:
                origins[d["id"]] = (x, bottom)
                x += d["w"]
        elif mode == "left":
            x = left - total_w
            for d in vds:
                origins[d["id"]] = (x, 0)
                x += d["w"]
        else:  # right
            x = right
            for d in vds:
                origins[d["id"]] = (x, 0)
                x += d["w"]

        if gid and gid in by_id and gid != main["id"]:
            # park the glasses' own display diagonally off the main display's bottom-right
            # corner (macOS wants it to touch the main display) so the pointer practically
            # never wanders onto it
            origins[gid] = (main["w"], main["h"])
        for attempt in range(3):
            ok = native_mac.configure_origins(origins)
            got = {d["id"]: (d["x"], d["y"]) for d in self._settle(min_wait=0.3)}
            wrong = [i for i in ordered_virtual if got.get(i) != origins.get(i)]
            if not wrong:
                break
            log.debug("macOS moved %s; applying the arrangement again", wrong)
        self.changed = True
        self._desired = (ours, gid, main["id"])
        try:
            _marker().parent.mkdir(parents=True, exist_ok=True)
            _marker().write_text("ArcDesk changed the display arrangement; `arcdesk restore` undoes it\n")
        except OSError:
            pass
        after = {d["id"]: d for d in self._settle(min_wait=0.3)}
        still = [d["name"] for d in after.values() if d["mirror_of"] and (d["id"] in ours or d["id"] == gid)]
        log.info("arranged displays (%s): %s%s", "ok" if ok else "FAILED",
                 {after[i]["name"] if i in after else i: (after[i]["x"], after[i]["y"]) if i in after else o
                  for i, o in origins.items()},
                 f"; still mirrored: {still}" if still else "")

    def _yaw_of(self, name: str) -> float:
        for s in self.cfg.screens:
            if s.name == name:
                return s.yaw
        return 0.0

    def watchdog(self, now: float) -> bool:
        """Call ~every frame. macOS re-applies "mirror displays" once, late, after a
        virtual display appears; put our arrangement back when that happens."""
        if not self.changed or now < self._watch_next:
            return False
        self._watch_next = now + 1.0
        ours, gid, main_id = self._desired
        displays = self.displays()
        bad = any(d["mirror_of"] and (d["id"] in ours or d["id"] == gid) for d in displays)
        bad = bad or any(d["is_main"] and d["id"] == gid and main_id != gid for d in displays)
        if not bad:
            return False
        if self._rearranged >= 8:
            if self._rearranged == 8:
                log.warning("macOS keeps re-mirroring the displays; giving up. Turn off "
                            "'Mirror Displays' in System Settings > Displays.")
                self._rearranged += 1
            return False
        self._rearranged += 1
        log.info("macOS changed the display arrangement; re-applying (%d)", self._rearranged)
        self.arrange()
        self._watch_next = time.monotonic() + 2.0
        if self.on_rearranged:
            self.on_rearranged()
        return True

    def close(self) -> None:
        for vd in self.virtual.values():
            vd.close()
        self.virtual.clear()
        if self.changed:
            time.sleep(0.3)
            restore_saved_configuration()
            self.changed = False
            log.info("display configuration restored")

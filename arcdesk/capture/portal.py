"""Wayland: xdg-desktop-portal ScreenCast + PipeWire (via GStreamer).

Source types:
  VIRTUAL (4) - the compositor creates a brand-new virtual monitor for us
                (GNOME 44+, KDE Plasma 6+). This is the Wayland virtual display.
  MONITOR (1) - an existing monitor (mirroring).

The first start shows the desktop's screen-share dialog once; the returned
restore token is saved so later starts are silent (persist_mode = 2).

Needs: python3-gi (PyGObject), GStreamer 1.x with the PipeWire plugin
(gstreamer1.0-pipewire / gst-plugin-pipewire) and gst-plugins-base.
"""
from __future__ import annotations

import json
import logging
import random
import threading

import numpy as np

from ..config import config_dir
from ..render.gl import GL, make_texture
from .base import Source

log = logging.getLogger("arcdesk.portal")

SOURCE_MONITOR, SOURCE_WINDOW, SOURCE_VIRTUAL = 1, 2, 4
CURSOR_EMBEDDED = 2
TOKENS = config_dir() / "portal-tokens.json"

_glib_loop = None
_glib_lock = threading.Lock()


def _ensure_glib_loop():
    """One GLib main loop thread for all portal sessions."""
    global _glib_loop
    with _glib_lock:
        if _glib_loop is None:
            from gi.repository import GLib
            _glib_loop = GLib.MainLoop()
            threading.Thread(target=_glib_loop.run, daemon=True, name="glib").start()
    return _glib_loop


def _load_tokens() -> dict:
    try:
        return json.loads(TOKENS.read_text())
    except Exception:
        return {}


def _save_token(key: str, token: str) -> None:
    d = _load_tokens()
    d[key] = token
    try:
        TOKENS.parent.mkdir(parents=True, exist_ok=True)
        TOKENS.write_text(json.dumps(d, indent=1))
    except OSError:
        pass


def available() -> bool:
    try:
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import Gst
        Gst.init(None)
        return Gst.ElementFactory.find("pipewiresrc") is not None
    except Exception:
        return False


class PortalScreen(Source):
    """A portal screencast (virtual monitor or existing monitor) as a GL texture."""

    name = "portal"

    def __init__(self, kind: int = SOURCE_VIRTUAL, width: int = 1920, height: int = 1080, fps: int = 60,
                 key: str = "virtual-1", label: str = ""):
        super().__init__()
        self.kind = kind
        self.want = (width, height, fps)
        self.size = (width, height)
        self.key = key
        self.label = label or key
        self._lock = threading.Lock()
        self._frame = None
        self._seq = 0
        self._uploaded = 0
        self._tex_size = None
        self.session = None
        self.pipeline = None
        threading.Thread(target=self._start, daemon=True, name=f"portal-{key}").start()

    # ----------------------------------------------------------- portal dance
    def _start(self) -> None:
        try:
            import gi
            gi.require_version("Gst", "1.0")
            from gi.repository import Gio, GLib, Gst
            Gst.init(None)
            _ensure_glib_loop()
            self._Gio, self._GLib, self._Gst = Gio, GLib, Gst
            bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
            self._bus = bus
            sender = bus.get_unique_name()[1:].replace(".", "_")
            self._sender = sender

            session = self._request("CreateSession", lambda tok: GLib.Variant("(a{sv})", ({
                "handle_token": GLib.Variant("s", tok),
                "session_handle_token": GLib.Variant("s", "arcdesk" + tok),
            },)))["session_handle"]
            self.session = session

            opts = {
                "types": GLib.Variant("u", self.kind),
                "multiple": GLib.Variant("b", False),
                "cursor_mode": GLib.Variant("u", CURSOR_EMBEDDED),
                "persist_mode": GLib.Variant("u", 2),
            }
            token = _load_tokens().get(self.key)
            if token:
                opts["restore_token"] = GLib.Variant("s", token)
            self._request("SelectSources", lambda tok: GLib.Variant("(oa{sv})", (session, {
                **opts, "handle_token": GLib.Variant("s", tok)})))
            res = self._request("Start", lambda tok: GLib.Variant("(osa{sv})", (session, "", {
                "handle_token": GLib.Variant("s", tok)})))
            if res.get("restore_token"):
                _save_token(self.key, res["restore_token"])
            streams = res.get("streams") or []
            if not streams:
                raise RuntimeError("portal returned no streams")
            node_id, props = streams[0]
            if "size" in props:
                self.size = tuple(props["size"])
            fd = self._open_remote(session)
            self._pipeline(fd, node_id)
            log.info("portal stream %s: node %s size %s", self.label, node_id, self.size)
        except Exception as e:
            self.error = f"portal screencast failed: {e}"
            log.error("%s", self.error)

    def _request(self, method: str, make_args) -> dict:
        """Call a portal method and wait for its Request::Response."""
        Gio = self._Gio
        tok = f"arcdesk{random.randrange(1 << 30)}"
        path = f"/org/freedesktop/portal/desktop/request/{self._sender}/{tok}"
        done = threading.Event()
        out = {}

        def on_response(conn, sender, obj, iface, signal, params):
            code, results = params.unpack()
            out["code"], out["results"] = code, results
            done.set()

        sub = self._bus.signal_subscribe(None, "org.freedesktop.portal.Request", "Response", path, None,
                                         Gio.DBusSignalFlags.NONE, on_response)
        try:
            self._bus.call_sync("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop",
                                "org.freedesktop.portal.ScreenCast", method, make_args(tok), None,
                                Gio.DBusCallFlags.NONE, -1, None)
            if not done.wait(120):
                raise TimeoutError(f"{method}: no response from the portal")
        finally:
            self._bus.signal_unsubscribe(sub)
        if out["code"] != 0:
            raise RuntimeError(f"{method} cancelled/denied (code {out['code']})")
        return out["results"]

    def _open_remote(self, session) -> int:
        Gio, GLib = self._Gio, self._GLib
        res, fds = self._bus.call_with_unix_fd_list_sync(
            "org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop",
            "org.freedesktop.portal.ScreenCast", "OpenPipeWireRemote",
            GLib.Variant("(oa{sv})", (session, {})), GLib.VariantType("(h)"), Gio.DBusCallFlags.NONE, -1,
            None, None)
        return fds.get(res.unpack()[0])

    def _pipeline(self, fd: int, node_id: int) -> None:
        Gst = self._Gst
        w, h, fps = self.want
        caps = f"video/x-raw,width={w},height={h},framerate={fps}/1" if self.kind == SOURCE_VIRTUAL else "video/x-raw"
        desc = (f"pipewiresrc fd={fd} path={node_id} always-copy=true do-timestamp=true keepalive-time=1000 ! "
                f"{caps} ! videoconvert ! video/x-raw,format=BGRx ! "
                f"appsink name=sink emit-signals=true max-buffers=1 drop=true sync=false")
        self.pipeline = Gst.parse_launch(desc)
        sink = self.pipeline.get_by_name("sink")
        sink.connect("new-sample", self._on_sample)
        self.pipeline.set_state(Gst.State.PLAYING)

    def _on_sample(self, sink):
        Gst = self._Gst
        sample = sink.emit("pull-sample")
        if sample is None:
            return Gst.FlowReturn.OK
        s = sample.get_caps().get_structure(0)
        w, h = s.get_value("width"), s.get_value("height")
        buf = sample.get_buffer()
        ok, info = buf.map(Gst.MapFlags.READ)
        if ok:
            try:
                stride = len(info.data) // h
                arr = np.frombuffer(info.data, dtype=np.uint8).reshape(h, stride // 4, 4)[:, :w].copy()
            finally:
                buf.unmap(info)
            with self._lock:
                self._frame = arr
                self._seq += 1
        return Gst.FlowReturn.OK

    # ---------------------------------------------------------------- GL side
    def gl_init(self) -> None:
        self.texture = make_texture(GL.GL_TEXTURE_2D)

    def update(self) -> bool:
        with self._lock:
            frame, seq = self._frame, self._seq
        if frame is None or seq == self._uploaded:
            return False
        h, w = frame.shape[:2]
        GL.glBindTexture(GL.GL_TEXTURE_2D, self.texture)
        GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4)
        if self._tex_size != (w, h):
            GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, w, h, 0, GL.GL_BGRA, GL.GL_UNSIGNED_BYTE, frame)
            self._tex_size = (w, h)
            self.size = (w, h)
        else:
            GL.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, w, h, GL.GL_BGRA, GL.GL_UNSIGNED_BYTE, frame)
        self._uploaded = seq
        self.frames += 1
        return True

    def close(self) -> None:
        try:
            if self.pipeline is not None:
                self.pipeline.set_state(self._Gst.State.NULL)
            if self.session:
                self._bus.call_sync("org.freedesktop.portal.Desktop", self.session,
                                    "org.freedesktop.portal.Session", "Close", None, None,
                                    self._Gio.DBusCallFlags.NONE, -1, None)
        except Exception:
            pass

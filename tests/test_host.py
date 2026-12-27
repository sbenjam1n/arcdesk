"""`arcdesk host` (Android execution plan 11.1) with stand-in displays: the layout, and that the
displays are always put back. tests/test_host_x11.py makes real ones on an X server."""
import json
import os
import signal
import socket
import threading

from arcdesk import config as C
from arcdesk import host


class FakeDisplays:
    def __init__(self, fail=None, on_create=None):
        self.fail = fail
        self.on_create = on_create
        self.made = None
        self.closed = 0

    def create_virtual(self, screens):
        if self.fail:
            raise RuntimeError(self.fail)
        if self.on_create:
            self.on_create()
        self.made = {s.name: (f"M{i}", (1920 * (i + 1), 0, s.width_px, s.height_px)) for i, s in enumerate(screens)}
        return self.made

    def close(self):
        self.closed += 1


def triple():
    return C.apply_preset(C.Config(), "triple")


def test_layout_has_the_displays_and_where_they_float(tmp_path):
    d = FakeDisplays()
    out = tmp_path / "host.json"
    assert host.run(triple(), run_for=0.3, json_path=str(out), displays=d, serve=False, vnc=False) == 0
    assert d.closed == 1
    lay = json.loads(out.read_text())
    assert [x["name"] for x in lay["displays"]] == ["Left", "Center", "Right"]
    assert [x["x"] for x in lay["displays"]] == [1920, 3840, 5760]
    assert [x["yaw"] for x in lay["displays"]] == [-38, 0, 38]
    assert lay["displays"][1]["display"] == "M1"
    assert {"width_px", "height_px", "pitch", "distance", "width", "curvature"} <= set(lay["displays"][0])


def test_a_signal_puts_the_displays_back():
    # sent once the displays are made, so the host's own handler is in place
    d = FakeDisplays(on_create=lambda: threading.Timer(0.3, lambda: os.kill(os.getpid(), signal.SIGTERM)).start())
    before = signal.getsignal(signal.SIGTERM)
    assert host.run(triple(), displays=d, serve=False, vnc=False) == 0
    assert d.closed == 1
    assert signal.getsignal(signal.SIGTERM) is before       # the old handler is back


def test_failures_change_nothing():
    d = FakeDisplays(fail="the desktop can't grow")
    assert host.run(triple(), run_for=5, displays=d, serve=False, vnc=False) == 1
    assert d.closed == 1
    d = FakeDisplays()
    assert host.run(C.apply_preset(C.Config(), "test"), displays=d, serve=False, vnc=False) == 2       # no virtual screens
    assert d.made is None


def test_a_busy_api_port_changes_nothing():
    busy = socket.socket()
    busy.bind(("127.0.0.1", 0))
    busy.listen()
    cfg = triple()
    cfg.control_port = busy.getsockname()[1]
    d = FakeDisplays()
    try:
        assert host.run(cfg, run_for=5, displays=d, vnc=False) == 1
    finally:
        busy.close()
    assert d.made is None and d.closed == 0


def test_a_port_a_client_was_just_using_is_free_again():
    """Hosting again right after the phone was connected: the old server's side of the connection
    waits in TIME_WAIT, which x11vnc's own bind (SO_REUSEADDR) doesn't mind."""
    import socket
    from arcdesk.serve_x11 import port_free
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", 0))
    srv.listen()
    port = srv.getsockname()[1]
    assert not port_free(port)                       # listening: taken
    cli = socket.create_connection(("127.0.0.1", port))
    conn, _ = srv.accept()
    conn.close()                                     # the server closes first: TIME_WAIT on its port
    srv.close()
    cli.recv(1)
    cli.close()
    assert port_free(port)

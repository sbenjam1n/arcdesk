"""`arcdesk host --preset triple` on a real X server (Android execution plan 11.1): three virtual
monitors beside the "laptop" output, and the desktop put back after a timed run, SIGTERM, Ctrl+C,
and (with `arcdesk restore`) a kill -9.

Needs Xorg with the dummy driver, as root: it runs in the Linux test image
(`docker build -t arcdesk-linux-test tests/linux`, then
`docker run --rm -v "$PWD:/src" arcdesk-linux-test /venv/bin/python -m pytest -q tests/test_host_x11.py`)
and skips elsewhere.
"""
import glob
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request

import pytest

XORG = shutil.which("Xorg") or ("/usr/lib/xorg/Xorg" if os.path.exists("/usr/lib/xorg/Xorg") else None)
DUMMY = glob.glob("/usr/lib/xorg/modules/drivers/dummy_drv.so") + glob.glob("/usr/lib/*/xorg/modules/drivers/dummy_drv.so")
pytestmark = pytest.mark.skipif(not (XORG and DUMMY and hasattr(os, "geteuid") and os.geteuid() == 0),
                                reason="needs Xorg with the dummy driver, as root (the Linux test image)")

# a 1920x1080 "laptop" output in a framebuffer that may grow to 7680x2160, like a real GPU
CONF = """Section "Device"
    Identifier "dummy"
    Driver "dummy"
    VideoRam 256000
EndSection
Section "Monitor"
    Identifier "monitor"
    HorizSync 5.0 - 1000.0
    VertRefresh 5.0 - 200.0
    Modeline "1920x1080" 148.50 1920 2008 2052 2200 1080 1084 1089 1125 +hsync +vsync
EndSection
Section "Screen"
    Identifier "screen"
    Device "dummy"
    Monitor "monitor"
    DefaultDepth 24
    SubSection "Display"
        Depth 24
        Modes "1920x1080"
        Virtual 7680 2160
    EndSubSection
EndSection
"""


@pytest.fixture
def x(tmp_path):
    conf = tmp_path / "xorg.conf"
    conf.write_text(CONF)
    disp = ":97"
    server = subprocess.Popen([XORG, disp, "-config", str(conf), "-noreset", "-nolisten", "tcp",
                               "-logfile", str(tmp_path / "xorg.log")], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    env = dict(os.environ, DISPLAY=disp, XDG_CONFIG_HOME=str(tmp_path / "cfg"))
    for _ in range(100):
        if subprocess.run(["xrandr"], env=env, capture_output=True).returncode == 0:
            break
        time.sleep(0.1)
    subprocess.run(["xrandr", "--fb", "1920x1080"], env=env, capture_output=True)
    yield env
    server.terminate()
    server.wait(10)


def xr(env, *args):
    return subprocess.run(["xrandr", *args], env=env, capture_output=True, text=True).stdout


def monitors(env):
    """ArcDesk monitor name -> geometry, from `xrandr --listmonitors`."""
    return dict(re.findall(r"(ArcDesk-\d+)\s+(\S+)", xr(env, "--listmonitors")))


def desktop(env):
    return re.search(r"current (\d+) x (\d+)", xr(env, "--query")).groups()


def host(env, tmp_path, *args):
    return subprocess.Popen([sys.executable, "-m", "arcdesk", "host", "--preset", "triple",
                             "--json", str(tmp_path / "host.json"), *args],
                            env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)


def until_three(env, p):
    for _ in range(100):
        m = monitors(env)
        if len(m) == 3:
            return m
        assert p.poll() is None, p.stdout.read()
        time.sleep(0.1)
    raise AssertionError(f"no virtual monitors: {xr(env, '--listmonitors')}")


def assert_put_back(env):
    assert monitors(env) == {}
    assert desktop(env) == ("1920", "1080")


def test_triple_is_made_and_put_back_after_the_run(x, tmp_path):
    p = host(x, tmp_path, "--run-for", "3")
    m = until_three(x, p)
    # beside the laptop output, in yaw order
    assert [re.sub(r"/\d+", "", m[f"ArcDesk-{i}"]) for i in (1, 2, 3)] == ["1920x1080+1920+0", "1920x1080+3840+0", "1920x1080+5760+0"]
    assert desktop(x) == ("7680", "1080")
    lay = json.loads((tmp_path / "host.json").read_text())
    assert lay["platform"] == "x11"
    assert [(d["name"], d["display"], d["x"], d["yaw"]) for d in lay["displays"]] == [
        ("Left", "ArcDesk-1", 1920, -38), ("Center", "ArcDesk-2", 3840, 0), ("Right", "ArcDesk-3", 5760, 38)]
    # the same layout from the API the phone reads through its tunnel (11.2)
    for _ in range(50):
        try:
            with urllib.request.urlopen("http://127.0.0.1:7700/api/host", timeout=2) as r:
                assert json.loads(r.read()) == lay
            break
        except urllib.error.URLError:
            time.sleep(0.1)
    else:
        raise AssertionError("GET /api/host did not answer")
    out, _ = p.communicate(timeout=15)
    assert p.returncode == 0, out
    assert "displays put back" in out
    assert_put_back(x)
    with pytest.raises(urllib.error.URLError):           # the API went with the displays
        urllib.request.urlopen("http://127.0.0.1:7700/api/host", timeout=2)


@pytest.mark.parametrize("sig", [signal.SIGTERM, signal.SIGINT])
def test_a_signal_puts_the_desktop_back(x, tmp_path, sig):
    p = host(x, tmp_path)
    until_three(x, p)
    p.send_signal(sig)
    out, _ = p.communicate(timeout=15)
    assert p.returncode == 0, out
    assert_put_back(x)


def test_after_a_kill_restore_puts_it_back(x, tmp_path):
    p = host(x, tmp_path)
    until_three(x, p)
    p.kill()
    p.wait(10)
    assert len(monitors(x)) == 3          # nothing could run
    r = subprocess.run([sys.executable, "-m", "arcdesk", "restore"], env=x, capture_output=True, text=True)
    assert r.returncode == 0, r.stdout + r.stderr
    assert_put_back(x)

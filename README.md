# ArcDesk

Virtual monitors that stay put in space, for display glasses (RayNeo/TCL, experimental XREAL) on **macOS and Linux**.

Out of the box, display glasses act like a monitor bolted to your face: the picture moves with your head.
ArcDesk turns them into an AR workspace:

- It creates one or more **virtual displays**, real displays that your OS and apps can use.
- It reads the glasses' **head tracking** (IMU, 500 Hz).
- It draws those displays as **screens floating in the room**. You choose where each one is, how big, how far away and how curved.

![three virtual monitors](docs/render-triple.png)

*Three virtual 1080p monitors in an arc (the `triple` layout), rendered with a wide field of view to show the whole layout.
In the glasses you see a 46° window onto this, and turning your head looks around.
On the optics, black is transparent.*

## Features

- **Virtual displays**
  - **macOS:** real extra displays via `CGVirtualDisplay`. Drag windows onto them, put the Dock or full-screen apps there.
  - **Linux/X11:** xrandr virtual monitors.
  - **Linux/Wayland:** the ScreenCast portal, using a virtual source where supported.
- **Head tracking:** 500 Hz gyro and accelerometer fusion, with:
  - automatic gyro-bias learning (no drift at rest; the bias is remembered between runs),
  - motion prediction,
  - micro-jitter suppression.
- **Three modes**
  - **anchored:** the screens stay where you put them.
  - **follow:** the screens drift back in front of you after you look away.
  - **locked:** a normal glasses display, but still curved and resized.
- **Per-screen placement:** yaw, pitch, roll, distance, physical width, curvature (flat to a cylinder centred on you) and opacity.
- **Layouts:** `single`, `big` (cinema), `ultrawide` (curved 32:9), `triple`, `stack`, `mirror` (an existing display) and `test`.
- **Control panel** at <http://127.0.0.1:7700>
  - A top-down map of the room: drag screens to move them, scroll to resize. Plus sliders for everything.
  - Live head-direction cone, status and layouts.
  - Changes apply live.

  ![control panel](docs/panel.png)
- **Global hotkeys and glasses buttons** for recentering, mode, size and distance (see below).
- **Sharp text**
  - Zero-copy capture: IOSurface→OpenGL on macOS, MIT-SHM on X11.
  - Footprint-adaptive supersampling and light sharpening, so minified text stays crisp.
- **Smooth**
  - macOS renders at the glasses' full 120 Hz, paced by a display link and presented through Core Animation (≈1–2 ms per frame on a laptop GPU).
  - Linux uses vsync.
- **Stereo:** optional side-by-side 3D (`--stereo`) gives correct stereo depth for the screens.
- **Safe display handling:** display arrangement and mirroring are restored on exit. If ArcDesk crashes, `arcdesk restore` puts them back.

## Supported hardware

| Glasses | Head tracking | Status |
|---|---|---|
| RayNeo / TCL Air series (USB `1bbb:af50`, shows up as "SmartGlasses") | yes | **tested** (TCL "SmartGlasses" unit, firmware Feb 2025, macOS 14) |
| XREAL / Nreal Air, Air 2, Air 2 Pro, Air 2 Ultra, One (USB `3318:*`) | yes | experimental: protocol from open-source drivers, not hardware-tested |
| Any other glasses, or a second monitor | no | works in `locked` mode, or with `--tracker sim:mouse` for testing |

Platforms:

- **macOS 12.3+**: tested on macOS 14 Sonoma, Intel. Apple Silicon should work, since the native helper builds universal, but it is untested.
- **Linux X11**: tested end to end with Xorg in a container.
- **Linux Wayland**: GNOME/KDE via xdg-desktop-portal and PipeWire. Written to spec but not yet tested on real hardware.

## Install

### macOS

```sh
git clone <this repo> arcdesk && cd arcdesk
scripts/install-macos.sh
```

This needs Python 3.9+ and the Xcode Command Line Tools (for the small native helper). The script:

- creates `.venv`,
- builds `arcdesk/_native/libarcdesk_mac.dylib`,
- installs an `arcdesk` command in `~/.local/bin`,
- creates `~/Applications/ArcDesk.app`. Launch the app to start ArcDesk; launch it again to stop it.

The first time, macOS asks for **Screen Recording** permission, which ArcDesk needs in order to see the virtual displays. Allow it in *System Settings → Privacy & Security → Screen Recording* for ArcDesk (or your terminal), then start ArcDesk again.

### Linux

```sh
scripts/install-linux.sh
```

The script:

- installs a udev rule (`/etc/udev/rules.d/99-arcdesk-glasses.rules`) so your user can read the glasses' head tracking without root,
- creates `.venv` with system site-packages (for PyGObject on Wayland),
- adds an `arcdesk` command and a desktop entry.

Packages:

- Required: `xrandr`.
- Wayland: GStreamer with the PipeWire plugin. The script tells you the package names for Debian/Ubuntu, Fedora and Arch.

### Manual install

```sh
python3 -m venv .venv && .venv/bin/pip install -e .
.venv/bin/python -m arcdesk run
```

## Use

```sh
arcdesk                       # start with your saved layout (default: one 1080p screen in front of you)
arcdesk run --preset triple   # three screens in an arc
arcdesk run --preset ultrawide
arcdesk run --stereo          # side-by-side 3D (glasses switch to 3840x1080 while running)
arcdesk run --preview --tracker sim:mouse --source test   # try it without glasses
```

Plug in the glasses and start ArcDesk. Then:

1. Look straight ahead and keep still for a second. ArcDesk recenters automatically and learns the gyro bias; a small bar in the glasses shows calibration progress the first time.
2. Move windows onto the new display(s) as you would with any monitor.
   - On macOS the virtual displays sit **above** your laptop screen in *Displays* settings.
   - On X11 they sit to the **right**.
3. Press **Ctrl+Alt+Space** (Ctrl+Option+Space on a Mac) whenever you want to bring the screens back in front of you.

### Hotkeys (global)

| Keys | Action |
|---|---|
| Ctrl+Alt+Space | recenter (screens in front of where you look) |
| Ctrl+Alt+M | cycle anchored → follow → locked |
| Ctrl+Alt+= / Ctrl+Alt+- | bigger / smaller |
| Ctrl+Alt+] / Ctrl+Alt+[ | closer / farther |
| Ctrl+Alt+H | hide / show all screens |

To change the hotkeys, edit the `hotkeys` section of the config.

### Glasses buttons (RayNeo)

| Button | Default action |
|---|---|
| main button | recenter |
| wheel double-press | cycle mode |

ArcDesk also recenters automatically when the glasses wake up or are reconnected. Run `arcdesk probe` to see the event names your model's buttons send, and map them in the `buttons` section of the config.

### Command line

```sh
arcdesk probe             # live head-tracking readout + button events (check your glasses work)
arcdesk calibrate --save  # 2-step wizard: works out how the IMU is mounted if the scene moves the wrong way
arcdesk displays          # list displays
arcdesk init --preset triple   # write a config file to edit
arcdesk restore           # put display arrangement/mirroring back after a crash

# remote control of a running instance
arcdesk ctl recenter | mode | toggle | zoom_in | zoom_out | closer | farther | stereo | save | quit
arcdesk ctl preset:stack
arcdesk ctl set mode=follow fov_diagonal=48
arcdesk ctl status
```

The control panel uses the same small JSON API. It listens on `127.0.0.1:7700` only, and changes require an `X-ArcDesk` header, so web pages can't drive it.

## Configuration

The config lives at `~/.config/arcdesk/config.json`. Create it with `arcdesk init` or the panel's **Save** button. Its main keys are below.

```jsonc
{
  "mode": "anchored",          // anchored | follow | locked
  "fov_diagonal": 46,          // degrees: match your glasses (RayNeo Air 2/3s ≈ 46, XREAL Air ≈ 46, Air 2 Ultra ≈ 52)
  "predict_ms": 16,            // head-motion look-ahead; raise if screens lag, lower if they overshoot
  "jitter_deg": 0.03,          // soft dead zone for tiny head tremor
  "follow_threshold": 18,      // follow mode: degrees before the screens start following
  "sharpen": 0.2,
  "present": "auto",           // macOS: auto (Core Animation layer, full refresh rate) | gl (plain buffer swaps)
  "stereo": false, "ipd_mm": 63,
  "arrange": "auto",           // where virtual displays go in your desktop layout: auto | above | left | right | below
  "imu_axes": "",              // axis remap from `arcdesk calibrate`, e.g. "-x,y,-z"
  "screens": [
    {
      "name": "Main",
      "source": "virtual",     // virtual | display:<name or id> | test
      "width_px": 1920, "height_px": 1080, "hidpi": false, "refresh": 60,
      "yaw": 0, "pitch": 0, "roll": 0,   // degrees from straight ahead (+yaw = right, +pitch = up)
      "distance": 1.6,         // metres
      "width": 1.0,            // metres (height follows the aspect ratio)
      "curvature": 0,          // 0 flat … 1 cylinder centred on you
      "opacity": 1
    }
  ]
}
```

Tips:

- `hidpi: true` (macOS) renders the virtual display at 2× for crisper text, at more GPU cost.
- A screen 1 m wide at 1.6 m spans about 35° of the glasses' roughly 40° horizontal view. Smaller and closer gives the same apparent size.

## How it works

```
 glasses IMU (HID, 500 Hz) ──► fusion (Mahony + bias learning + prediction) ──► pose (anchored/follow/locked)
                                                                                     │
 virtual display(s) ──► capture ──► GL texture ──► curved screen meshes in 3D ◄──────┘
  macOS: CGVirtualDisplay     ScreenCaptureKit → IOSurface (zero-copy)        render to the glasses' display,
  X11:   xrandr virtual mon   MIT-SHM + XFixes cursor                          paced to its refresh (120 Hz)
  Wayland: portal ScreenCast  PipeWire → GStreamer
```

| Path | What it is |
|---|---|
| `arcdesk/devices/` | head trackers: `rayneo.py`, `xreal.py`, and `sim.py`, a simulator for testing without glasses |
| `arcdesk/fusion.py` | orientation filter |
| `arcdesk/pose.py` | recenter and modes |
| `arcdesk/displays/` | create, arrange and restore displays per OS |
| `arcdesk/capture/` | turn a display into a texture per OS |
| `arcdesk/render/` | OpenGL renderer and shaders |
| `arcdesk/control/` | HTTP API and control panel |
| `native/macos/arcdesk_mac.m` | Objective-C helper: virtual displays, display configuration, zero-copy capture, hotkeys, display-link pacing, overlay window |

On macOS, ArcDesk:

- un-mirrors the glasses for the session only,
- arranges the virtual displays above the main display,
- parks the glasses' own display diagonally off a corner, so the pointer doesn't wander onto it,
- draws in a borderless window on the glasses that is excluded from screen capture,
- presents each frame through a Core Animation layer backed by IOSurfaces. Plain OpenGL buffer swaps follow the *main* display's refresh, which would hold the 120 Hz glasses to the laptop panel's 60 Hz.

Everything is put back on exit.

On Linux/X11, ArcDesk adds a virtual monitor with `xrandr --setmonitor`, growing the screen, or uses a `VIRTUAL` output if the driver has one. It captures that region and renders full-screen on the glasses' output.

## Troubleshooting

**My displays are arranged strangely or mirrored differently after a crash.**
Run `arcdesk restore`. On macOS, display changes are made for the current session only, so logging out also resets them.

**The scene moves the wrong way, or tilts when I turn.**
Run `arcdesk calibrate --save`. It takes two poses and writes `imu_axes`. This mainly applies to XREAL and untested RayNeo models.

**The screens slowly drift.**
Keep your head still for about 1 s. ArcDesk learns the gyro bias whenever you are at rest and remembers it between runs. Recenter if needed.

**The virtual display is black or frozen (macOS).**
Grant Screen Recording permission (see Install) and restart ArcDesk. `arcdesk ctl status` shows per-screen frame counts and errors.

**Cannot open the glasses' IMU (Linux).**
Install the udev rule (`scripts/install-linux.sh`), then replug the glasses.

**Wayland.**
Each virtual screen asks once, through the desktop's own dialog, which screen or virtual monitor to share. The answer is remembered via a restore token.

- Recent GNOME and KDE Plasma can offer a *virtual* source.
- Where the dialog offers only existing monitors, use `"source": "display:<name>"`, or run an X11 session.

**Recording what the glasses show (macOS).**
ArcDesk's window is normally excluded from screen capture, so it can't feed back into its own capture. Start with `ARCDESK_SHAREABLE=1 arcdesk` to allow recording the glasses display for a demo.

**Wrong display picked as the glasses.**
Set `display_match` in the config to a substring or regex of the glasses' display name. `arcdesk displays` lists the names.

## Development

```sh
.venv/bin/pip install -e '.[dev]'
.venv/bin/python -m pytest          # unit tests (fusion, protocol parsing, config, pose, control API, xrandr parsing)
UNIVERSAL=1 native/macos/build.sh   # rebuild the macOS helper for arm64 + x86_64

# Linux X11 end-to-end test (Xorg dummy driver in Docker): creates a virtual monitor,
# puts windows on it, renders through ArcDesk and saves PNGs to $OUT
docker build -t arcdesk-linux-test tests/linux
docker run --rm -v "$PWD":/src:ro -v "$OUT":/out arcdesk-linux-test bash /src/tests/linux/run_x11_test.sh
```

![Linux X11 test render](docs/linux-x11.png)

*Linux X11 test: an xterm and a clock on the ArcDesk virtual monitor, rendered in 3D.*

## Credits

ArcDesk's code is original. The RayNeo and XREAL protocol details were cross-checked against these open-source projects:

- RayNeo: [verncat/RayNeo-Air-3S-Pro-OpenVR](https://github.com/verncat/RayNeo-Air-3S-Pro-OpenVR), [Fuut4/rayneo-pin](https://github.com/Fuut4/rayneo-pin), [MegaBadCoder/hovera](https://github.com/MegaBadCoder/hovera), [Chakker-git/Project-glasses](https://github.com/Chakker-git/Project-glasses), [taowen/ar-glass-lib](https://github.com/taowen/ar-glass-lib) and [raydeoliveira/xrctl](https://github.com/raydeoliveira/xrctl).
- XREAL: the community nrealAirLinuxDriver and ar-drivers-rs projects.

ArcDesk is not affiliated with RayNeo, TCL or XREAL.

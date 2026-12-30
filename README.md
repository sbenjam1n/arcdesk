# ArcDesk

**Virtual monitors that stay put in space, for display glasses, on macOS and Linux.**

Out of the box, display glasses such as RayNeo (TCL) Air and XREAL Air act like a monitor bolted to your face: the picture moves with your head.
ArcDesk turns them into an AR workspace:

- It creates real extra monitors that your OS and apps can use.
- It reads the glasses' head tracking 500 times a second.
- It draws those monitors as screens floating in the room. You choose where each screen is, how big, how far away and how curved.

Turn your head and you look around the screens, as you would with real monitors on a desk.

![three virtual monitors](docs/render-triple.png)

*Three virtual 1080p monitors in an arc (the `triple` layout).
This picture uses a wide field of view to show the whole layout. In the glasses you see a 46° window onto it, and turning your head looks around.
The glasses' optics show black as transparent, so you see the room around the screens.*

> **Status (v0.1.0):**
> - **Tested:** RayNeo Air-series glasses on macOS 14 (Intel), end to end, at the glasses' full 120 Hz. Linux X11 end to end in a container.
> - **Not yet tested on real hardware:** Linux Wayland, XREAL glasses and Apple Silicon. They are implemented.
>
> See [What has been verified](#what-has-been-verified).

## Contents

- [Features](#features)
- [Supported hardware and platforms](#supported-hardware-and-platforms)
- [Quick start](#quick-start)
- [Install](#install)
- [Using ArcDesk](#using-arcdesk)
- [Command-line reference](#command-line-reference)
- [Configuration reference](#configuration-reference)
- [Control API](#control-api)
- [How it works](#how-it-works)
- [Glasses protocols](#glasses-protocols)
- [Performance](#performance)
- [What has been verified](#what-has-been-verified)
- [Troubleshooting](#troubleshooting)
- [FAQ](#faq)
- [Roadmap](#roadmap)
- [Development](#development)
- [Credits](#credits)
- [License](#license)

## Features

- **Real virtual displays**
  - **macOS:** extra displays created with `CGVirtualDisplay`.
    - Drag windows onto them, or put the Dock or full-screen apps there.
    - They appear in *System Settings → Displays* like any monitor.
  - **Linux X11:** `xrandr` virtual monitors, or a driver's `VIRTUAL` output.
  - **Linux Wayland:** the ScreenCast portal, using a virtual source where the desktop offers one.
  - Instead of a virtual display, a screen can show an **existing display** (`display:<name>`) or a built-in **test pattern**.
- **Head tracking**
  - Gyro and accelerometer readings are combined 500 times a second (a Mahony filter).
  - Every gyro has a small error (bias) that makes the view drift. ArcDesk measures it whenever you hold still and remembers it for each pair of glasses between runs.
  - Motion prediction hides latency, and a soft dead zone hides tiny head tremor.
- **Three modes**
  - **anchored:** the screens stay where you put them in the room.
  - **follow:** the screens stay put until you look well away, then glide back in front of you. Good for walking or lying down.
  - **locked:** the screens are fixed to your view, as without ArcDesk, but with your own size, distance and curvature.
- **Per-screen placement:** yaw, pitch, roll, distance, physical width, curvature (flat to a cylinder centred on you) and opacity.
- **Layouts:** `single`, `big` (cinema), `ultrawide` (curved 32:9), `triple`, `stack`, `mirror` and `test`.
- **Control panel** in your browser at <http://127.0.0.1:7700>. Changes apply live.
  - A top-down map of the room: drag screens to move them, scroll to resize them.
  - Sliders for every setting.
  - A live cone showing where you're looking, plus status.
- **Global hotkeys and glasses buttons** for recentering, mode, size, distance and hiding.
- **Sharp text**
  - Captured frames go straight to the graphics card without copies: IOSurface → OpenGL on macOS, MIT-SHM on X11.
  - When a screen is drawn smaller than its pixel size, extra samples and light sharpening keep text crisp.
- **Smooth**
  - **macOS:** ArcDesk renders at the glasses' full 120 Hz. Frames are timed to the glasses' refresh and shown through Core Animation, using about 1.5 ms per frame on a laptop GPU.
  - **Linux:** frames are synchronised with the display refresh (vsync).
- **Stereo 3D:** optional side-by-side mode (`--stereo`) gives the screens real stereo depth.
- **Safe display handling**
  - ArcDesk changes your display arrangement only for the session and puts it back on exit.
  - If it crashes, `arcdesk restore` fixes things.
- **Try it without glasses:** a preview window, with a simulated head tracker that follows the mouse.

## Supported hardware and platforms

### Glasses

| Glasses | USB id | Head tracking | Status |
|---|---|---|---|
| RayNeo / TCL Air series (Air 2, 2s, 3s, 3s Pro and 4 Pro share the protocol); shows up as "SmartGlasses" | `1bbb:af50` | yes, 500 Hz | **tested** on an Air-series unit (firmware Feb 2025) |
| XREAL / Nreal Air, Air 2, Air 2 Pro, Air 2 Ultra, One | `3318:*` | yes | experimental: protocol taken from open-source drivers, not hardware-tested |
| Any other glasses, or an ordinary second monitor | – | no | works in `locked` mode, or with the simulated tracker for testing |

The glasses must connect over USB-C with DisplayPort Alt Mode, so the computer sees them as an external display. Head tracking travels over the same cable.

### Operating systems

| Platform | Status |
|---|---|
| macOS 12.3 or later, Intel | **tested** on macOS 14 Sonoma |
| macOS 12.3 or later, Apple Silicon | should work (the native helper is built for both Intel and Apple Silicon), untested |
| Linux, X11 | tested end to end with Xorg in a container |
| Linux, Wayland (GNOME, KDE Plasma) | written to spec for xdg-desktop-portal and PipeWire, untested on real hardware |
| Windows | not supported |

## Quick start

```sh
git clone https://github.com/sbenjam1n/arcdesk.git && cd arcdesk
scripts/install-macos.sh        # or scripts/install-linux.sh
arcdesk                          # plug in the glasses first
```

Then:

1. Open <http://127.0.0.1:7700>.
2. Look straight ahead and keep still for a second.
3. Press **Ctrl+Option+Space** (Ctrl+Alt+Space on Linux) to bring the screens in front of you.

If you don't have glasses to hand, you can try it in a window and steer with the mouse:

```sh
arcdesk run --preview --tracker sim:mouse --source test
```

## Install

You need Python 3.9 or later.

### macOS

```sh
scripts/install-macos.sh
```

The script:

- creates a virtual environment in `.venv`. Set `ARCDESK_VENV` to put it elsewhere, or `PYTHON` to choose the interpreter.
- installs ArcDesk and its Python dependencies (`hidapi`, `glfw`, `PyOpenGL`, `numpy`).
- uses the prebuilt native helper, which runs on both Intel and Apple Silicon. Only if it doesn't match your Mac does the script build the helper, which needs the Xcode Command Line Tools.
- installs an `arcdesk` command in `~/.local/bin`. Add that folder to your `PATH` if needed.
- creates `~/Applications/ArcDesk.app`.
  - Launch the app to start ArcDesk, and launch it again to stop it.
  - The app logs to `~/Library/Logs/ArcDesk.log`.

**Screen Recording permission.** The first time, macOS asks for Screen Recording permission, which ArcDesk needs to see its own virtual displays.

1. Allow it in *System Settings → Privacy & Security → Screen Recording*, for ArcDesk or for your terminal if you start it from there.
2. Start ArcDesk again.

Nothing is recorded or stored: frames go straight from the virtual display to the glasses.

### Linux

```sh
scripts/install-linux.sh
```

The script:

- lists any missing system packages, with their names for Debian/Ubuntu, Fedora and Arch.
- creates `.venv` with system site-packages, so it can use PyGObject on Wayland, and installs ArcDesk.
- installs a udev rule, `/etc/udev/rules.d/99-arcdesk-glasses.rules`, so your user can read the glasses' head tracking without root. It asks for `sudo`.
- adds an `arcdesk` command in `~/.local/bin` and a desktop entry.

System packages:

| Needed for | Debian/Ubuntu | Fedora | Arch |
|---|---|---|---|
| everything | `python3-venv x11-xserver-utils libhidapi-hidraw0` | `python3 xrandr hidapi` | `python xorg-xrandr hidapi` |
| Wayland | `python3-gi gir1.2-gstreamer-1.0 gstreamer1.0-pipewire gstreamer1.0-plugins-base` | `python3-gobject gstreamer1-plugins-base pipewire-gstreamer` | `python-gobject gst-plugins-base gst-plugin-pipewire` |

Replug the glasses after the udev rule is installed.

### From source, by hand

```sh
python3 -m venv .venv
.venv/bin/pip install -e .
.venv/bin/python -m arcdesk run
```

On Linux, also install the udev rule, then replug the glasses:

```sh
sudo install -m 644 scripts/99-arcdesk-glasses.rules /etc/udev/rules.d/
```

### Uninstall

macOS:

```sh
rm -f ~/.local/bin/arcdesk ~/Library/Logs/ArcDesk.log
rm -rf ~/Applications/ArcDesk.app ~/.config/arcdesk
```

Linux:

```sh
rm -f ~/.local/bin/arcdesk ~/.local/share/applications/arcdesk.desktop
rm -rf ~/.config/arcdesk
sudo rm /etc/udev/rules.d/99-arcdesk-glasses.rules && sudo udevadm control --reload-rules
```

Then delete the cloned folder, which holds the `.venv`. On macOS you can also remove ArcDesk from the Screen Recording list in System Settings.

## Using ArcDesk

### First run

1. Plug in the glasses and start ArcDesk with `arcdesk`, or with the ArcDesk app on macOS.
2. Look straight ahead and keep still for about a second.
   - ArcDesk measures the gyro's drift and puts the screens in front of you.
   - The first time, a small bar in the glasses shows its progress.
3. Move windows onto the new display or displays, as you would with any monitor.
   - On macOS the virtual displays sit **above** your laptop screen in *Displays* settings.
   - On X11 they sit to the **right**.
   - Change this with the `arrange` setting.
4. Press **Ctrl+Option+Space** (Ctrl+Alt+Space on Linux) whenever you want to bring the screens back in front of you.
5. Open <http://127.0.0.1:7700> to arrange the screens. Click **Save** to keep the layout for next time.

If turning your head moves the scene the wrong way, run `arcdesk calibrate --save` (see [Troubleshooting](#troubleshooting)).

### Layouts

| Preset | Screens |
|---|---|
| `single` (default) | one 1080p screen, 1 m wide at 1.6 m |
| `big` | a 2.6 m "cinema" screen at 2.6 m, slightly curved |
| `ultrawide` | one 3840×1080 screen, 2.4 m wide, fully curved around you |
| `triple` | three 1080p screens in an arc, 38° apart |
| `stack` | two 1080p screens, one above the other |
| `mirror` | your main display (no virtual display) |
| `test` | a built-in test pattern (no virtual display) |

There are three ways to pick a layout:

- start with `arcdesk run --preset triple`,
- use the layout buttons in the panel,
- run `arcdesk ctl preset:triple` while ArcDesk is running.

You can then adjust every screen individually.

### Modes

| Mode | Behaviour | Good for |
|---|---|---|
| `anchored` (default) | Screens stay where you put them; recenter when you like. | desk work |
| `follow` | Screens stay put until you look more than `follow_threshold` degrees away, then glide back in front of you. | walking around, lying down, a moving vehicle |
| `locked` | Screens are fixed to your view. | when you don't want head tracking, or don't have it |

Cycle modes with any of:

- **Ctrl+Option+M**,
- the panel,
- a double press of the glasses' wheel,
- `arcdesk ctl mode`.

### Hotkeys

The hotkeys work in any app. On a Mac, Alt is the Option key.

| Keys | Action |
|---|---|
| Ctrl+Alt+Space | recenter: screens in front of where you look |
| Ctrl+Alt+M | cycle anchored → follow → locked |
| Ctrl+Alt+= / Ctrl+Alt+- | bigger / smaller |
| Ctrl+Alt+] / Ctrl+Alt+[ | closer / farther |
| Ctrl+Alt+H | hide / show all screens |

- To change the keys, edit the `hotkeys` section of the config.
- On Wayland, global hotkeys only reach ArcDesk while an X11 (XWayland) app has focus. Instead, bind keys in your desktop's shortcut settings to commands such as `arcdesk ctl recenter`.

### Glasses buttons (RayNeo)

| Button | Default action |
|---|---|
| main button | recenter |
| wheel, double press | cycle mode |

ArcDesk also recenters automatically when the glasses wake up or are reconnected.

To change what the buttons do:

1. Run `arcdesk probe` and press the buttons, to see the event name each one sends.
   - The names are `button`, `wheel`, `wheel_long`, `wheel_double`, `volume_up`, `volume_down`, `brightness`, `sleep` and `wake`.
   - The volume and brightness events may already have built-in jobs on the glasses.
2. Map those names in the `buttons` section of the config. The actions are the same as in the [control API](#control-api).

### Control panel

![control panel](docs/panel.png)

The panel at <http://127.0.0.1:7700> shows:

- **Status:** tracker, sensor rate, frame rate, head direction, calibration, and which display is the glasses.
- **A top-down map of the room:**
  - You are the dot at the bottom, and the cone is where you are looking.
  - Drag a screen to move it around you, and scroll over it to resize it.
- **Controls:** recenter, mode, hide/show, save, and the layouts.
- **Per-screen settings:**
  - name, source, resolution, yaw, pitch, roll, distance, width, curvature and opacity.
  - You can add and remove screens here. Changing a screen's source or resolution recreates its virtual display.

The panel only talks to ArcDesk on your own machine.

### Stereo 3D

```sh
arcdesk run --stereo
```

In stereo mode ArcDesk:

- switches the glasses to their 3840×1080 side-by-side mode,
- draws one view per eye, offset by the distance between your pupils (`ipd_mm`, default 63),
- switches the glasses back to 2D when it exits.

The screens then have real depth: a nearer screen looks nearer. Toggle stereo while running with `arcdesk ctl stereo`.

### Trying it without glasses

```sh
arcdesk run --preview --tracker sim:mouse --source test   # steer with the mouse
arcdesk run --preview --tracker sim:sweep                 # a slow scripted look-around
```

`--preview` renders into an ordinary window instead of the glasses' display.

## Command-line reference

`arcdesk` with no subcommand means `arcdesk run`. Options for every command:

- `-v` / `--verbose`
- `--config PATH`
- `--version`

| Command | What it does |
|---|---|
| `arcdesk run` | start ArcDesk |
| `arcdesk probe [--seconds N]` | show live head tracking and button events, to check your glasses work |
| `arcdesk record FILE [--seconds N] [--tracker T]` | record head tracking to a file (`.adim`, or `.jsonl` for text; format in [docs/adim-format.md](docs/adim-format.md)) |
| `arcdesk imu-bridge [--port 7701] [--tracker T]` | stream live head tracking over TCP, for the Android app in the emulator (`adb reverse tcp:7701 tcp:7701`) or your own tools |
| `arcdesk render-replay FILE --out DIR [--every S] [--size WxH] [--mode M]` | render a recording offscreen on its own clock, with every screen as a test pattern: PNG frames every S seconds (default 0.5) and a `manifest.json` with each frame's head angles and SHA-256. The same recording and config always give the same frames, so it doubles as a snapshot test |
| `arcdesk calibrate [--save]` | work out how the motion sensor is mounted, in two steps, if the scene moves the wrong way |
| `arcdesk displays` | list displays with ids, resolutions, positions, and main, built-in and mirroring flags |
| `arcdesk init [--preset P] [--force]` | write a config file to edit; it won't overwrite an existing one without `--force` |
| `arcdesk host [--preset P] [--json FILE]` | make virtual displays, with no glasses attached, for the Android app to show over VNC; prints where each display is and where its screen floats (also served to the phone, through its SSH tunnel, as `GET /api/host` on the control port), and puts everything back on Ctrl+C. On X11 with x11vnc installed, each display gets its own VNC server on this machine only (ports from 5901; `--no-vnc` to skip). On macOS ArcDesk serves each display itself the same way, because Screen Sharing has no port per display; that needs the Screen Recording permission, and Accessibility for the phone's pointer and keys |
| `arcdesk restore` | put display arrangement and mirroring back after a crash |
| `arcdesk ctl ACTION [ARGS] [--port N]` | control a running ArcDesk |

`arcdesk run` options:

| Option | Meaning |
|---|---|
| `--preset NAME` | screen layout: `single`, `big`, `ultrawide`, `triple`, `stack`, `mirror`, `test` |
| `--mode MODE` | `anchored`, `follow` or `locked` |
| `--tracker T` | `auto` (default), `rayneo`, `xreal`, `sim:sweep`, `sim:mouse`, `sim:still`, or `replay:<file>` to replay a recording |
| `--source S` | override every screen's source: `virtual`, `test` or `display:<name>` |
| `--stereo` | side-by-side 3D |
| `--preview` | render into a normal window instead of the glasses |
| `--port N` | control panel port (default 7700) |
| `--no-unmirror` | leave display mirroring alone |
| `--snapshot FILE`, `--snapshot-after S` | for debugging: save a PNG of the rendered view after S seconds |
| `--run-for S` | for debugging: quit after S seconds |

`arcdesk ctl` actions:

```sh
arcdesk ctl recenter | mode | toggle | zoom_in | zoom_out | closer | farther | stereo | save | quit
arcdesk ctl preset:stack
arcdesk ctl set mode=follow fov_diagonal=48      # values are parsed as JSON where possible
arcdesk ctl status
arcdesk ctl config
```

## Configuration reference

The config lives at `~/.config/arcdesk/config.json`, or `$XDG_CONFIG_HOME/arcdesk/` if that is set.

- Create it with `arcdesk init` or the panel's **Save** button.
- Unknown keys are ignored with a warning.
- Most settings can also be changed live, from the panel or with `arcdesk ctl set`.

### General settings

| Key | Default | Meaning |
|---|---|---|
| `mode` | `"anchored"` | `anchored`, `follow` or `locked` |
| `tracker` | `"auto"` | `auto`, `rayneo`, `xreal`, `sim:sweep`, `sim:mouse`, `sim:still` |
| `fov_diagonal` | `46` | The glasses' diagonal field of view, in degrees. RayNeo Air 2/3s ≈ 46, XREAL Air ≈ 46, Air 2 Ultra ≈ 52. |
| `predict_ms` | `16` | How far ahead to predict head motion. Raise it if the screens lag behind your head; lower it if they overshoot. |
| `jitter_deg` | `0.03` | Soft dead zone for tiny head tremor (0 = off). |
| `follow_threshold` | `18` | Follow mode: how many degrees you can look away before the screens follow. |
| `follow_speed` | `2.5` | Follow mode: how fast the screens catch up (1/s). |
| `recenter_pitch` | `true` | Recentering also levels pitch to where you look. |
| `sharpen` | `0.2` | Text sharpening when a screen is drawn smaller than its pixel size. |
| `stereo` | `false` | Side-by-side 3D. |
| `ipd_mm` | `63` | Distance between your pupils, for stereo. |
| `present` | `"auto"` | macOS only. `auto`/`layer` shows frames through Core Animation, at the full refresh rate; `gl` uses plain buffer swaps. |
| `arrange` | `"auto"` | Where the virtual displays go in your desktop layout: `auto` (above on macOS, right on X11), `above`, `left`, `right`, `below`. |
| `unmirror` | `true` | Turn off mirroring of the glasses while running. |
| `display_match` | `"SmartGlasses\|RayNeo\|TCL\|XREAL\|Air\|nreal"` | A regular expression or substring that identifies the glasses' display. |
| `imu_axes` | `""` | How the motion sensor's axes are mounted, written by `arcdesk calibrate`, for example `"-x,y,-z"`. |
| `worn_threshold` | `0` | Proximity-sensor value that means "on the head" (0 = ignore). |
| `control_host`, `control_port` | `"127.0.0.1"`, `7700` | Where the control panel and API listen. |
| `hotkeys` | see [Hotkeys](#hotkeys) | Action → key combination, for example `"recenter": "ctrl+alt+space"`. |
| `buttons` | `{"button": "recenter", "wheel_double": "mode"}` | Glasses button → action. |
| `screens` | one `single` screen | The list of screens, below. |

### Screen settings

| Key | Default | Meaning |
|---|---|---|
| `name` | `"Screen 1"` | Label, also used as the virtual display's name. |
| `source` | `"virtual"` | `virtual` creates a new display; `display:<name or id>` shows an existing one (`display:main` for the main display); `test` shows a test pattern. |
| `width_px`, `height_px` | `1920`, `1080` | Virtual display resolution. |
| `hidpi` | `false` | macOS only: renders the display at double resolution for crisper text, at more GPU cost. |
| `refresh` | `60` | Refresh rate of the virtual display and its capture. |
| `yaw`, `pitch`, `roll` | `0` | Degrees from straight ahead (+yaw = right, +pitch = up). |
| `distance` | `1.6` | Metres from your eyes. |
| `width` | `1.0` | Metres; the height follows the aspect ratio. |
| `curvature` | `0` | 0 = flat … 1 = a cylinder centred on you. |
| `opacity` | `1` | 0 to 1. |
| `enabled` | `true` | Hide a screen without deleting it. |

A screen 1 m wide at 1.6 m spans about 35° of the glasses' roughly 40° horizontal view. A smaller screen placed closer looks the same size.

### Example

```json
{
  "mode": "anchored",
  "fov_diagonal": 46,
  "screens": [
    {"name": "Code",  "width_px": 1920, "height_px": 1080, "yaw": -30, "distance": 1.4, "width": 1.0},
    {"name": "Docs",  "width_px": 1920, "height_px": 1080, "yaw": 30,  "distance": 1.4, "width": 1.0},
    {"name": "Video", "width_px": 1920, "height_px": 1080, "pitch": 28, "distance": 3.0, "width": 2.4, "curvature": 0.3}
  ]
}
```

Other files in the same folder:

- `calibration.json`: the measured gyro drift for each pair of glasses, so the screens are steady sooner on the next start.
- `portal-tokens.json` (Wayland): remembers your screen-sharing choices, so the dialog doesn't come back.

## Control API

ArcDesk serves a small JSON API, which the control panel and `arcdesk ctl` use.

| Request | What it does |
|---|---|
| `GET /` | the control panel |
| `GET /api/status` | live state: tracker, sensor rate, calibration and gyro bias, head direction, mode, frame rate, render time, glasses display, capture status of each screen, recent events |
| `GET /api/config` | the current configuration |
| `GET /api/presets` | the layout names |
| `POST /api/config` | apply part of a configuration live (a JSON object) |
| `POST /api/action/<name>` | `recenter`, `mode`, `toggle`, `zoom_in`, `zoom_out`, `closer`, `farther`, `stereo`, `save`, `quit` |
| `POST /api/preset/<name>` | switch layout |

```sh
curl -s http://127.0.0.1:7700/api/status
curl -s -X POST -H 'X-ArcDesk: 1' http://127.0.0.1:7700/api/action/recenter
curl -s -X POST -H 'X-ArcDesk: 1' -d '{"mode": "follow"}' http://127.0.0.1:7700/api/config
```

**Security:** websites you visit can't control ArcDesk:

- The server listens on `127.0.0.1` only.
- It rejects any request whose `Host` header isn't `127.0.0.1`, `localhost` or `[::1]`. That stops a malicious site from reaching it through its own domain name (DNS rebinding).
- Every `POST` must carry an `X-ArcDesk: 1` header. A browser won't send that header to another site unless the site approves it first (a CORS preflight), and ArcDesk never approves.

The API also makes ArcDesk easy to script, for example from a Stream Deck, Hammerspoon, a window-manager key binding or a shell alias.

## How it works

```mermaid
flowchart LR
    subgraph G["Display glasses"]
        IMU["Motion sensor<br/>USB HID, 500 Hz"]
        OUT["Glasses display<br/>1920×1080 @ 120 Hz"]
    end
    subgraph A["ArcDesk"]
        DEV["devices/<br/>rayneo · xreal · sim"]
        FUS["fusion.py<br/>Mahony filter, bias learning, prediction"]
        POSE["pose.py<br/>recenter · anchored / follow / locked"]
        DISP["displays/<br/>create, arrange, restore"]
        CAP["capture/<br/>zero-copy textures"]
        REN["render/<br/>curved screens in 3D, per eye"]
        CTL["control/<br/>HTTP API + panel"]
    end
    APPS["Your apps and windows"] --> DISP
    IMU --> DEV --> FUS --> POSE --> REN
    DISP --> CAP --> REN --> OUT
    CTL -. live settings .-> POSE
    CTL -. live settings .-> REN
```

For each frame, ArcDesk:

1. waits for the glasses' next refresh, using a display link on macOS and vsync on Linux,
2. predicts where your head will be pointing when the frame appears,
3. picks up any new frames from the virtual displays, which costs little when nothing has changed,
4. draws each screen as a curved mesh in 3D, once per eye in stereo mode,
5. shows the frame on the glasses' display.

### Head tracking

The glasses report raw gyro and accelerometer readings, and `fusion.py` turns them into a head direction:

- It integrates the gyro to follow head rotation.
- Whenever the accelerometer reads about 1 g, it also pulls pitch and roll towards gravity. This is a Mahony-style complementary filter.
- The glasses have no usable compass (magnetometer), so nothing fixes left-right direction (yaw). "Recentering" stores your current direction as straight ahead.

Every gyro has a small bias that makes the integrated direction drift. ArcDesk measures it whenever your head is still, at start-up and any time later, and saves it for each pair of glasses.

Prediction extrapolates head rotation by `predict_ms`. This hides the delay between reading the sensor and the light reaching your eyes.

`pose.py` turns the head direction into the view for the current mode. In follow mode, once you look away by more than the threshold, it smoothly rotates the scene back in front of you.

### Virtual displays and capture

**macOS.**

- ArcDesk creates displays with `CGVirtualDisplay` and captures them with ScreenCaptureKit.
- Captured frames arrive as IOSurfaces, which are bound straight to OpenGL textures, without copies.

For the session only (`kCGConfigureForSession`), ArcDesk:

- un-mirrors the glasses,
- arranges the virtual displays above the main display,
- parks the glasses' own display diagonally off a corner, so the pointer doesn't wander onto it,
- draws in a borderless window on the glasses. That window is excluded from screen capture, so ArcDesk never captures itself.

macOS sometimes turns mirroring back on a little later, so a watchdog re-applies the arrangement. Everything is put back on exit.

**Linux X11.**

- ArcDesk adds a virtual monitor with `xrandr --setmonitor`, enlarging the X screen to make room. If the graphics driver has a `VIRTUAL` output, it uses that instead.
- It captures that region with MIT-SHM and draws the mouse pointer using the XFixes extension.
- It renders full screen on the glasses' output, and removes the monitor on exit.

**Linux Wayland.**

- Each screen asks the desktop to share a screen, through xdg-desktop-portal's ScreenCast interface.
- Frames arrive over PipeWire, through GStreamer.
- A restore token remembers your choice.

### Rendering

ArcDesk draws each screen with OpenGL 3.3 as a mesh, curved along a cylinder when `curvature` is above 0.

A 1080p screen usually covers fewer of the glasses' pixels than it has itself. The shader therefore takes 4 to 16 texture samples per pixel, depending on how much the screen is shrunk, and adds light sharpening. That keeps small text readable instead of shimmering.

On macOS, plain OpenGL buffer swaps are timed to the *main* display. With a 60 Hz laptop panel as the main display, that would hold the 120 Hz glasses to an uneven 60 fps. So ArcDesk:

1. renders into one of three IOSurface-backed framebuffers in turn,
2. hands each finished frame to a Core Animation layer, which shows it at the glasses' own refresh rate.

## Glasses protocols

ArcDesk talks to the glasses directly over USB HID through `hidapi`, with no vendor software.

### RayNeo / TCL Air series

USB `1bbb:af50`, one vendor HID interface (usage page `0xFF00`), 64-byte reports, no report ids.

```
host → glasses : 66 <cmd> <value> <payload…>     (zero-padded to 64 bytes)
glasses → host : 99 <type> …

cmd   0x00 device info    0x01 IMU on    0x02 IMU off
      0x06 3D side-by-side mode           0x07 2D mode
      0x20 60 Hz          0x21 120 Hz

type 0x65  IMU frame (little-endian)
      4  float[3] accel m/s²        16 float[3] gyro °/s
      28 float temperature °C       32, 36, 52 float magnetometer
      40 u32 tick (100 µs units)    44 float proximity   48 float ambient light
type 0xC8  ack / notification; byte 8 is the code
      0x41 sleep   0x42 wake   0x49 / 0x59 button   0x51 / 0x52 volume down / up
      0x09 brightness   0x54 wheel press   0x57 wheel long press   0x22 wheel double press
```

- Body axes: x right, y up, z towards the face. Level and at rest, y reads about +9.8.
- The unit tests include real frames captured from the glasses.

### XREAL / Nreal Air family (experimental)

USB `3318:*`, IMU on HID interface 3.

```
host → glasses : AA <crc32 le> <len le16> <msgid> <data…>
                 crc32 over (len, msgid, data); len = 3 + len(data)
                 msgid 0x19, data 01 = start IMU stream (00 = stop)
glasses → host : IMU packet, 64 bytes, about 1000 Hz
      0  01 02 signature         2  temperature
      4  u64 timestamp (ns)      12 gyro: i16 multiplier, i32 divisor, i24 x, y, z
      27 accel: i16 multiplier, i32 divisor, i24 x, y, z     42 magnetometer (ignored)
      gyro = raw × mult / div  °/s      accel = raw × mult / div  g
```

If you own XREAL glasses, `arcdesk probe` and `arcdesk calibrate` will show whether this works. Please report back.

## Performance

Measured on an Intel MacBook Pro (Radeon Pro 5300M) with macOS 14 and RayNeo glasses at 1920×1080, 120 Hz. The glasses were an extended display next to the 60 Hz laptop panel.

| Measurement | Result |
|---|---|
| Head-tracking rate | 500 Hz |
| Frame rate on the glasses, with Core Animation presentation (`present: auto`) | 112–120 fps |
| Render time per frame | 1.3–1.8 ms of the 8.3 ms available at 120 Hz |
| Frame rate with plain OpenGL buffer swaps (`present: gl`), for comparison | about 58–62 fps, uneven |
| Motion prediction | 16 ms by default |

`arcdesk ctl status` reports `fps` and `render_ms` live, so you can check your own machine.

## What has been verified

| Area | Status | How |
|---|---|---|
| RayNeo head-tracking protocol | ✅ | live glasses at 500 Hz; captured frames in the unit tests |
| macOS virtual displays, arrangement and restore | ✅ | real hardware, macOS 14 (Intel), single and triple layouts |
| macOS output on the glasses | ✅ | captured the glasses' own display: upright, correct colours, live, 120 Hz |
| Stereo side-by-side | ✅ | measured on-screen parallax matches the expected value |
| Linux X11 virtual monitor, capture, full-screen render, restore | ✅ | Xorg with the dummy driver in Docker |
| Install scripts | ✅ | run with a scratch home folder (macOS) and in a container (Linux) |
| Unit tests | ✅ | 47 tests, passing on macOS and Linux |
| Head-motion directions while worn | ⚠️ | not yet confirmed on a head; `arcdesk calibrate` fixes the axes if needed |
| RayNeo button codes | ⚠️ | taken from the protocol notes; check yours with `arcdesk probe` |
| Linux Wayland | ⚠️ | untested |
| XREAL glasses | ⚠️ | untested |
| Apple Silicon | ⚠️ | untested |

## Troubleshooting

**My displays are arranged strangely or mirrored differently after a crash.**
Run `arcdesk restore`. On macOS, display changes are made for the current session only, so logging out also resets them.

**The scene moves the wrong way, or tilts when I turn.**
Run `arcdesk calibrate --save`. It asks you to hold two poses and writes `imu_axes` to the config. This mainly applies to XREAL glasses and untested RayNeo models.

**The screens slowly drift.**
Keep your head still for about a second. ArcDesk measures the gyro's drift whenever you are at rest and remembers it between runs. Recenter if needed.

**The screens lag behind or overshoot my head.**
Adjust `predict_ms`: higher if they lag, lower if they overshoot.

**The virtual display is black or frozen (macOS).**
Grant Screen Recording permission (see [Install](#macos)) and restart ArcDesk. `arcdesk ctl status` shows each screen's frame count and any errors.

**The frame rate is low (macOS).**
Check `fps` and `render_ms` in `arcdesk ctl status`.

- If `present` is set to `gl`, set it back to `auto`.
- `hidpi: true` doubles the resolution of a screen, which costs frame rate when several screens use it.

**`arcdesk` says it can't find the glasses.**

1. Run `arcdesk probe`.
2. Use a cable and port that carry both DisplayPort video and USB data.
3. On Linux, install the udev rule and replug the glasses.

**Cannot open the glasses' motion sensor (Linux).**
Install the udev rule with `scripts/install-linux.sh`, then replug the glasses.

**Wrong display picked as the glasses.**
Set `display_match` in the config to a substring or regular expression of the glasses' display name. `arcdesk displays` lists the names.

**Wayland.**
Each virtual screen asks once, through the desktop's own dialog, which screen or virtual monitor to share. A restore token remembers the answer.

- Recent GNOME and KDE Plasma can offer a *virtual* source.
- If the dialog only offers existing monitors, use `"source": "display:<name>"`, or log into an X11 session.

**Recording what the glasses show (macOS).**
ArcDesk's window is normally excluded from screen capture, so it can't feed back into its own capture. To record the glasses' display for a demo, start with `ARCDESK_SHAREABLE=1 arcdesk`.

**macOS slows ArcDesk down in the background.**
ArcDesk turns off App Nap while it runs. Set `ARCDESK_ALLOW_APPNAP=1` if you want to allow App Nap anyway.

**Where are the logs?**
In the terminal you started ArcDesk from; add `-v` for more detail. ArcDesk.app logs to `~/Library/Logs/ArcDesk.log`.

## FAQ

**Does ArcDesk need the internet or an account?**
No. Everything runs on your machine. The control panel listens only locally, and nothing is sent anywhere.

**Does it record my screen?**
No. It captures only the displays it shows in the glasses: its own virtual displays, or a display you chose with `display:`. Frames go straight to the graphics card, and nothing is saved to disk.

**Can I walk around, or lean towards a screen?**
Not yet. These glasses sense rotation but not position (3 degrees of freedom). You can look around freely, but moving your head sideways doesn't change the view. See the [Roadmap](#roadmap).

**Does it change my displays permanently?**
No.

- On macOS, changes apply to the login session only and are undone on exit.
- On Linux, ArcDesk removes its virtual monitors and restores the screen layout on exit.
- `arcdesk restore` covers crashes.

**Can I use my laptop screen at the same time?**
Yes. While ArcDesk runs, the laptop screen is a normal display beside the virtual ones, and the pointer moves between them as usual.

**How many screens can I have?**
As many as your graphics card and OS allow. Each screen adds capture and drawing work, so check `fps` in `arcdesk ctl status` as you add them.

**Is this an official RayNeo, TCL or XREAL product?**
No. ArcDesk is independent and not affiliated with any glasses maker.

## Roadmap

Ideas, roughly in order:

- **Virtual environments:** surroundings behind the screens instead of see-through black, with a brightness control. These could be:
  - 360° panoramic backdrops,
  - animated built-in scenes (space, sunset, aurora),
  - 3D rooms loaded from glTF models, such as a cinema, an office or a desk, with real depth in stereo mode.
- **Lean-in depth:** rough head-position tracking from the laptop webcam, to add some depth while you sit at the laptop.
- **Window screens:** show a single app window as its own floating screen.
- **Hardware coverage:**
  - Verify Linux Wayland, XREAL glasses and Apple Silicon.
  - Confirm the RayNeo button codes.
- **OpenXR on Linux:** a RayNeo driver for Monado, so VR apps can use the glasses as a headset that tracks rotation only.
- **Packaging:** Homebrew and PyPI.
- **ArcDesk for Android** (in development, [`android/`](android/README.md)). It shows floating screens on the glasses from a phone, with VNC remote desktops and a built-in SSH terminal as first-class screen sources. Its shared Kotlin core already reproduces the desktop head tracking exactly, its VNC client decodes a real TigerVNC desktop pixel for pixel (and the app floats a three-monitor VNC desktop in the emulator, each monitor its own screen), its SSH service carries terminals and VNC over one connection per host, and its terminal emulator matches recordings of vim, htop and tmux (and the app shows tmux sessions over SSH as see-through terminal screens in the emulator, with typing going to the screen you look at, a phone control panel that moves screens live, and computers found on the network and woken before connecting). With `arcdesk host` running on a Mac or a Linux X11 computer, one tap on the phone shows that computer's virtual displays where it suggests, over SSH. See the [execution plan](Plans/arcdesk-android-execution-plan-v1.53.md).

## Development

```sh
.venv/bin/pip install -e '.[dev]'
.venv/bin/python -m pytest              # unit tests
.venv/bin/python -m pyflakes arcdesk tests
UNIVERSAL=1 native/macos/build.sh       # rebuild the macOS helper for arm64 + x86_64
```

The unit tests cover:

- the 3D math,
- the fusion filter: yaw integration, gravity correction, initial alignment, bias learning (at rest, not from a turn slowing down) and prediction,
- RayNeo and XREAL packet parsing,
- config round-trips,
- pose modes and recentering,
- screen-mesh curvature,
- `xrandr` parsing,
- motion-sensor axis calibration,
- the control server's security checks,
- replay rendering: a recorded session rendered twice, offscreen, must give identical frames (`tests/test_replay_render.py`; it needs OpenGL, so CI runs the tests under Xvfb with Mesa).
- HUD drawing: each overlay rectangle is drawn exactly once, so translucent parts blend evenly (`tests/test_renderer_hud.py`, also OpenGL).
- the replay loop: the head orientation `render-replay` computes at each step of the golden recording, anchored and in follow mode, is pinned in `testdata/golden/sim_golden.replay.json`, which the Android app reproduces (`tests/test_adim.py`).

### Linux end-to-end test in Docker

```sh
docker build -t arcdesk-linux-test tests/linux
docker run --rm -v "$PWD":/src:ro -v "$OUT":/out arcdesk-linux-test bash /src/tests/linux/run_x11_test.sh
# add -e GLASSES=dummy to treat the dummy output as the glasses and test the full-screen path
```

The test:

1. starts Xorg with the dummy driver,
2. runs ArcDesk with a simulated head tracker,
3. opens an xterm and a clock on the virtual monitor,
4. saves what ArcDesk rendered to `$OUT`.

![Linux X11 test render](docs/linux-x11.png)

### Project layout

```
arcdesk/
  __main__.py          command line: run, probe, calibrate, displays, ctl, restore, init
  app.py               ties it together: devices, displays, renderer, control, events
  config.py            settings, presets, calibration storage
  fusion.py            orientation filter (Mahony, bias learning, prediction)
  pose.py              recenter and the anchored / follow / locked modes
  math3d.py            quaternions and matrices
  hotkeys.py           global hotkeys (macOS via the native helper, X11 via XGrabKey)
  native_mac.py        ctypes bindings for the macOS helper
  devices/             head trackers: rayneo.py, xreal.py, sim.py (simulator)
  displays/            create, arrange and restore displays: macos.py, linux.py, generic.py (fallback)
  capture/             displays → GL textures: macos.py, x11.py, portal.py (Wayland), testpattern.py
  render/              OpenGL renderer and shaders
  control/             HTTP API (server.py) and the control panel (panel.html)
  _native/             prebuilt universal libarcdesk_mac.dylib
native/macos/          Objective-C helper source: virtual displays, display configuration,
                       zero-copy capture, hotkeys, display-link pacing, Core Animation presentation
scripts/               installers, macOS app maker, udev rule
tests/                 unit tests; linux/ holds the Docker end-to-end test
docs/                  images for this README
```

### Contributing

- Run the unit tests and pyflakes before sending changes.
- Anything that touches displays must leave the user's arrangement exactly as it was, both on a normal exit and through `arcdesk restore`.
- On macOS, measure frame rate on the real glasses with `arcdesk ctl status`, not in preview. The preview window shows frames a different way.
- If you have different glasses, the output of `arcdesk probe` and `arcdesk displays` is the most useful thing to share.

## Credits

ArcDesk's code is original. The RayNeo and XREAL protocol details were cross-checked against these open-source projects:

- RayNeo:
  - [verncat/RayNeo-Air-3S-Pro-OpenVR](https://github.com/verncat/RayNeo-Air-3S-Pro-OpenVR)
  - [Fuut4/rayneo-pin](https://github.com/Fuut4/rayneo-pin)
  - [MegaBadCoder/hovera](https://github.com/MegaBadCoder/hovera)
  - [Chakker-git/Project-glasses](https://github.com/Chakker-git/Project-glasses)
  - [taowen/ar-glass-lib](https://github.com/taowen/ar-glass-lib)
  - [raydeoliveira/xrctl](https://github.com/raydeoliveira/xrctl)
- XREAL: the community nrealAirLinuxDriver and ar-drivers-rs projects.

ArcDesk is not affiliated with RayNeo, TCL or XREAL. Product names are trademarks of their owners.

## License

ArcDesk is released under the [MIT License](LICENSE).

# ArcDesk for Android (in development)

This directory holds the Android version of ArcDesk:

- [Implementation index](../Plans/arcdesk-android-implementation-v1.43.md): the design.
- [Execution plan](../Plans/arcdesk-android-execution-plan-v1.53.md): the tasks and their status.

## Layout

| Module | What | Status |
|---|---|---|
| `core` | Kotlin Multiplatform core with a JVM and an Android target. Contains the glasses protocols (RayNeo, XREAL), head-tracking fusion and pose, the [ADIM sample format](../docs/adim-format.md), config (the same JSON as desktop ArcDesk), screen geometry, the built-in test pattern (byte for byte the desktop one), replaying a recording through fusion and pose on its own clock (as desktop `render-replay` does), the client for desktop ArcDesk's IMU bridge, multi-source fusion, the VNC (RFB) client in `dev.arcdesk.core.vnc` (it logs in with no password, a VNC password, VeNCrypt over TLS, or a Mac's user account through Apple Remote Desktop; with `VncSession`, which keeps a host connected, asks a server for more monitors when the config wants them, and holds back each update request until the screens have uploaded the last one), the SSH service in `dev.arcdesk.core.ssh` (sshj with BouncyCastle: one connection per host with reconnects, host-key checks, key generation and import, shells and VNC tunnels), and the terminal in `dev.arcdesk.core.term` (an xterm-compatible emulator checked against recordings of vim, htop, tmux and vttest, its text layout for the glasses: font sizing from the screen's angular size, see-through themes and a glyph atlas, and what keys send to it). Gaze focus (`GazeFocus`) picks the screen nearest the centre of the view, with hysteresis between screens. The control panel's fields and ranges, the room map's maths, and which config changes can be applied live are in `Panel.kt`. Wake-on-LAN packets are in `net/WakeOnLan`. The glasses' USB driver (`usb/UsbGlassesTracker`) reads the RayNeo or XREAL motion sensor on any USB host. It tries the direct path and then the L1 alternatives, and says which failure (F1 to F6) stops it. It is tested against fake devices for each failure. `usb/UsbProbe` runs it once and writes a report as JSON and text. The JVM and Android targets share the TLS, socket, zlib and SSH code (`javaMain`). Android decodes Tight JPEG with BitmapFactory. | Both targets build; 294 JVM tests, 191 Android host tests (Robolectric), 15 fuzz targets |
| `app` | the Android app (minSdk 29) | A foreground service that finds the glasses' display and draws on it through a `Presentation`, with its own GLES 3 render thread. The renderer is a port of the desktop's: curved screens, footprint-adaptive supersampling and sharpening, the stereo side-by-side path and the HUD. Screens show sources of three kinds. CPU pixels (VNC) upload only their changed rectangles, through a ring of pixel buffer objects, within a per-frame time budget, so heavy changes delay a screen's content, never a frame. Frames arriving in a `Surface` (video, phone mirroring) are drawn as external textures without copying. Terminals draw themselves into their own textures on the GPU, redrawing only the rows that changed. Screens of the config (`files/config.json`, the desktop format) whose source is `vnc:<host>#<monitor>` show that monitor of a VNC host, each monitor in its own texture, with the remote cursor's shape drawn locally where the pointer is. Screens whose source is `ssh:<host>` show a terminal on that host: each its own shell on the host's one connection, with the host's startup command (`tmux new -A -s main{n}` gives each screen its own session). Glyphs are drawn with Android's monospace font into an atlas and tinted on the GPU, and the default background is see-through. The app logs in with its own Ed25519 key, made on first use and shown in the status (kept in its private files until 5.10 encrypts it). It accepts a new host key only when given its fingerprint, until the phone UI asks (5.9), and then remembers it. Input goes to the screen nearest the centre of the view: keys from a hardware keyboard, text from the phone's keyboard, and the phone as a trackpad (tap to click, two fingers to right-click and scroll, three to move focus on). Without head tracking, the trackpad's Look mode turns the view with one finger, a three-finger swipe turns it to the next screen, and the panel can make the phone's own motion sensor steer instead (tilt it to look round). A captured mouse works the same way. The pointer crosses to the neighbouring screen at an edge, and the focused screen has a thin outline. Other screens show a synthetic source for now. Passwords come with Keystore storage, so for now only hosts without one connect. Until the glasses' tracking is wired in, the view can be steered by a recording in `files/` (played in real time, or held at one moment) or live by desktop ArcDesk's `arcdesk imu-bridge`. Passwords and SSH keys are encrypted with a key that stays in the Android Keystore, and the app is never backed up. The phone's screen has four tabs. The control panel, a port of the desktop's, has quick actions, layouts, a room map to drag screens on, and sliders for every screen field and setting, all applied live and saved. Then the trackpad, the hosts with their connections, host keys to trust and passwords, and the status. The Hosts tab also lists the VNC and SSH servers it finds on the network (mDNS), to add with a tap. A host with a MAC address gets a Wake-on-LAN packet before each connection. With the glasses on the phone's USB, the service reads their motion sensor through `UsbManager` and the screens follow the head. Android offers to open the app when they are plugged in. On a Sonim XP8 with RayNeo glasses it streams at 500 samples a second ([the report](../Plans/hardware/xp8-rayneo-2026-12-28.md)). "Probe the glasses" on the Status tab says what works and what fails, and "Share report" sends that. A `web:<url>` screen shows a web page, browsed with the trackpad and keyboard: a WebView on a virtual display the app owns, drawn with no copy. A `pdf:<uri>` screen shows a PDF fit to the screen's width, where 11 pt text reads well. The wheel and keys scroll, turn pages and zoom. A `video:<uri>` screen plays a video with the phone's decoder, straight into the screen's texture, with a video player's keys. The panel's "File…" button picks a PDF or a video on the phone. A `mirror` screen shows the phone's own screen, once the user agrees in the system's dialog (the panel's "Show the phone's screen" button). Workspaces are named sets of screens with their sources and places: one tap on the panel opens one, connections and all, and Save keeps the current layout under a name. A VNC host's user name makes a Mac log in as that user, and its `security` (auto, none, vnc, ard or vencrypt) picks the login. "Its screens" on an SSH host shows the screens that `arcdesk host` is making on that computer, placed as it suggests and shown over VNC through the same SSH connection (Mode D). It works with Macs and Linux X11 computers. A Mac's Screen Sharing has no port per display, so there `arcdesk host` serves each display itself. 128 unit tests (Robolectric for the service, the panel, USB, and web, PDF and video input). |
| `testinfra` | Docker VNC and SSH servers for the protocol tests | [`vnc/`](testinfra/vnc/README.md): TigerVNC Xvnc, x11vnc (whole screen and `-clip`), x0vncserver, wayvnc on headless Sway; [`ssh/`](testinfra/ssh): OpenSSH and tmux, with the VNC desktop behind it on localhost only (`run-ssh-tests.sh`); [`term/`](testinfra/term/README.md): recordings of real programs in tmux for the terminal emulator; [`fuzz/`](testinfra/fuzz/run-fuzz.sh): long Jazzer runs |
| `spikes` | Throwaway comparisons that settle a decision, kept so they can be rerun | [`ssh/`](spikes/ssh/README.md): sshj against Apache MINA SSHD (D4: sshj with BouncyCastle) |

## Build and test

You need JDK 17 and the Android SDK. Point to the SDK with `ANDROID_HOME`, or with `sdk.dir` in `android/local.properties`; that file is not committed. Android Studio's SDK works. The Gradle wrapper downloads everything else, including a missing SDK platform.

```sh
cd android
./gradlew check            # the JVM tests, the Android host tests, the fuzz seeds, the app's tests and lint
./gradlew :core:jvmTest    # only the JVM tests
./gradlew :app:assembleDebug
```

The Android host tests run under Robolectric with its native graphics and Conscrypt. That means they exercise Android's own JPEG decoder and TLS provider on the build machine: every recorded VNC session is replayed through `AndroidJpegDecoder`, and the VeNCrypt and SSH tests are repeated with Conscrypt. The terminal recordings in `testdata/term` are replayed on both targets. Lint checks the core's Android code against minSdk 29 and treats warnings as errors.

The VNC client is also tested against five real VNC servers in Docker: TigerVNC Xvnc, x11vnc, x11vnc exporting one monitor with `-clip`, x0vncserver, and wayvnc on headless Sway with two outputs on two ports. The decoded desktop must equal the server's own screenshot (the compositor's, for wayvnc) pixel for pixel, a three-monitor layout must come back on request (Xvnc), and pointer, wheel and typed input must arrive in the X server exactly as sent. Encrypted connections (VeNCrypt over TLS) are tested against all of them with a throwaway certificate: an unknown certificate must be refused and its fingerprint reported, and a pinned one must carry a pixel-exact session. Cursor shapes, keyboard scancodes and the clipboard (UTF-8 where the server allows it) are checked inside the X server too. The adaptive quality controller is tested on a link shaped with `tc`: it must leave lossless encoding for JPEG when the link drops to 3 Mbit/s, and return when the link recovers:

```sh
android/testinfra/vnc/run-integration.sh          # from the repo root; needs Docker
```

On a Mac with Screen Sharing on, the client can also log in to the Mac itself with your account (Apple Remote Desktop). The test reads the password from a login-Keychain item and never prints it:

```sh
security add-generic-password -a "$USER" -s arcdesk-test-ard -w     # once; delete it afterwards
ARCDESK_MAC_LOGIN=arcdesk-test-ard ./gradlew :core:jvmTest --tests '*MacScreenSharingLoginTest'
```

The SSH service is tested against OpenSSH in Docker: host-key fingerprints must equal `ssh-keygen`'s, keys made by `ssh-keygen` must log in, `ssh-keygen` must read the keys ArcDesk generates, two shells and a VNC session must share one TCP connection, and the service must reconnect after the session is killed and after the server freezes:

```sh
android/testinfra/ssh/run-ssh-tests.sh            # from the repo root; needs Docker
```

The app is checked on the emulator, or on a phone over adb. Start the emulator on the Mac's GPU (`-gpu host`): with SwiftShader it renders on the CPU, and the frame-rate checks fail. The script installs it and starts drawing on the external display, adding a 1920×1080 secondary display to the emulator if it has none. It then checks a screenshot of that display and that frames keep coming. `--screen-off` also reports what the external display does while the phone's screen is off:

```sh
ANDROID_SERIAL=emulator-5554 android/testinfra/device/check-presentation.sh [--no-build] [--screen-off]
```

The renderer is compared with desktop ArcDesk's, frame for frame. Both render the same config with the test pattern, which is byte for byte the desktop one, with the head looking straight ahead. The cases are:
- one screen, three screens, and three screens in stereo side by side at 3840×1080;
- a fully curved ultrawide screen;
- the HUD;
- each of the source paths: CPU pixels, the same arriving in random pieces, and a `Surface` drawn as an external texture.

The device's screenshot must match the desktop's offscreen frame within a mean difference of 0.25 per channel and 44 dB. With the emulator on the Mac's GPU (`-gpu host`), every case matches exactly or within one level. On SwiftShader one screen gives 0.15 and 48.8 dB. For scale, turning sharpening off gives 0.58 and 40.7 dB:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/compare-render.py --out /tmp/cmp   # from the repo root
```

A recording steers the view the way live tracking will (rung C-3), through the same filter and pose controller. The app is held at a step of the recording every half second, and each frame is compared with desktop `render-replay`'s frame at the same step. For an anchored and a follow config, the head orientation must agree within 0.002 degrees and the frames within the limits above. Looking left must move the screens right and looking up must move them down. On the emulator the orientations are identical and the frames within 2 levels:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-replay.py --out /tmp/c3   # from the repo root
```

Desktop ArcDesk's IMU bridge steers the app live. The check starts `arcdesk imu-bridge` with the simulator and points the app at it. The simulator stands still for 2 s, then looks around up to 40 degrees. Samples must arrive at 500 a second, and the round trip through the bridge must be at most 10 ms at the 95th percentile. The app's rotation between any two moments must match the simulator's true rotation. On the emulator, the app reaches the Mac directly at `10.0.2.2:7701`: round trip 1 ms typical, 4 ms at the 95th percentile, and rotation within 0.12 degrees. `adb reverse` adds about 44 ms. With the real glasses on the Mac, `--tracker auto --guided` asks the wearer to look left, right, up and down:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-bridge.py --out /tmp/c4   # from the repo root
```

A three-monitor VNC desktop floats in the emulator. The check starts TigerVNC's Xvnc in Docker with one monitor. The app is given the triple preset with `vnc:xvnc#0`, `#1` and `#2`, so it asks the server for three 1920×1080 monitors, and the server makes them. Each screen's texture, read back from the GPU, must equal the server's pixels for that monitor: a CRC against `vncShot`'s. The server's cursor shape must be drawn locally where the app points. Under a slideshow that changes a photo-like image every 300 ms, the renderer spends about 0.1 ms a frame on VNC uploads, and everything has caught up 0.11 s after the slideshow stops:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-vnc.py --out /tmp/c56   # from the repo root; needs Docker
```

tmux over SSH renders and scrolls smoothly in the emulator. The check starts the SSH test server in Docker and gives the app two terminal screens on it, in front of a test pattern. The app must refuse the unknown host key and show the server's own fingerprint. Once its public key is installed and the key trusted, two shells open with tmux sessions `main1` and `main2`, and the key is remembered for the next start. Each terminal's text must equal tmux's own copy of the pane (`capture-pane`), including styles, colours, box drawing, wide characters and accents. The pattern must show through the clear background. With lines scrolling at about 60 a second, and while `top` refreshes the other screen, the frame rate holds (60.1 fps against 60.0 and 60.1 in idle windows before and after) on 1.5 ms of GL time a frame. During a `seq` flood of 200,000 lines it holds 59.0 fps. After each phase the text matches tmux's at the first look:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-term.py --out /tmp/c57  # from the repo root; needs Docker
```

Typing reaches the screen you're looking at. The check puts a terminal (tmux over SSH) on the left and a VNC desktop on the right, and the golden recording, held at chosen moments, turns the head. Focus goes left and right with the head, and straight ahead, between the screens, it stays where it was. Keys typed with `adb shell input` reach the screen in view: a command with arrow keys and Ctrl+U in bash, then a line in an xterm on the VNC desktop. A drag on the trackpad moves the VNC pointer, and dragging past the screen's left edge hands it and focus to the terminal:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-input.py --out /tmp/c58  # from the repo root; needs Docker
```

Looking round without head tracking. Three web screens, red, green and blue, are served from this machine; the colour in the middle of the glasses' picture says where the view points. A drag in Look mode must turn the view 0.25° a dp, recenter must bring it back, and a three-finger swipe must turn it to the next screen. The swipe goes through the activity's `swipe` extra, since `adb shell input` has one finger. Raw multi-touch through the emulator's touchscreen would put the keyboard into stylus mode, which breaks typing in later checks until the emulator restarts. The emulator's virtual gyroscope, turning at 0.5 rad/s, must turn the view at about 28.6° a second once the panel's "Steer by tilting the phone" is on.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-look.py --out /tmp/c125  # from the repo root
```

Secrets stay secret. The check clears the app's data and leaves it an SSH key in 5.7's unencrypted form, plus fresh random VNC and SSH passwords in an import file (`files/secrets-import`, how a debug build takes passwords until the phone UI asks for them). The desktop and two terminals, one using the password and one the key, connect before and after a restart. After that, no file the app keeps holds a secret in plaintext, Android refuses to back the app up, and no secret appears in logcat or the status. It clears the app's data:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-secrets.py --out /tmp/c510  # from the repo root; needs Docker
```

The control panel edits the screens live. The check taps the real views (the activity's `uiDump` extra says where each is). It works through every slider of a screen, its Shown box, the tracking settings, the mode, stereo, hiding, and a drag on the room map. Each must show in the service's config and on the glasses without the screens being rebuilt. Renaming, adding and removing a screen rebuild them, and a restart keeps every edit. With Docker it also uses the Hosts tab: trusting a new host key, typing the SSH and VNC passwords, and adding and removing a host. It clears the app's data; `--no-hosts` skips Docker:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-panel.py --out /tmp/c59  # from the repo root
```

Finding servers and waking them. The emulator's mDNS queries reach the Mac's Bonjour, but what the emulator announces doesn't get out. So the check advertises a test VNC server from the Mac (`dns-sd -P`, at 10.0.2.2; the Docker server behind it listens on 127.0.0.1 only). It adds the server from the Hosts tab with a MAC address and a password, and points a screen at it. A listener on the Mac's UDP port 9 must catch the Wake-on-LAN packet before the connection, and again from the Wake button. The Mac's own Screen Sharing, if on, is listed with its network address. Needs Docker:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-discovery.py --out /tmp/c511  # from the repo root
```

The glasses USB probe. The emulator has the glasses' video but no USB, so the report must say "no glasses" with F1 and describe the phone as `getprop` does. While the probe runs the service lets go of the glasses, and it reads them again after. The glasses' picture must not change, and "Share report" must open the share sheet:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-probe.py --out /tmp/c61  # from the repo root
```

Web screens. A test site is served from the Mac's loopback (the emulator reaches it as 10.0.2.2), and each page reports in its title what it received. The check makes these pass:
- a trackpad tap clicks where the pointer is, and a drag moves the pointer;
- text typed on the phone goes into the focused field, and keys reach the page;
- a mouse wheel over the trackpad scrolls;
- a link navigates, and Alt+Left goes back;
- rebuilding the glasses' picture keeps the page.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-web.py --out /tmp/c92  # from the repo root
```

The trackpad's gestures and the phone's keyboard, on a web page wider and taller than the screen that reports in its title what it received. Touches are played on the real trackpad view through the activity's `touches` extra, which takes several fingers. The check makes these pass:
- a tap clicks; two fingers scroll up, down and across, on one axis; a quick flick coasts on after the lift, and with inertia off doesn't;
- one finger along the right-edge strip scrolls, and tap then drag holds the button;
- a pinch zooms the page when set to, and otherwise resizes the screen, saved;
- three fingers up show the keyboard and down hide it; the Keyboard button shows it, Enter reaches the page, and Back hides it;
- the settings are kept.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-trackpad.py --out /tmp/c96  # from the repo root
```

PDF screens. A three-page PDF is written by the check itself (Helvetica, no libraries) and served from the Mac's loopback. The check makes these pass:
- 11 pt text, measured on the glasses' picture at the default screen size, has an x-height of at least 12 arcmin (0.2°, the critical print size);
- the wheel, Page Down, the arrows, End, Home, + and 0, and P do what they say;
- the first key after a touch still arrives;
- rebuilding the glasses' picture keeps the place;
- a file picked through the panel's "File…" button opens, and still opens after a force-stop (the read grant is kept).

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-pdf.py --out /tmp/c95  # from the repo root
```

Video screens. ffmpeg makes a 1080p60 clip of its test pattern, served from the Mac. The check makes these pass:
- it plays and moves on the glasses;
- pausing, seeking, muting and a trackpad click work;
- a rebuild keeps it playing;
- a picked video plays.

It also measures the frame rate. On a phone it gates on that, which is the 9.3 done-when: at least 58.5 fps, 95% of the clip's frames shown, at most 1% dropped. The emulator decodes on its host, too slowly for 1080p60, so there `--measure-only` reports the frame rate without judging it.

Video faster than 52 fps goes through the frame queue: each frame is latched as it arrives and shown in order, so none is lost to the phone's and the glasses' clocks. The check also checks that a clip over 52 fps keeps the queue and a slower one goes back to latching directly. It reports the frames missing between those shown. `--no-queue` latches directly throughout, for comparing. The check clears the app's data, so on a phone in use keep `files/config.json` first.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-video.py --measure-only --out /tmp/c93  # from the repo root; needs ffmpeg
```

The phone mirror. The check answers the consent dialog. It makes these pass:
- the glasses show the phone: the screen matches a screenshot of the phone, and follows it when the phone's screen changes;
- the picture arrives with no copy;
- a rebuild keeps capturing without asking again, and the picture stays on the glasses;
- stopping from the status bar (Android 15 and later) stops the mirror while the glasses go on;
- removing the screen ends the capture.

It clears the app's data first.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-mirror.py --out /tmp/c91  # from the repo root
```

Workspaces. The check starts the VNC and SSH test servers in Docker and serves a page from the Mac. The app starts on a one-screen workspace. The check makes these pass:
- one tap on "Desk" brings back its VNC triple, SSH terminal and web page where they were, connected (the time each took is reported);
- a tap on the other workspace closes them, and "Desk" comes back again;
- a layout saved under a typed name is kept;
- after a restart the open workspace connects.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-workspace.py --out /tmp/c94  # from the repo root; needs Docker
```

A computer's own layout (Mode D). The check starts a Linux computer in Docker (`testinfra/host`) that runs `arcdesk host --preset triple`, with a different colour on each display. Only its SSH server is reachable; the layout and the VNC servers listen on its own 127.0.0.1. The check makes these pass:
- without the app's key on the computer, "Its screens" on the Hosts tab says the login was refused;
- with the key, one tap gives Left, Center and Right where the computer puts them. Each is shown over VNC through the SSH connection, and its texture holds exactly that display's colour (the time from the tap is reported);
- with hosting stopped, the tap says nothing answers;
- another layout (`--preset stack`) replaces the first, VNC hosts included.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-host.py --out /tmp/c115  # from the repo root; needs Docker
```

On a Mac, `check-host-mac.py` does the same with the Mac's own `arcdesk host --preset triple`, which adds three displays and moves windows for about two minutes, then puts them back. Each display is painted a colour, and the app, connecting straight to the Mac's ports (10.0.2.2 in the emulator), must show each one's pixels exactly. It needs the Screen Recording permission for the terminal.

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/check-host-mac.py --out /tmp/c113  # from the repo root, on a Mac
```

The frame rate is measured with each synthetic source on three screens. Random rectangles all over every screen must keep at least 95% of the frame rate of a still picture. On the emulator, three screens of random rectangles hold 60.0 fps while uploading 263 MB/s:

```sh
ANDROID_SERIAL=emulator-5554 .venv/bin/python android/testinfra/device/source-fps.py --out /tmp/fps   # from the repo root
```

Everything the client reads from a VNC server, and everything a terminal reads over SSH, is untrusted, so the decoders, the RFB message parser and the terminal are fuzzed with [Jazzer](https://github.com/CodeIntelligenceTesting/jazzer) (coverage-guided, 15 targets in `core/src/jvmFuzz`). `check` replays each target's seeds. A long run fuzzes every target for 10 million inputs; anything other than the expected error is a finding:

```sh
android/testinfra/fuzz/run-fuzz.sh                # 4 targets at a time: decoders take 2 to 25 minutes each, the terminal about 2 hours; or name some: hextile tight terminal
```

To save a remote desktop as one PNG per remote screen:

```sh
VNC_PASSWORD=... ./gradlew :core:vncShot -Pargs="HOST PORT OUTDIR [--layout 3x1920x1080] [--pointer X,Y]"
```

## Shared test data

The tests read the fixtures in [`../testdata`](../testdata), the same files the desktop Python tests use. These include real RayNeo frames, desktop config files and golden head-tracking recordings.

The golden test feeds `testdata/recordings/sim_golden.adim` through the Kotlin filter. The result must match the Python filter's output in `testdata/golden/sim_golden.filter.jsonl`. Today the match is exact.

If the desktop filter changes:

1. Run `scripts/make_golden.py`.
2. Port the same change to `Fusion.kt`.

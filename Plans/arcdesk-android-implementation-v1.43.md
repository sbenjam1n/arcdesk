# ArcDesk for Android: Implementation Index

Index Version: 1.43
Created: 2026-12-14
Updated: 2026-12-29
Status: Planning. Nothing is built yet. **[v1.4]** Building: the shared Kotlin core and the desktop additions (recording, replay, IMU bridge) exist; see the execution plan for task status. **[v1.5]** D4 decided: sshj with BouncyCastle. **[v1.6]** The SSH service exists in the core: one connection per host with reconnects, host-key checks, key generation and import, VNC over SSH. **[v1.7]** The terminal emulator (our own VT parser) is built and matches recordings of vim, htop, tmux and vttest. **[v1.11]** The first phone is a Sonim XP8 (section 3), and the app shell draws on an emulator display from a foreground service (S10 done). **[v1.12]** The renderer is ported and matches the desktop renderer's frames on the emulator (section 6). **[v1.13]** The source framework is built: dirty-rectangle uploads within a per-frame budget, and external textures (sections 4, 6). **[v1.14]** Recordings steer the app the way live tracking will, matching desktop `render-replay` frame for frame (sections 24.2, 27.4). **[v1.15]** Desktop ArcDesk's IMU bridge steers the app live; in the emulator the direct route is about 60 times faster than `adb reverse` (section 27.4). ~~The filter can take a slow steady turn for gyro bias (section 5).~~ **[v1.24]** Fixed: a slowing or quickening turn is no longer taken for gyro bias (execution plan 1.12, section 5). **[v1.16]** VNC screens are built (execution plan 5.6): each remote monitor in its own texture (section 8.4), and TigerVNC's cursor rules recorded (section 8.7). **[v1.17]** Terminal screens are built (execution plan 5.7): tmux over SSH renders and scrolls smoothly in the emulator (section 11). **[v1.18]** Input and gaze focus are built (execution plan 5.8): typing reaches the screen you look at in the emulator (section 15). **[v1.19]** Secrets are encrypted with a Keystore key (execution plan 5.10, section 12). **[v1.20]** The phone UI is built (execution plan 5.9): every screen field can be edited live (sections 16 and 17). **[v1.21]** Discovery and Wake-on-LAN are built (execution plan 5.11, section 8.9). **[v1.22]** The glasses' USB driver is built and tested against fake devices for every failure mode F1 to F6 (execution plan 5.12, sections 5 and 26); not yet run on real glasses. **[v1.23]** The Glasses USB Probe (S11) is built: one tap on the Status tab, a report to share (execution plan 6.1, section 26). **[v1.24]** The filter no longer takes a slowing turn for gyro bias (execution plan 1.12, section 5). **[v1.25]** The L4 dongle design study is written (execution plan 6.5, section 26.4). **[v1.26]** Web screens are built: a page browsed with the trackpad and keyboard in the emulator (execution plan 9.2, section 13). **[v1.27]** The PDF screen is built, and the first navigation key after a touch is no longer lost (execution plan 9.5, sections 13 and 15). **[v1.28]** Video screens are built with the platform player; 1080p60 waits for the phone (execution plan 9.3, section 13). **[v1.29]** The phone mirror is built; the glasses' display chooser skips the app's own displays (execution plan 9.1, section 13). **[v1.30]** Workspaces are built: one tap opens a saved set of sources and their layout (execution plan 9.4, section 16). **[v1.31]** `arcdesk host` makes and puts back virtual displays on X11; macOS not yet run (execution plan 11.1, section 10). **[v1.32]** `GET /api/host` serves the host's layout (execution plan 11.2, section 10). **[v1.33]** On X11 `arcdesk host` serves each display with its own `x11vnc -clip` (execution plan 11.4, section 10). **[v1.34]** Mode D is built: one tap on an SSH host lays out the screens `arcdesk host` publishes, over that host's tunnel (execution plan 11.5, sections 8.4, 10 and 12). **[v1.35]** `arcdesk host` also runs on macOS (execution plan 11.1). macOS Screen Sharing has no per-display ports: it serves one whole-desktop framebuffer on 5900 (spike S4, execution plan 2.4), so macOS hosting gets its own RFB server (sections 8.4, 9, 10, 20 and 23). **[v1.36]** Apple Remote Desktop login is built (VNC-03, execution plan 3.9). **[v1.37]** On a Mac, `arcdesk host` serves each display itself (execution plan 11.3, section 10). **[v1.38]** L7 is built: looking round without head tracking (execution plan 12.5, section 26.3). **[v1.39]** The first session on the XP8 with the glasses: the sensor streams at L0, 500 samples a second, and the glasses run at 60 Hz (execution plan 7.1, sections 6, 19, 25.6 and 26). **[v1.40]** The room map's drag keeps a screen's width, as a real screen moves (section 16). **[v1.41]** Pixel-buffer storage is chosen by measuring on the device; on the XP8 the screens' uploads cost a sixth of what they did (section 19). **[v1.42]** The trackpad has the gestures of a laptop's and a one-handed set, with settings; the app shows and hides the phone's keyboard itself (section 15). **[v1.43]** Video screens have a frame queue for video over 52 fps, so none of its frames are lost to the two displays' clocks (section 13).
Scope: an Android app that turns display glasses connected to a phone into a workspace of floating, head-anchored screens. Remote desktops over VNC are a first-class screen source.

---

EDIT PROTOCOL

This is a living document. When updating this index:

- Never overwrite; edit, update, extract or append. Existing section numbers are stable references.
- Increment the version in the header (Index Version:) and the filename (arcdesk-android-implementation-vX.X.md).
- Append new sections after the last numbered section. Do not renumber existing sections.
- Log changes in the Version History with date, version, and summary of what changed. Version History is not one of the numbered sections and can be moved and trimmed if needed.
- Mark deprecated content with [DEPRECATED as of vX.X] inline rather than deleting it.
- Phase list updates: add new items to existing phases or append new phases. Do not remove existing items; mark completed items with [x].

Conventions used in this index:

- **[VERIFY]** marks a claim that has not yet been confirmed on hardware or against primary documentation.
- IDs are stable references: G (goals), P (principles), VNC (VNC requirements), SSH (SSH requirements), R (risks), D (decisions), S (spikes).

## Table of Contents

1. Summary and Goals
2. Design Principles
3. Hardware and Platform Requirements
4. Architecture Overview
5. Glasses Driver and Head Tracking
6. Rendering on the Glasses
7. Screen Sources
8. VNC Client (First-Class)
9. VNC Hosts and Server Setups
10. Desktop ArcDesk as a VNC Host
11. Built-in SSH Terminal
12. SSH Transport and Security for Remote Sources
13. Local Sources: Mirroring, Web and Video
14. Virtual Displays via Shizuku
15. Input and Focus
16. Phone UI and Control
17. Configuration and Shared Schema
18. Third-Party Libraries and Licensing
19. Performance Budgets
20. Phased Plan
21. Risks and Issues
22. Open Questions and Decisions
23. Verification Notes and Sources
24. Development Environment and Tooling
25. Development Without a Phone
26. Motion Sensor Access: Fallback Ladder
27. Head-Tracking Sources and Shared Sample Format
- Version History

---

## 1. Summary and Goals

ArcDesk for Android is a separate Kotlin app, not a port. The desktop app's Python, macOS and Linux display code does not run on Android. What carries over is the design:

- the RayNeo and XREAL USB protocols,
- the head-tracking filter (Mahony fusion, gyro-bias learning, prediction),
- the anchored, follow and locked modes,
- the screen layouts and per-screen placement model,
- the lessons learned about frame pacing and presentation.

The phone drives the glasses as an external display over USB-C. ArcDesk draws floating screens on the glasses and keeps them fixed in space as you turn your head. The phone's own screen becomes the control panel, trackpad and keyboard.

The headline use is **phone + glasses as a thin client for any computer**. A VNC connection to a Mac, Linux box, Windows PC, Raspberry Pi or virtual machine turns each remote monitor into its own floating screen. A built-in SSH terminal sits alongside, and SSH also secures the VNC connection.

### Goals

- **G1** Floating, head-anchored screens on RayNeo Air-series glasses from an Android phone, without root.
- **G2** VNC as a first-class source: multi-monitor remote desktops, each remote monitor a separate floating screen, sharp text, local cursor, full input.
- **G3** A built-in SSH terminal, with multiple sessions as separate screens, that also provides secure transport for VNC.
- **G4** Local sources: the phone's own screen, web pages, video.
- **G5** Optional real virtual displays for any Android app via Shizuku, for users who set it up.
- **G6** Head steadiness never depends on the network: remote content may lag, but screens never swim.
- **G7** Shared concepts and config vocabulary with desktop ArcDesk.

### Non-goals (v1)

- Positional (6DoF) tracking. The glasses sense rotation only.
- Running the desktop ArcDesk code on Android.
- Play Store distribution of Shizuku features (see R10).
- Windows-hosted ArcDesk (desktop ArcDesk itself supports macOS and Linux only).

## 2. Design Principles

- **P1 Local reprojection.**
  - Head motion is handled entirely on the phone, at the glasses' refresh rate, using the latest sensor data.
  - Remote frames update a texture whenever they arrive. Network latency, jitter and remote frame rate affect only how fresh the content is, never how steady the screens are.
  - This is the key advantage over streaming a pre-rendered view.
- **P2 Every screen is a Source; VNC is the reference Source.** The source abstraction (section 4) is designed around what VNC needs:
  - dirty-rectangle updates,
  - one connection exposing several screens,
  - resolution negotiation,
  - input and clipboard,
  - a connection lifecycle (connecting, live, reconnecting, failed).

  Simpler sources (video, test pattern) use a subset.
- **P3 No root for core features.** Shizuku and root unlock extras only.
- **P4 MIT-compatible dependencies only.** ArcDesk is MIT licensed, so GPL libraries are reference material, never linked (section 18).
- **P5 Same vocabulary as desktop ArcDesk.** Modes, presets and the screen fields (yaw, pitch, roll, distance, width, curvature, opacity) carry the same names and meanings.
- **P6 Secure by default.**
  - Remote connections go over an SSH tunnel or TLS by default.
  - Host keys and certificates are verified.
  - Secrets are encrypted with Android Keystore.
- **P7 Profile the real path.** A desktop lesson: measurements taken in a convenient configuration (preview window, mirrored display) misled us. Measure on the phone driving the glasses.
- **P8 Honest status.** Hardware and protocol claims stay tagged [VERIFY] until tested.
- **P9 Head tracking is not optional; it is pluggable.** [v1.2] If the phone can't read the glasses' motion sensor, ArcDesk makes it read the sensor (section 26). Every tracking source implements one interface and shares one sample format, so sources can be swapped or fused (section 27).

## 3. Hardware and Platform Requirements

**Phone**

- **Video out:**
  - Needs USB-C DisplayPort Alt Mode, so the glasses appear as an external display.
  - Many Samsung Galaxy flagships have it, and recent Pixels gained it in later Android releases. [VERIFY current model and version list.]
  - Phones without video out cannot be supported.
- **Network:** the single USB-C port is taken by the glasses, so remote sources use Wi-Fi.
- **Power:** the phone powers the glasses. A pass-through charging adapter must also carry DisplayPort Alt Mode and the USB data the head tracking needs. [VERIFY with RayNeo glasses.]
- **First phone [v1.11]:** a Sonim XP8 (XP8800, Verizon build, Android 10; Snapdragon 630 per Sonim, board platform `sdm660`). The user has used its video out with these glasses and with projectors. Its USB-C port links at 5 Gb/s (USB 3), despite the manual's USB 2.0, and its DisplayPort controller is enabled.
- **Android version:** minimum SDK is open decision D2. The proposal is API 29 (Android 10), which covers app-owned virtual displays, HardwareBuffer and the Shizuku display path. [VERIFY Shizuku/scrcpy floor.]

**Glasses**

- RayNeo / TCL Air series, USB `1bbb:af50`: primary target, protocol verified on desktop.
- XREAL / Nreal Air family, USB `3318:*`: experimental, same status as desktop.
- Other glasses: locked mode only.

**Input devices**

- A Bluetooth keyboard is strongly recommended for VNC and SSH work.
- A Bluetooth mouse is optional.
- The phone screen serves as trackpad and soft keyboard.

## 4. Architecture Overview

```mermaid
flowchart LR
    subgraph Phone["Phone (ArcDesk for Android)"]
        USB["glasses/<br/>USB HID driver"] --> TRK["tracking/<br/>fusion + prediction"] --> POSE["pose/<br/>modes, recenter"]
        SRC["sources/<br/>vnc · ssh · mirror · web · video · shizuku · test"]
        NET["net/<br/>SSH transport, discovery, WoL"]
        IN["input/<br/>gaze focus, trackpad, keyboard"]
        REN["render/<br/>GLES 3 on Presentation display"]
        UI["ui/<br/>phone control panel"]
        POSE --> REN
        SRC --> REN
        NET --> SRC
        IN --> SRC
        UI --> POSE
        UI --> SRC
    end
    GL["Glasses: IMU + display"] <--> USB
    REN --> GL
    HOSTS["Computers: VNC / SSH servers,<br/>optional `arcdesk host`"] <--> NET
```

### Modules

| Module | Responsibility |
|---|---|
| `glasses` | USB permission, device filter, RayNeo/XREAL protocol, buttons, 2D/3D and refresh commands |
| `tracking` | Kotlin port of `arcdesk/fusion.py` |
| `pose` | Kotlin port of `arcdesk/pose.py` |
| `render` | EGL/GLES 3 renderer on the glasses' display: curved screen meshes, adaptive supersampling, stereo |
| `sources` | the `ScreenSource` interface and its implementations |
| `net` | SSH transport (shared by terminal and tunnels), mDNS discovery, Wake-on-LAN |
| `input` | routes keyboard, pointer and clipboard to the focused source |
| `ui` | phone UI: room map, sliders, hosts, workspaces, trackpad, keyboard |
| `config` | JSON config, presets, workspaces, Keystore-backed secrets |

### Threads

- USB reader, about 500 Hz.
- Render thread, paced to the glasses' display.
- Per-source network I/O (coroutines) and decode workers.
- UI thread.

### Source interface (sketch)

```kotlin
interface ScreenSource {
    val id: String
    val state: StateFlow<SourceState>            // Connecting, Live, Reconnecting, Failed(reason)
    val surfaces: StateFlow<List<SourceSurface>>  // one per logical screen; a VNC desktop may expose several
    fun attach(gl: GlContext)                     // create textures on the render thread
    fun updateTextures(): Boolean                 // upload pending dirty regions; true if anything changed
    fun requestSize(surfaceId: Int, w: Int, h: Int) // VNC SetDesktopSize etc.; no-op where unsupported
    val input: InputSink?                         // pointer, keys, clipboard; null if view-only
    fun close()
}

data class SourceSurface(
    val id: Int, val name: String,
    val texture: TextureRef, val crop: Rect,      // several surfaces may share one texture (multi-screen VNC)
    val cursor: CursorState?,                     // drawn locally by the renderer
    val suggestedPlacement: Placement?            // e.g. from the remote monitor layout
)
```

Repository location is decision D1. The proposal is an `android/` folder in the arcdesk repo, so protocol notes, test fixtures (captured IMU frames) and presets stay shared.

## 5. Glasses Driver and Head Tracking

### USB access

- **Permission:** a `UsbManager` permission prompt once per device. A device filter (`res/xml/device_filter.xml` for VID `0x1BBB` and `0x3318`) lets Android offer ArcDesk when the glasses are plugged in.
- **Claiming the interface:** `claimInterface(intf, force = true)` detaches the kernel HID driver from the vendor interface.
  - Read reports from the interrupt IN endpoint with `UsbRequest` or `bulkTransfer`.
  - Send commands on the interrupt OUT endpoint, or as `SET_REPORT` control transfers if there is no OUT endpoint. [VERIFY which one the RayNeo uses.]
- **[v1.22]** Built (execution plan 5.12), tested against fake devices and not yet on glasses (that is 7.1):
  - The driver (core `usb/UsbGlassesTracker`) works on an abstract USB host. The app implements it over `UsbManager` and `UsbDeviceConnection`.
  - It finds the glasses by VID and asks for permission once per plug-in; the answer comes back by a broadcast to the app only. It claims the sensor's interface with force, and sends the start commands on the interrupt OUT endpoint, or by `SET_REPORT` if there is none or it fails. So the [VERIFY] above doesn't block: both ways are built.
  - Reports are read from the interrupt IN endpoint with `bulkTransfer`, which Android uses for interrupt endpoints too. A failing read returns at once and a timeout after the wait; the driver tells them apart by the time taken, since Android returns -1 for both.
  - After 1.5 s without data the sensor is sent IMU on again; after 5 s the glasses are opened again, as on the desktop.
  - The device filter is in the manifest: Android offers ArcDesk when the glasses are plugged in, and the app then starts on them.
  - The service reads the sensor while the config's `tracker` is `auto`, `usb`, `rayneo` or `xreal`, with `imu_axes` and `worn_threshold` applied. The scene follows the sensor once motion frames have come in, so a phone without the glasses on its USB draws as before.
- **Risk R1:** the head-tracking interface must stay reachable while the glasses are in DisplayPort Alt Mode. This is expected, because the USB 2.0 lines are separate, but it is the first spike (S1).
  - [v1.2] If direct access fails, ArcDesk doesn't give up on head tracking. See the fallback ladder in section 26.

### Protocols

Port these from `arcdesk/devices/rayneo.py` and `arcdesk/devices/xreal.py`:

- **RayNeo:**
  - Frames start `66 <cmd> <value>` from host to glasses, and `99 <type>` back.
  - The IMU frame is type `0x65`; acks and events are type `0xC8`.
  - Commands cover IMU on/off, 3D/2D and 60/120 Hz.
  - **[v1.22]** Correction: the first port had other command and notification values than the desktop driver, which was checked on the glasses. Its "2D" (`0x06`) is the desktop's 3D command. They now match: 3D `0x06`, 2D `0x07`, 60 Hz `0x20`, 120 Hz `0x21`, and the desktop's ten notification codes. A test reads `rayneo.py` to keep them the same. Nothing had sent the wrong values yet.
- **XREAL:** frames are `AA <crc32> <len> <msgid>`; msgid `0x19` starts the IMU stream.
- **Tests:** the real captured RayNeo frames in `tests/test_core.py` become Kotlin unit-test fixtures.

### Fusion and pose

- Port the Mahony filter, gyro-bias learning at rest, prediction (`predict_ms`, default 16) and the jitter dead zone.
- **[v1.15]** Finding, desktop and port alike: rest detection (gyro steady within 2°/s and under 4°/s, for 0.8 s) cannot tell a slow steady turn from bias. The first estimate is adopted whole, so tracking that starts mid-turn subtracts real rotation from then on: about 10% short on the simulator's sweep. Execution plan task 1.12 proposes bounding the first estimate, or taking it only during the startup "keep still" window.
  - **[v1.24]** Fixed in both filters (execution plan 1.12), by neither proposal:
    - What happens: the slow part of a turn is where it slows down to turn back, so the rate changes, by about 3°/s² at the ends of the simulator's sweep. A head at rest reads a constant: the bias.
    - The fix: a rest window now counts only if its two halves agree within 0.3°/s.
    - Results:
      - The simulator's sweep, joined at eight points (mid-turn and at the slow ends), stays within 0.02° over 30 s on both filters. Before, it was off by 26° to 72°, with 0.8 to 2.6°/s taken as bias.
      - On the app through the bridge, the view matches the simulator over 30 s: median 0.0°, p95 0.12°.
      - When the head stops after the sweep, the true bias is learned.
      - A gyro with 0.5°/s noise per sample still learns at rest.
      - The golden files come out byte-identical.
    - Still open: a turn at a truly constant rate under 4°/s looks the same as bias to a gyro, and the accelerometer can't see yaw. A bound on the first estimate needs the RayNeo's real bias at rest (recordings, 2.5).
- Persist the learned bias per device in app storage, as `calibration.json` does on desktop.
- Port the modes and recentering, and the axis calibration wizard (`imu_axes`).

### Buttons and events

- The same event names and default mapping as desktop: the main button recenters, and a wheel double-press cycles mode.
- On wake or reconnect, recenter automatically.
- **[v1.22]** Built (execution plan 5.12): the glasses' events go through the config's `buttons` map (desktop names: `button` recenters and `wheel_double` changes mode, by default). A new stream resets the filter and recenters after 200 samples, as the bridge does.

### Expansion ideas

- **Phone as air mouse:** the phone's own gyro, not the glasses', drives a pointer when the phone is held like a remote.
- **Phone-orientation recenter:** placing the phone flat on the desk could define "straight ahead".

## 6. Rendering on the Glasses

### Output

- Draw on the glasses' display with the `Presentation` API: `DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)`. It needs no special permission. **[v1.11]** Confirmed from a foreground service too, not only from an activity (S10, emulator, Android 16).
- The alternative is launching an activity on the external display with `ActivityOptions.setLaunchDisplayId`.

### Display mode

- Choose the glasses' mode with `WindowManager.LayoutParams.preferredDisplayModeId`: 1920×1080 at 120 Hz, or 3840×1080 side-by-side for stereo after RayNeo command `0x06`.
- ~~[VERIFY that Android exposes the 120 Hz mode.]~~ **[v1.39]** Not on the XP8: the glasses show as "HDMI Screen", 1920×1080 at 60 and 59 Hz only, with no 3840×1080 in 2D. What they offer after `0x06` is still to see (execution plan 7.2).
- **[v1.12]** A display's size change can dismiss a `Presentation` (`Presentation` reacts to metrics changes). On the emulator (Android 16), resizing from 1920×1080 to 3840×1080 did not dismiss it. The service shows it again whenever Android takes it down, so the 2D ↔ 3D switch works either way. The XP8 (Android 10) is the one to check.

### Renderer

- GLES 3.0, ported from desktop:
  - curved screen meshes,
  - footprint-adaptive supersampling (4 to 16 samples),
  - light sharpening,
  - stereo views offset by `ipd_mm`.
- **[v1.12]** Ported (execution plan 5.2). The shader is the same maths in GLSL ES 3.00, sampling 2D textures only, because GLES has no rectangle textures. On the emulator its frames match desktop ArcDesk's offscreen frames: mean difference 0.15 of 255 and 48.8 dB for one screen. Stereo, curved and HUD scenes agree too (`compare-render.py`). The comparison found a desktop bug: HUD quads read vertices past their buffer. It is fixed.

- **[v1.13]** Built in execution plan 5.3, narrower than the sketch. `attach`, `update(budget)`, `detach` and `close`, with size, texture target, red/blue swap, texture transform and counters. `state`, `surfaces`, `requestSize` and `input` come with the VNC source (5.6).

### Frame pacing (risk R2)

- `Choreographer` has historically followed the *default* display's vsync. That is the same trap as macOS, where buffer swaps followed the main display and held 120 Hz glasses to an uneven 60.
- Options to evaluate in spike S2: `eglPresentationTimeANDROID`, `SurfaceControl` transactions, per-display frame callbacks on newer APIs, and swap-interval behaviour on the Presentation surface.
- Measure the real path (P7).

### Texture paths

- **Zero-copy (`SurfaceTexture` or `HardwareBuffer` bound as `GL_TEXTURE_EXTERNAL_OES`):** MediaCodec video, `MediaProjection` mirror, app-owned virtual displays (web screens), Shizuku virtual displays.
- **Dirty-rect upload (`glTexSubImage2D`, via PBOs for asynchronous upload):** VNC and the terminal.
- **[v1.13]** Both paths are built (execution plan 5.3).
  - Dirty rectangles are packed into a three-PBO ring, so only changed pixels are mapped and copied. Android's Java bindings lack the PBO-offset `glTexSubImage2D`, so blocks are row-aligned and reached with `UNPACK_SKIP_ROWS`.
  - Many scattered changes merge on a grid, not into one bounding box.
  - A per-frame upload budget (4 ms, the cost per byte measured on the device) defers what doesn't fit, so content can lag but frames don't.
  - On the emulator, three screens of random rectangles uploading 263 MB/s hold 60 fps. External textures (`SurfaceTexture`) are sampled through their transform, with no copy.
  - Both paths match desktop ArcDesk's frames exactly on the emulator's host GPU.

### Later

- Virtual environments from the desktop roadmap: 360° backdrops, built-in scenes, glTF rooms.
- See-through-aware themes: black is transparent on the glasses.

## 7. Screen Sources

| Source | What it shows | Needs | Interactive | Phase |
|---|---|---|---|---|
| Test pattern | calibration and sharpness pattern | nothing | no | 1 |
| **VNC** | remote computer, one or more monitors | network, VNC server | yes | **2** |
| SSH terminal | shell sessions | network, SSH server | yes | 3 |
| Phone mirror | the phone's own screen | MediaProjection consent each session | via phone touch | 4 |
| Web | a web page in an offscreen WebView | nothing | yes | 4 |
| Video | local files or URLs via Media3 | nothing | playback controls | 4 |
| App display | any Android app on its own virtual display | Shizuku (or root) | yes | 5 |
| ArcDesk host | desktop ArcDesk's virtual displays, with layout | `arcdesk host` on the computer | yes (via VNC) | 6 |
| RDP | Windows / GNOME / xrdp desktops | FreeRDP | yes | 7 |
| H.264 stream | high-motion content from desktop ArcDesk | host encoder | yes | 7 |

## 8. VNC Client (First-Class)

### 8.1 Why VNC is first-class

- **Servers are everywhere:**
  - macOS has one built in (Screen Sharing).
  - Linux has TigerVNC, x11vnc, wayvnc and KDE krfb.
  - Windows has TightVNC, UltraVNC and others.
  - Raspberry Pi OS and hypervisor consoles (QEMU/libvirt, Proxmox) speak it too.
- **It turns the phone + glasses into a portable multi-monitor workstation** for any computer on the network, with no software to install on many hosts.
- **The protocol fits P1:**
  - VNC sends changed rectangles.
  - The phone keeps a texture per remote framebuffer and reprojects it every frame.
  - Text work on Wi-Fi stays steady even at modest update rates.

### 8.2 Implementation choice

- Write ArcDesk's own **Kotlin RFB client** (decision D7, proposed), following RFC 6143 and the community RFB protocol specification (rfbproto).
- The established Android and Java VNC code is GPL: LibVNCClient, AVNC, bVNC and the TigerVNC viewer. Linking it would force the app to be GPL (P4). Use it only as reference, carefully, without copying code.
- RFB is a compact protocol. The work is mostly in decoders, robustness and testing.

### 8.3 Protocol coverage

Encoding numbers follow the rfbproto community spec. [VERIFY each number during implementation.]

| ID | Area | Scope |
|---|---|---|
| VNC-01 | Versions | RFB 3.3, 3.7, 3.8 handshakes |
| VNC-02 | Security: None (1), VNC Authentication (2) | Phase 2 |
| VNC-03 | Security: Apple Remote Desktop (30) | Diffie-Hellman + AES; needed to log in to macOS with a user account. Phase 2 **[v1.36]** Built (execution plan 3.9) and checked against macOS 14.7.6. It is used when a host has a user name, or `security` "ard". Only the credentials are encrypted, and nothing proves the server's identity, so it belongs inside the SSH tunnel. |
| VNC-04 | Security: VeNCrypt (19) | TLS variants (X509/TLS + None/Plain), certificate pinning. Phase 2 |
| VNC-05 | Security: Tight (16) | later |
| VNC-06 | Security: RA2 (RealVNC) | out of scope (R7) |
| VNC-10 | Encodings: Raw (0), CopyRect (1), Hextile (5), Zlib (6), TRLE (15), ZRLE (16) | lossless, best for text. Phase 2 |
| VNC-11 | Encoding: Tight (7) with JPEG | photo and video regions; decode JPEG via `BitmapFactory` or hardware. Phase 2 |
| VNC-12 | Encoding: Open H.264 (50) | MediaCodec decode straight to a texture. Phase 7 [VERIFY server support] |
| VNC-20 | Pseudo: Cursor (-239), XCursor (-240) | local cursor, drawn at zero latency |
| VNC-21 | Pseudo: DesktopSize (-223), ExtendedDesktopSize (-308) | resolution and **multi-screen layout** |
| VNC-22 | Pseudo: LastRect (-224) | |
| VNC-23 | Pseudo: ContinuousUpdates (-313), Fence (-312) | lower latency, round-trip measurement |
| VNC-24 | Pseudo: CompressLevel (-256…-247), QualityLevel (-32…-23) | adaptive quality |
| VNC-25 | Pseudo: QEMU Extended Key Event (-258) | scancode-accurate keyboards (VM consoles) |
| VNC-26 | Extended Clipboard pseudo-encoding | UTF-8 clipboard; legacy Cut Text is Latin-1. [VERIFY the number] |

### 8.4 Multi-monitor mapping (the key feature)

Each remote monitor should become its own floating screen, placed to match the remote arrangement by default.

- **Mode A: one connection, many screens.**
  - The server's ExtendedDesktopSize screen list (up to 255 screens inside one framebuffer) is split into ~~crops of one shared texture~~ **[v1.16]** one texture per monitor, one floating screen per ~~crop~~ monitor. Separate textures mean nothing bleeds across a monitor's edge when a screen is filtered, and no texture has to be as wide as the whole remote desk. Each update's changed rectangles are copied into the monitors they touch (execution plan 5.6).
  - TigerVNC 1.3.0 and later supports this.
- **Mode B: one connection per display.**
  - ~~macOS Screen Sharing serves each display on its own port: 5900 for the primary, then 5901, 5902 and so on.~~ **[v1.35]** Not on macOS (spike S4, execution plan 2.4). Screen Sharing serves one framebuffer of the whole desktop on 5900, and nothing on 5901 and up. Mode B is how wayvnc serves several outputs and how `arcdesk host` serves X11, ~~and how it will serve macOS (execution plan 11.3)~~ **[v1.37]** and macOS (execution plan 11.3).
  - Each port becomes a floating screen.
  - ~~[VERIFY community reports that only one display can be *controlled* at a time.]~~ **[v1.35]** Moot for Mode B. Untested in Screen Sharing's single framebuffer, because it sent the probe only black pixels.
- **Mode C: client-requested layout.**
  - ArcDesk asks the server for a layout with SetDesktopSize. For example, the `triple` preset requests three 1920×1080 screens.
  - This works where the server accepts it, as TigerVNC Xvnc does: `AcceptSetDesktopSize` is on by default.
  - **[v1.16]** Built: when the config's screens name more monitors of a host than the server has, the app asks once per connection for that many side by side, each the size of the screen that shows it. It never asks for fewer. Checked with Xvnc in the emulator: one monitor became three of 1920×1080.
  - Gives "virtual monitors on demand" on a headless Linux box.
- **Mode D: layout published by `arcdesk host`** (section 10).
  - **[v1.34]** Built (execution plan 11.5). An SSH host on the Hosts tab has an "Its screens" button.
    - One tap reads `GET /api/host` through that host's connection, then makes one VNC host for each served display. The VNC host has `via_ssh` set to that SSH host, the computer's own 127.0.0.1 as its address, the display's port, and security none.
    - Each display also gets a screen, named and placed as the layout has it.
    - The made screens replace the current ones. Save a workspace first to keep a layout.
    - Tapping again with another layout replaces the VNC hosts made from the last one. Other hosts stay.
    - Displays without a VNC port are left out and named in the status.
  - The SSH host's line on the Hosts tab says how it went, for example "connected; its screens: 3 placed", and so does the status (`modeD=`): fetching, applied, or failed with the reason. Failure reasons include a refused login, "nothing answers on the computer's port 7700: is `arcdesk host` running?", and the computer's own error.
- **Placement:** the remote layout seeds yaw and pitch. A monitor on the left of the remote desk appears to your left. The user can then rearrange freely, and per-host placements are remembered.
  - **[v1.34]** Seeding is built (Mode D): `arcdesk host` suggests yaw and pitch from the preset.
  - Remembering a rearrangement per host isn't built. Tapping "Its screens" again puts the screens back where the computer suggests. A saved workspace keeps a rearranged layout.

### 8.5 Resolution negotiation for sharp text

- The glasses resolve about 48 px per degree: 1920 px over roughly 40° horizontally.
- A floating screen W metres wide at distance d spans `2·atan(W/2d)` degrees. Its ideal remote width is about 48 px per degree of that span; going higher wastes bandwidth, and much lower blurs text.
- Where the server supports SetDesktopSize, request that size when the screen is resized or moved. Otherwise rely on adaptive supersampling, and suggest a remote resolution in the UI.

### 8.6 Update pipeline

1. A socket reader coroutine parses messages.
2. Decoder workers produce dirty rectangles into a staging buffer.
3. The render thread uploads them with `glTexSubImage2D`, through PBO ring buffers.
   - **[v1.13]** Built, within a per-frame budget (section 6). When the budget defers changes, the next FramebufferUpdateRequest should wait until the texture has caught up. That way a busy screen slows the server instead of piling up changes.
4. Use ContinuousUpdates where supported; otherwise send incremental FramebufferUpdateRequests, keeping one outstanding.
5. Fence measures round-trip time. Adaptive quality switches between ZRLE (text), Tight with JPEG (motion) and the JPEG quality level, based on measured bandwidth and how much of the screen is changing.
6. Status shows update rate, bandwidth and round-trip time per connection.

### 8.7 Cursor

- With the Cursor pseudo-encoding, the remote cursor shape is drawn locally in 3D. Pointer motion then feels instant, even when remote frames lag.
- If the server can't send cursor shapes, fall back to its rendered cursor, plus a local hint dot.
- **[v1.16]** TigerVNC's rules, found while building 5.6:
  - It draws the cursor into the pixels it sends a client whenever the cursor isn't where that client last pointed, and that client hasn't pointed for a second or more.
  - It stops only when a later change sends that region again, so on a still desktop a stale cursor stays.
  - It hands a client the cursor shape only when the cursor really moves to where that client points.
  - So the client moves one pixel to the side and then exactly to its position. It sends the pointer again after a layout change, and never sends from Android's main thread.

### 8.8 Input

- **Pointer:** PointerEvent with a button mask. Scrolling uses buttons 4–7. Coordinates map from the focused surface's crop to framebuffer coordinates (section 15 covers routing).
- **Keys:** Android `KeyEvent` maps to X keysyms; use QEMU extended key events where offered. Modifiers, dead keys and an IME bridge handle non-Latin input.
- **Clipboard:** two-way sync with the phone clipboard, using the extended clipboard where supported. Off by default per host, for privacy.

### 8.9 Connection management

- Saved hosts, each with address, port or display set, auth method, transport (direct, SSH tunnel or TLS), quality profile and view-only flag.
- Discovery of `_rfb._tcp` services with `NsdManager` (mDNS); macOS advertises Screen Sharing this way.
  - **[v1.21]** Built (execution plan 5.11). While the Hosts tab shows, the app looks for `_rfb._tcp` and `_ssh._tcp` (macOS Remote Login). Each server found is resolved to an address and port, and offered with an Add button that opens the host form filled in. Looking stops a few seconds after the tab is left.
  - In the emulator, the app's queries reach the Mac's Bonjour and the answers come back: the Mac's Screen Sharing shows with its network address. What the emulator itself announces doesn't get out, so a phone can't yet be found this way from the emulator.
- Wake-on-LAN magic packet before connecting (per-host MAC address).
  - **[v1.21]** Built (execution plan 5.11). A host's `wol_mac` gets the magic packet (six 0xFF bytes, then the MAC sixteen times, UDP port 9). It goes to each network's broadcast address and to the host's own address. It is sent before each connection attempt, VNC or SSH, at most every 10 s per host, and whenever the Hosts tab's Wake button is tapped.
  - The config check reports a `wol_mac` that isn't a MAC address.
- Auto-reconnect with backoff. While reconnecting, keep the last frame dimmed with an overlay, so the workspace doesn't collapse.
- Several hosts at once: for example, a work Mac (three screens) plus a Linux server (Xvnc) plus SSH sessions.

### 8.10 Security

- **Plain VNC authentication is weak:** a DES challenge with an 8-character password, and no encryption.
  - Default to an **SSH tunnel** (section 12) or VeNCrypt/TLS.
  - Warn on plain connections outside private networks or a VPN.
- **Server data is untrusted.** Bounds-check every rectangle, decompression size and palette, and fuzz the decoders (VNC-30).
- Works naturally over Tailscale or WireGuard.

### 8.11 Testing

- **VNC-30** Fuzz every decoder with malformed rectangles and streams. **[v1.9]** Done (execution plan 3.11): Jazzer, coverage-guided, 10⁷ inputs on each of 14 targets (every decoder, the message parser, the handshake). It found one crash, an RFB 3.3 server choosing VeNCrypt, which is now refused.
- **VNC-31** Docker test matrix, reusing the `tests/linux` approach: TigerVNC Xvnc (including multi-screen SetDesktopSize), x11vnc, x0vncserver and wayvnc on headless Sway. **[v1.10]** Done (execution plan 3.1): five servers in CI, adding x11vnc `-clip` (one monitor of a two-monitor X screen) and wayvnc 0.9.1 on Sway 1.10 with two outputs. Findings are in `android/testinfra/vnc/README.md`.
- **VNC-32** Recorded RFB sessions as replayable fixtures for unit tests.
- **VNC-33** Manual matrix: macOS Screen Sharing (VNC password and ARD user login, ~~per-display ports~~ **[v1.35]** its whole-desktop framebuffer), Windows TightVNC/UltraVNC, Raspberry Pi.

## 9. VNC Hosts and Server Setups

| Host | Server | Notes |
|---|---|---|
| macOS | built-in Screen Sharing (System Settings → General → Sharing) | User-account login uses ARD auth (VNC-03). A plain VNC password is an option ("VNC viewers may control screen with password"). ~~Per-display ports 5900+ (Mode B). Single-display-control reports [VERIFY].~~ **[v1.35]** Checked on macOS 14.7.6 (spike S4). Only port 5900 answers; it greets with RFB 003.889 and offers security types 30, 33, 36, 2 and 35. One framebuffer spans every display, each at its own pixel size and placed by adjacency: 7488×4400 for a Retina built-in plus four 1920×1080 displays. There is no ExtendedDesktopSize screen list. After a VNC-password login every pixel was black; ARD login is untested. **[v1.36]** ARD login works (execution plan 3.9), and its frames are black too, while a local capture of the same screen is not. So Screen Sharing's own capture fails on this Mac; turning it off and on is the usual first fix. |
| Linux X11, existing session | TigerVNC `x0vncserver`, `x11vnc` | `x11vnc -clip WxH+X+Y` can export just one region, such as one xrandr virtual monitor. **[v1.10]** Verified with x11vnc 0.9.16: the client sees only the clipped monitor, and pointer positions are moved by the clip's origin. [VERIFY x0vncserver's region option.] |
| Linux, headless virtual desktops | TigerVNC `Xvnc` / `vncserver` | Best match for Modes A and C: server-side multi-screen layouts on request. Stock mode lists top out at 1920×1200 per a user-list report [VERIFY], so custom modes may be needed. |
| Linux Wayland, wlroots (Sway, Hyprland) | `wayvnc` | per-output capture ~~[VERIFY multi-output]~~ **[v1.10]** Verified with wayvnc 0.9.1 on Sway 1.10: one output per server, so several outputs are several wayvnc instances on several ports (mode B). A one-screen SetDesktopSize is forwarded to the compositor and resizes the output (mode C, one monitor); two screens are refused. A password needs TLS (VeNCrypt X509Plain, user and password). No cursor shape. |
| Linux Wayland, GNOME / KDE | GNOME Remote Desktop, KDE `krfb` | GNOME now favours RDP [VERIFY its VNC status]; RDP comes in phase 7 |
| Windows | TightVNC, UltraVNC, TigerVNC server | RealVNC Server may require RA2 (unsupported, R7) |
| Raspberry Pi OS | `wayvnc` (Wayland) or RealVNC | [VERIFY defaults] |
| Virtual machines | QEMU/libvirt, Proxmox consoles | QEMU extended key events (VNC-25) |

The app ships setup guides for each host, with copy-paste commands and the recommended SSH-tunnel configuration (server bound to localhost).

## 10. Desktop ArcDesk as a VNC Host

Idea: run `arcdesk host` on the computer. It reuses desktop ArcDesk's virtual-display code to create virtual monitors **without glasses attached to the computer**, and exposes them to the phone.

### macOS

- ~~ArcDesk's `CGVirtualDisplay`s are ordinary displays, so Screen Sharing should serve them on per-display ports (5901, …). That needs no server code at all. [VERIFY that virtual displays are included, and how ports are ordered.]~~ **[v1.35]** Checked (spike S4, execution plan 2.4). Screen Sharing does include the virtual displays, but only inside its one whole-desktop framebuffer on 5900. It has no per-display ports and sends no screen list (section 9).
- ~~Fallback:~~ **[v1.35]** The plan (execution plan 11.3): a built-in RFB server in the native helper, fed by the existing ScreenCaptureKit zero-copy capture. This is more work, but gives full control, per-display streams and the option of H.264.
  - **[v1.35]** One port per display on 127.0.0.1 from 5901, as on X11, so the layout and Mode D need no change.
- **[v1.37]** Built (execution plan 11.3), in Python rather than in the native helper: `arcdesk/rfb_server.py`, fed by `arcdesk/serve_mac.py`.
  - The helper only copies the newest ScreenCaptureKit frame out (`ad_cap_copy`). The capture runs only while a client is connected.
  - Updates carry the 64×64 tiles that changed since the client's last one, as ZRLE (solid or raw tiles), Zlib or Raw. On a busy 1080p terminal, a full ZRLE frame costs 60 ms and 167 KiB, and a changed line of text 9 ms and 12.7 KiB.
  - Input is posted as Quartz events: the pointer, the wheel, and keys by US key code or as text.
  - Security: as on X11, 127.0.0.1 only and no password, with the SSH tunnel as the access control.
  - Permissions: Screen Recording to serve (without it, hosting refuses and says why), and Accessibility for the phone's pointer and keys (without it macOS drops them, and hosting warns once).
  - Checked on the emulator against this Mac: each texture equals its display's pixels exactly.
  - H.264 stays the way to fast video (phase 7).

### Linux X11

- Reuse the `xrandr --setmonitor` virtual monitors.
- Then either spawn one `x11vnc -clip` per monitor, or run one server that publishes an ExtendedDesktopSize screen list.
- **[v1.33]** Built with one `x11vnc -clip WxH+X+Y` per display (execution plan 11.4), started by `arcdesk host` when x11vnc is installed:
  - Ports 5901, 5902, … in yaw order (`--vnc-port` moves the first; `--no-vnc` serves none). Each desktop is named "ArcDesk <screen name>".
  - The layout's `vnc_port` gives each display's port, and `vnc_host` is 127.0.0.1.
  - Security: the servers listen on this machine only (`-localhost`) and ask no password. The phone's SSH tunnel is the access control, as for the control server.
    - Anyone who can run programs on the computer can connect too.
    - A shared computer would want a VNC password, which isn't built yet.
  - A taken port or a server that doesn't come up stops hosting with a message and puts the displays back. Stopping hosting stops the servers.
  - Without x11vnc, the displays are made but not served (`vnc_port` null), with a hint to install it.
  - Chosen over one multi-screen server: x11vnc's `-clip` is already in the client's Docker matrix (3.8). One port a display is also what Mode B on macOS looks like (11.3), so the phone handles both the same way.

### Host API

- A new endpoint, `GET /api/host`, publishes virtual displays, their VNC ports and the layout (yaw and pitch suggestions included).
- The phone reaches it through the SSH tunnel and creates matching floating screens automatically (Mode D).
- **[v1.32]** Built (execution plan 11.2):
  - While `arcdesk host` runs, the control server serves `GET /api/host`: the layout `--json` writes (section 10, Lifecycle).
    - Each display has a `vnc_port`. It is null until serving is built (11.3, 11.4).
    - `GET /api/status` gives `hosting` and the display count, and `GET /api/config` the config.
  - The security model is the control server's own:
    - It listens on `control_host` (127.0.0.1 by default), so the phone needs its SSH tunnel.
    - A foreign `Host` header gets 403 (DNS rebinding).
    - Responses carry no CORS header, so a page elsewhere can't read them, and `Cache-Control: no-store`.
    - While hosting there is no panel (404) and no action: a POST gets 403 without `X-ArcDesk: 1` and 405 with it.
    - `arcdesk run` answers `/api/host` with 404 "not hosting".
  - The server starts before any display is made, so a busy port changes nothing. `--port` moves it, and `--no-api` turns it off. It stops when hosting ends.

### Lifecycle

- `arcdesk host --preset triple` creates displays, starts or points at VNC servers, and restores everything on exit (the same restore guarantees as desktop ArcDesk).
- **[v1.31]** Built: making and putting back the displays (execution plan 11.1). Serving them comes next (11.3, 11.4).
  - `arcdesk host [--preset P] [--arrange above|below|left|right] [--json FILE] [--run-for S]`. It makes the config's (or the preset's) `virtual` screens as virtual displays, with no glasses and no capture.
    - On macOS that means no Screen Recording permission.
    - It prints each display's place on the desktop and the screen's place in the room.
  - The layout, written with `--json`, is what `GET /api/host` will serve (11.2):
    - `platform`;
    - for each display: `name`, `display` (the RandR monitor or output, or the macOS display id), `x`, `y`, `w`, `h`, `width_px`, `height_px`, `yaw`, `pitch`, `distance`, `width` and `curvature`.
  - Ctrl+C, SIGTERM, SIGHUP or the end of `--run-for` put everything back. After a kill -9, `arcdesk restore` does.
  - X11: the desktop's own virtual-monitor code (`xrandr --setmonitor ArcDesk-N`, or VIRTUAL outputs where the driver has them), placed right of the real outputs by default.
    - On an Xorg dummy server, the triple preset made `ArcDesk-1` to `-3` at x 1920, 3840 and 5760, and grew the desktop from 1920×1080 to 7680×1080.
    - A timed run, SIGTERM, Ctrl+C and kill -9 plus `arcdesk restore` all put it back to 1920×1080 with no ArcDesk monitors.
    - Tested in the Linux test image, in CI too.
  - Wayland: refused with a message. The screencast portal makes virtual monitors only while it is capturing.
  - macOS: the desktop's `CGVirtualDisplay`s, arranged as `arcdesk run` arranges them (above the main display by default), per session. Written, but not run yet: it adds three displays to the Mac and moves windows, so it waits for the user.

### Symmetry

- Desktop ArcDesk could consume VNC sources too, putting remote machines on the desktop glasses.

## 11. Built-in SSH Terminal

| ID | Requirement |
|---|---|
| SSH-01 | SSH library: sshj or Apache MINA SSHD, both Apache-2.0 (decision D4) **[v1.5]** Decided: sshj with BouncyCastle (D4; spike in `android/spikes/ssh`) |
| SSH-02 | Terminal emulator: ~~Termux `terminal-emulator` (Apache-2.0 per secondary sources, derived from Android Terminal Emulator [VERIFY its LICENSE.md]); or~~ our own VT parser **[v1.4]** (Kotlin, in the shared core, tested on the JVM against recorded `vttest`/application output; may borrow from jackpal's Apache-2.0 Terminal Emulator for Android with attribution, never from Termux); xterm.js (MIT) in an offscreen WebView as a fallback (decision D5). **[v1.7]** Built (execution plan 4.6): `dev.arcdesk.core.term` in the shared core, no borrowed code. Character widths come from glibc's `wcwidth`, as the programs on the server use. Checked against tmux recordings of bash, vim, htop, tmux and vttest (`testdata/term`); where tmux and xterm differ, it follows xterm |
| SSH-03 | GPU text rendering: a glyph atlas with monospaced fonts, sized to the screen's angular size (section 8.5 maths) for crisp text. **[v1.8]** Layout built (execution plan 4.7), shared: the terminal is drawn into a texture mapped onto the screen like a VNC framebuffer, at 1.5× the glasses' 48 px/deg; a line is 0.45° (about 21 glasses pixels) by default, or the font fills a chosen number of columns. Box drawing and block characters are drawn as rectangles so borders join. The atlas is shelves of cell-sized slots with least-recently-drawn eviction; rasterizing and GL drawing are 5.7 **[v1.17]** Built in the app (execution plan 5.7): glyphs are drawn once with Android's monospace font into an 8-bit coverage atlas and tinted on the GPU; backgrounds, glyphs, shapes and the cursor are quads drawn into the terminal's own texture, and only the rows that changed (plus the rows the cursor left and entered) are cleared and drawn again. Scrolling redraws every row: under 2 ms of GL time a frame on the emulator at 60 lines a second, for two 82×24 terminals |
| SSH-04 | See-through-aware themes: black is transparent on the glasses. Offer a dark-grey background or an opacity setting. **[v1.8]** `TerminalTheme`: see-through (no background panel; text darker than 30% luma lifted so it stays visible), dark grey (85% panel) and opaque presets **[v1.17]** The see-through theme is the default in the app. A terminal's texture keeps its alpha, premultiplied, and the screen shader honours it for such sources, so screens behind show through the clear background (VNC's fourth byte is padding and stays ignored) |
| SSH-05 | Several sessions, each its own floating screen; tabs within a screen; tmux-friendly **[v1.17]** Several sessions built: each `ssh:<host>` screen gets its own shell on the host's one connection. Tabs within a screen are not built |
| SSH-06 | Keys: generate Ed25519/ECDSA in the app, or import. Private keys are encrypted with an Android Keystore key; optional biometric unlock **[v1.19]** Built (execution plan 5.10), except biometric unlock, which waits for the phone UI (5.9) |
| SSH-07 | Host keys: trust on first use with the fingerprint shown; a changed key is a hard block with an explanation **[v1.17]** In the app: accepted keys are kept in its private files. Until the phone UI can ask (5.9), a new key is refused with its fingerprint shown in the status, and accepted only when a test passes that fingerprint **[v1.20]** The Hosts tab shows a new key's fingerprint with a button to trust it (execution plan 5.9) |
| SSH-08 | Port forwarding (local), used for VNC-over-SSH (section 12) and for the `arcdesk host` API |
| SSH-09 | Clipboard with the phone, scrollback with search, URL detection |
| SSH-10 | Snippets and per-host startup commands, for example `tmux new -A -s main` **[v1.17]** Per-host startup command built: the host's `command`, typed into each new shell. `{n}` becomes the terminal's number on that host, so `tmux new -A -s main{n}` gives each screen its own session |
| SSH-11 | Agent forwarding: opt-in per host, off by default |
| SSH-12 | Later: mosh. Its reference client is GPLv3 [VERIFY], so a clean-room implementation or separate-process approach is needed (P4). |
| SSH-13 | Later: a local shell via Termux's `RUN_COMMAND` intent, for users who have Termux |

## 12. SSH Transport and Security for Remote Sources

- **One SSH connection per host** carries:
  - terminal sessions,
  - a local forward to the host's VNC server (for example localhost:5900),
  - a local forward to the `arcdesk host` API.
- **"VNC over SSH" is the default** for saved hosts with SSH details. The VNC server can then listen on localhost only.
  - **[v1.34]** Built in the app (execution plan 11.5):
    - A VNC host with `via_ssh` connects through a direct-tcpip channel of that SSH host's connection, to the address and port as the computer sees them. There's no listening socket on the phone.
    - The app keeps a connection to each SSH host that such a VNC host, or Mode D, needs, even with no terminal open.
    - A changed config keeps the connections of SSH hosts whose settings didn't change; a login costs seconds on the phone.
      - Connections that failed for good are made again.
      - New passwords or keys log in again.
    - SSH hosts start before VNC, so a tunnel never waits on a connection that is about to close.
  - **[v1.34]** The `arcdesk host` API is read the same way, with a plain HTTP/1.0 GET over the channel (`Host: 127.0.0.1`, which passes the control server's DNS-rebinding check).
- **Secrets:** passwords, key passphrases and VNC passwords are encrypted with Android Keystore keys. They are never logged or included in config exports.
  - **[v1.19]** Built (execution plan 5.10): one AES-256-GCM key made in the Android Keystore, which never leaves it, encrypts each secret into its own file. SSH private keys go there too; the public side, not secret, stays readable. The config holds no secrets at all, so exporting it can't leak one. The app is never backed up (`allowBackup=false`, data-extraction rules exclude everything). Keys kept unencrypted by 5.7 are moved in and their files wiped. Until the phone UI asks for passwords (5.9), a debug build takes them from an import file that it wipes. Biometric unlock (a Keystore key that needs the user's fingerprint) is not built: it needs a prompt in the phone UI.
- **Networks:** LAN, Tailscale or WireGuard. No cloud relay in v1.
- **[v1.5]** Library notes from the D4 spike:
  - The VNC transport is an SSH direct-tcpip channel's streams, with no local listening socket, so no other app on the phone can reach the forward.
  - Keepalives (`keepalive@openssh.com` with replies) must be configured before connecting. With requests every 2 s and 5 unanswered allowed, a hung server is noticed in about 12 s.
  - On Android, the bundled BouncyCastle has to replace the platform's cut-down "BC" provider before sshj looks it up [VERIFY on the emulator]. **[v1.6]** `SshCrypto` does this, adding BouncyCastle last so the platform's providers stay first for everything else; a host test with a stand-in "BC" provider covers the replacement, and the real platform provider still needs the emulator.
  - ~~sshj 0.50.0 does not yet offer a post-quantum hybrid key exchange; MINA SSHD with BouncyCastle negotiated sntrup761x25519-sha512 with OpenSSH 9.2.~~ **[v1.6] Corrected:** sshj 0.50.0 with BouncyCastle offers `mlkem768x25519-sha256` and negotiates it with OpenSSH 10.0, which the spike's OpenSSH 9.2 did not have. It does not offer sntrup761x25519-sha512, so servers from OpenSSH 8.5 to 9.8 get curve25519 (`android/spikes/ssh/README.md`, addendum).
  - **[v1.6]** Host keys are checked by type: a known key connects, a type not seen before asks (naming the keys already accepted), and a different key of a known type is a hard block that never asks. A blocked or declined key and a refused login stop reconnecting; network failures retry with backoff (1 s doubling to 30 s, ±20%).
  - **[v1.6]** Keys generated in the app are written in OpenSSH's own format, unencrypted, so a user can export one to `ssh` unchanged; the key store protects them at rest (5.10). Imported keys are kept as given, encrypted or not.
- **Threat notes:**
  - Treat all server data as untrusted (VNC-30).
  - Clipboard sync is off by default.
  - View-only mode is available for screens you only watch.

## 13. Local Sources: Mirroring, Web and Video

### Phone mirror

- `MediaProjection` → `VirtualDisplay` → `SurfaceTexture`, zero-copy.
- Constraints:
  - Consent is required each session.
  - Android 14+ requires a foreground service of type `mediaProjection`.
  - Newer Android versions allow sharing a single app. ~~[VERIFY versions.]~~ **[v1.29]** Android 14 (API 34) added `MediaProjectionConfig`. ArcDesk asks for the whole screen with it (`createConfigForDefaultDisplay`). On the emulator (Android 16) the dialog says "Share your screen with ArcDesk?" with "Share entire screen"; Android 10 to 13 say "Start now".
- Touch input goes to the phone itself, which is natural because the mirrored content *is* the phone.
- **[v1.29]** Built (execution plan 9.1), as a `mirror` screen:
  - Before consent the screen waits (`mirrorState=waiting`). The panel's "Show the phone's screen" button, under a mirror screen's source, opens the system's consent dialog.
  - The service takes the projection. It first claims the `mediaProjection` foreground type with `connectedDevice`, which Android 14 requires before the projection is taken.
  - One projection makes one virtual display (`arcdesk-mirror-N`, `AUTO_MIRROR`, the phone's density) at the screen's pixel size. Android scales the phone into it with its shape kept, so a portrait phone in a landscape screen has bars at the sides.
    - Give a mirror screen the phone's pixel size (for example `width_px` 1080, `height_px` 2400) to fill it.
  - The virtual display renders straight into the screen's `SurfaceTexture`: the source is external, with no upload (`mb=0.0`). Frames come only when the phone's screen changes.
  - A rebuild of the glasses' picture gives the same virtual display the new Surface, so it doesn't ask again.
  - Ending:
    - The user can stop sharing from the status bar (Android 15 and later: a red chip, then "Stop sharing"). The mirror stops (`mirrorState=stopped`), the glasses go on, and the panel's button asks again.
    - Removing the last mirror screen ends the capture too.
    - Either way the service drops the `mediaProjection` foreground type.
  - **[v1.29]** The glasses' display chooser skips displays the app made (names starting `arcdesk-`).
    - The mirror's virtual display is a presentation display with more pixels (1080×2400) than the glasses (1920×1080).
    - Without the skip, a rebuild of the glasses' picture moved it onto the mirror's display, feeding the picture back into itself. The emulator showed this.
  - Not done:
    - Apps that mark their windows secure (`FLAG_SECURE`: banking, DRM video) show black in the mirror, as in any screen recording.
    - Audio isn't captured. The phone plays its own sound.

### Web screens

- The app may create **its own** virtual displays (`VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY`) without special permission. It shows a `Presentation` containing a WebView there, rendering into a `SurfaceTexture`.
- This general trick lets ArcDesk turn any of its own Android views into a floating screen: web, PDF (`PdfRenderer`), notes, a dashboard.
- **[v1.26]** Built (execution plan 9.2) as described, and checked on the emulator:
  - The display is private to the app, so the glasses' display chooser, which takes only displays meant for presentations, never picks it.
  - It renders at 160 dpi, where CSS pixels are screen pixels: a 1920-pixel screen lays pages out 1920 pixels wide, as a desktop does.
  - The page lives as long as the screen. Rebuilding the glasses' picture only gives the display a new Surface, so nothing reloads.
  - Input:
    - The left button taps as a finger would, so a drag scrolls the page.
    - The pointer hovers as a mouse, and the wheel scrolls (64 px a notch, Android's mouse default).
    - Keys go to the page, except the phone's own (Back, volume). Alt+Left and Alt+Right go back and forward.
    - Text typed on the phone is inserted into the focused field (`insertText`), so any characters work.
    - A local arrow cursor is drawn by the screen shader, as VNC's is.
  - Window focus wasn't a problem: keys and text reach the page in a `Presentation` on the private display.
  - The app allows cleartext HTTP, since intranet pages and local servers often use it. That affects only HTTP stacks; VNC and SSH are their own protocols.
  - **[v1.27]** The status line's keys are prefixed (`webTitle=`, `webFrames=`...). Unprefixed, its `frames=` shadowed the renderer's for any reader that keeps the first of each key.

### PDF screen

- **[v1.27]** Built (execution plan 9.5), as a `pdf:<uri>` source: a content:// or http(s) URI, a file:// URI or absolute path, or a path in the app's files.
  - No virtual display is needed: `PdfRenderer` draws pages into bitmaps, and a thread draws them onto the screen's `SurfaceTexture` with a hardware canvas.
    - Rendering and drawing are separate threads, so scrolling never waits for a page to render.
    - A page renders in about 150 ms on the emulator. The pages either side of those showing are rendered ahead.
  - Layout (core `PdfLayout`, shared and tested on the JVM):
    - Pages are stacked with a 16 px gap. At zoom 1 the widest page fits the screen's width.
    - Fit to width, a Letter page is 3.14 px a point on a 1920-pixel screen. On the default screen (1.0 m wide at 1.6 m, 34.7°, 1.085 arcmin a pixel), 11 pt Helvetica's x-height is about 18 px, 19.6 arcmin (0.33°). That is above the critical print size of about 0.2°, where reading speed stops depending on print size. So the default reads well, and fit-page (a whole Letter page in 1080 px, 11 pt at 8 arcmin) does not.
    - Zoom runs from 0.25 to 4, about the pointer. A page bigger than 12 MP at the current zoom is rendered only around what shows, with half a screen spare. Until the new render arrives, a piece from another zoom is stretched to fit.
  - Input (`PdfTarget`):
    - The wheel scrolls 96 px a notch, about three lines. A drag with the button held moves the page.
    - Page Up/Down and Space go 90% of a screen. Up/Down arrows go 48 px.
    - Left/Right turn pages, or scroll across when the page is wider than the screen. Home/End go to the ends.
    - + and - zoom, 0 fits the width again, and P fits the whole page.
    - A page indicator ("2 / 12", with the zoom when it isn't 100%) sits in the corner.
  - The document stays open as long as its screen, across rebuilds of the glasses' picture. Another document reopens it, since `ConfigChange` counts PDF sources as connections.
  - The panel's "PDF…" button opens the system picker. The read grant is kept (`takePersistableUriPermission`), so the screen opens the document again after restarts.
  - A provider that gives a pipe is copied to the cache first, since `PdfRenderer` needs to seek. Downloads and copies are capped at 200 MB.

### Video

- ~~Media3 ExoPlayer~~ **[v1.28]** The platform `MediaPlayer` → `Surface` from `SurfaceTexture`, zero-copy.
- **[v1.28]** Built (execution plan 9.3), as a `video:<uri>` source: content://, file://, http(s), rtsp, or a path.
  - Why `MediaPlayer` and not Media3:
    - The app has no runtime library but its own core, and Media3 brings AndroidX and Guava.
    - Both decode with the phone's `MediaCodec` straight into the `SurfaceTexture`, so the path the frame rate depends on is the same.
    - Media3 remains the choice if adaptive streaming (DASH, HLS with bitrate switching) is wanted.
  - A video plays as long as its screen, and loops.
  - On a rebuild of the glasses' picture, the player is given the new Surface. It makes a new decoder for it but doesn't restart output by itself, so a seek to the current position follows.
  - The player's own metrics give decoded and dropped frames. Latched frames come from the source.
  - Input (`VideoTarget`), as video players have it:
    - A click, Space or K plays and pauses.
    - Left and Right seek 5 s, J and L 10 s, the wheel 5 s a notch.
    - Home goes to the start, and 0 to 9 to that tenth of the video. M mutes.
  - The panel's "File…" button (formerly "PDF…") picks a PDF or a video, and the file's type decides which.
  - A video whose shape differs from its screen's is stretched; letterboxing is not done yet.
  - Frame rate on the emulator: the renderer falls as the decoded pixel rate rises, even with the screens hidden (nothing drawn).
    - 720p30 kept 55–59 fps across runs; 1080p30 47–48 fps; 1080p60 28 fps.
    - The emulator decodes on its host. The app's cost per video frame, a texture latch, was about 4 ms, 7.6% of the GL thread, with the guest's CPUs 400% idle.
    - So the 1080p60 criterion is judged on a phone with a hardware decoder, by `check-video.py`.
  - **[v1.43]** The frame queue (execution plan 9.3, v1.53 snapshot):
    - On the XP8 a 60 fps video lost about one frame in ten. The decoder replaces a frame still waiting with the next, and the player's clock (the phone's display) and the renderer's (the glasses') are nearly in step.
    - Now every video starts queued: a second GL context, shared, latches each frame on arrival and copies it into a ring of four 2D textures. The renderer shows them in order, one a frame, with fences in both directions that only the GPU waits on.
    - Kept above 52 fps. Slower video goes back to direct latching, the SurfaceTexture moving between contexts with the Surface unchanged: a 1080p copy a frame is a real cost on the XP8's GPU.
    - The status counts the frames missing between those shown, in both modes.
- Pairs with the cinema preset and, later, virtual environments.

## 14. Virtual Displays via Shizuku

- **What it is:** Shizuku runs a service with shell (adb) privileges, without root, and the app calls hidden system APIs through it.
- **What ArcDesk would do with it:**
  - Create virtual displays that other apps can run on.
  - Launch apps on them (`ActivityOptions.setLaunchDisplayId` or `am start --display`).
  - Inject input into them per display.
- **Reference implementation:** scrcpy (Apache-2.0).
  - `--new-display` has existed since 3.0 (late 2024).
  - Resizable displays came with `--flex-display` in 4.0.
  - Copy its approach to display flags, not its code wholesale.
- **Hidden-API drift is real.** Reports include an `AbstractMethodError` on a Pixel 8 running Android 16, and launcher taps not working on some Android 17 devices (fixed in scrcpy 5.1). Isolate everything behind an adapter with per-version shims.
- **Setup:**
  - Pair Wireless Debugging once, in a guided flow.
  - Without root, Shizuku must be restarted after each reboot.
  - Root is optional.
- **Behaviour:**
  - Each app display becomes a floating screen.
  - Input routing follows section 15.
  - IME behaviour on secondary displays needs testing. [VERIFY]
- **Distribution:** hidden-API use is a Play Store policy risk (R10), so Shizuku features ship in GitHub and F-Droid builds, or are compiled out of Play builds.

## 15. Input and Focus

### Gaze focus

- Keyboard input goes to the floating screen nearest the centre of your view.
- Hysteresis prevents flicker at screen edges.
- A subtle focus outline shows which screen has focus.
- A "focus lock" toggle pins focus to one screen.
- This is what makes several VNC and SSH screens usable without a mouse.
- **[v1.18]** Built (execution plan 5.8, core `GazeFocus`): the distance is the gaze's angle from each screen's rectangle (0 when it falls on it, curved screens taken as flat), and focus moves only when another screen is 2° nearer. Only screens that take input (VNC, terminals) get focus. Focus moved by hand (a swipe, the pointer leaving an edge) holds until the gaze settles on another screen. The outline is about 2.5 display pixels wide, light blue at 70%, drawn in the screen shader.

### Phone as trackpad

- Relative pointer on the focused screen.
- Tap to click; two-finger tap for right click; two-finger scroll.
- Three-finger swipe moves focus to the next screen.
- **[v1.18]** Built: gain 2 (phone pixels to screen pixels), a tap is under 24 px and 250 ms, a notch every 48 px of two-finger travel (natural direction), a swipe 150 px across. On a terminal the wheel scrolls the scrollback, goes to the program when it tracks the mouse, or sends arrow keys on the alternate screen, as xterm does.

- **[v1.42]** Gestures (execution plan 9.6; thresholds now in dp, the old pixel values at the XP8's density):
  - Two fingers scroll both ways, locked to an axis when the movement starts along it, and coast after the lift. Across is VNC's wheel buttons 6 and 7, and the WebView's sideways axis, which it takes positive to the left.
  - A pinch resizes the screen with focus (else the one in view) by the fingers' spread; set to zoom, it sends wheel steps with Ctrl held, or the page's or PDF's own zoom.
  - Three fingers: across moves focus; up and down show and hide the keyboard; a tap middle-clicks. Each settable.
  - One hand: a scroll strip along the right edge, tap then drag with the button held, hold then lift to right-click.
  - Settings on the Input tab, kept in the app's preferences.

### Keyboard

- **Bluetooth keyboard:** the ArcDesk activity on the phone receives key events and forwards them. The same hotkeys as desktop work, such as Ctrl+Alt+Space to recenter.
- **Soft keyboard:** a phone-side text field feeds the focused source. The Android IME gives voice dictation for free.
- **[v1.18]** Built: the activity takes keys before its views, so arrows and Enter reach the remote (**[v1.27]** except, until v1.27, the first one after a touch: see below); keys no screen takes (Back, volume) stay the phone's. VNC gets keysyms with XT scancodes; a terminal gets what xterm sends (core `TermKeys`: application cursor and keypad modes, `CSI 1;m` modifiers, Ctrl codes, Alt as ESC). The phone's keyboard types through a text field that empties after each commit. The desktop hotkeys (Ctrl+Alt+Space to recenter) are not built yet: recentering waits for live tracking on the phone.

- **[v1.27]** The first navigation key after a touch was lost, on every screen, VNC and terminals included.
  - Cause: in touch mode with nothing focused, `ViewRootImpl` spends the first navigation key on leaving touch mode. It moves focus to a view and drops the key before the activity's `dispatchKeyEvent`. Navigation keys are the arrows, Page Up/Down, Home/End, Tab, Space and Enter. Touching the trackpad puts the window in touch mode.
  - Fix: a 1 px view that is focusable in touch mode holds focus whenever nothing else does. `ViewRootImpl` then doesn't take the key.
  - Checked on the emulator: Page Down straight after the wheel, and Space straight after a trackpad tap, reach the screen.

- **[v1.42]** The phone's keyboard is the app's to show and hide: a Keyboard button, three-finger swipes, and Back, taken before the keyboard app sees it. Enter goes to the screen: before, it was the field's "next" action, which moved focus to the trackpad and left the keyboard typing into nothing. In landscape the keyboard doesn't fill the phone.

### Bluetooth mouse

- Pointer capture (`requestPointerCapture`) gives relative motion, routed to the focused source.
- Moving past a screen edge hands the pointer to the neighbouring floating screen, like multi-monitor on a desktop.
- **[v1.18]** Built: the trackpad view takes captured pointer events (relative motion, buttons, wheel). Hand-off works left and right, at the same height, for the trackpad too. The emulator can't inject a captured mouse, so this path waits for the phone and a mouse to be checked end to end.

- **[v1.27]** The trackpad is now focusable in touch mode. "Capture mouse" focuses it after a tap, which is in touch mode, so before this its `requestFocus()` failed, and captured events go to the focused view. Still untried with a real mouse.

### Gaze pointer (optional)

- Head direction coarsely positions the cursor; the trackpad refines it.
- **[v1.18]** Not built. `GazeHit` already gives where the gaze meets each screen.

## 16. Phone UI and Control

### Roles of the phone screen

- Control panel: a port of the desktop panel's room map and sliders.
- Trackpad and keyboard.
- Hosts and connections.
- Workspaces.
- **[v1.20]** Built (execution plan 5.9), as four tabs:
  - Panel: quick actions, layouts (the presets), the room map, then the fields of one screen at a time (name, source, resolution, Shown, and sliders with the desktop panel's ranges) or the tracking settings. The room map drags a screen ~~(keeping its apparent size)~~ **[v1.40]** (keeping its width, so nearer looks bigger: on the glasses in 2D, a drag that kept the apparent size changed nothing to see) and pinches to resize it. **[v1.40]** Choosing a mirror screen asks for the consent at once.
  - Trackpad (5.8).
  - Hosts: each host's connection state, host keys to trust, passwords (stored encrypted), and a form to add, change or remove hosts.
  - Status: the service's status.
  - Edits apply live from the next frame when only placement, looks or tracking change. A change to the set of screens or their pixels rebuilds them; one to hosts or sources reconnects (core `ConfigChange`). Edits are saved to `config.json` within 300 ms.
    - **[v1.30]** Any change of a screen's source rebuilds the screens, at least.
    - Before, a source that isn't a connection (`test`, or `mirror`) changed at the same index, with the same name and size, counted as live. So a mirror screen made that way never started capturing.
  - ~~Workspaces are not built yet.~~ **[v1.30]** Workspaces are built (below).

### Quick actions

- Recenter, mode, stereo, hide, and change focus.
- **[v1.20]** Built: recenter (with live tracking), mode, stereo and hide are on the panel. Changing focus is the trackpad's three-finger swipe and the focus lock (5.8).

### Workspaces

- A workspace is a named set of sources plus their placement. For example, "Desk" holds the work Mac over VNC (three screens), an SSH session to a server, and a notes web screen.
- Opening a workspace connects everything and restores the layout.
- **[v1.30]** Built (execution plan 9.4):
  - A workspace is the config's `workspaces` entry: a name, its screens (sources and placement, every screen field) and optionally a mode.
    - Hosts are named by id, so no password or key goes into one.
    - The desktop app has no workspaces and ignores the key.
  - The panel, under the layouts:
    - One button a workspace. One tap opens it: its screens replace the current ones, connections are made for the new sources and closed for the old, and its mode is set if it has one.
    - The open one is highlighted. It is the first whose screens equal the current screens (and whose mode, if set, is the mode). Moving a screen afterwards leaves no workspace open until it is saved again.
    - A name field with Save (the current screens and mode under that name, replacing a workspace of that name) and Remove.
    - Tapping a workspace puts its name in the field, so Save updates it.
  - The service's panel status line gives the open one (`workspace=`).
  - On the emulator, from a one-screen workspace: "Desk" (VNC triple, an SSH terminal and a web page) came back complete 9–10 s after the tap on a cold start, and 2 s warm.
    - On the cold start, VNC and the page were back at 4.6 s. SSH took the rest: about 6.5 s in "Connecting", the first use of sshj and BouncyCastle on a memory-starved emulator.
    - Warm, the whole workspace was back in 1.9 s with a new SSH connection. To measure on the phone.

### Screen-off operation

- Dim the phone UI or let the screen turn off while the glasses keep rendering, to save battery. [VERIFY that a Presentation keeps running with the phone screen off. Likely needs a foreground service.] **[v1.11]** Emulator result (Android 16): with the phone screen off, the secondary display goes dark too, even with the foreground service running. The render thread keeps running. Still to check on the XP8. If it holds there, keep the display awake and dim or black out the phone UI instead.

### Status

- Glasses connection, IMU rate, glasses fps and render time.
- Per-source state: update rate, bandwidth, round-trip time.
- **[v1.20]** The Hosts tab shows each connection's state. The Status tab shows everything else as text: fps, frame and GL times, and per-source update and upload figures. A designed status view is not built yet.

## 17. Configuration and Shared Schema

- JSON config using desktop key names where meaningful: `mode`, `fov_diagonal`, `predict_ms`, `jitter_deg`, `follow_threshold`, `stereo`, `ipd_mm`, and `screens[]` with `yaw`, `pitch`, `roll`, `distance`, `width`, `curvature`, `opacity`, `enabled`.
- New `source` forms:

| Source string | Meaning |
|---|---|
| `vnc:<host-id>` | all screens of a VNC host (modes A, B, D) |
| `vnc:<host-id>#<n>` | one remote screen |
| `ssh:<host-id>` | an SSH terminal session |
| `web:<url>` | a web screen |
| `video:<uri>` | a video screen |
| `mirror` | the phone's own screen |
| `app:<package>` | an app on a Shizuku virtual display |
| `test` | test pattern |

- Hosts are stored separately from layout. Secrets live only in Keystore-encrypted storage.
- Workspaces and presets can be exported and imported, without secrets.
- **[v1.20]** Every screen field above, and the tracking and optics settings, can be edited live from the phone's panel (execution plan 5.9), under the desktop's key names. Exporting and importing presets and workspaces is not built yet; the config holds no secrets, so an export can't leak one.
- Later: sync presets with desktop ArcDesk through `arcdesk host`.

## 18. Third-Party Libraries and Licensing

ArcDesk is MIT. ✓ = compatible to bundle, ⚠ = compatible with conditions, ✗ = GPL (reference only, or a separate program).

| Library | Use | License | Status |
|---|---|---|---|
| sshj | SSH client | Apache-2.0 | ✓ ~~[VERIFY]~~ **[v1.4]** confirmed: [LICENSE](https://github.com/hierynomus/sshj/blob/master/LICENSE) |
| Apache MINA SSHD | SSH client | Apache-2.0 | ✓ **[v1.4]** [LICENSE.txt](https://github.com/apache/mina-sshd/blob/master/LICENSE.txt) |
| JSch (mwiede fork) | SSH client | BSD-style | ✓ ~~[VERIFY]~~ **[v1.4]** confirmed: [LICENSE.txt](https://github.com/mwiede/jsch/blob/master/LICENSE.txt) (JSch 0.0.x was LGPL; later releases BSD-style) |
| Termux `terminal-emulator` / `terminal-view` | terminal emulation | ~~Apache-2.0 (app itself is GPLv3)~~ **[v1.4]** unclear: the repo [LICENSE.md](https://github.com/termux/termux-app/blob/master/LICENSE.md) is "GPLv3 only", with an exception for the Terminal Emulator for Android code these libraries contain. There are no per-directory licence files and no source headers, and GitHub reports `NOASSERTION`. Termux's own changes in those directories are not shown to be Apache-2.0 | ~~✓ [VERIFY per-directory LICENSE.md]~~ **[v1.4]** ✗ do not bundle or copy (D5 resolved: own parser) |
| **[v1.5]** BouncyCastle (`bcprov`, `bcpkix`; **[v1.6]** and `bcutil`, which `bcpkix` needs) | crypto for sshj on Android (Ed25519, ChaCha20-Poly1305, key files) | MIT ([LICENSE.md](https://github.com/bcgit/bc-java/blob/main/LICENSE.md)) | ✓ |
| **[v1.5]** asn-one (sshj dependency) | ASN.1 | Apache-2.0 (Maven Central POM) | ✓ |
| **[v1.5]** SLF4J API (sshj dependency) | logging facade | MIT ([LICENSE.txt](https://github.com/qos-ch/slf4j/blob/master/LICENSE.txt)) | ✓ |
| **[v1.6]** Apache MINA SSHD (tests only) | in-process SSH server for the core's SSH tests; not shipped | Apache-2.0 | ✓ |
| **[v1.4]** Terminal Emulator for Android (jackpal) | terminal emulation, original upstream of Termux's libraries | Apache-2.0 ([repo](https://github.com/jackpal/Android-Terminal-Emulator), archived) | ✓ may borrow with attribution |
| xterm.js | terminal in WebView | MIT | ✓ |
| Shizuku API | elevated APIs | ~~Apache-2.0~~ **[v1.4]** MIT ([Shizuku-API LICENSE](https://github.com/RikkaApps/Shizuku-API/blob/master/LICENSE)); the Shizuku app itself is Apache-2.0 with naming restrictions | ✓ ~~[VERIFY]~~ **[v1.4]** confirmed |
| **[v1.4]** usb-serial-for-android | L3/L4 serial adapters and the dongle | MIT ([LICENSE.txt](https://github.com/mik3y/usb-serial-for-android/blob/master/LICENSE.txt)); old forks are LGPL-2.1, so use upstream | ✓ |
| **[v1.4]** MediaPipe (`tasks-vision`) | L6 camera head pose | Apache-2.0 ([LICENSE](https://github.com/google-ai-edge/mediapipe/blob/master/LICENSE)) | ✓ |
| **[v1.4]** bleak | desktop BLE for the L5 clip-on sensor | MIT ([LICENSE](https://github.com/hbldh/bleak/blob/develop/LICENSE)) | ✓ |
| **[v1.4]** Jazzer | fuzzing the RFB and SSH parsers | Apache-2.0 ([LICENSE](https://github.com/CodeIntelligenceTesting/jazzer/blob/main/LICENSE)) | ✓ (test only) |
| scrcpy | reference for virtual displays and input injection | Apache-2.0 | ✓ (reference) |
| Media3 / ExoPlayer | video | Apache-2.0 | ✓ (**[v1.28]** not used yet: the platform player is enough; see section 13) |
| FreeRDP | RDP (phase 7) | Apache-2.0 | ✓ [VERIFY Android build] |
| noVNC | browser VNC client | MPL-2.0 | ⚠ (not planned) |
| LibVNCClient / LibVNCServer | VNC | GPL-2.0+ | ✗ |
| AVNC, bVNC | Android VNC apps | GPL-3.0 | ✗ reference only |
| TigerVNC | VNC client and server | GPL-2.0 | ✗ client; ✓ as a separate server program on hosts |
| mosh | mobile shell | GPL-3.0 [VERIFY] | ✗ |

## 19. Performance Budgets

All targets are unmeasured until phase 0 and phase 1 spikes report numbers.

| Item | Target |
|---|---|
| Head tracking input | 500 Hz (RayNeo), prediction 16 ms default |
| Glasses render rate | 120 Hz where the mode is available, otherwise 60 Hz; GPU ≤ 4 ms per frame on a recent flagship [target] |
| Head-motion latency | independent of network (P1) |
| VNC text work, 1080p, Wi-Fi | 30–60 updates/s; input-to-update about round-trip time + encode + decode + one frame |
| VNC multi-screen | three 1080p remote screens without dropping the glasses' render rate |
| Terminal | 120 Hz scrolling with glyph-atlas text |
| Battery | ≥ 2 h with glasses powered and one VNC host [target; measure in S6] |
| Thermal | sustained use without throttling below 60 Hz; offer a 60 Hz cap and lower VNC quality on battery saver |

- **[v1.13]** First measurement, on the emulator (Mac GPU): three 1080p screens of random rectangles, the stand-in for "three 1080p remote screens", hold 60 fps.
  - The uploads have a 4 ms budget per frame; the emulator uploads about 716 MB/s.
  - The phone's numbers come from `source-fps.py` on the XP8. [VERIFY at 120 Hz in S2: the budget may need to be a share of the frame interval.]
- **[v1.39]** On the XP8 (Adreno 508, 60 Hz; the report is `Plans/hardware/xp8-rayneo-2026-12-28.md`):
  - Two virtual screens hold 60 fps.
  - Each texture update from a pixel buffer costs about 3 ms whatever its size: 1.5 ms to map, 1.5 ms to unmap and `glTexSubImage2D`. Two screens changing every frame take the glasses to 32 to 47 fps. ~~Pixel sources through a `Surface` (as video and the mirror arrive) is execution plan 8.7.~~
  - **[v1.41]** The cost followed the buffer's storage (a whole frame), not the bytes used. Storage of just the upload's size costs 0.5 ms for 200 KB there, but more on the emulator. So the app measures both ways on the device and keeps the cheaper (`PboStorage`, execution plan 8.7). On the XP8, three screens of random rectangles then hold 60 fps at about 100 MB/s.
  - The screen shader's sharpening cost a full-screen video 12 fps, so video screens skip it. Then 58.5 to 60 fps, but only 53.7 of a 60 fps clip's frames are shown a second.
  - Heat: CPU about 41 °C and GPU 35 °C during the checks. Power: about 4.4 W, with the phone powering the glasses.

## 20. Phased Plan

### Phase 0: Feasibility spikes

- [x] S1 Read the RayNeo IMU over Android USB host while the glasses display video (R1). **[v1.39]** Done on the XP8: L0, 500 samples a second (section 26.3).
- [ ] S2 Presentation on the glasses at 1920×1080 at 120 Hz. Measure frame pacing on the real path (R2). **[v1.39]** The XP8 offers 60 Hz only; 60 fps measured there (sections 6 and 19).
- [ ] S3 Minimal Kotlin RFB client against TigerVNC Xvnc and macOS Screen Sharing: one texture on the glasses.
- [x] S4 macOS per-display ports, including desktop ArcDesk's virtual displays (5901+), and the "one display controllable" behaviour. **[v1.35]** Done 2026-12-27 (execution plan 2.4): there are none (section 9).
- [ ] S5 Shizuku: create a virtual display, launch an app on it, inject input, on the target phone.
- [ ] S6 Battery and thermal baseline with the glasses attached.
- [ ] S7 Confirm licenses of chosen libraries (section 18 [VERIFY] items).
- [ ] S8 Pass-through charging adapter: video + IMU + charging at once.
- [ ] S9 Head tracking in the emulator: IMU replay driver plus a live `arcdesk imu-bridge` from desktop ArcDesk over `adb reverse` (section 24.2). **[v1.14]** The replay half is done (execution plan 5.4); the live bridge is 5.5.
- [x] S10 Confirm a `Presentation` runs on an emulator secondary display, as a stand-in for the glasses (section 24.2). **[v1.11]** Done 2026-12-26 (execution plan 5.1): a `Presentation` shown from a foreground service draws with GLES 3 on the emulator's secondary display, with no overlay permission.
- [ ] S11 Build the Glasses USB Probe tool before the phone arrives. It runs fallback levels L0–L2 automatically and exports a report (sections 25.5, 26.3). **[v1.23]** Built for L0 and L1 and tested against fake devices (execution plan 6.1). L2 is only detected (Shizuku installed, root found), since L2 isn't built. Left: a session with the glasses on the XP8 (7.1).
- [ ] S12 L5 prototype, phone-free: a XIAO nRF52840 Sense streams IMU data over Bluetooth into desktop ArcDesk (`--tracker ble:`).
- [ ] S13 L6 prototype, phone-free: webcam head pose (MediaPipe) on the Mac feeds desktop ArcDesk as a yaw-correction source.
- [ ] S14 L4 design study: off-the-shelf USB-C passthrough options that keep DisplayPort Alt Mode, and an MCU for USB host. Paper study, no build yet. **[v1.25]** Written: [`Plans/arcdesk-l4-dongle-study-v1.0.md`](arcdesk-l4-dongle-study-v1.0.md) (execution plan 6.5).
- [ ] S15 `arcdesk record`, `arcdesk imu-bridge` and `--tracker replay:` in desktop ArcDesk, using the shared sample format (section 27).

### Phase 1: Core

- [ ] Gradle project in `android/` (Kotlin; minSdk per D2).
- [ ] RayNeo driver (+ XREAL experimental), USB device filter, buttons. **[v1.22]** Built and tested against fake devices (execution plan 5.12); left: on real glasses (7.1).
- [ ] Fusion and pose ports with unit tests using desktop fixtures.
- [ ] GLES renderer: curved screens, supersampling, stereo; frame pacing from S2.
- [ ] `ScreenSource` interface; test-pattern source.
- [x] Phone UI: recenter, modes, presets, room map. **[v1.20]** Built (execution plan 5.9).
- [ ] Config storage, presets, per-device calibration.

### Phase 2: VNC (first-class)

- [x] Handshakes (VNC-01); security None and VNC Auth (VNC-02). **[v1.10]** Every server in the matrix connects (execution plan 3.2); wayvnc with None, or with a password through VeNCrypt X509Plain.
- [ ] Encodings (VNC-10, VNC-11); pseudo-encodings (VNC-20 to VNC-25).
- [ ] Multi-monitor modes A, B and C (section 8.4); placement seeded from the remote layout.
- [ ] Resolution negotiation (section 8.5).
- [ ] Input: pointer, keys, scroll, clipboard (section 8.8).
- [x] ARD auth (VNC-03) and VeNCrypt (VNC-04). **[v1.36]** Both built (execution plan 3.9).
- [ ] Saved hosts, mDNS discovery, Wake-on-LAN, auto-reconnect (section 8.9). **[v1.21]** Built: saved hosts (5.9), discovery and Wake-on-LAN (5.11), and reconnecting with backoff (5.6, 5.7). Not built: the dimmed last frame while reconnecting.
- [ ] Adaptive quality and status metrics (section 8.6).
- [ ] Test matrix and fuzzing (VNC-30 to VNC-33). **[v1.9]** Fuzzing (VNC-30) is done; the wayvnc part of the matrix (VNC-31) remains. **[v1.10]** The Docker matrix (VNC-31) is done. The manual matrix (VNC-33: macOS, Windows, Raspberry Pi) remains.
- [x] Gaze focus and trackpad routing (section 15), needed to make multi-screen VNC usable. **[v1.18]** Built (execution plan 5.8).

### Phase 3: SSH

- [x] SSH transport (D4), known hosts, Keystore keys (SSH-06, SSH-07). **[v1.6]** Transport, host-key checks and key generation and import are done in the core (execution plan 4.3 to 4.5); the Keystore-backed storage is 5.10. **[v1.19]** Keystore-backed storage built (execution plan 5.10).
- [x] Terminal emulator and GPU text (SSH-02, SSH-03, SSH-04). **[v1.7]** The emulator is done (execution plan 4.6); text layout (4.7) and the GL renderer (5.7) remain. **[v1.8]** Text layout, themes and atlas bookkeeping are done (4.7); the GL renderer (5.7) remains. **[v1.17]** The GL renderer is done (5.7).
- [ ] Multiple sessions as screens, clipboard, scrollback (SSH-05, SSH-09).
- [ ] Port forwarding and one-click VNC-over-SSH (SSH-08, section 12). **[v1.6]** The tunnel works in the core (execution plan 4.8); the one click is the app's.

### Phase 4: Local sources

- [x] Phone mirror (MediaProjection). ~~**[v1.29]** Built; on the XP8 still to check (section 13).~~ **[v1.39]** Checked on the XP8 with the glasses (execution plan 9.1).
- [ ] Web screens (app-owned virtual display + WebView).
- [ ] Video ~~(Media3)~~. **[v1.28]** Built with the platform player; 1080p60 on a phone still to check.
- [x] Workspaces (section 16). **[v1.30]** Built.

### Phase 5: Shizuku virtual displays

- [ ] Guided Shizuku setup.
- [ ] App displays as floating screens, with input injection and IME handling.
- [ ] Per-Android-version shims; build flavour without Shizuku for the Play Store.

### Phase 6: Desktop ArcDesk as host

- [x] `arcdesk host` command (desktop repo): create displays, restore on exit. **[v1.35]** Done on X11 and macOS (execution plan 11.1).
- [x] `GET /api/host` with displays, ports and layout; phone auto-layout (Mode D). **[v1.37]** Built (execution plan 11.2, and 11.5 on the emulator).
- [x] macOS: ~~rely on Screen Sharing per-display ports (if S4 passes), else~~ a built-in RFB server. **[v1.35]** S4 found no per-display ports. **[v1.37]** Built (execution plan 11.3).
- [x] Linux X11: per-monitor `x11vnc -clip` or a multi-screen server. **[v1.37]** Built with `x11vnc -clip` (execution plan 11.4).

### Phase 7: Beyond

- [ ] H.264 remote video: Open H.264 encoding (VNC-12) or an ArcDesk stream from `arcdesk host` (VideoToolbox / VAAPI encode, MediaCodec decode, zero-copy texture).
- [ ] RDP via FreeRDP.
- [ ] Virtual environments, gaze pointer, phone air mouse.
- [ ] Mosh (SSH-12), Termux local shell (SSH-13).
- [ ] Distribution: GitHub releases, F-Droid, and possibly a Play build without Shizuku.

### Phase 8: Head-tracking fallbacks (as S1 results require)

- [ ] L1 alternate transfer methods in the Android driver.
- [ ] L2 Shizuku and root paths.
- [ ] L5 add-on IMU: firmware plus an Android Bluetooth tracker.
- [ ] L6 camera tracker on Android: yaw correction, follow mode, lean-in depth.
- [ ] L4 head-tracking dongle prototype, only if L0–L3 fail on target phones and L5 isn't good enough.
- [x] L7 pan-with-phone mode. **[v1.38]** Built (execution plan 12.5).

## 21. Risks and Issues

| ID | Risk | Impact | Mitigation | Status |
|---|---|---|---|---|
| R1 | The glasses' IMU interface may not be reachable from Android while in DisplayPort Alt Mode | no head tracking | spike S1 first; fall back to locked mode. [v1.2] Fallback ladder L0–L7 (section 26): make it read the sensor; locked mode is the last resort | Open |
| R2 | Frame pacing on the external display follows the phone panel's vsync (as on macOS) | judder, 60 fps cap | spike S2; presentation-time APIs; measure the real path | Open |
| R3 | Battery drain and thermal throttling from powering the glasses and rendering | short sessions | pass-through charging (S8), 60 Hz cap, adaptive VNC quality | Open |
| R4 | Few phones have DisplayPort Alt Mode | small audience | publish a compatibility list; detect and explain in the app | Open |
| R5 | Shizuku hidden APIs change between Android versions and vendor ROMs | app displays break | adapter shims, optional feature, follow scrcpy fixes | Open |
| R6 | GPL contamination via a VNC library | license conflict with MIT | own RFB client (D7); license review S7 | Mitigated by design |
| R7 | VNC server diversity: macOS ARD auth and display quirks, RealVNC RA2, uneven encodings | some hosts don't work | test matrix VNC-31 and VNC-33; per-host compatibility profiles; document unsupported servers | Open |
| R8 | Wi-Fi latency and jitter for remote content | laggy remote UI (screens stay steady, P1) | ContinuousUpdates, adaptive quality, 5 GHz/6 GHz guidance, later H.264 | Open |
| R9 | Text legibility at about 48 px/deg | eye strain | resolution negotiation (8.5), supersampling, see-through-aware themes | Open |
| R10 | Play Store policy for hidden APIs or screen capture | removal from the store | GitHub/F-Droid builds; Play flavour without Shizuku | Open |
| R11 | MediaProjection consent and foreground-service rules tighten | mirror friction | treat mirror as secondary; prefer app-owned displays and VNC | Open |
| R12 | Security: untrusted server data, weak VNC auth, stored credentials | compromise | fuzzing, bounds checks, SSH/TLS by default, Keystore | Open. **[v1.9]** Untrusted data is covered: Jazzer found and we fixed one client crash; the terminal (SSH output) is fuzzed too. Stored credentials (Keystore) come with the app **[v1.19]** Stored credentials are encrypted with a Keystore key (execution plan 5.10), and none reach the logs, the app's files in plaintext or a backup |
| R13 | Head-tracking dongle (L4): high-speed signal integrity and alt-mode negotiation through a passthrough board | no video or dropouts through the dongle | start from off-the-shelf passthrough boards; prototype only if L0–L3 and L5 are insufficient | Open |
| R14 | Add-on IMU (L5): Bluetooth latency and jitter, mechanical alignment with the glasses | lag or tilt | timestamps + batching + prediction; the two-pose calibrate wizard; a rigid mount | Open |
| R15 | Camera head tracking (L6): quality with glasses on, lighting, latency | jitter or lost tracking | use as a correction source with confidence gating, not as the primary tracker | Open |

## 22. Open Questions and Decisions

| ID | Question | Proposal | Status |
|---|---|---|---|
| D1 | Where does the Android code live? | `android/` folder in the arcdesk repo (shared fixtures, presets, protocol notes) | Accepted [v1.3] |
| D2 | Minimum Android version | API 29 (Android 10); revisit after S5 | Accepted [v1.3] |
| D3 | Graphics API | GLES 3.0 (simpler port, external textures); Vulkan only if pacing demands it | Accepted [v1.3] |
| D4 | SSH library | sshj or Apache MINA SSHD; pick after a spike on Ed25519, forwarding and API ergonomics | Accepted [v1.3]: chosen by a short comparison (execution plan task 4.1). **[v1.5] Decided 2026-12-15: sshj 0.50.0 with BouncyCastle 1.87.** With BouncyCastle, both passed every check against OpenSSH 9.2: all key types, PTY, several channels on one connection, VNC through a tunnel, and keepalives. sshj references no classes that Android lacks; MINA references JMX and JAAS. sshj has plain blocking streams (a tunnel is directly an `RfbTransport`) and is smaller (246 KB of dex against 611 KB, before BouncyCastle). ~~MINA's advantage, a post-quantum hybrid key exchange, is a follow-up to watch in sshj.~~ **[v1.6]** sshj with BouncyCastle has one too (`mlkem768x25519-sha256`, OpenSSH 9.9 and later); MINA's sntrup761 reaches older servers. Results: `android/spikes/ssh/README.md` |
| D5 | Terminal emulator | Termux `terminal-emulator` if the license is confirmed, else our own VT parser | Accepted [v1.3]: Termux library if execution plan task 0.2 confirms Apache-2.0, otherwise our own parser. **[v1.4] Resolved: own parser.** Task 0.2 could not confirm Apache-2.0 for Termux's libraries (R§18) |
| D6 | Distribution | GitHub releases + F-Droid first; Play later without Shizuku | Amended [v1.3]: GitHub releases now; F-Droid once the repo is public (F-Droid only takes public open-source projects); Play later without Shizuku |
| D7 | VNC implementation | own Kotlin RFB client (MIT); no GPL libraries | Accepted [v1.3] |
| D8 | Gaze focus on by default? | yes, with an indicator and a lock toggle | Accepted [v1.3] |
| D9 | Should desktop ArcDesk also gain a VNC client (remote screens on desktop glasses)? | later; share protocol test fixtures | Accepted [v1.3]: later, after the Android VNC client works |
| D10 | Put platform-neutral code (protocols, fusion, pose, RFB, VT parser, config) in a Kotlin Multiplatform module? | yes: Android + JVM targets now, wasmJs optional (section 24.3) | Accepted [v1.3] |
| D11 | Make head tracking a pluggable, fusable interface from day one? | yes (section 27.1) | Accepted [v1.3] |
| D12 | One sample format for recordings, the IMU bridge, the add-on IMU and the dongle? | yes (section 27.3) | Accepted [v1.3] |
| D13 | First fallback hardware if S1 fails | L5 add-on IMU first (cheap, fast to build); L4 dongle only if L5 isn't good enough | Accepted [v1.3] |

## 23. Verification Notes and Sources

Checked on 2026-12-14 by web search. These are secondary sources unless noted.

**Termux terminal libraries**

- The Termux app is GPLv3, while its terminal code derives from Android Terminal Emulator (Apache-2.0).
- Confirm the per-directory `LICENSE.md` files before use.
- Sources: [termux/termux-app](https://github.com/termux/termux-app), [DEV Community write-up](https://dev.to/vorg/terminal-emulator-application-for-android-539h), [tildegit Termux commit on license exceptions](https://tildegit.org/Termux/termux-app/src/commit/70e1accafe4a17e52c7c5364c78287b04564f9a9).

**scrcpy virtual displays**

- `--new-display` arrived in 3.0 (late 2024), and resizable `--flex-display` in 4.0.
- Reports: issues on a Pixel 8 with Android 16, and on some Android 17 devices (fixed in 5.1).
- No minimum Android version was found in the docs.
- Sources: [scrcpy virtual_display.md](https://sources.debian.org/src/scrcpy/3.3.4-1/doc/virtual_display.md), [scrcpy 3.0 coverage](https://ubuntuhandbook.org/index.php/2024/12/scrcpy-3-0-virtual-display-linux-package), [scrcpy 4.0 coverage](https://ubuntuhandbook.org/index.php/2026/05/scrcpy-4-0-resizable-virtual-display/), [scrcpy v5.1 release notes](https://newreleases.io/project/github/Genymobile/scrcpy/release/v5.1), [scrcpy issue 6331](https://github.com/Genymobile/scrcpy/issues/6331).

**VNC multi-screen**

- ExtendedDesktopSize and SetDesktopSize allow up to 255 screens in one framebuffer, and the server may accept or refuse layout requests.
- TigerVNC 1.3.0 and later supports this.
- Xvnc's `AcceptSetDesktopSize` is on by default (secondhand report).
- Sources: [RFB protocol (vncdotool copy of rfbproto)](https://vncdotool.readthedocs.io/en/0.8.0/rfbproto.html), [xrdp wiki: Xvnc multi-monitor and resize](https://github.com/neutrinolabs/xrdp/wiki/Xvnc-backend-:-Multi-monitor-and-resize-support), [Guacamole issue 1196](https://issues.apache.org/jira/browse/GUACAMOLE-1196), [tigervnc-users thread](https://groups.google.com/g/tigervnc-users/c/RVZ9JjBvQdg).

**macOS per-display VNC ports**

- ~~Port 5900 serves the primary display, 5901 the second and 5902 the third.~~
- ~~Community reports say only one display may be controllable at a time; Apple has not confirmed this.~~
- **[v1.35]** Checked on macOS 14.7.6 (execution plan 2.4). That numbering is Apple Remote Desktop's guide for non-Apple VNC servers. A Mac's Screen Sharing answers only on 5900 and chooses displays within the connection, as Edovia's notes say. Section 9 has what it serves.
- Sources: [Apple Remote Desktop User Guide](https://support.apple.com/en-euro/guide/remote-desktop/apd5fcc5d03/mac), [Edovia Screens: display selection](https://help.edovia.com/en/screens-5/features/display-selection), [Apple Community thread](https://discussions.apple.com/thread/8199989?page=1).

**From the desktop ArcDesk work (verified on hardware, 2026-12-02)**

- The RayNeo protocol and its 500 Hz IMU.
- macOS GL buffer swaps paced by the main display, fixed by Core Animation presentation.
- These details are recorded in the arcdesk README and source.


## 24. Development Environment and Tooling

### 24.1 WebAssembly Android emulation in Chrome: not suitable

Running Android inside Chrome through WebAssembly is not a workable development environment for ArcDesk:

- **What exists:** browser Android emulation today means an x86 PC emulator compiled to WebAssembly (v86) booting old Android-x86 images.
  - v86's readme lists Android-x86 as tested up to 4.4-r2. A public demo boots 5.1.
  - Reports describe very slow boots.
- **Missing pieces:** there is no GPU acceleration (software rendering only) and no ARM app support.
- **No hardware access:** it can't reach the glasses. There is no USB passthrough for the head-tracking interface and no external DisplayPort display, so spikes S1, S2 and S8 are impossible there.
- **Too old:** those Android versions predate the APIs this plan relies on (D2 proposes Android 10 or later).

Verdict: not a development target. The options below cover the same needs.

### 24.2 What to use instead

| Need | Tool |
|---|---|
| Daily UI, rendering, VNC and SSH work | **Android Studio emulator** (hardware-accelerated). Extended controls can add up to two secondary displays to a running device, standing in for the glasses, so `Presentation` code runs unchanged ~~[VERIFY with spike S10]~~. **[v1.11]** Verified (S10): `adb emu multidisplay add 1 1920 1080 240 0` adds a 1920×1080 display with `FLAG_PRESENTATION` to a running emulator, headless too, without Android Studio. The host computer is reachable at `10.0.2.2`, so the Docker VNC/SSH test servers (VNC-31) work directly. |
| Head tracking in the emulator | **Replay:** a fake glasses driver plays recorded IMU frames (the `tests/test_core.py` fixtures plus longer recordings). **Live bridge:** desktop ArcDesk reads the real glasses and streams IMU samples to the app over `adb reverse tcp:7701`, through a new `arcdesk imu-bridge` command (spike S9). **[v1.14]** Replay is built (execution plan 5.4). The core's `ReplayDriver` plays a recording through the filter and pose controller on its own clock, as desktop `render-replay` does. The app takes it in real time, looping, or held at one step. Held, its frames match the desktop's within 2 levels, with identical head orientation (`check-replay.py`, rung C-3). |
| Real hardware | Phone + glasses, using **ADB over Wi-Fi** (Wireless debugging, Android 11+), because the glasses occupy the phone's only USB-C port. **[v1.14]** The first phone (Sonim XP8) runs Android 10, which has no Wireless debugging. Use `adb tcpip 5555` while it is on USB, then `adb connect <phone IP>:5555`. That lasts until the phone restarts. A hub that passes USB data alongside the glasses would allow adb over USB instead (Q-6). |
| Many phone models | Remote real-device streaming from Android Studio, for compatibility checks without glasses. [VERIFY availability and limits.] |
| Fast logic tests | JVM unit tests for the shared core (section 24.3). |

### 24.3 Shared core with Kotlin Multiplatform (where WebAssembly does help)

WebAssembly is useful for running **ArcDesk's own core** in a browser, rather than Android itself:

- **The shared module (decision D10):** platform-neutral code lives in a Kotlin Multiplatform module:
  - RayNeo and XREAL parsing,
  - fusion and pose,
  - the RFB protocol and decoders,
  - the terminal VT parser,
  - config and presets.
- **Targets:**
  - Android, for the app.
  - JVM, for fast tests; it could later power a desktop client.
  - Optionally `wasmJs`. Kotlin/Wasm is Stable as of Kotlin 2.5.0 (December 2026), per the release notes, although some stability tables still say Beta.
- **A browser test harness (desktop Chrome only):**
  - WebHID could read the glasses' vendor HID interface directly from a page when the glasses are plugged into a computer. [VERIFY that Chrome's HID blocklist allows this interface.]
  - WebGL2 draws the floating screens.
  - The Window Management API can place a full-screen window on the glasses' display.
  - This is handy for tuning fusion and rendering, and for demos with real glasses, without a phone.
- **Limits of the harness:**
  - WebHID is not available in Chrome for Android.
  - Browsers can't open raw TCP connections, so VNC and SSH in the harness need a WebSocket bridge (websockify). That is fine for testing decoders, not for the product.

### 24.4 Recommendation

- **Daily work:** the Android Studio emulator, with a secondary display and IMU replay or the live bridge.
- **Hardware spikes S1, S2, S6 and S8:** a real phone and glasses, over wireless ADB.
- **Fast tests:** a Kotlin Multiplatform core with JVM tests from the start.
- **Browser harness:** optional, once the core exists.

### 24.5 Sources (checked 2026-12-14)

- **v86:** [v86 repository](https://github.com/copy/v86), [v86 Android-x86 issue](https://github.com/copy/v86/issues/224).
- **Emulator secondary displays:** [Android emulator extended controls](https://developer.android.com/studio/run/emulator-extended-controls), [AOSP multi-display testing](https://source.android.com/docs/core/display/multi_display/testing-dev-environment).
- **WebHID:** [WebHID on caniuse](https://caniuse.com/webhid), [Chrome WebHID guide](https://developer.chrome.com/docs/capabilities/hid).
- **Kotlin/Wasm:** [Kotlin 2.5.0 release coverage](https://alternativeto.net/news/2026/12/kotlin-2-5-0-makes-kotlin-wasm-stable-and-adds-java-28-support/), [Kotlin/Wasm overview](https://kotlinlang.org/docs/wasm-overview.html), [Kotlin Multiplatform platform stability](https://kotlinlang.org/docs/multiplatform/supported-platforms.html).

## 25. Development Without a Phone

### 25.1 Short answer

- **Yes for most of the app.** Most of the code and design can move forward without a phone or a USB debugging cable.
- **No for the hardware questions.** Two questions decide whether the plan works as designed, and they can't be answered without a phone:
  - Can Android read the glasses' motion sensor while the glasses are its display? (S1)
  - Can it draw on the glasses at a smooth 120 Hz? (S2)
- **S1 is no longer a go/no-go.** If the answer is no, the fallback ladder in section 26 makes the phone read the sensor another way.

### 25.2 "No adb" clarified

"No adb" doesn't have to mean no Android tooling:

- **Emulator:** Android Studio talks to its own emulator through adb behind the scenes, with nothing to set up.
- **Wireless adb:** only needed once a real phone is involved. The phone's single USB-C port is taken by the glasses, so debugging goes over Wi-Fi (Android 11+).
- **No Android tooling at all:** the Kotlin Multiplatform core with JVM tests (section 24.3) and the desktop-Chrome harness still work.

### 25.3 Work that needs no phone

| Area | What gets built | How it's tested | Useful even if S1 fails? |
|---|---|---|---|
| Glasses protocols | RayNeo/XREAL parsing in the shared core | the real captured frames from `tests/test_core.py`; more recordings via `arcdesk record` (S15) | yes (also feeds the fallbacks L4/L5) |
| Head tracking | fusion and pose ports | golden tests: the same recordings through the Python and Kotlin filters must agree | yes |
| VNC client | handshakes, auth, encodings, multi-screen, input | the Docker server matrix (VNC-31), fuzzing (VNC-30) | yes (and reusable by desktop ArcDesk, D9) |
| SSH + terminal | transport, keys, VT parser, GPU text | a Docker `sshd`; recorded terminal streams | yes |
| Android app shell | phone UI, `Presentation` renderer, sources | emulator with a secondary display (S10) | yes |
| Live head tracking in the emulator | `arcdesk imu-bridge` on the Mac with the real glasses | turn your head, watch the emulator's screens respond | yes |
| Mac-side host work | S4 per-display ports, `arcdesk host` prototype | macOS Screen Sharing + ArcDesk virtual displays | yes |
| Legibility | text size and resolution rules (8.5) | the same glasses on the Mac with desktop ArcDesk | yes |
| Fallback prototypes | L5 add-on IMU, L6 webcam head pose | against desktop ArcDesk on the Mac (S12, S13) | these exist *because* S1 might fail |
| First-phone readiness | Glasses USB Probe tool (S11) | unit-tested against fake USB descriptors | yes |

### 25.4 What needs a phone with video out, plus the glasses

- **S1:** the motion sensor through Android's USB host API while the glasses are its display.
- **S2:** frame pacing and 120 Hz on the external display. Emulator speed says nothing about this.
- **Plug-in behaviour:** the USB permission prompt and auto-launch via the device filter. The emulator can't pass the glasses through.
- **S6, S8:** battery, heat and the charging adapter.
- **Real networks:** Wi-Fi latency on the phone.
- **S5:** Shizuku behaviour on a given phone and Android version. The emulator can test the basic mechanism (S10) but not vendor ROMs.

### 25.5 Phone-free milestones

| Milestone | Deliverable | Done when |
|---|---|---|
| M1 Core | shared Kotlin module: protocols, fusion, pose, config | golden tests pass against the Python implementation on recorded data |
| M2 VNC core | RFB client with VNC-01/02/10/11/20–24 | connects to every server in the Docker matrix; multi-screen layouts split correctly; fuzzers run clean |
| M3 SSH core | SSH transport, keys, VT parser | interactive session against Docker `sshd`; `vim` and `tmux` render correctly from recordings |
| M4 App shell | Android app in the emulator: phone UI, renderer on a secondary display, VNC/SSH/web/video screens | a VNC desktop and a terminal float on the emulator's secondary display |
| M5 Live tracking | `arcdesk imu-bridge` → emulator | head turns on the real glasses move the emulator's screens with stable latency |
| M6 Mac-side de-risking | S4, `arcdesk host` prototype, S12, S13 | per-display ports answered **[v1.35]** (none, S4); add-on IMU and webcam head pose drive desktop ArcDesk |
| M7 First-phone readiness | Glasses USB Probe (S11) | one session with a phone answers S1 and picks a ladder level automatically |

Suggested order: M1 → M2 → M3, then M4 and M5, with M6 and M7 alongside. Get a phone before investing heavily in Android-specific rendering and frame pacing (S2).

### 25.6 Choosing a phone for the first hardware session

- USB-C DisplayPort Alt Mode, confirmed with the glasses. [VERIFY current model list]
- Android 10 or later (D2); Android 13 or later preferred for current USB, foreground-service and MediaProjection behaviour.
- A recent GPU, so 120 Hz rendering is realistic.
- Optional: an unlockable bootloader, to test the root path (L2b).
- **[v1.11]** The Sonim XP8 has DisplayPort Alt Mode and Android 10. It has neither Android 13 nor a recent GPU: the panel is 60 Hz, and whether the glasses get 120 Hz is a spike S2 question. Its bootloader is locked (Verizon build), so the root path L2b is out on this phone.
- **[v1.39]** With the glasses: USB 2.0 data works alongside the video, so L0 works. The glasses get 60 Hz, not 120. Their audio is HDMI audio over the DisplayPort link. The phone powers them and doesn't charge meanwhile.

### 25.7 Emulator notes

- No sign (as of 2026-12-14) that the Android Emulator is dropping Intel Mac hosts. The release notes mention only a Windows hypervisor-driver change (AEHD sunset on 2026-12-31). [VERIFY the requirements page before relying on it.]
- Emulator rendering goes through the Mac's GPU, so its frame rate is not representative of a phone.

## 26. Motion Sensor Access: Fallback Ladder

Principle P9: if Android can't read the motion sensor, ArcDesk makes it read the motion sensor. Each level below is a different way to get head-rotation data into the phone. The app tries the software levels automatically. The hardware levels are accessories the user chooses.

### 26.1 Why direct access might fail

| Failure | Description | Detected by (S11 probe) |
|---|---|---|
| F1 | The phone's port doesn't carry USB 2.0 data while in DisplayPort Alt Mode, so the glasses' USB device never appears | no device in `UsbManager.getDeviceList()` |
| F2 | The kernel HID driver holds the interface and the forced claim doesn't release it cleanly (reads stay "busy" on some stacks) | claim succeeds, reads fail or time out |
| F3 | Another app or vendor service (for example a glasses companion app) holds the device | claim fails |
| F4 | The glasses expose the sensor only after a specific command, or on a different interface or endpoint | device present, no IMU frames after `IMU on` |
| F5 | Interrupt endpoint behaviour differs on the phone (packet sizes, polling) | short or partial frames |
| F6 | Permission flow problems: the prompt doesn't appear, or permission is lost on replug | no permission / repeated prompts |

**[v1.23]** The probe is built (execution plan 6.1). It is the app's own driver run once, down the ladder, with a report of what it found:
- It is on the Status tab: "Probe the glasses", then "Share report", which sends the text with the JSON after it through Android's share sheet. Both are also kept in the app's files.
- The service lets go of the glasses while the probe runs, and reads them again after.
- The report gives:
  - the phone and the glasses;
  - the result: streaming, no glasses, permission refused, no answer, or failed;
  - the rung and method that worked, and the rate measured over 3 s;
  - each failure F1 to F6 met, with its note;
  - every try (interface, method, outcome, motion frames, bytes, read errors, timeouts, pieces);
  - whether Shizuku or root is there (L2);
  - what to try next, from section 26.3;
  - every USB device's interfaces and endpoints.

Background: Android's `claimInterface(intf, force = true)` disconnects the kernel driver from an interface when needed. There are reports of trouble when claiming without `force` on devices the kernel already owns. In libusb practice, detached HID interfaces sometimes still read "busy". No source found confirms how Android handles a HID-class sensor like this one. [VERIFY in S1]

### 26.2 The ladder

| Level | Approach | Needs | Quality | Works with | Effort |
|---|---|---|---|---|---|
| **L0** | Direct: `UsbManager` permission, `claimInterface(force = true)`, interrupt IN reads, commands out | nothing extra | full: 500 Hz, about 2 ms | phones where USB 2.0 data works alongside video | in the plan (phase 1) |
| **L1** | Alternate transfer methods: HID `GET_REPORT` control transfers if the interrupt endpoint misbehaves; other interfaces; claim → `IMU on` → re-request ordering; re-plug/re-enumerate handling | nothing extra | full or slightly lower rate | F2, F4, F5 | small |
| **L2a** | Shizuku (shell privileges): inspect USB state (`dumpsys usb`), grant USB permission without the dialog, unbind a holding service [VERIFY which of these shell can do] | Shizuku setup | full | F3, F6 | small–medium |
| **L2b** | Root: read `/dev/hidraw*` directly, or unbind `usbhid` through sysfs | rooted phone | full | F2, F3 | small |
| **L3** | Topology: an adapter or dock that passes DisplayPort Alt Mode *and* USB 2.0 data to the glasses (vendor charging adapters, docks with alt-mode passthrough) [VERIFY products] | an adapter | full | F1 on some phones | buy and test |
| **L4** | **ArcDesk head-tracking dongle**: a USB-C passthrough board between phone and glasses. DisplayPort lanes, CC, SBU and power pass straight through; the USB 2.0 pair goes to a small microcontroller acting as USB host (ESP32-S3 USB OTG, or RP2040 with PIO-USB). It speaks the RayNeo/XREAL protocol and forwards samples to the phone over Bluetooth LE, or as a simple USB serial device on the phone side | custom hardware | high: 500 Hz at the glasses, Bluetooth adds a few ms | **any host with DisplayPort over USB-C**: every phone, and also iPhones with USB-C, handheld consoles and laptops without drivers | high (R13) |
| **L5** | **Add-on IMU**: a clip-on Bluetooth board with its own motion sensor, for example a Seeed XIAO nRF52840 Sense (nRF52840, Bluetooth 5, 6-axis LSM6DS3TR-C IMU, battery charger, 21 × 17.5 mm). Streams timestamped samples at about 200 Hz in batches; the two-pose `calibrate` wizard aligns its axes with the glasses | a small board and a mount | good: Bluetooth latency hidden by prediction; jitter handled with device timestamps | any glasses, any phone, any computer | medium (R14) |
| **L6** | **Camera head tracking**: the phone's front camera (or a laptop webcam) with MediaPipe Face Landmarker (`tasks-vision`, `LIVE_STREAM` mode, facial transformation matrix) gives head rotation *and position* at camera rate | the phone propped facing you | too slow to be the only tracker for anchored screens; good for follow mode, as an absolute yaw reference against drift, and for lean-in depth | any glasses | medium (R15) |
| **L7** | Software fallbacks: locked mode; "pan with the phone" (drag on the trackpad or tilt the phone to look around the workspace); focus by swipe instead of gaze | nothing | no head tracking | everything | small |

### 26.3 How the app chooses

1. On connect, the S11 probe logic runs: is the device present, can it be claimed, do IMU frames arrive, at what rate?
2. L0 → L1 → L2 are tried automatically, in order, and the result is remembered per phone and glasses.
3. If all software levels fail, the app explains which failure (F1–F6) occurred and offers the accessory options (L3, L5, L6, later L4), with setup guides.
4. L7 is always available, so the app stays usable while an accessory is on its way.
5. Several sources can run at once. For example, L5 provides rotation and L6 corrects yaw drift and adds lean-in depth (section 27.2).
6. **[v1.22]** Built for L0 and L1 (execution plan 5.12):
   - L0, then the L1 alternatives in order: release and claim again, then send the start commands twice; the other HID interfaces with an interrupt IN endpoint; `GET_REPORT` polling, which skips repeated reports. Short reads are put back together into 64-byte reports, and a lost piece is skipped.
   - Each failure met is kept with a note (F1 to F6) and shown in the status (`usbFailure=`). A refused permission is not asked again until the glasses are plugged in again or the app asks. A permission lost on replug is noted under F6.
   - Not built: remembering the working rung per phone and glasses, the explanation and accessory offer on the phone's screen, and L2.
7. **[v1.38]** Built for L7 (execution plan 12.5), always available:
   - Look mode on the trackpad: one finger turns the view, 0.25° a dp, on top of whatever steers. Recenter undoes it.
   - Without head tracking, a three-finger swipe moves focus and turns the view straight to that screen, a snap turn.
   - Tracker `phone` (a checkbox in the panel's tracking settings): the phone's gyroscope and accelerometer at 200 Hz, through the same filter and pose as the glasses' sensor. The axes follow the screen's rotation.
8. **[v1.39]** The first phone (spike S1, execution plan 7.1; the report is `Plans/hardware/xp8-rayneo-2026-12-28.md`):
   - On the Sonim XP8 (Android 10) the RayNeo glasses stream at **L0**: interrupt reads on interface 0, no failure F1 to F6, no prompt beyond the first permission. The software levels below L0 and the accessories aren't needed there.
   - One synchronous read at a time lost reports between reads (1.7 to 3.8%). L0 now keeps 16 `UsbRequest`s queued on the interrupt endpoint: 500 samples a second, at most 0.1% lost. The driver counts lost samples from the glasses' timestamps.
   - Gate G2 of the L4 study passes: the glasses' only USB interface is the sensor's HID, and their audio goes over DisplayPort.

### 26.4 Why L5 comes before L4 (D13)

- **L5** is cheap, works with every phone and every pair of glasses, and can be prototyped today against desktop ArcDesk on the Mac (S12).
- **L4** is the most seamless: nothing to wear, full sensor quality. It also turns ArcDesk's tracking into a product for any USB-C display host, but needs real hardware engineering:
  - impedance-controlled high-speed lanes,
  - untouched USB-PD alt-mode negotiation,
  - an enclosure.
- **[v1.25]** The design study (S14, execution plan 6.5) is [`Plans/arcdesk-l4-dongle-study-v1.0.md`](arcdesk-l4-dongle-study-v1.0.md). In short:
  - A straight passthrough board (plug to receptacle, pin to pin) needs no mux, redriver or PD controller: the phone and the glasses still negotiate Alt Mode end to end.
  - The glasses-side USB 2.0 pair goes to an ESP32-S3, a hardware full-speed host with built-in Bluetooth LE. The samples go to the phone as `.adim` frames over GATT, the same client as L5. Bluetooth is the only link that works under F1.
  - The RP2350 with PIO-USB is the alternative if a USB serial link to the phone is wanted.
  - Six go/no-go gates, cheapest first:
    - G1: the glasses' sensor streams at 500 Hz on a full-speed host (a development board and a breakout, no video).
    - G2: the phone loses nothing when the glasses' USB is taken, such as audio if it goes over USB.
    - G3: video through the board for 30 minutes.
    - G4: 15 ms median latency added, or less.
    - G5: 0.3 W, or less.
    - G6: $15 or less at 100 units.
  - The parts cost about $10 to $20 a prototype. D13 stands: L4 only if L0 to L3 fail and L5 isn't good enough.

### 26.5 Bonus uses, even if L0 works

- **L6 corrects yaw drift.** The glasses have no usable compass, so yaw drifts slowly. A camera that sees your face gives an absolute reference to correct it, and gives head position for the lean-in depth idea in the desktop roadmap.
- **L5 brings head tracking to other glasses.** Glasses with no sensor, or one ArcDesk can't read, gain head tracking.
- **L4 helps beyond Android.** It gives head tracking to devices that will never run ArcDesk's USB driver.

## 27. Head-Tracking Sources and Shared Sample Format

### 27.1 Tracker interface (sketch, shared core)

```kotlin
interface HeadTracker {
    val name: String                         // "rayneo-usb", "xiao-ble", "camera", "replay", "bridge"
    val capabilities: TrackerCaps            // rateHz, providesRawImu, providesOrientation, providesPosition, absoluteYaw
    val status: StateFlow<TrackerStatus>     // Searching, Streaming(rateHz), Lost(reason)
    val samples: Flow<TrackerSample>         // device-timestamped
    fun start(); fun stop()
    fun command(c: TrackerCommand) {}        // e.g. IMU on/off, 3D/2D, refresh rate for the glasses' own driver
}

sealed interface TrackerSample {
    val tDeviceNs: Long; val tHostNs: Long
    data class Imu(override val tDeviceNs: Long, override val tHostNs: Long,
                   val gyro: Vec3 /* rad/s, body */, val accel: Vec3 /* m/s² */) : TrackerSample
    data class Orientation(override val tDeviceNs: Long, override val tHostNs: Long,
                           val q: Quat, val confidence: Float) : TrackerSample   // camera, on-chip fusion sensors
    data class Position(override val tDeviceNs: Long, override val tHostNs: Long,
                        val p: Vec3, val confidence: Float) : TrackerSample      // camera lean-in
}
```

### 27.2 Fusion with several sources

- **One primary rotation source:** raw IMU (L0–L5) runs through the existing filter.
- **Secondary absolute references:** camera yaw (L6) or a magnetometer is blended in with a small gain, gated on confidence. This corrects slow yaw drift without adding the camera's latency to head motion.
- **Position:** position samples (L6) feed only the optional lean-in depth effect; rotation never waits for them.
- **Time alignment:** each source's device clock is mapped to the phone's clock with a running offset estimate, so prediction uses the true sample age.

### 27.3 Shared sample format

One format for desktop recordings (`arcdesk record`), the live bridge (`arcdesk imu-bridge`), the L5 add-on firmware and the L4 dongle:

```
header (once):  magic "ADIM", u16 version=1, u16 flags,
                utf-8 JSON metadata: device name, source kind, nominal rate,
                axis convention ("x right, y up, z towards the face"), units
frame (each):   u8 kind (1 = imu, 2 = orientation, 3 = position), u8 len,
                u64 t_device_ns,
                imu:          f32 gyro[3] rad/s, f32 accel[3] m/s²
                orientation:  f32 q[4] (w, x, y, z), f32 confidence
                position:     f32 p[3] metres, f32 confidence
little-endian; batching = several frames per packet or Bluetooth notification
```

A JSON-lines variant with the same fields serves debugging and tests.

### 27.4 Transports

| Transport | Used by |
|---|---|
| File (`.adim`) | recordings, replay (`--tracker replay:<file>` on desktop, a replay tracker in the app) **[v1.14]** In the app: the `replay` start extra, a file in the app's `files/` |
| TCP, port 7701 | `arcdesk imu-bridge` → emulator (via `adb reverse tcp:7701 tcp:7701`) or → phone over Wi-Fi **[v1.15]** The app's client is built (`BridgeTracker`, execution plan 5.5). In the emulator, connect to `10.0.2.2:7701`, the Mac's localhost: round trip 1 ms typical, 4 ms p95. `adb reverse` measured 44 ms typical, 54 ms p95. |
| Bluetooth LE GATT notifications | L5 add-on, L4 dongle |
| USB serial (CDC) | L4 dongle, phone-side option |

### 27.5 Desktop ArcDesk additions (arcdesk repo, small and phone-free)

- `arcdesk record [--seconds N] FILE`: record the glasses' IMU to `.adim`.
- `arcdesk imu-bridge [--port 7701]`: stream live samples to the Android app.
- `--tracker replay:<file>` and `--tracker ble:<name>`: replay recordings, and test the L5 add-on with the desktop renderer.

### 27.6 Sources (checked 2026-12-14)

- **Android USB host:** [Android USB host overview](https://developer.android.com/develop/connectivity/usb/host); [`claimInterface(intf, force)` reference (Xamarin mirror)](https://man.hubwiz.com/docset/Mono.docset/Contents/Resources/Documents/api.xamarin.com/monodocc88f-8.html).
- **Claiming already-owned interfaces:** [report of trouble claiming without force (Stack Overflow mirror)](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/questions/27786196/android-usb-host-api-taking-away-ttyacm-file); [libhid "busy after force open" report](https://lists.alioth.debian.org/pipermail/libhid-discuss/2009-September/000697.html).
- **XIAO nRF52840 Sense:** [Seeed wiki](https://wiki.seeedstudio.com/XIAO_BLE/), [IMU usage](https://wiki.seeedstudio.com/XIAO-BLE-Sense-IMU-Usage/), [Zephyr board docs](https://docs.zephyrproject.org/latest/boards/seeed/xiao_ble/doc/index.html).
- **MediaPipe:** [Face Landmarker Android guide](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker/android).
- **Android Emulator:** [release notes](https://developer.android.com/studio/releases/emulator).

---

## Version History

| Date | Version | Summary |
|---|---|---|
| 2026-12-29 | 1.43 | Section 13: video screens' frame queue (each frame latched on arrival on a shared context, shown in order from a fenced ring), kept above 52 fps. |
| 2026-12-29 | 1.42 | Section 15: the trackpad's gestures (two-finger scroll both ways with coasting, pinch, three-finger actions, one-handed gestures) and settings; the phone's keyboard shown and hidden by the app. |
| 2026-12-28 | 1.41 | Section 19: pixel-buffer storage chosen by measuring on the device; the XP8's uploads cost a sixth of what they did. |
| 2026-12-28 | 1.40 | Section 16: the room map's drag keeps the width (nearer looks bigger); choosing a mirror screen asks for consent at once. |
| 2026-12-28 | 1.39 | The first XP8 session with the glasses. Section 26.3: L0 works (spike S1), with queued interrupt reads for 500/s. Section 6: 60 and 59 Hz only, no 120 Hz. Section 19: the XP8's frame rates and upload costs. Section 25.6: the XP8 with the glasses. Section 20: S1 and the phone mirror checked off. |
| 2026-12-28 | 1.38 | Section 26.3: L7 built (the trackpad's Look mode, a swipe turns to its screen, the phone's sensor as tracker `phone`). Section 20: L7 checked off. |
| 2026-12-28 | 1.37 | Section 10: macOS serving built (`rfb_server.py` and `serve_mac.py`: ScreenCaptureKit frames, changed tiles as ZRLE/Zlib/Raw, Quartz input; 127.0.0.1 only). Section 20: phase 6's host items checked off. |
| 2026-12-28 | 1.36 | VNC-03 built: Apple Remote Desktop login, checked against this Mac. Section 9: the account login gets black frames too, so Screen Sharing's capture fails here. |
| 2026-12-27 | 1.35 | Spike S4 answered (sections 8.4, 9, 10, 20 and 23): macOS Screen Sharing has no per-display ports. It serves one whole-desktop framebuffer on 5900 with no screen list, and a VNC-password session got only black pixels. macOS hosting gets its own RFB server. `arcdesk host` runs on macOS. |
| 2026-12-27 | 1.34 | Mode D built (section 8.4): one tap on an SSH host lays out `arcdesk host`'s screens over its tunnel. Section 12: VNC through `via_ssh` built in the app; unchanged SSH connections survive config changes. |
| 2026-12-27 | 1.33 | Section 10: X11 serving built (one `x11vnc -clip` per display on 127.0.0.1, ports in the layout; the SSH tunnel is the access control). |
| 2026-12-27 | 1.32 | Section 10: `GET /api/host` built, under the control server's security model (local only, Host check, no CORS, read-only while hosting). |
| 2026-12-27 | 1.31 | Section 10: `arcdesk host` built (displays only, no capture; the layout JSON for 11.2; put back on exit or signal); checked on X11 in Docker, macOS not yet run. |
| 2026-12-27 | 1.30 | Section 16: workspaces built (the panel's buttons, one tap to open, Save and Remove, the open one shown); any source change now rebuilds the screens (a mirror made by a same-index edit never captured); restore times on the emulator. |
| 2026-12-27 | 1.29 | Section 13: the phone mirror built (consent from the panel, a projection's one virtual display into the screen's texture, the foreground type claimed and dropped, stopping from the status bar); the display chooser skips the app's own displays (the mirror's is a bigger presentation display, and the picture had moved onto it); the single-app sharing [VERIFY] answered (API 34). |
| 2026-12-27 | 1.28 | Section 13: video screens built with the platform `MediaPlayer` (not Media3: no new library, same decoder path); rebuilds reattach with a seek; video-player keys; the picker takes PDFs and videos; emulator frame rates and why 1080p60 waits for a phone. Section 18: Media3 not used yet. |
| 2026-12-27 | 1.27 | Section 13: PDF screen built (execution plan 9.5): `PdfRenderer` onto the screen's `SurfaceTexture`, fit to width (11 pt at 0.33° on the default screen), scroll, pages, zoom, picker with a kept grant; web status keys prefixed. Section 15: the first navigation key after a touch is no longer lost (a focus holder); the trackpad takes focus in touch mode. |
| 2026-12-27 | 1.26 | Section 13: web screens built (execution plan 9.2): a private virtual display with a WebView in a `Presentation`, kept across rebuilds; tap, hover, wheel, keys and inserted text; cleartext HTTP allowed. |
| 2026-12-27 | 1.25 | Section 26.4: the L4 dongle study (S14) written and linked, `Plans/arcdesk-l4-dongle-study-v1.0.md` (execution plan 6.5): straight passthrough, ESP32-S3 over Bluetooth LE, gates G1 to G6. |
| 2026-12-27 | 1.24 | Section 5: the v1.15 finding fixed (execution plan 1.12). A rest window counts only if its halves agree within 0.3°/s, so the slowing ends of a turn aren't taken for bias; desktop and port alike, golden files unchanged. A constant slow turn is still indistinguishable. |
| 2026-12-27 | 1.23 | Section 26 and S11: the Glasses USB Probe built (execution plan 6.1). It runs L0 and L1 with the app's driver, reports F1 to F6 with each try and what to do next, and is shared with one tap. L2 is only detected. |
| 2026-12-27 | 1.22 | Sections 5 and 26: the glasses' USB driver built (execution plan 5.12), L0 and L1, with F1 to F6 diagnosed; tested against fakes. Correction: the port's RayNeo command values were wrong (its "2D" was the 3D command); now as the desktop driver. |
| 2026-12-27 | 1.21 | Section 8.9: discovery (`_rfb._tcp` and `_ssh._tcp`) and Wake-on-LAN built (execution plan 5.11). In the emulator, mDNS reaches the Mac one way only: its answers come back, but what the emulator announces doesn't get out. |
| 2026-12-27 | 1.20 | Sections 16 and 17: the phone UI built (execution plan 5.9), with live editing of every screen field; workspaces, exports and a designed status view not built. SSH-07 noted. |
| 2026-12-27 | 1.19 | Section 12 and SSH-06: Keystore-backed secrets built (execution plan 5.10); biometric unlock waits for the phone UI. R12 noted. |
| 2026-12-27 | 1.18 | Section 15: gaze focus, trackpad, keyboard and mouse routing built (execution plan 5.8), with what each does; hotkeys and the gaze pointer not built. |
| 2026-12-27 | 1.17 | Section 11: terminal screens built in the app (execution plan 5.7). SSH-03 GL renderer; SSH-04 see-through via premultiplied alpha; SSH-05 several sessions; SSH-07 host keys until the phone UI asks; SSH-10 per-host startup command with `{n}`. |
| 2026-12-27 | 1.16 | Section 8.4: mode A as one texture per monitor; mode C built. Section 8.7: TigerVNC's cursor rules. |
| 2026-12-27 | 1.15 | Section 27.4: bridge client built; use `10.0.2.2` in the emulator (`adb reverse` adds about 44 ms). Section 5: the filter can take a slow steady turn for gyro bias (execution plan 1.12). |
| 2026-12-27 | 1.14 | Sections 24.2, 27.4, 20: replay steering built and matched against desktop `render-replay` (execution plan 5.4, rung C-3); S9's replay half done. Correction: the XP8 (Android 10) has no Wireless debugging, so adb over Wi-Fi uses `adb tcpip`. |
| 2026-12-27 | 1.13 | Sections 4, 6, 8.6, 19: source framework built (execution plan 5.3): packed PBO-ring uploads, grid merging, per-frame upload budget, external textures; VNC backpressure note; first frame-rate measurement under upload load. |
| 2026-12-26 | 1.12 | Section 6: renderer ported and checked frame for frame against the desktop (execution plan 5.2); desktop HUD vertex-count bug noted; display-resize behaviour of `Presentation` on the emulator. |
| 2026-12-26 | 1.11 | S10 done: a `Presentation` from a foreground service draws on an emulator secondary display, no overlay permission (sections 6, 24.2). First phone recorded: Sonim XP8 with DisplayPort Alt Mode (sections 3, 25.6). Screen-off finding on the emulator (section 16). |
| 2026-12-25 | 1.10 | VNC-31 done (x11vnc `-clip` and wayvnc on headless Sway added to the Docker matrix); VNC-01/02 checklist item done; R§9 x11vnc `-clip` and wayvnc multi-output verified. |
| 2026-12-24 | 1.9 | VNC-30 done (Jazzer, 10⁷ inputs per target, one crash found and fixed); R12 notes. |
| 2026-12-15 | 1.8 | SSH-03: text layout built (execution plan 4.7): texture at 1.5× 48 px/deg, 0.45° lines by default, box drawing as rectangles, shelf atlas. SSH-04: see-through, dark-grey and opaque themes. |
| 2026-12-15 | 1.7 | SSH-02: the terminal emulator is built (execution plan 4.6), with character widths from glibc and recordings of real programs in tmux as its conformance test; it follows xterm where tmux differs. |
| 2026-12-15 | 1.6 | Correction to v1.5: sshj with BouncyCastle does offer a post-quantum hybrid key exchange (`mlkem768x25519-sha256`, negotiated with OpenSSH 10.0); the spike's OpenSSH 9.2 lacked it (section 12, D4). Section 12 library notes on the SSH service built in execution plan 4.3 to 4.5 and 4.8: the provider replacement, host-key rules, retry rules, the key format. Section 18: `bcutil`, and Apache MINA SSHD as a test-only dependency. |
| 2026-12-15 | 1.5 | D4 decided after the spike (execution plan 4.1): sshj with BouncyCastle (R§22, SSH-01). Library notes added to section 12: tunnels as channel streams, keepalive set before connecting, the BouncyCastle provider on Android, no post-quantum key exchange in sshj yet. BouncyCastle (MIT), asn-one (Apache-2.0) and the SLF4J API (MIT) added to section 18. |
| 2026-12-15 | 1.4 | Licence review (execution plan task 0.2) recorded in section 18 with primary-source links. sshj, MINA SSHD, the JSch fork, Shizuku API (MIT, not Apache-2.0), usb-serial-for-android, MediaPipe, bleak and Jazzer are confirmed compatible. Termux's terminal libraries could not be confirmed as Apache-2.0, so D5 resolves to our own VT parser (SSH-02), optionally borrowing from jackpal's Apache-2.0 emulator. Status line updated: the shared core and the desktop additions are being built. |
| 2026-12-15 | 1.3 | Recorded decisions D1–D13 after a guided review with the user. All accepted as proposed except D6, which was amended (F-Droid once the repo is public). D4 is settled by execution plan task 4.1 and D5 by task 0.2. |
| 2026-12-14 | 1.2 | Added section 25 (Development Without a Phone: scope, milestones M1–M7, phone choice, emulator notes), section 26 (Motion Sensor Access: Fallback Ladder L0–L7, failure modes F1–F6, selection logic) and section 27 (pluggable HeadTracker interface, multi-source fusion, shared `.adim` sample format, transports, desktop additions). Added principle P9, spikes S11–S15, phase 8, risks R13–R15, decisions D11–D13; annotated R1 and section 5 with the ladder. |
| 2026-12-14 | 1.1 | Added section 24 (Development Environment and Tooling): WebAssembly Android emulation in Chrome assessed as unsuitable; Android Studio emulator with secondary displays, IMU replay and live `arcdesk imu-bridge`, wireless ADB, Kotlin Multiplatform shared core with an optional desktop-Chrome WebHID/WebGL harness. Added spikes S9–S10 and decision D10. |
| 2026-12-14 | 1.0 | Created. Captures the Android feasibility discussion (Kotlin app, glasses driver and tracking, Presentation rendering, mirroring, Shizuku virtual displays, built-in SSH terminal). Adds VNC as a first-class source: own MIT RFB client, multi-monitor modes A–D, resolution negotiation, security, host matrix, and desktop ArcDesk as a VNC host. Adds phased plan, risks, decisions, licensing and verification notes. |

---

Edit Protocol at the top of the document. Rules: never overwrite, always append, increment version in header and filename, log changes in a dedicated section, mark deprecated content inline rather than deleting, don't renumber existing sections.

# ArcDesk for Android: Execution Plan

Index Version: 1.53
Created: 2026-12-15
Companion index: ~~`Plans/arcdesk-android-implementation-v1.4.md`~~ ~~**[v1.12]** `Plans/arcdesk-android-implementation-v1.5.md` (D4 decided)~~ ~~**[v1.13]** `Plans/arcdesk-android-implementation-v1.6.md` (SSH notes; post-quantum correction)~~ ~~**[v1.14]** `Plans/arcdesk-android-implementation-v1.7.md` (SSH-02 built)~~ ~~**[v1.15]** `Plans/arcdesk-android-implementation-v1.8.md` (SSH-03, SSH-04 layout and themes)~~ ~~**[v1.16]** `Plans/arcdesk-android-implementation-v1.9.md` (VNC-30 done)~~ ~~**[v1.17]** `Plans/arcdesk-android-implementation-v1.10.md` (VNC-31 done)~~ ~~**[v1.19]** `Plans/arcdesk-android-implementation-v1.11.md` (S10 done, the first phone, screen-off finding)~~ ~~**[v1.20]** `Plans/arcdesk-android-implementation-v1.12.md` (renderer ported and checked against the desktop)~~ ~~**[v1.21]** `Plans/arcdesk-android-implementation-v1.13.md` (source framework built; upload budget)~~ ~~**[v1.22]** `Plans/arcdesk-android-implementation-v1.14.md` (replay steering; adb over Wi-Fi on Android 10)~~ ~~**[v1.23]** `Plans/arcdesk-android-implementation-v1.15.md` (bridge client; emulator route; filter bias finding)~~ ~~**[v1.24]** `Plans/arcdesk-android-implementation-v1.16.md` (VNC monitors as separate textures; TigerVNC's cursor rules)~~ ~~**[v1.25]** `Plans/arcdesk-android-implementation-v1.17.md` (terminal screens built: SSH-03, 04, 05, 07, 10)~~ ~~**[v1.26]** `Plans/arcdesk-android-implementation-v1.18.md` (input and gaze focus built, section 15)~~ ~~**[v1.27]** `Plans/arcdesk-android-implementation-v1.19.md` (Keystore-backed secrets built, section 12)~~ ~~**[v1.28]** `Plans/arcdesk-android-implementation-v1.20.md` (phone UI built, sections 16 and 17)~~ ~~**[v1.29]** `Plans/arcdesk-android-implementation-v1.21.md` (discovery and Wake-on-LAN built, section 8.9)~~ ~~**[v1.30]** `Plans/arcdesk-android-implementation-v1.22.md` (the glasses' USB driver built, sections 5 and 26)~~ ~~**[v1.31]** `Plans/arcdesk-android-implementation-v1.23.md` (the Glasses USB Probe built, section 26 and S11)~~ ~~**[v1.32]** `Plans/arcdesk-android-implementation-v1.24.md` (slowing turns no longer taken for gyro bias, section 5)~~ ~~**[v1.33]** `Plans/arcdesk-android-implementation-v1.25.md` (the L4 dongle study linked, section 26.4)~~ ~~**[v1.34]** `Plans/arcdesk-android-implementation-v1.26.md` (web screens built, section 13)~~ ~~**[v1.35]** `Plans/arcdesk-android-implementation-v1.27.md` (PDF screen built; the first key after a touch, sections 13 and 15)~~ ~~**[v1.36]** `Plans/arcdesk-android-implementation-v1.28.md` (video screens built, section 13)~~ ~~**[v1.37]** `Plans/arcdesk-android-implementation-v1.29.md` (the phone mirror built, section 13)~~ ~~**[v1.38]** `Plans/arcdesk-android-implementation-v1.30.md` (workspaces built, section 16)~~ ~~**[v1.39]** `Plans/arcdesk-android-implementation-v1.31.md` (`arcdesk host` built, section 10)~~ ~~**[v1.40]** `Plans/arcdesk-android-implementation-v1.32.md` (`GET /api/host` built, section 10)~~ ~~**[v1.41]** `Plans/arcdesk-android-implementation-v1.33.md` (X11 serving built, section 10)~~ ~~**[v1.42]** `Plans/arcdesk-android-implementation-v1.34.md` (Mode D built, sections 8.4 and 12)~~ ~~**[v1.43]** `Plans/arcdesk-android-implementation-v1.35.md` (macOS Screen Sharing has no per-display ports, sections 8.4, 9, 10, 20 and 23)~~ ~~**[v1.44]** `Plans/arcdesk-android-implementation-v1.36.md` (Apple Remote Desktop login built, VNC-03; sections 9 and 20)~~ ~~**[v1.45]** `Plans/arcdesk-android-implementation-v1.37.md` (macOS serving built, sections 8.4, 10 and 20)~~ ~~**[v1.47]** `Plans/arcdesk-android-implementation-v1.38.md` (L7 built, sections 20 and 26)~~ ~~**[v1.48]** `Plans/arcdesk-android-implementation-v1.39.md` (the first session on the XP8 with the glasses: sections 6, 19, 25 and 26)~~ ~~**[v1.49]** `Plans/arcdesk-android-implementation-v1.40.md` (the room map's drag keeps the width, section 16)~~ **[v1.50]** ~~`Plans/arcdesk-android-implementation-v1.41.md`~~ ~~**[v1.52]** `Plans/arcdesk-android-implementation-v1.42.md`~~ **[v1.53]** `Plans/arcdesk-android-implementation-v1.43.md` (pixel-buffer storage chosen by measuring, section 19) **[v1.2]** (was v1.3; v1.2 before that), cited as **R§n** (for example R§8.4 is section 8.4 of the index).
Status: ~~Not started. No tasks done.~~ **[v1.2]** In progress: phase 0 groundwork, the shared Kotlin core (phase 1) and the desktop additions (phase 2) are mostly done; see the Status Snapshot. **[v1.3]** Phase 1 is complete except the real-recording golden tests (1.8, waiting on Q-2); CI is green. **[v1.4]** Phase 3 has started: the VNC client core decodes a real TigerVNC desktop pixel-exact and gets a three-monitor layout on request (rungs C-1 and C-2 met on the JVM). **[v1.5]** The client now passes the same integration tests against three servers (Xvnc, x11vnc, x0vncserver), including input observed inside the X server. **[v1.6]** Tight with JPEG, continuous updates and Fence work against them too (3.5 done). **[v1.7]** Recorded sessions replay in CI with no server (3.12 done), and a mutation fuzzer runs on every build (3.11 started). **[v1.8]** Encrypted connections work: VeNCrypt over TLS with certificate pinning, tested against all three servers (VeNCrypt half of 3.9). **[v1.9]** Every pseudo-encoding and input path in the plan is done and exercised against real servers (3.6, 3.8 done), including Unicode clipboard and keyboard scancodes. **[v1.10]** Phase 0 is done: the core builds for Android too, a placeholder app builds an APK, and CI runs the Android host tests (Robolectric) and lint. **[v1.11]** Adaptive quality works on a link shaped in Docker (3.10 done): lossless on an open link, JPEG within 2.3 s at 3 Mbit/s, lossless again when the link recovers. **[v1.12]** Phase 4 has started: D4 is decided (sshj with BouncyCastle) after a spike against an SSH test container that CI now runs. **[v1.13]** The SSH service is in the core (4.3, 4.4, 4.5, 4.8 done): one connection per host with reconnects, host-key checks, key generation and import, and VNC over SSH, tested in-process on the JVM and Android and against OpenSSH in CI. **[v1.14]** The terminal emulator is done (4.6): replayed recordings of bash, vim, htop, tmux and vttest match tmux cell by cell. **[v1.15]** Terminal text layout is done (4.7), which completes phase 4 (SSH and terminal core); the Keystore-backed key storage and the screens that use all this come with the app (phase 5). **[v1.16]** Decoder fuzzing is done (3.11): Jazzer ran 10⁷ inputs on every decoder and the message parser, and the one crash it found is fixed; MT-9 is met. **[v1.17]** The Docker server matrix is complete (3.1, 3.2): the client connects to and passes against Xvnc, x11vnc (whole screen and `-clip`), x0vncserver and wayvnc on headless Sway, so milestone M2 is reached. **[v1.18]** Replay rendering is deterministic and snapshot-tested (2.2); every phase 0–4 task that needs neither hardware nor an answer from the user is now done. **[v1.19]** The phone is here: a Sonim XP8 with working video out over USB-C (Q-1). The emulator runs (0.6), and the app's foreground service draws on its secondary display through a `Presentation` (5.1, spike S10), so phase 5 has started. **[v1.20]** The GLES 3 renderer is ported (5.2): on the emulator its frames match desktop ArcDesk's renderer, for one, three, stereo, curved and HUD scenes. The comparison found and fixed a desktop bug: HUD rectangles were drawn from vertices past the end of their buffer. **[v1.21]** The source framework is built (5.3). Screens show CPU pixels uploaded by changed rectangles, or frames from a `Surface` with no copy. Three screens of random rectangles hold the emulator's 60 fps, because uploads have a per-frame budget. **[v1.22]** A recording now steers the view in the app, through the same filter and pose controller, and rung C-3 passes (5.4). At every half second of the golden recording the head orientation equals desktop `render-replay`'s and the frame matches it within 2 levels. **[v1.23]** Desktop ArcDesk's IMU bridge steers the app live (5.5, app side). With the simulator, the round trip is 4 ms at the 95th percentile (MT-13 met on the emulator), and the view turns within 0.12° of the true motion. Rung C-4 needs the real glasses worn on the Mac. Found while testing: the head-tracking filter, desktop and port alike, can take a slow steady turn for gyro bias (new task 1.12). **[v1.24]** A three-monitor Xvnc desktop floats in the emulator (5.6). The app asks the server for the monitors, each screen's texture equals the server's pixels exactly, and the cursor is drawn locally. Under a busy desktop the server waits for the uploads instead of changes piling up. C-5 still needs the terminal (5.7) and typing (5.8). **[v1.25]** tmux over SSH renders and scrolls smoothly in the emulator (5.7). Two terminal screens show their own tmux sessions on one connection, their text equals tmux's own copy, and the frame rate holds while they scroll. C-5 now needs typing (5.8). **[v1.26]** Typing reaches the screen you look at (5.8), which completes rung C-5: focus follows the head between a terminal and a VNC desktop, and keys, the trackpad and the pointer's hand-off at an edge all go to the screen with focus. **[v1.27]** Passwords and SSH keys are encrypted with a Keystore key (5.10): they survive a restart, the app is never backed up, and none reach the logs or the app's files in plaintext. **[v1.28]** The phone has a control panel (5.9). Every screen field, the tracking settings, the mode, stereo and hiding change the glasses live, and the edits are saved. The Hosts tab trusts host keys, takes passwords, and adds or removes hosts. **[v1.29]** It also finds VNC and SSH servers on the network and wakes hosts with Wake-on-LAN before connecting (5.11). **[v1.30]** The glasses' USB driver reads the motion sensor, with the L1 alternatives, and says which failure (F1 to F6) stops it. It is tested against fake devices; real glasses come in 7.1 (5.12). **[v1.31]** One tap on the Status tab probes the glasses' USB and gives a report to share (6.1).

---

EDIT PROTOCOL

This is a living document. When updating this plan:

- Never overwrite; edit, update, extract or append. Existing task numbers (0.1, 1.9, 18.13) are stable references: cite them elsewhere, never renumber them.
- Increment the version in the header (Index Version:) and the filename (arcdesk-android-execution-plan-vX.X.md).
- Log changes in the Version History with date, version, and summary of what changed.
- Mark superseded task text with ~~strikethrough~~ plus **[Spec superseded as of vX.X — see below.]**, and tag every added or changed clause inline with **[vX]** so a task carries its own edit history.
- Never delete a task: a completed one gets [x], and a dropped one is struck through with its reason.
- Add new tasks to an existing phase (keep the phase's number, extend the decimals) or append a new phase after the last numbered section.
- Treat the metrics register, curriculum ladder, risk register and collaborator queue the same way: append rows, mark retired rows inline, do not drop them.
- Cross-reference the companion index by its own section numbers (R§n). When a finding there lands, propagate it to every task, metric, risk and queue item it touches, each with a **[vX]** tag, in one version bump.
- Editing by script: match the exact on-disk string and assert the anchor exists before replacing. Beware unicode dashes (– —) in task text: a missed anchor silently no-ops.

## Table of Contents

- Overview
- Conventions
- Status Snapshot
- Index Cross-Reference
- 0. Phase 0: Groundwork and Decisions
- 1. Phase 1: Shared Core
- 2. Phase 2: Desktop ArcDesk Additions
- 3. Phase 3: VNC Core
- 4. Phase 4: SSH and Terminal Core
- 5. Phase 5: Android App Shell in the Emulator
- 6. Phase 6: Fallback Prototypes and First-Phone Readiness
- 7. Phase 7: First Hardware Session
- 8. Phase 8: Android Hardware Integration
- 9. Phase 9: Local Sources and Workspaces
- 10. Phase 10: Shizuku Virtual Displays
- 11. Phase 11: Desktop ArcDesk as Host
- 12. Phase 12: Head-Tracking Fallbacks, Productized
- 13. Phase 13: Beyond
- 14. Metrics Register
- 15. Curriculum Ladder
- 16. Risk Register
- 17. Collaborator Queue
- Version History

---

## Overview

This plan turns the ArcDesk for Android index (R§1 to R§27) into ordered, checkable tasks. The ordering follows R§25:

1. **Phone-free work first** (phases 0 to 6). Everything there is useful whatever the first hardware session shows:
   - the shared Kotlin core, the VNC client and SSH,
   - the app in the emulator,
   - additions to desktop ArcDesk,
   - prototypes of the head-tracking fallbacks.
2. **The first hardware session** (phase 7) answers the two hardware questions. Can Android read the glasses' motion sensor (S1)? Does rendering on the glasses run smoothly at 120 Hz (S2)? If the sensor can't be read, the fallback ladder (R§26) takes over; it is not a stop.
3. **Hardware integration and the remaining features** follow (phases 8 to 13).

VNC is first-class throughout (R§8). Its core is built and tested on the JVM before any Android UI exists. Multi-monitor remote desktops are a phase-3 exit criterion, not a later polish item.

## Conventions

- **Task line:**
  - `- [ ] **N.M Title.**` then the description.
  - *Refs* cites index sections (R§n) and index IDs (S, VNC, SSH, R, D, G, P).
  - *Depends* lists task numbers.
  - *Done when* is the acceptance check.
- **Tags:**
  - `PF` = phone-free; `HW` = needs a phone with DisplayPort Alt Mode plus the glasses; `MAC` = needs the Mac with the glasses or macOS settings.
  - *Owner*: `Agent` (coding agent) or `User` (purchases, settings, decisions, wearing the glasses).
- **Locations:**
  - Desktop Python code lives in the existing `arcdesk/` package.
  - Android and shared Kotlin code live in `android/`, per decision D1, proposed.
  - Shared test data lives in `testdata/`, task 0.5.
- **Registers:**
  - Metrics are **MT-n** (section 14).
  - Ladder rungs are **C-n** (section 15).
  - Plan-level risks are **XR-n**; index risks keep their **R-n** IDs (section 16).
  - Queue items are **Q-n** (section 17).

## Status Snapshot

As of 2026-12-15:

- Desktop ArcDesk v0.1.0 exists, is MIT licensed, and is pushed to the private GitHub repo.
- The companion index is at v1.2.
- No Android code exists.
- No phone is available yet (Q-1).
- Decisions D1 to D13 are proposed or open (Q-4).
- **[v1.1]** Decisions D1 to D13 recorded on 2026-12-15 (task 0.1, R§22). All were accepted as proposed except D6, which was amended.
- **[v1.2]** As of 2026-12-15 (overnight, agent working alone):
  - Done: 0.2, 0.5, 1.1 to 1.7, 1.10, 2.1, 2.3. In progress: 0.3 (JVM core only), 0.4 (desktop and JVM jobs), 1.8 (simulated data only), 1.9, 2.2.
  - `android/core` is a Kotlin Multiplatform module (JVM target) with 30 tests. It reproduces the desktop filter on the golden recording exactly: the worst quaternion component difference is 0.0 (MT-5).
  - Desktop: `arcdesk record`, `--tracker replay:<file>` and `arcdesk imu-bridge` exist, with the ADIM spec in `docs/adim-format.md`. There are 34 desktop tests (MT-17).
  - Found on the Mac: an Android SDK (platform 35, build-tools 36, emulator 35.4.9) and an x86_64 API 36 AVD (`Medium_Phone_API_36`) already exist; only the Android Studio app is missing. This may shrink Q-8 (see 0.6).
- **[v1.3]** As of 2026-12-15 (`/loop` in the main session; the overnight loop handed over and stopped):
  - CI had never run: the workflow listened for pushes to `main`, but the repo's branch is `master`. Fixed; runs for both suites are green, and the actions are on their current major versions (0.4).
  - Done: 1.9 (config sources, hosts, workspaces, desktop keys preserved) and 1.11 (multi-source fusion; synthetic MT-15 0.32° per 9.5 min against 11.4° uncorrected).
  - `android/core` now has 44 tests.
- **[v1.4]** As of 2026-12-15 (`/loop`, second round):
  - The VNC client core exists in `android/core` (`dev.arcdesk.core.vnc`): RFB 3.3/3.7/3.8 handshake, None and VNC Authentication (pure-Kotlin DES), a bounds-checked framebuffer, decoders for Raw, CopyRect, Hextile, Zlib, TRLE and ZRLE, and the Cursor, DesktopSize, ExtendedDesktopSize, LastRect and DesktopName pseudo-encodings.
  - Against TigerVNC Xvnc 1.12 in Docker (`android/testinfra/vnc`, CI job `vnc-integration`): the decoded desktop equals the server's own `xwd` screenshot pixel for pixel; Hextile and Raw decode the same pixels as ZRLE; a 3×1920×1080 SetDesktopSize request comes back as three screens with status OK. Rungs C-1 and C-2 are met on the JVM.
  - Finding: until the client sends a pointer event, TigerVNC draws the pointer into the framebuffer itself and sends an empty cursor shape. ~~The Android client should send one pointer event at connect (the cursor's position is unknown, so use the screen centre) so that the cursor is drawn locally from the start (affects 3.8 and 5.6).~~ **[v1.5]** One event is not enough (see the v1.5 snapshot): use `RfbClient.placePointer` at connect.
  - Finding: TigerVNC does not offer Zlib or TRLE, and sends Raw when only those are requested; those two decoders are covered by randomized unit round trips only until x11vnc joins the matrix (3.1).
  - `android/core` now has 64 tests (3 of them need the Docker server and are skipped otherwise).
- **[v1.5]** As of 2026-12-15 (`/loop`, third round):
  - The test image serves three servers: TigerVNC Xvnc, x11vnc on Xvfb, and X0tigervnc (x0vncserver) on Xvfb. `run-integration.sh` and the CI job run all three. Each passes five tests: pixel-exact against `xwd`; every encoding it sends decodes to the same pixels; CopyRect from a moved window (Xvnc); a three-monitor layout (Xvnc); buttons, wheel, pointer position and typed text observed inside the X server with `xinput`, `xdotool` and the xterm's output file.
  - Zlib is now verified against a real server (x11vnc) and CopyRect too (Xvnc moving a window). TRLE is still checked only by unit round trips: no open-source server in the matrix sends it.
  - Finding (corrects v1.4): TigerVNC samples the cursor position once per pass of its event loop and switches to a client-drawn cursor only when the cursor moves. If the remote cursor already sits where the client points (for example, left there by an earlier session), a single pointer event changes nothing, and the cursor stays drawn into the image. `RfbClient.placePointer(x, y)` moves one pixel aside at once and onto the target after the next update. Use it at connect (5.6).
  - Finding: x0vncserver 1.12 does not add Shift for typed capitals and symbols, and drops the following characters. `typeText` therefore sends Shift_L around characters that need it on a US keyboard by default (`shiftHint`); Xvnc and x11vnc accept text both ways. A host setting to turn the hint off may be needed for non-US server layouts (8.6).
  - Finding: x11vnc passes X buttons 1 to 5 only, so there is no horizontal wheel through it. ~~x0vncserver sends an empty cursor shape~~ **[v1.9]** (corrected: x0vncserver sends an empty shape until the cursor changes while the client is connected, then real shapes), so the app must draw its own default pointer when a server gives none (5.6).
  - Finding: Debian's `x0vncserver` wrapper forces `-localhost=1` and its own password file; remote clients are dropped right after connecting. Start `X0tigervnc` directly. Worth a troubleshooting line in the user docs (8.6).
  - New: `Keysym` maps Android key codes (checked against the SDK's `android.jar`) and text to X11 keysyms; `RfbClient.scroll`, `typeText` and `placePointer`.
  - `android/core` now has 71 tests (5 need the Docker servers and are skipped otherwise).
- **[v1.6]** As of 2026-12-15 (`/loop`, fourth round):
  - Tight (7) decodes every method: fill, JPEG (through a `JpegDecoder`; ImageIO on the JVM, BitmapFactory to come in the app), and basic compression with copy, palette and gradient filters over four zlib streams with resets. A Tight pixel is R, G, B, unlike ZRLE's B, G, R.
  - The client offers Tight after ZRLE, JPEG quality and compression levels (changeable mid-session with `configureEncodings`), Fence and ContinuousUpdates. It answers server fence requests at once, and `pingFence` measures round-trip time.
  - The test desktop gained a photo-like window (about 40,000 colours). Against the servers: lossless Tight equals ZRLE pixel for pixel, also at compression level 9. With JPEG at quality 6, the photo's mean error per channel is 0.34 on TigerVNC and 1.10 on x11vnc. Continuous updates arrive without requests on Xvnc and x0vncserver (3 in 2.5 s from xclock alone), with 25–29 fence requests answered and ping RTTs of 3–17 ms in Docker.
  - Finding: TigerVNC re-sends JPEG areas losslessly once they stop changing (its lossless refresh). So a quick JPEG session is not necessarily a cheaper one, and bandwidth comparisons for 3.10 must look at steady state and at moving content separately. Today's byte counts compare nothing.
  - Finding: x11vnc uses JPEG for anti-aliased text too (errors up to 127 at glyph edges), so with x11vnc the adaptive controller should prefer lossless encodings for text-heavy screens (3.10). x11vnc does not offer continuous updates or fences, so RTT there has to come from update round trips.
  - Finding (likely): x11vnc can hold back a pointer move while the client is not reading updates. The test failed about half the time until it kept the connection serviced while waiting. A live client always reads, so the app is not affected, but the app's input path must not stall the reader (5.6).
  - `run-integration.sh` keeps each server's results in `android/build/vnc-it/`, and CI uploads them when the job fails.
  - `android/core` now has 78 tests (7 need the Docker servers).
- **[v1.7]** As of 2026-12-15 (`/loop`, fifth round):
  - Recorded sessions: `RfbRecording`, `RecordingTransport` and `ReplayTransport` record both directions of a session and replay the server side. `testdata/rfb` holds 9 sessions from the three servers (2.2 MB gzipped): ZRLE, Tight JPEG, lossless Tight at compression 9, Zlib, CopyRect from a window move, a three-screen layout, and continuous updates with fences. `RfbFixtureReplayTest` replays them all in 0.7 s and checks that every byte is read and that the final framebuffer has the recorded hash. `run-integration.sh --capture` records them again.
  - Fuzzing: `RfbFuzzTest` mutates server streams (bit flips, interesting values, inserts, deletes, duplicates, truncation, splices). The seeds are 10 synthetic sessions covering every encoding, the pseudo-encodings, the other server messages and three handshakes, plus the 9 recordings; a separate test checks that every seed parses completely unmutated. Every build does 4,000 runs (about 3 s). A 300,000-run session found nothing, with a slowest input of 146 ms. As a check on the harness, a planted bug (no palette index check in Tight) was caught within 649 runs.
  - Hardening found while building the fuzzer: the framebuffer cap is now per client, with a default of three 4K screens (about 100 MB). It used to be 8192×8192 (268 MB), too much for a phone. The JVM JPEG decoder now checks the size in the JPEG header before decoding, so a forged header cannot make it allocate an arbitrary image.
  - Finding: a SetDesktopSize answer (and any ExtendedDesktopSize) arrives only inside a FramebufferUpdate. A client with no update request outstanding and continuous updates off never hears back. The app must keep a request outstanding (or continuous updates on) whenever it changes the layout (5.6, 8.6).
  - Finding: with Tight in the offered list, TigerVNC picks an encoder per rectangle type, so a ZRLE-first session also gets Tight fills and palettes (40 of 100 rectangles in `xvnc-default`).
  - Pushing the fixtures failed with HTTP 400 at git's default 1 MB HTTP post buffer; the repo's local config now sets `http.postBuffer` to 50 MB.
  - `android/core` now has 82 tests.
- **[v1.8]** As of 2026-12-15 (`/loop`, sixth round):
  - VeNCrypt (3.9, index VNC-04). The client does VeNCrypt 0.2 with the certificate subtypes X509None, X509Vnc and X509Plain, in the server's order of preference. `JvmTls` runs TLS 1.2/1.3 through SSLEngine, so it works over any transport (a socket now, an SSH channel later). Android has the same API.
  - Certificate trust: a certificate is trusted when its SHA-256 is pinned, or when it chains to given CAs or the system store and names the host. Otherwise the client raises `UntrustedCertificateException` carrying the fingerprint; the app shows it and, if the user accepts, reconnects with it pinned (trust on first use; 5.6, 5.9, with pins stored per 5.10).
  - `requireEncryption` refuses a server before choosing a security type or sending any password.
  - Tests: 8 unit tests against an in-process TLS server, including a 1.2 MB frame read while another thread sends 2,000 pointer events over the same session. The Docker matrix makes a throwaway CA and server certificate. On Xvnc, x11vnc and x0vncserver: an unknown certificate is refused with the fingerprint openssl computes; a pinned session matches the server's screenshot pixel for pixel; the CA chain is accepted; a wrong host name is refused. All three negotiated X509Vnc over TLS 1.3 (AES-256-GCM). CI is green.
  - Finding: anonymous TLS (the VeNCrypt TLS* subtypes, and TigerVNC's choice when no certificate is configured) is not available on the JVM or Android: the anonymous cipher suites are disabled. The client raises `AnonymousTlsOnlyException`, and the app may reconnect unencrypted only if the user allows it for that host. The user-facing advice is to give the server a certificate.
  - Finding: x11vnc 0.9.16 needs an RSA key (it fails on EC keys), offers VeNCrypt only in `-ssl` mode (which turns every unencrypted type off), waits about 1.5 s per connection for a raw TLS client before sending its RFB version, and sets up one TLS connection at a time.
  - Fix found by that last point: `handshake()` left the socket open when it failed. After a refused certificate, the open socket blocked x11vnc's next connection. The client now closes the connection on any handshake failure (wrong password, refused certificate, anything else) and sends the TLS alert first.
  - Note: client writes now go through a lock (`SendLock`, an expect/actual class), because the reader thread answers fences while the input thread sends events. The Android target (0.3) needs its own `actual`. **[v1.10]** Resolved: the JVM and Android targets share one `actual` in the `javaMain` source set (0.3).
  - Explanation of the v1.7 CI failure (x11vnc, lossless Tight differing from ZRLE in 180 pixels): the 9×20 area is xterm's text cursor. It turns from filled to hollow when the pointer leaves the window, and the previous test leaves the pointer there. The encoding comparison now reconnects once when two connections differ; a decoding error would differ both times.
  - `android/core` now has 91 tests.
- **[v1.9]** As of 2026-12-15 (`/loop`, seventh round):
  - Encoding numbers checked against rfbproto's table: XCursor -240, QEMU extended key events -258, Cursor With Alpha -314, extended clipboard 0xC0A1E5CE.
  - Cursors (3.6): XCursor and Cursor With Alpha (Raw RGBA with pre-multiplied alpha, returned with straight alpha) join Cursor. Offered one at a time, all three give identical shapes on Xvnc and x0vncserver; x11vnc does Cursor and XCursor. TigerVNC servers choose Cursor With Alpha when offered, which keeps anti-aliased cursors smooth on the glasses.
  - Scancodes (3.6): `keyScancode` sends QEMU extended key events once the server confirms them; otherwise, or for an unknown scancode, a plain key event. `XtScancode` maps Linux evdev codes, which Android reports for hardware keyboards (`KeyEvent.getScanCode()`), to XT scancodes. All 138 entries arrive as the same keys on Xvnc and x0vncserver: a key's X keycode is its evdev code + 8, which checks the table against TigerVNC's own. x11vnc does not offer them.
  - Finding: TigerVNC servers ignore the scancode unless started with `RawKeyboard=1`; by default they use only the keysym. The app must always send the right keysym with the scancode (5.8): scancodes help with servers that use them (QEMU, TigerVNC with RawKeyboard), and keysyms keep everything else working. The phone's soft keyboard has no scancodes and uses keysyms.
  - Extended clipboard (3.8): capabilities exchanged; the server's notify is answered with a request and its provide becomes the text; the server's request and peek are answered. On the wire the text is UTF-8 with CR LF and a NUL; in the API it is a plain string with LF. Each provide is its own zlib stream; the client writes stored blocks, so no compressor is needed on any platform, and Xvnc accepts them. Decompressed size is capped (16 MiB). On Xvnc, emoji and CJK text go both ways intact.
  - Finding: libvncserver advertises the extended clipboard from the library (without notify, 1 MiB unsolicited) even when the application only takes Latin-1, as x11vnc 0.9.16 does, and drops the UTF-8. To servers whose capabilities lack notify, the client sends the legacy Latin-1 text first, then the UTF-8, so a server that understands both ends with the UTF-8. Against x11vnc the Latin-1 text reaches `CUT_BUFFER0` exactly. x11vnc served neither PRIMARY nor CLIPBOARD to `xclip` from client text and sent no X selection changes back, so its clipboard is one-way at best.
  - Finding: x0vncserver 1.12 advertises the extended clipboard but has no clipboard at all (TigerVNC added it to x0vncserver later).
  - Correction (struck through in 3.6 and the v1.5 snapshot): x0vncserver sends real cursor shapes once the cursor changes while the client is connected.
  - Test-harness lessons: a scancode test that presses Caps Lock once leaves it on for the next test (lock keys are now pressed twice). The JUnit XML splits its output around characters outside the Basic Multilingual Plane (emoji), so it is read with an XML parser.
  - Tests: `android/core` has 102 tests; each Docker server passes 11 integration tests; the fuzzer has 20 seeds (one for these extensions) and 100,000 runs found nothing.
- **[v1.10]** As of 2026-12-15 (`/loop`, eighth round):
  - Done: 0.3 and 0.4. `./gradlew check` passes on the Mac and in CI. It runs the JVM tests, the Android host tests, the app's unit test and lint.
  - Toolchain: Gradle 9.9.4, Kotlin 2.5.0, AGP 9.5.3, kotlinx-serialization 1.13.0, JDK 17; compileSdk and targetSdk 37, minSdk 29 (D2). AGP downloaded platform 37 by itself. The core uses AGP 9's Kotlin Multiplatform library plugin (`com.android.kotlin.multiplatform.library`, `kotlin { android { } }`), and the app uses AGP 9's built-in Kotlin support (no separate Kotlin Android plugin).
  - Source sets: what both targets run on Java APIs is in `javaMain`: TLS (`JvmTls`), sockets, zlib and the send lock. It is a group in the default hierarchy template. Adding `dependsOn` by hand switches the template off, so Gradle warns. Test servers, encoders and the fixture files are in `javaTest`. `androidMain` has `AndroidJpegDecoder` (BitmapFactory, with the size in the header checked before decoding, as on the JVM).
  - Finding: compiling the shared Java code for Android found three API differences, all in JDK 9 additions that Android lacks. `SSLEngineResult.HandshakeStatus.NEED_UNWRAP_AGAIN` is a DTLS status; the handshake now treats any other status as "unwrap". `ByteBuffer.flip()` returns `Buffer` on Android. `SSLSocketFactory.createSocket(Socket, InputStream, Boolean)` does not exist there; only a test used it. The JVM build alone would not have caught any of these, so the Android compile in CI is the check.
  - Android host tests (Robolectric 4.18.1, SDK 35, native graphics):
    - Every recorded session (3.12) replays through `AndroidJpegDecoder` to the same final framebuffer as on the JVM. For the two Tight JPEG recordings, Android's decoder (Skia with libjpeg-turbo, as built for the host) gives exactly the pixels ImageIO gives. Phones may still differ, because their Skia and libjpeg-turbo versions vary; the decoded pixels are checked against the JVM's only here.
    - The 8 VeNCrypt tests (3.9) run again with Conscrypt, Android's TLS provider: TLS 1.3 with AES-128-GCM. Pins, the CA chain and the host-name check behave as on the JDK.
    - The common tests run against the Android target as well. In all: 50 Android host tests, 102 JVM tests, 1 app test.
  - Finding: Robolectric installs Conscrypt as the first security provider, and the JDK's own TLS then fails to start. It asks for EC parameters and gets Conscrypt's, which refuse the binary-field curves. So under Robolectric, the test server uses Conscrypt too.
  - Lint: the core has the `com.android.lint` plugin. The app's lint also checks its dependencies, with warnings as errors. A planted API 34 call (`HexFormat`) in the core's Android code failed the build with NewApi against minSdk 29, then was removed.
    - `CustomX509TrustManager` is suppressed on `JvmTls.Trust`, with the reason in the code. That trust manager accepts only an exact SHA-256 pin, and otherwise defers to the platform's managers, host name included.
- **[v1.11]** As of 2026-12-15 (`/loop`, ninth round):
  - CI for v1.10 was green on all three jobs, the Android job included (0.4 confirmed).
  - Done: 3.10. `QualityController` (commonMain, pure, time passed in) and `AdaptiveQuality`, which connects it to a client on the reader thread.
    - Measurement: each `Update` event now carries its size on the wire and the time from its first byte to its last. The controller sums updates until it has 32 KB, divides bytes by time, and uses the median of the last three such samples. Fence round trips give the queueing delay: the latest minus the lowest in 30 s. `AdaptiveQuality` also reports the update rate and the received Mbit/s over two seconds (for MT-6).
    - Decision: lossless (ZRLE first) needs 16 Mbit/s, as in TigerVNC's viewer. Below that, Tight first with JPEG quality 8, 6, 4 or 2 at floors of 8, 4, 2 and 0 Mbit/s. A level is entered 25% above its floor and left 25% below it. Down is immediate, after a 1 s hold. Up is one level per 4 s, and never while the queueing delay is over 150 ms. Fences go only to servers that have shown they support them; others would treat the message as a protocol error.
    - Unit tests on a simulated link: it stays lossless at 100 Mbit/s and goes straight to JPEG quality 4 at 3 Mbit/s, within the two slow updates that take 3.2 s. It climbs back one level per hold. A link wandering 13–19 Mbit/s around the lossless boundary causes no changes, and a queue holds it from going up. The adapter tests check the SetEncodings and fence messages it sends.
  - Docker test (`adaptiveQualityFollowsAShapedLink`, Xvnc and x11vnc): a slideshow of 640×480 photo-like images, a new one every 300 ms, for 8 s on the open link, then 15 s at 3 Mbit/s (`tc` token bucket inside the container), then 25 s restored. Results:

    | | Open link | 3 Mbit/s | Restored |
    |---|---|---|---|
    | Xvnc | lossless; measured 118 Mbit/s | JPEG quality 4 after 2.3 s; measured 3.0 Mbit/s; 17.7 updates/s | quality 6, then 8 at 4.2 s, then lossless at 8.2 s |
    | x11vnc | lossless; measured 100 Mbit/s | JPEG quality 4 after 2.3 s; measured 3.2 Mbit/s; 3.6 updates/s | quality 6 at 0.8 s, then 8 at 5.0 s, then lossless at 9.0 s |

  - Finding: the throughput estimate matched the shaped rate within 7% on both servers, with or without fences. In this test the estimate came from update sizes and timing alone, which x11vnc also allows.
  - Finding: at 3 Mbit/s Xvnc used 2.9 Mbit/s of the link (continuous updates, its own congestion control), x11vnc only 1.1 Mbit/s (one update per request, a round trip each). Continuous updates matter most on slow links; the app should always enable them where offered (5.6).
  - Finding: Docker Desktop gives containers an MTU of 65535, and a `tc` token bucket then drops every packet (368 dropped, 342 bytes sent in a probe), because each is larger than its burst. `start.sh` now sets MTU 1500 when the container has `NET_ADMIN`. Turning segmentation offloads off did not help.
  - Caveat, not yet seen: a link with a token bucket larger than the updates (some ISPs and Wi-Fi rate limiters) lets small updates through at full speed. The estimate could then read high while JPEG updates are small, and the controller would climb until the lossless updates empty the bucket. The 4 s hold per level limits how often that can happen. Watch for it in the Wi-Fi measurements (7.8).
  - Tests: 113 JVM, 60 Android host (the controller and adapter tests run on both), 1 app. Each Docker server passes 12 integration tests (the adaptive one is skipped on x0vncserver, a polling server).
- **[v1.12]** As of 2026-12-15 (`/loop`, tenth round):
  - CI for v1.11 was green on all three jobs. Gradle runs quietly in CI, so the log did not show whether the shaped-link test ran or skipped. `run-integration.sh` now prints its summary for each server.
  - Done: 4.1, and 4.2 (pending the first CI run of the new step). Results and the reasoning are in `android/spikes/ssh/README.md`, and the decision is in the companion index v1.5 (R§22 D4, SSH-01, R§12, R§18).
  - SSH test container (`android/testinfra/ssh`): the VNC test image plus OpenSSH 9.2. It allows password and key login and local forwarding only, and Xvnc listens on localhost only. Client keys (Ed25519 plain and with a passphrase, ECDSA P-256, RSA 3072) are made per run.
  - Spike (`android/spikes/ssh`, a standalone Gradle project): sshj 0.50.0 and Apache MINA SSHD 2.20.1, each on its own classpath, with and without BouncyCastle 1.87. Each ran 12 checks: host key checked and refused; password login and refusal; four key types; exec; PTY size and resize; two shells, an exec and a forward on one connection; a 1920×1080 Raw VNC frame through a direct-tcpip channel with ArcDesk's `RfbClient`; keepalives against a server frozen with `docker pause`.
    - sshj: 12/12 with and without BouncyCastle. Without it, Ed25519 comes from the JDK's EdDSA.
    - MINA: 12/12 with BouncyCastle. Without it, no Ed25519 at all, even on JDK 17.
    - Tunnel throughput on loopback: 278–549 Mbit/s, ChaCha20-Poly1305 with BouncyCastle and AES-GCM without.
    - Keepalives noticed the frozen server in 12 s with both.
  - Android cost (D8 for minSdk 29, without Kotlin or the core): sshj 246 KB, MINA 611 KB. With BouncyCastle, 2.9 and 3.3 MB unshrunk, and at least 593 and 327 KB after R8. R8 lower bounds, because BouncyCastle loads classes by name.
    - Classes missing from Android's API: none for sshj with BouncyCastle. MINA with BouncyCastle references `javax.management` and `javax.security.auth.login`.
  - Decision D4: sshj with BouncyCastle, for Android compatibility, plain blocking streams (a tunnel is directly an `RfbTransport`, 4.8) and size. ~~MINA's one advantage, a post-quantum hybrid key exchange (sntrup761x25519-sha512, which only it negotiated), is a follow-up to watch in sshj.~~ **[v1.13] Corrected:** sshj with BouncyCastle offers `mlkem768x25519-sha256`, which OpenSSH 9.2 lacks; see the v1.13 snapshot.
  - Pitfalls for 4.3:
    - Keepalives must be set before `connect()`. Set afterwards, sshj's never start, and the frozen server went unnoticed for 40 s.
    - MINA's `putPublicKey` adds a length prefix, so fingerprints need `putRawPublicKey`.
    - MINA checks the host key during an asynchronous key exchange that `connect().verify()` does not wait for.
    - On Android, the bundled BouncyCastle must replace the platform's "BC" provider [VERIFY on the emulator].
  - Test-harness lessons:
    - Xvnc answers the first full-frame request with the screen layout only. A client that does not request again waits forever; this hung the first spike run for 10 minutes. The spike now gives each check a 90 s limit.
    - With `set -e`, a failing command inside an exit trap sets the script's exit status.
    - Rewriting a file by replacing it drops its executable bit.
  - Cleanup: removed a leftover container from the v1.8 TLS work (`tlsprobe`, port 5999).
  - App (placeholder for 5.1): a plain Activity that lists the core's encodings. The 3.8 MB debug APK contains the core classes. It has no backups and no device transfer (`allowBackup=false` and data-extraction rules that exclude everything; 5.10 keeps secrets on the phone), the INTERNET permission, and a placeholder vector icon.

- **[v1.13]** As of 2026-12-15 (`/loop`, eleventh round):
  - CI for v1.12 was green on all three jobs. On GitHub's runner the spike's sshj + BouncyCastle run passed 12/12 (4.2 confirmed), and the shaped-link test ran rather than skipped: JPEG after 2.4 s (Xvnc) and 2.6 s (x11vnc), lossless again after 8.2 s and 8.9 s, as on the Mac.
  - Done: 4.3, 4.4, 4.5 and 4.8. The SSH service is in `javaMain` (`dev.arcdesk.core.ssh`), so the JVM and Android share it.
    - `SshConnection`: one sshj connection. It checks host keys, sets keepalives before connecting, and opens shells (PTY, resize), commands and direct-tcpip tunnels. A tunnel is an `RfbTransport`, so VNC over SSH needs no local port.
    - `SshHost`: one connection per host for every shell and tunnel. It reconnects with backoff (1 s doubling to 30 s, ±20%). It stops on failures that retrying cannot fix: a changed or declined host key, or a refused login.
    - Host keys (`HostKeyCheck`, in `commonMain`): a known key connects; a key type not seen before asks, naming the keys already accepted; a different key of a known type is a hard block that never asks.
    - `SshKeys` generates Ed25519 and ECDSA P-256 keys in OpenSSH's own format and imports OpenSSH, PEM, PKCS#8 and PuTTY keys, all behind the `SshKeyStorage` interface (5.10 adds the Keystore one). The passphrase is asked for only when a key is encrypted.
    - `SshCrypto` puts the bundled BouncyCastle under "BC", replacing a different provider of that name, and adds it last so the platform's providers stay first.
  - Tests:
    - In-process: 9 connection and host tests and 5 key tests run against Apache MINA SSHD (test only), on the JVM and again under Robolectric. They cover two shells, an exec and a tunnel on one TCP connection; first use, a match and a changed key; a reconnect after the server restarts; and no retries after a changed key.
    - Against OpenSSH 9.2 in Docker (`run-ssh-tests.sh`, now the CI step in place of the spike): fingerprints equal `ssh-keygen -l`; keys from `ssh-keygen` log in; `ssh-keygen -y` reads ArcDesk's generated keys, which log in; two bash shells, an exec and a 1920×1080 VNC frame from the localhost-only Xvnc over one TCP connection (checked with `ss`); reconnects after `pkill` of the session and after `docker pause`, with the freeze noticed in 7.9 s (keepalive every 2 s, 3 missed).
  - Finding (corrects v1.12 and index v1.5): sshj 0.50.0 with BouncyCastle negotiates the post-quantum hybrid `mlkem768x25519-sha256` with OpenSSH 10.0 (Debian trixie) and with MINA's test server. OpenSSH 9.2 does not offer it, so the spike saw curve25519. Without BouncyCastle, sshj uses curve25519 (on JDK 17). MINA with BouncyCastle negotiated sntrup761x25519-sha512 with OpenSSH 10.0 in one run; the other closed during key exchange (not investigated). Recorded in the spike README's addendum, R12 and index v1.6.
  - Build:
    - BouncyCastle's three jars carry the same licence file; the app keeps one copy.
    - Lint found a trust-all `X509TrustManager` in BouncyCastle's EST client (`bcpkix`, unused by sshj and ArcDesk). It is suppressed for that jar only, with the reason in `app/lint.xml`.
    - TrulyRandom (Android 4.3 and older) is off in the core's lint.
    - The debug APK grew from 3.8 MB to 15.6 MB, mostly unshrunk BouncyCastle. R8 and keep rules come with release builds.
  - Test-harness lessons: Apache MINA's `SshServer` cannot be started twice, so a restart makes a new server on the same port. Lint's TrulyRandom check reads bytecode, so Kotlin's `@Suppress` does not reach it. Kotlin's incremental compiler once failed on the Android host test task; deleting `build/kotlin/compileAndroidHostTest` fixed it.

- **[v1.14]** As of 2026-12-15 (`/loop`, twelfth round):
  - CI for v1.13 was green on all three jobs. The SSH integration tests passed 5/5 on GitHub's runner: a 1920×1080 VNC frame over SSH in 160 ms, a frozen server noticed in 7.8 s.
  - Done: 4.6, the terminal emulator (`dev.arcdesk.core.term`, in `commonMain`, so on both targets).
    - `VtParser`: the DEC/ANSI state machine with UTF-8 in front (invalid bytes print U+FFFD), colon sub-parameters, and caps on OSC (1 MB) and DCS (64 KB) strings. A sequence split across reads parses the same.
    - `Terminal`: main and alternate screens (1049 saves the cursor), scrollback (10,000 lines by default; only full-screen scrolling feeds it), scroll regions, origin mode, autowrap with a pending wrap, insert mode, tab stops, wide characters (a split half becomes blank) and combining marks, and the G0 to G3 charsets with DEC line drawing.
      - Colour: SGR with 16, 256 and 24-bit colours in both `;` and `:` forms, underline styles, and background-colour erase.
      - Answers: DSR and CPR, DA1 and DA2, XTVERSION, DECRQM, DECRQSS, OSC 10 and 11 colour queries, and the size report.
      - Recorded for the app: the title, bell, OSC 52 copies (reading the phone's clipboard is never offered), cursor style, mouse modes, bracketed paste, focus events, synchronized output and changed rows.
    - Not done: left/right margins, double-width lines, 132 columns (DECCOLM clears, as in tmux), sixel, reflow on resize, and keyboard and mouse input encoding (with the app's input, 5.x).
  - Character widths: a table generated from glibc 2.36's own `wcwidth` (`gen-char-width.py`: 346 zero-width and 126 double-width ranges), since the programs on the server lay text out with their C library.
  - Conformance (`android/testinfra/term`, `testdata/term`, 192 KB):
    - Recordings: bash with readline, vim 9.0 (with a resize), htop 3.2, tmux 3.3a inside tmux, and vttest 2.7 menus 1 and 2. That is 56 checkpoints, each with tmux's `capture-pane` text and attributes, cursor and screen.
    - Replayed on the JVM and under Robolectric: 52 checkpoints match tmux cell by cell, text and attributes. The other 4 are vttest screens where tmux differs from xterm and from vttest's own description. On those the emulator meets vttest's description, and the test fails if tmux and the emulator ever agree there.
    - Splitting each stream into random 1–7-byte pieces gives identical screens. 4,000 rounds of random bytes and sequence fragments, with resizes, keep the cursor and lines in bounds.
  - Findings about tmux 3.3a (the reference):
    - A cursor waiting to wrap sits one past the last column, so BS and CUB from there land on the last column; xterm and VTE land on the one before it (vttest's autowrap screen agrees with xterm).
    - DECSTBM with origin mode homes to the top of the screen, not of the region.
    - `capture-pane -e` writes overline as `5:3`.
    - The server crashes on start with `window-size manual` in its config.
    - It keeps DEC line drawing as ASCII letters with a charset flag.
  - Docker Desktop stopped answering (API errors, hung commands) at the start of the round. `docker desktop stop --force` and `start` brought it back; nothing was lost.

- **[v1.15]** As of 2026-12-15 (`/loop`, thirteenth round):
  - CI for v1.14 was green on all three jobs, the terminal recordings replaying on GitHub on both targets.
  - Done: 4.7, terminal text layout (`dev.arcdesk.core.term`, shared). How 5.7 will draw a terminal: into a texture that is mapped onto the floating screen like a VNC framebuffer, so text gets the same curved mesh and sharpening.
    - `TermSizing`: the texture gets the glasses' 48 px/deg across the screen's angular width, times 1.5 so text stays sharp as it is resampled while the head moves, capped at 4096 px.
      - By line height: 0.45° by default, about 21 glasses pixels. The default screen (1 m at 1.6 m) gets 147×43 cells of 17×32 texture pixels.
      - By columns: 80 columns on the same screen gives 31×61-pixel cells and 23 rows.
      - `screenFor` sizes a screen for an exact grid. Lines under 14 glasses pixels (about 0.3°) are flagged as unreadable.
    - `TermLayout`: backgrounds merged into runs, glyphs keyed by code point (or cluster) and style, underline styles, strikeout, overline, and block, bar, underline and hollow (unfocused) cursors. It also handles blink phases, scrollback view and redrawing only some rows.
      - Box-drawing lines (light, heavy, dashed) and block elements are drawn as rectangles that fill the cell, so tmux and htop borders join exactly. Double lines, arcs and diagonals are left to the font.
    - `TerminalTheme` (SSH-04):
      - See-through, the glasses' default: there is no background panel, and text below 30% luma is lifted so black text stays visible.
      - Dark grey: an 85% panel.
      - Opaque: for the phone.
      - xterm's 256-colour cube. Bold-as-bright is optional.
    - `GlyphAtlas`: shelves of cell-sized slots, single or double width, with a margin for overhang. The least recently drawn glyph is evicted, never one in the current frame. Sized for 1,024 narrow and 128 wide glyphs: 1024×2048 at the default size.
  - Tests:
    - A table of eight screen and font sizes, with expected values worked out separately.
    - Screens sized for 80×24 up to 200×60 at three distances give exactly that grid, or more when the texture is capped.
    - Themes, cursor shapes and blinking, wide characters and clusters, box-drawing joins (every junction is one connected shape), and the atlas's eviction rules.
    - All 56 recorded checkpoints are laid out on four screens. The text read back from the glyph positions equals the screen, and every rectangle stays inside the texture.
    - Totals: 192 JVM tests and 134 Android host tests.
  - Phase 4 is complete: all eight tasks done.
  - Next: 3.11 (Jazzer fuzzing), or the app phase once Q-8 (emulator) is answered; 5.7 draws this layout with GL.

- **[v1.16]** As of 2026-12-24 (`/loop`, fourteenth round):
  - CI for v1.15 was green on all three jobs.
  - Done: 3.11, coverage-guided fuzzing with Jazzer 0.30.0 (Apache-2.0, as recorded in 0.2). MT-9 is met.
    - Setup: a `fuzz` compilation of the JVM target (`android/core/src/jvmFuzz`) that sees the test encoders, run on the JUnit Platform by its own `jvmFuzz` task.
      - `check` replays every target's seeds: 102 inputs, from valid encodings made by the test encoders.
      - `testinfra/fuzz/run-fuzz.sh` fuzzes the targets in parallel, one JVM each.
    - Targets:
      - Raw, CopyRect, Hextile, TRLE and the three cursor decoders.
      - ZRLE twice: as sent, and with the harness compressing the fuzzed bytes (the fuzzer cannot see inside native zlib). Zlib with the harness compressing.
      - Tight as sent, and Tight with the harness wrapping fuzzer-chosen control bytes, filters, palettes and data the way a server does.
      - The message parser after a fixed handshake, and the handshake itself.
      - The terminal and its layout, since SSH output is untrusted too.
    - Results (10⁷ inputs each, on a 12-core Mac, 5 at a time):
      - Under 4 minutes: Raw, CopyRect, Tight and the cursors.
      - About 8 minutes: Hextile and TRLE.
      - 9 to 23 minutes: ZRLE (both versions), Zlib, structured Tight, the message parser and the handshake.
      - No findings except one.
    - Finding: within 151,000 inputs, the handshake target found that an RFB 3.3 server choosing VeNCrypt, which RFB 3.3 does not have, crashed the client with a NullPointerException (no TLS configured).
      - RFB 3.3 servers may now choose only None or VNC authentication, and a VeNCrypt choice without TLS is an RfbException.
      - Covered by a unit test (`HandshakeTest`) and by the crash input, which `check` replays.
    - Terminal: tab counts (CSI I and Z, up to 99,999) looped that many times, a cheap stall; they now stop at one pass across the line (test added). The terminal target's run was at 814,000 inputs at about 1,450 a second when this was written, with no findings; its result goes in the next snapshot.
    - Harness bugs found along the way:
      - The structured Tight target leaked native zlib memory (6 GB resident, about 1,000 inputs a second). Fixed: it runs at 18,000.
      - libFuzzer saves the input in progress when a fuzzer is stopped. The files it left are not findings; each was replayed clean and deleted.
  - Lint: "newer version available" is now informational. Two releases since round 11 (JUnit 6, sshd-core 2.21.0) had started failing `check`. sshd-core (test only) moved to 2.21.0; JUnit stays on 5 because Jazzer is built for it.
  - Tests: 194 JVM, 135 Android host, and 102 fuzz seed replays.
  - Next: 3.1 (wayvnc on headless Sway, x11vnc `-clip`) with Docker, or the app phase once Q-8 (emulator) is answered.

- **[v1.17]** As of 2026-12-25 (`/loop`, fifteenth round):
  - CI for v1.16 was green on all three jobs. The terminal fuzz target passed 5.4 million inputs with no findings and is still running.
  - Done: 3.1 and 3.2. Milestone M2 is reached.
    - x11vnc `-clip`: `SERVER=x11vnc-clip` makes the X screen two monitors wide (3840×1080) and exports only the right-hand one.
      - The test desktop is drawn on that monitor, so the X tests run unchanged; they now know the framebuffer's origin in the X screen.
      - All 12 pass. x11vnc moves pointer positions by the clip's origin (480,400 arrives at 2400,400).
    - wayvnc on headless Sway: a second image (Debian trixie, wayvnc 0.9.1 and neatvnc 0.9.1, Sway 1.10.1 on wlroots 0.18.2, software rendering), with two outputs, each served by its own wayvnc on its own port.
      - `WayvncIntegrationTest`, 8 tests, checks against the compositor's own tools: `grim` for screenshots, `wl-copy` and `wl-paste` for the clipboard, and `wev`'s log for input.
      - Passes with a password (VeNCrypt X509Plain over TLS 1.3) and with no password.
      - What wayvnc does:
        - Encodings: ZRLE, Tight and Raw only.
        - Tight with a JPEG quality makes every rectangle JPEG, text included.
        - Continuous updates and Fence: yes.
        - QEMU scancodes: yes, and every one tried arrives as the same evdev key.
        - Clipboard: extended UTF-8, both ways.
        - No cursor shape.
        - The first client after wayvnc starts gets a grey frame before the desktop.
      - Mode B on Wayland works: two outputs are two servers on two ports, both live at once.
      - Mode C on Wayland works for one monitor:
        - wayvnc answers a one-screen SetDesktopSize with "forwarded" (status 4), and the new size arrives later as a change the server made.
        - The client did not know status 4; it does now, with a unit test.
        - Two screens are refused.
    - The adaptive quality slideshow now follows the exported monitor.
    - CI's VNC job runs all five servers. The full matrix and the SSH tests passed locally.
    - Docker Desktop stopped answering partway through and needed a restart; nothing was wrong with the tests.
  - Index v1.10: VNC-31 done, and two [VERIFY] notes in R§9 resolved (x11vnc `-clip`, wayvnc multi-output).
  - Tests: 202 JVM (8 new, skipped unless the wayvnc server is there), 135 Android host, 102 fuzz seed replays; integration: 12 tests on each X server and 8 on wayvnc.
  - Next:
    - 2.2 (renderer snapshot test), the last task that needs no new hardware or answers.
    - Otherwise everything open waits on the user: Q-5 (Mac Screen Sharing) for 3.9 and 3.14; Q-8 (emulator) for phase 5.

- **[v1.18]** As of 2026-12-25 (`/loop`, sixteenth round):
  - CI for v1.17 was green on all three jobs; the log shows all five VNC servers ran.
  - The terminal fuzz target finished: 10⁷ inputs in 92 minutes, no findings. So all 15 Jazzer targets have now passed 10⁷ inputs.
  - Done: 2.2, replay through the desktop renderer with a snapshot test.
    - `arcdesk render-replay FILE --out DIR`:
      - Feeds a recording through the same filter and pose controller as `arcdesk run`, at a fixed 60 frames a second on the recording's own clock.
      - Recenters after 200 samples, as `run` does.
      - Renders every screen of the config as a test pattern into an offscreen framebuffer.
      - Writes PNG frames every 0.5 s and a manifest with each frame's head angles and the SHA-256 of its pixels.
      - Nothing depends on wall-clock time: the renderer gained an offscreen mode, and the test pattern's moving marker takes the replay's clock.
    - `tests/test_replay_render.py` renders `sim_golden.adim` with the three-screen follow config twice, in separate processes, and requires all 22 frames to match. It also checks:
      - the session's shape: still, a look-around of more than ±10° that follow mode catches up with, still again;
      - that the first frame shows the centre screen.
    - Runs:
      - on the Mac (Intel UHD 630, OpenGL 4.1) in 4 s;
      - under Xvfb with Mesa llvmpipe (OpenGL 4.5) in the Linux test image, where two runs also match.
    - CI's desktop job now installs Xvfb and Mesa, and runs the Python tests under `xvfb-run` with `ARCDESK_REQUIRE_GL=1`, so the snapshot test fails rather than skips if OpenGL is missing.
    - `arcdesk run` is unchanged; the Linux end-to-end test in Docker still renders the virtual monitor.
  - Tests: Python 35 (1 new); Android unchanged (202 JVM, 135 Android host, 102 fuzz seed replays).
  - What is left needs the user or hardware:
    - Q-5 (Mac Screen Sharing): 2.4, 3.9, 3.14.
    - Q-8 (emulator): 0.6 and phase 5.
    - The glasses: 2.5, 2.6 and with them 1.8's real recordings; phases 6 to 8.
    - Q-1, Q-2, Q-3 and Q-6 as listed in the queue.

- **[v1.19]** As of 2026-12-26 (the user back, with answers):
  - The queue moved:
    - Q-1 done: the phone is a Sonim XP8. The user has used its video out with these glasses and with projectors. What adb shows:
      - XP8800, Verizon build, Android 10 (API 29), security patch 2021-12-01; Snapdragon 630 per Sonim, board platform `sdm660`.
      - Its USB-C port links at 5 Gb/s on the Mac, despite the manual's "USB 2.0", and its DisplayPort controller (`mdss_dp`) is bound.
      - The panel runs at 60 Hz. The bootloader is locked.
    - Q-2 and Q-5 approved. Q-8 approved and done.
    - Q-3: board recommended (see the queue).
    - Q-6: the user has a pass-through charging adapter; model and USB-data pass-through to confirm.
  - Done: 0.6. The existing API 36 AVD boots headless in about 85 s. `adb emu multidisplay add` gives it a 1920×1080 presentation display.
  - Done: 5.1, the app structure (spike S10):
    - `ArcDeskService`:
      - A foreground service of type `connectedDevice` (with `CHANGE_NETWORK_STATE`, the prerequisite Android 14 asks for).
      - Finds the glasses' display, shows a `GlassesPresentation` on it, and follows displays being added and removed.
      - Prints its status to `dumpsys`.
    - `DisplayChooser`, plain Kotlin:
      - Never the phone's own screen. Prefers the user's earlier choice, then known glasses names, then any presentation display.
      - Mode: the fastest 16:9 mode for flat viewing, the side-by-side mode for stereo.
    - `GlRenderThread`: its own EGL context and GLES 3, one frame per Choreographer callback. It records the frame rate and the longest frame gap for spike S2. For now it draws the solid test colour #2060C0.
    - `MainActivity`: start and stop buttons, plus the service's status. It keeps clear of the system bars, which Android 15 and later draw under (edge to edge).
    - S10's answer: a `Presentation` shown from a service needs no overlay permission. Robolectric tests and the emulator agree.
    - `testinfra/device/check-presentation.sh`:
      - Installs and starts the app, then checks the external display's centre pixel from a screenshot, and that frames keep coming.
      - Runs on the emulator or a phone (`ANDROID_SERIAL`). Passes on the emulator: #2060C0 at about 21 fps, which is the emulator's software GL (SwiftShader) and not representative (R§25.7).
    - Finding (R§16): with `--screen-off`, the emulator's secondary display goes dark (all black) together with the phone screen, while the render thread keeps running. To be checked on the XP8 before choosing how screen-off operation works.
  - Tests: Android app 14 (13 new: 9 display-choice, 4 Robolectric service tests).
  - Next:
    - With the user: the glasses-on-phone USB check once the XP8 is on Wi-Fi (adb over Wi-Fi). That is a first look at 7.1 (F1) and at screen-off on real hardware.
    - With the user: the 2.5 recording session.
    - Alone: 5.2 (GLES 3 renderer), then the rest of phase 5. 2.4, 3.9 and 3.14 need Screen Sharing, and 2.4 moves windows, so they run when the user is told.

- **[v1.20]** As of 2026-12-26 (same session):
  - CI for v1.19 was green on all three jobs.
  - Done: 5.2, the GLES 3 renderer, a port of the desktop renderer (`renderer.py`, `gl.py`):
    - `Shaders`: the desktop screen shader in GLSL ES 3.00. It has the same footprint-adaptive supersampling (4 to 16 taps), sharpening when minified, anti-aliased border and cursor hook. GLES has no rectangle textures, so every source is a 2D texture.
    - `SceneRenderer`:
      - Curved meshes from the core's `Geometry`, placement from `ScreenConfig.model()`, and the projection from the diagonal field of view. Far screens are drawn first.
      - The stereo side-by-side path at 3840×1080 with `ipd_mm`.
      - The HUD: calibration bar, tracker-lost dot, recenter brackets and follow indicator.
    - `GlSource`, the minimal texture interface (the full source framework is 5.3), and `TestPatternSource`.
    - `GlRenderThread` now draws through a `FrameDrawer`. `ArcDeskService` loads `files/config.json`, the desktop format, and falls back to defaults with the reason in its status. Start extras: `scene` (`pattern` or `colour`), `still` (marker at t = 0) and `hud` (overlay without tracking, for tests).
    - The core gained `TestPattern`, byte for byte the desktop pattern: SHA-256 checked against numpy at four sizes, and for the marker strip.
  - The check (`testinfra/device/compare-render.py`):
    - Renders the same config on the device and with desktop ArcDesk's renderer offscreen, then compares the frames.
    - Emulator (SwiftShader) against the Mac (Intel UHD 630):

      | Case | Mean difference | PSNR | Largest difference |
      |---|---|---|---|
      | one screen | 0.15 | 48.8 dB | 13 |
      | three screens | 0.15 | 48.8 dB | 13 |
      | three screens, stereo 3840×1080 | 0.08 | 54.8 dB | 11 |
      | curved ultrawide | 0.02 | 63.1 dB | 8 |
      | HUD | 0.15 | 48.8 dB | 13 |

    - Limits are a mean difference of 0.25 per channel, 44 dB, and no more than 0.05% of pixels off by more than 32 levels.
    - For scale, desktop against desktop: sharpening off gives 0.58 and 40.7 dB, half the sharpening 0.28 and 46.8 dB, a one-pixel shift 4.9 and 19.8 dB. All three fail the limits.
  - Desktop bug found by the comparison and fixed:
    - `Mesh` counted `len(data)` as vertices. For the HUD's flat 8-float quad that is 8, so each HUD rectangle drew 4 vertices past the end of its buffer, which is undefined.
    - On the Mac those read as zeros and drew one triangle of each rectangle twice, so the recenter brackets and the follow indicator blended unevenly along a diagonal.
    - Now `data.size // stride`. `tests/test_renderer_hud.py` fails on the old code.
  - Finding: on the emulator (Android 16), a `Presentation` survived its display being resized from 1920×1080 to 3840×1080. Android's `Presentation` can dismiss itself on metrics changes, so the service now shows it again whenever Android takes it down (a Robolectric test cancels it the same way).
  - Performance on the emulator is not representative: about 5 fps for the full shader at 1920×1080 on SwiftShader. The test pattern is built once in about 1 s of emulator time; its circle loop now covers only its bounding box.
  - Tests:
    - Android: 204 JVM (+2), 137 Android host (+2: the test pattern on both targets), app 18 (+4), 102 fuzz seed replays.
    - Python: 36 (+1).
  - Next: 5.3, the source framework: dirty rectangles through a PBO ring, and external textures. With the user: the XP8 on Wi-Fi, and the 2.5 recordings.

- **[v1.21]** As of 2026-12-27 (same session, continued):
  - CI for v1.20 was green on all three jobs.
  - Done: 5.3, the source framework (`app/.../source/`):
    - `ScreenSource`: what a floating screen shows. It is a 2D or external texture with a size, a red/blue swap flag, a texture transform, counters, and `settled` for tests. `attach`, `update(budget)` and `detach` run on the GL thread; `close` stops the producer.
    - `PixelBufferSource`: ARGB pixels (the VNC framebuffer's layout) that a producer edits under a lock, marking changed rectangles.
    - `UploadPlan`: clips the changes. Under 32 rectangles they are uploaded as they are; half the frame or more becomes one bounding rectangle. Many scattered changes are merged on a 64 px grid that coarsens until 32 rectangles or fewer remain. `take` splits what fits a byte budget between rows, and the first rectangle (up to 16 rows) always goes through.
    - `PixelUploader`: a ring of three PBOs. Rectangles are packed one after another, so only changed pixels are mapped, copied and transferred. Android's Java bindings have no `glTexSubImage2D` with a PBO offset, so each block starts at a whole number of its own rows and is reached with `UNPACK_SKIP_ROWS`.
    - `UploadBudget`: 4 ms of uploading per frame, which is a quarter of a 60 Hz frame (to be checked at 120 Hz in S2). The cost per byte is measured as uploads happen, and sources take turns going first. Changes that don't fit wait for the next frame, so a screen's content can lag, never the frame (R§19).
    - `SurfaceTextureSource`: a `Surface` for a producer (MediaCodec, MediaProjection, virtual displays later), sampled as `GL_TEXTURE_EXTERNAL_OES` through its transform matrix. The screen shader is built a second time for external textures.
    - Synthetic sources, chosen with the `scene` extra:
      - `pattern`: the marker strip uploaded as a dirty rectangle;
      - `pieces`: the still pattern arriving in shuffled, split and overlapping pieces on black;
      - `random`: 24 random rectangles of up to 240 px, about 60 updates a second;
      - `surface`: the pattern drawn into a `Surface` with a hardware canvas.
    - The status shows each source's uploads, rectangles, MB, GL-thread time and deferrals, plus the measured upload rate.
  - Bugs found and fixed while measuring:
    - Mapping "the rows in use" of a frame-shaped PBO mapped the whole frame for changes scattered over it.
    - Merging many rectangles into one bounding box uploaded the whole frame, and the backlog then made it worse.
    - With three screens of random rectangles, those two halved the frame rate (30 fps at 614 MB/s). Packing gave 53 fps; the budget gives 60.
  - The emulator now runs on the Mac's GPU (`-gpu host`, AMD Radeon Pro 5300M through the emulator's GLES translator). The 5.2 numbers were SwiftShader. On the host GPU every `compare-render.py` case matches the desktop exactly or within one level:
    - one, three and stereo screens; the curved ultrawide; the HUD;
    - `pieces`: every sub-rectangle upload landed in place;
    - `surface` (the external texture is upright and unswapped).
    - For contrast, a one-pixel shift differs by up to 236 levels.
  - Frame rate, `testinfra/device/source-fps.py`, three 1920×1080 screens, 20 s each:

    | Source | fps | Uploads | GL time per frame |
    |---|---|---|---|
    | still pattern (baseline) | 60.0 | none | 0 |
    | moving marker | 60.0 | 31 MB/s | 1.0 ms |
    | random rectangles | 60.0 | 263 MB/s | 4.2 ms |
    | `Surface` (external) | 59.9 | no copy | 3.2 ms (texture latch) |

    - Under the random load every frame defers some changes. Three screens change about 4.2 MB per frame, and the emulator uploads about 2.9 MB in 4 ms (716 MB/s), so each screen refreshes in bands a few frames behind.
    - Real desktops change far less. For VNC, 5.6 asks for the next update only once the texture has caught up.
  - Also: the render thread reports its phase and how long the drawer's init and the first frame took. The test pattern's background loop is about 4 times faster (row and column values computed once), still byte for byte the desktop one.
  - Tests:
    - Android: 204 JVM, 137 Android host, app 28 (+10: `UploadPlanTest`), 102 fuzz seed replays.
    - Python: 36.
  - Next: 5.4 (replay steering, rung C-3). With the user: the XP8 on Wi-Fi, and the 2.5 recordings. On the XP8, `source-fps.py` and `compare-render.py` give the first phone numbers.

- **[v1.22]** As of 2026-12-27 (same session, continued):
  - CI for v1.21 was green on all three jobs.
  - Done: 5.4, replay steering. Rung C-3 is met.
    - Desktop: the loop of `render_replay` is now `replay_views(cfg, samples, fps)`, a generator of (step, seconds, view, following). `render-replay`'s output is unchanged: identical manifest, pixel hashes included. `scripts/make_golden.py` also writes `testdata/golden/sim_golden.replay.json`: the view quaternion every 6th step, for `default.json` (anchored) and `triple_follow.json` (follow). `tests/test_adim.py` checks it against today's loop.
    - Core: `ReplayDriver` (`Replay.kt`), a port of that loop: host times from T0 = 1 plus the device intervals, 60 steps a second, recentering after 200 samples, the pose every step. `FixtureTest` matches the golden view within 1e-9 at every checked step, follow flags included.
    - App: `ReplaySteering`. The `replay` start extra names an ADIM file in `files/` (read at start; a missing or broken one is reported and drawing goes on unsteered).
      - Played in real time, looping.
      - Held at `replayStep`, with the test pattern's marker and the follow indicator at that moment, as `render-replay` draws them.
      - The status shows step, time, yaw, pitch, roll and follow state.
  - The check, `testinfra/device/check-replay.py`, holds the app at every half second of the golden recording, for both configs, and compares it with desktop `render-replay`. On the emulator (Mac GPU), all 44 steps passed:
    - Head orientation identical at the status's three decimals.
    - Frames within 2 levels; the largest mean difference is 0.013 of 255.
    - Direction: across the anchored run (51° of yaw, 16° of pitch), the lit area's centre follows yaw with a correlation of 0.998 and pitch with 0.995. Looking left moves the screens right and looking up moves them down.
    - Checked by eye at yaw +24°, yaw −26°, and mid-follow.
  - In real time, the recording plays and loops (`loops=1` after 14 s) at 60 fps.
  - Tests:
    - Android: 205 JVM (+1), 137 Android host, app 32 (+4: `ReplaySteeringTest`, a service test for recordings), 102 fuzz seed replays.
    - Python: 37 (+1).
  - Index correction: the XP8 runs Android 10, which has no Wireless debugging (Android 11+). adb over Wi-Fi there is `adb tcpip 5555` while on USB, then `adb connect <phone IP>:5555`, until the phone restarts.
  - Next:
    - 5.5 (the bridge tracker: desktop `imu-bridge` over `adb reverse`, rung C-4) needs the glasses on the Mac. The bridge's emulator side can be built and tested with a simulated bridge first.
    - Otherwise 5.6 (VNC source).
    - With the user: the XP8 on Wi-Fi (then `adb tcpip` once over USB), and the 2.5 recordings.

- **[v1.23]** As of 2026-12-27 (same session, continued):
  - CI for v1.22 failed one desktop test. The replay golden was checked to 1e-12, and Linux computes it 2e-12 away from macOS (math libraries differ in the last bits). Fixed to 1e-9, as the Kotlin check uses, in its own commit.
  - 5.5, app side, done; rung C-4 is left.
    - Core: `BridgeTracker` (`javaMain`), the client for `arcdesk imu-bridge`.
      - It reads the ADIM stream. Samples get `dt` from the device timestamps, and `tHost` from the app's clock at arrival, so prediction covers the time since the sample arrived.
      - It pings every 250 ms for the round-trip time, reconnects 250 ms after a failure, and reports errors.
      - `BridgeTrackerTest` runs it against a fake bridge (raw frames both ways, as `bridge.py` speaks them): intervals, round trip, reconnect, refused connections, addresses.
    - App: `BridgeSteering` (package `tracking`, with `ReplaySteering`). Samples arrive on the tracker's thread and the view is drawn on the GL thread, both under one lock. It recenters after 200 samples per connection, as the desktop does.
      - The `bridge` start extra takes `host:port`, or `on` for 127.0.0.1:7701.
      - The status shows connection, samples, round trip p50/p95, the latest device time, the angles and the quaternion.
      - The HUD's tracker-lost dot shows while disconnected.
      - `BridgeSteeringTest`: a left turn on the gyro turns the view left.
    - The check, `testinfra/device/check-bridge.py`:
      - It starts the desktop bridge after the app, so the app sees the stream from its first sample.
      - It reads the app's status four times a second, and compares its rotation between any two readings at least 2 s apart with the simulator's true rotation. The recenter reference cancels out.
      - `--guided` asks someone wearing the real glasses to look left, right, up and down. That is C-4, waiting for the user.
    - Results on the emulator, with `sim:golden` (still for 2 s, then a look-around up to about 50° of rotation):
      - Direct to the Mac at `10.0.2.2:7701`: 500 samples/s; round trip p50 0.96 ms, p95 4.16 ms (MT-13 met); rotation within 0.04° median, 0.12° p95 over 181 pairs. PASS.
      - Through `adb reverse`: round trip p50 44 ms, p95 54 ms, which is too slow for MT-13. The rotation still matches (0.4° p95). So in the emulator, connect to `10.0.2.2`.
  - Finding (new task 1.12): the filter, desktop and port alike, can take a slow steady turn for gyro bias.
    - With the simulator's sweep and the app connected mid-sweep, the view fell short of the true rotation: 13.5° median error after 20 s.
    - The desktop filter does the same on the same samples (12° after 11 s), even with the bias step limit at 0. Integrating the simulator's gyro directly reproduces its angles exactly, so the simulator is consistent.
    - Cause: the first rest estimate is adopted whole, with no step limit. Anything under 4°/s and steady for 0.8 s counts as rest.
    - The check now joins at a still start, as a wearer keeping still at startup would. The fix is a separate decision for both implementations; see 1.12.
  - Tests:
    - Android: 209 JVM (+4), 137 Android host, app 33 (+1), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac, `check-bridge.py --tracker auto --guided`), the XP8 on Wi-Fi, and the 2.5 recordings.
    - Agent: 5.6 (VNC source), or 1.12.

- **[v1.24]** As of 2026-12-27 (same session, continued):
  - CI for v1.23 was green on all three jobs.
  - 5.6 done: VNC screens in the app.
    - Core: `VncSession` (`javaMain`).
      - A reader thread connects, runs the handshake and hands each update to a sink.
      - It asks for the next update only when the sink says the screens have uploaded the last one (or after 250 ms). So a renderer short of upload time slows the server down instead of changes piling up.
      - With more monitors wanted than the server has, it asks once per connection for that many side by side (mode C); it never asks for fewer.
      - It reconnects after errors, waiting 1 s at first and up to 10 s.
      - The status shows connection, layout, updates, waits, decode and copy time.
      - `VncSessionTest`, on the JVM and the Android host: the request waits for the sink, reconnects, the layout request, the pointer.
    - App: `VncScreens` and `VncHub` (package `source`).
      - Each screen showing `vnc:<host>#<monitor>` gets its own `PixelBufferSource`. Each update's changed rectangles are copied, clipped, into every monitor they touch: 0.7 ms per update.
      - Separate textures, not crops of one shared texture, as index 8.4 had it: nothing bleeds across a monitor's edge when the screen is filtered, and no texture has to be as wide as the whole remote desk.
      - The remote cursor's shape is drawn by the screen shader from a small texture (`CursorOverlay`), on the monitor the pointer is on. Moving it costs no upload.
      - `ScreensDrawer` (renamed from `TestSceneDrawer`) takes each screen's source from the config; the others stay synthetic. The hub is rebuilt when the config changes.
      - Test extras `vncPointer` and `digest`. `digest` reads every texture back once through a framebuffer object and reports a CRC of its pixels, next to a CRC of the CPU pixels.
      - `VncScreensTest`: a fake server over a socket. A change crossing two monitors goes to both, a monitor the server lacks shows nothing, and the cursor shows only where the pointer is.
    - Check `check-vnc.py`, on the emulator, with TigerVNC Xvnc in Docker:
      - The app asks for three 1920×1080 monitors and the server makes them (5760×1080).
      - The server's pointer ends where the app points (2880,540), and the cursor shape (16×16) arrives.
      - Every screen's texture equals the server's pixels exactly, against `vncShot`'s CRC. A terminal on the centre monitor and a photo on the right one give every monitor content.
      - Under a slideshow (a new photo-like image every 300 ms): 3.3 updates a second, 130 waits for the textures, GL upload time 0.1 ms a frame, everything caught up 0.11 s after the slideshow stops. Frame rate 59.8 loaded against 59.7 idle in the last run.
  - Findings while testing:
    - TigerVNC's cursor rules:
      - It draws the cursor into the pixels it sends a client whenever the cursor isn't where that client last pointed, and that client hasn't pointed for a second or more.
      - It stops only when a later change sends that region again; a still desktop keeps the stale cursor.
      - It hands a client the cursor shape only when the cursor really moves to where that client points.
      - So the session moves the pointer one pixel to the side and then, 60 ms later, exactly there. Before, the second move waited for an update a still desktop never sends, leaving the server one pixel off. The pointer is sent again after a layout change: placed before the change, it was clamped to the old size.
      - `vncShot --pointer` points without a nudge, so that a reference grab doesn't move the cursor under another client.
    - Android refuses network I/O on the main thread (`NetworkOnMainThreadException`). Pointer moves now go out on the session's own pointer thread, which input (5.8) will use as well.
    - `vncShot` waited forever on a still desktop: nothing arrives after the first update. At its deadline it now asks for a full update, which every server answers.
    - The VNC test image has no `pkill`. `slideshow stop` used it and left its last window; it now goes through `/proc`.
    - The emulator's frame rate wanders by about 5% on its own, so the load check gates on what the app controls: updates flowing, waits, upload time per frame, catching up. It fails on frame rate only below 90% of idle. MT-2 and MT-3 are measured on the phone (7.3).
  - Tests:
    - Android: 213 JVM (+4), 141 Android host (+4), app 34 (+1), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, and the 2.5 recordings.
    - Agent: 5.7 (SSH terminal source), or 1.12.
- **[v1.25]** As of 2026-12-27 (same session, continued):
  - Done: 5.7, the SSH terminal source (`dev.arcdesk.app.term`).
    - `TermSource`: a terminal as a floating screen, drawn into its own texture.
      - Glyphs are drawn once with Android's monospace font into an 8-bit coverage atlas (the core's `GlyphAtlas` bookkeeping) and tinted on the GPU.
      - Backgrounds, glyphs, shapes and the cursor are quads into the texture through a framebuffer.
      - Only changed rows are cleared and drawn again (scissored), plus the rows the cursor left and entered and a row either side for overhanging glyphs. Nothing is drawn when nothing changed.
    - `TermSession`: one shell per screen on the host's one `SshHost` connection, sized to the terminal, with the host's startup command typed in. After a drop, the terminal says so, and a new shell opens on the next connection.
    - `TermHub`: the config's `ssh:<host>` screens. New config field `command` on a host; `{n}` becomes the terminal's number on that host.
    - The app logs in with its own Ed25519 key, made on first use and kept in its private files until 5.10 (`FileSshKeyStorage`). The status shows its public key. Accepted host keys are kept in `files/ssh/known_hosts` (`FileKnownHosts`).
    - Until the phone UI asks (5.9), a new host key is refused, with its fingerprint shown in the status (`sshAsk=`), unless the `sshTrust` start extra names it.
    - Screens can be see-through: a source whose texture alpha is premultiplied coverage (`ScreenSource.premultipliedAlpha`) lets the screens behind show through. Terminals are; VNC's fourth byte is padding.
  - New check `check-term.py` (C-5, terminal part; PASS on the emulator):
    - SSH test image (now with tmux and a UTF-8 locale for logins) in Docker. Two terminal screens on `ssh:box` in front of a half-transparent test pattern.
    - The unknown host key is refused, and the fingerprint shown is the server's. The app's public key is installed, and the key is trusted: two shells, tmux sessions `main1` and `main2`, 82×24 cells of 17×32 texture pixels each (27.5 px font). The last restart, with no fingerprint passed, connects with the remembered key.
    - Each terminal's text equals tmux's `capture-pane`, including bold, italic, underline, strike, 16 colours, a background colour, box drawing, wide CJK characters, accents and shade blocks. The pattern shows through the clear background (mean 28 behind empty rows).
    - Lines scrolling at about 60 a second for 10 s, with `top` refreshing the other screen: 60.1 fps against 60.0 and 60.1 in the idle windows before and after, 612 terminal draws, 1.5 ms of GL time a frame (0.3 ms of each draw is layout).
    - A flood (`seq 1 200000`): 59.0 fps. tmux itself sends only what fits, so between 4 and 17 draws in five runs, at 2 to 4 ms each.
    - The text matched tmux's on the first look after each phase. Each look takes about a second, mostly adb.
  - Findings while testing:
    - A put per float into a direct `FloatBuffer` is slow on Android. Building vertices in a `FloatArray` and copying it once took a scrolling frame from 6.0 to 2.1 ms of GL time.
    - The reader parsed 16 KB reads while holding the terminal. It now feeds 2 KB slices under a fair lock, so the GL thread waits for at most one slice: a flood draw went from 6.5 to 2.2 ms.
    - Sources that draw into their own textures change the viewport. The renderer now sets it again after the updates.
    - One idle window was a noisy baseline with the Mac busy (load about 7 on 12 cores): one run passed with 51.8 fps scrolling against 56.7 idle, just over the 90% gate. The busy windows are now compared with the mean of an idle window before and one after.
    - sshd gives a login no locale unless `/etc/default/locale` sets one, and bash's `printf '\u…'` then prints the escape as text. tmux runs with `-u` in the check.
  - Tests:
    - Android: 213 JVM, 141 Android host, app 38 (+4: `TermHubTest`), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, and the 2.5 recordings.
    - Agent: 5.8 (input and focus), or 1.12.
- **[v1.26]** As of 2026-12-27 (same session, continued):
  - Done: 5.8, input and focus. Rung C-5 is met.
    - Core `GazeFocus` (`Focus.kt`):
      - `ScreenConfig.gazeHit` gives where the gaze meets a screen and how far off it is.
      - Focus goes to the nearest screen, and moves only when another is 2° nearer.
      - Focus moved by hand holds until the gaze settles on another screen; a lock pins it.
    - Core `TermKeys`: what keys send to a terminal, as xterm sends them (cursor and keypad modes, modifiers, Ctrl and Alt, bracketed paste, wheel in the terminal's mouse encoding).
    - App `dev.arcdesk.app.input`:
      - `InputRouter` sends keys, text, the pointer, clicks and the wheel to the screen with focus, and hands the pointer to the neighbouring screen at a left or right edge.
      - `VncTarget` sends keysyms with scancodes and the pointer in the monitor's part of the framebuffer, and moves the local cursor with it. `TermTarget` sends xterm's sequences; its wheel goes to the scrollback, or to the program.
      - `TrackpadGestures` and `TrackpadView` turn the phone into a trackpad, and take a captured mouse.
      - The activity forwards keys before its own views, and has a focus-lock button, a mouse-capture button and a text field for the phone's keyboard.
    - Only screens that take input get focus, so synthetic screens are never outlined and the render comparison with the desktop is unchanged (`compare-render.py` re-run).
    - The focused screen gets a thin light-blue outline in the screen shader.
    - Core `VncSession.input`: keys, pointer moves and text go out in order on the session's own thread (the pointer thread, renamed `vnc-input-…`).
    - Terminals scroll back (`TermSource.scrollBy`); typing returns to the live screen.
    - The `sshTrust` extra, once passed, holds for later starts without it.
  - New check `check-input.py` (C-5, PASS on the emulator):
    - A terminal (tmux over SSH) 20° to the left and a VNC desktop 20° to the right. The golden recording is held at steps 270 (head about 25° left), 390 (about 26° right) and 0 (ahead).
    - Focus: left, still left when ahead, right, still right when ahead, left again.
    - Typed with `adb shell input`:
      - In the terminal: `echo abc`, three left arrows, `X`, Enter gives `Xabc`. `garbage`, then Ctrl+U, then `echo cleared` gives `cleared` with no trace of `garbage`.
      - On the VNC desktop: `hello desk` reaches an xterm's file, and nothing typed there reached the terminal.
    - The trackpad: a 100×50 px drag moves the VNC pointer from 960,540 to 1163,641 (gain 2). Dragging left past the monitor's edge hands focus to the terminal.
    - A screenshot shows the outline on the VNC screen.
  - Findings while testing:
    - `uiautomator dump` never finds the activity idle (its status refreshes twice a second). The check reads the trackpad's bounds from `dumpsys activity top` instead.
    - Every start without `sshTrust` counted as a change of trust and restarted the terminals.
    - The render comparison found a crash (5.7's code): closing a terminal whose host was unreachable interrupted its thread in `SshHost.connection`, and the `InterruptedException` ended the app. A config change while a host is down does that. Fixed, with a test; `compare-render.py` then passed every case exactly or within 1 level.
  - Tests:
    - Android: 226 JVM (+13: `FocusTest`, `TermKeysTest`), 154 Android host (+13), app 44 (+6: `InputRouterTest`, and closing a hub while it waits), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, the 2.5 recordings, and a mouse with the phone for the captured-mouse path.
    - Agent: 5.9 (phone UI), 5.10 (Keystore secrets), or 1.12.
- **[v1.27]** As of 2026-12-27 (same session, continued):
  - CI for v1.26 was green on all three jobs.
  - Done: 5.10, Keystore-backed secrets (`dev.arcdesk.app.secrets`).
    - `KeystoreCipher`: AES-256-GCM with a key made in the Android Keystore, which never leaves it. The Keystore picks each IV.
    - `SecretStore`: each secret encrypted in its own file under `files/secrets`, named by the hex of its name. Values come back as bytes or a char array the caller wipes. Deleted files are overwritten first.
    - `SecureSshKeyStorage` replaces 5.7's `FileSshKeyStorage`: private keys go into the store, the public side stays as properties. Keys 5.7 left unencrypted are moved in on first use and their files wiped.
    - The service:
      - gives VNC hosts their password (`vnc-password:<host>`);
      - logs a terminal in with its host's password (`ssh-password:<host>`) when one is stored, else with the app's key and its passphrase, if any;
      - shows the secrets' names and counts, never their values, in the status (`secrets count= names= imported= migrated=`). Errors show the exception's class only.
    - Until the phone UI asks for passwords (5.9), a debug build takes secrets in from `files/secrets-import` (`name=value` lines, written with `adb shell run-as`), then wipes and deletes it.
    - The config holds no secrets, so exports can't leak one; backups were already off (5.1).
    - Not built: biometric unlock, which needs a prompt in the phone UI.
  - New check `check-secrets.py` (PASS on the emulator):
    - Fresh random secrets: the VNC test desktop with a VNC password, and the SSH test server with a password and an Ed25519 key from `ssh-keygen`.
    - The app's data and Keystore key are cleared (`pm clear`). The key is left in 5.7's unencrypted form, and both passwords in an import file.
    - First start: the desktop and both terminals connect. sshd logs one password and one public-key login with the key's fingerprint. Status: 3 secrets, 2 imported, 1 migrated. No file the app keeps holds a password or any line of the key in plaintext; no `.key` or import file is left.
    - After a restart: all three connect again from the store (0 imported, 0 migrated).
    - `bmgr backupnow` says "Backup is not allowed" (the backup manager is switched on just for this and restored).
    - No secret appears in about 96,000 lines of logcat (all buffers) or in the status.
  - Findings while testing:
    - `pm clear` revokes the notification permission. The activity then asks for it, and the request sits on top of everything that follows: the restart's `am start` reached it and was lost. The check grants the permission after clearing, and restarts with `am start -S`.
    - The backup manager is off on the emulator; `bmgr` needs it on to say what it would do.
  - Tests:
    - Android: 226 JVM, 154 Android host, app 49 (+5: `SecretStoreTest`; `TermHubTest`'s key half moved there), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, the 2.5 recordings, and a mouse with the phone for the captured-mouse path.
    - Agent: 5.9 (phone UI, including asking for passwords and new host keys), 5.11 (discovery), or 1.12.
- **[v1.28]** As of 2026-12-27 (same session, continued):
  - CI for v1.27 was green on all three jobs.
  - Done: 5.9, the phone UI.
    - Core `Panel.kt`:
      - `Slider`, and the panel's fields with the desktop panel's ranges and steps: seven for a screen (with `enabled`, every screen field of index R§17), and seven tracking and optics settings (`ipd_mm` added).
      - `ConfigChange`: whether a new config can be taken live, needs the screens rebuilt, or needs connections remade. Remote screens are compared by index and pixels, since connections are kept per screen index and a VNC server is asked for sizes when one opens.
      - `RoomMap`: the desktop panel's top view (points, pick, drag that keeps apparent size, pinch).
    - The renderer takes a live config on the next frame (`ScreensDrawer.update`, `SceneRenderer.updateConfig`). So do the input router's gaze screens and the bridge's pose settings; a mode change recenters, as on the desktop.
    - The service:
      - `applyConfig` applies edits live, rebuilds the screens, or reconnects, then saves `config.json` atomically 300 ms later (and before any start command reloads it).
      - Also `recenter`, `hidden`, `headYaw`, host states, `trustHostKey`, `setPassword`.
      - Status lines `panel`, `settings` and `screen=<i>`.
    - The activity has four tabs: Panel (`PanelView`, `RoomMapView`, `SliderRow`), Trackpad, Hosts (`HostsView`), Status.
      - It uses a dark theme, and resizes for the soft keyboard.
      - Keys go to the phone's own text fields when one has focus.
      - Test extras: `tab`, `uiShow` (scroll a tagged view into sight), `uiDump` (`files/ui.txt`: each tagged view's place on screen).
  - New check `check-panel.py` (PASS on the emulator; it clears the app's data):
    - Three test-pattern screens, held still so the picture changes only with an edit. Each edit is made by tapping the real views. It must show in the service's config, change the glasses' picture, and not rebuild the screens (shown once, a live edit counted).
    - Screen fields on the centre screen, each set and then set back:
      - yaw 0 → 36 and pitch 0 → 24 (picture change 2.2 and 45.0; the screen leaves the view);
      - roll → 12 (29.8), distance → 2.72 m (39.2), width → 2.16 m (40.8);
      - curvature → 0.2 (8.3), opacity → 0.82 (8.1);
      - Shown off and on again (45.0 each).
    - Settings:
      - field of view → 58° (40.2) and sharpen → 0.5 (0.8);
      - prediction, follow threshold and speed, jitter and IPD reach the config. They can't be seen without head motion or a stereo display.
    - Mode, stereo, and hiding (picture mean 35.5 → 0 → 35.5).
    - Room map: a screen dragged to 25° left, 2.5 m: yaw −25, distance 2.49, width 1.0 → 1.56, the same apparent size.
    - Rename, add and remove rebuild the screens (3 rebuilds).
    - After a restart: the same screens, settings and picture (difference 0.000).
    - Hosts, with Docker:
      - The new ed25519 host key is trusted with a tap and kept in `known_hosts`.
      - The app key isn't authorised, so the login fails; then SSH and VNC passwords typed into the tab connect both (sshd: password logins).
      - A host is added with the form and removed. No password appears in the status, the config or logcat.
  - Findings while testing:
    - Rebuilding the editor while a text field was losing focus removed views during drawing, and the app crashed. Rebuilds are now posted.
    - The soft keyboard covered the host form: the app draws edge to edge (target SDK 37) and wasn't taking the keyboard's insets. A tap meant for a field landed on the keyboard's suggestion strip. The activity now resizes and pads for it.
    - A tap on a slider within its thumb's width doesn't move it (Android keeps the thumb under the finger). The check moves each slider at least a fifth of its range.
    - The map drag rounded width at each move, and the rounding added up (1.47 instead of 1.56). Each move now starts from the screen as it was when grabbed.
    - The default tab is now the panel, so `check-input.py` picks the Trackpad tab.
    - A password that `check-panel.py` stored for host `box` made `check-input.py` fail later: a terminal tries its host's stored password before the app's key, and doesn't fall back. `check-input.py` and `check-term.py` now clear the app's data first, as the other checks do. Trying the key after a refused password is left for later.
  - Re-run on this build: `check-input.py` PASS (pointer 1157,638), `check-term.py` PASS (flood 58.9 fps), `compare-render.py` PASS on every case.
  - Tests:
    - Android: 231 JVM (+5: `PanelTest`), 159 Android host (+5), app 52 (+3: `PanelViewTest`), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, the 2.5 recordings, and a mouse with the phone for the captured-mouse path.
    - Agent: 5.11 (discovery and Wake-on-LAN), 5.12 (the glasses' USB driver against fakes), or 1.12.
- **[v1.29]** As of 2026-12-27 (same session, continued):
  - CI for v1.28 was green on all three jobs.
  - Done: 5.11, discovery and Wake-on-LAN.
    - App `net/Discovery`: `NsdManager` looks for `_rfb._tcp` and `_ssh._tcp` and resolves each service found. It uses `registerServiceInfoCallback` from Android 14, and one `resolveService` at a time before that.
      - The service looks only while the Hosts tab refreshes: each refresh extends the search by 3 s.
      - The tab lists servers that aren't saved hosts yet. Add opens the host form filled in (id from the name, kind, address, port).
    - Core `net/WakeOnLan`: parses a MAC address, builds the magic packet, and sends it by UDP port 9 to the broadcast addresses and the host's own address.
      - The VNC and terminal hubs take a `beforeConnect` hook. The service sends a host's packet before each attempt, at most every 10 s per host; the Wake button sends one at any time.
      - The host form has a MAC field. The config check reports a bad `wol_mac`.
    - Status lines: `wol host= mac= sent=`, `discovery running=`, and `found type= kind= name= address= port=`.
  - New check `check-discovery.py` (PASS on the emulator):
    - In the emulator, the app's mDNS queries reach the Mac's Bonjour and its answers come back. What the emulator announces doesn't get out, so the app's own advertisement was never seen and the check advertises from the Mac instead. `dns-sd -P` advertises a test VNC server at 10.0.2.2; the Docker server behind it listens on 127.0.0.1 only.
    - Found and resolved 1.4 s after the Hosts tab opened. The Mac's own Screen Sharing (already on; this session didn't change it) was listed too, at its network address 192.168.0.101:5900. That is the done-when.
    - Add filled in the form: id `arcdesk-check-<random>`, vnc, 10.0.2.2, 5999. The host was saved with the MAC typed in, and the found row went away.
    - A password typed in, then a screen pointed at the host on the panel: it connected. A UDP listener on the Mac's port 9 caught the magic packet (the right bytes) before the connection, and again from the Wake button.
    - Discovery stopped after the tab was left. After a restart the host connected again, with a packet first.
  - Also fixed:
    - On the Hosts tab, the four buttons under a host wrapped "Remove" letter by letter; they now share the row. A password field's hint was monospaced. The keyboard now closes after a save, and after Enter in a panel field.
    - `check-panel.py` compared the restarted picture too early: frames are counted before the emulator shows the presentation (its window fades in). It now waits up to 10 s for the picture. The restarted picture differs by 0.000.
  - Re-run on this build: `check-panel.py` PASS (with hosts), `check-vnc.py` PASS (texture CRCs equal), `check-term.py` PASS.
  - Tests:
    - Android: 234 JVM (+3: `WakeOnLanTest`), 162 Android host (+3), app 52, 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi (also to see discovery on a real network), the 2.5 recordings, and a mouse with the phone for the captured-mouse path.
    - Agent: 5.12 (the glasses' USB driver against fakes), or 1.12.
- **[v1.30]** As of 2026-12-27 (same session, continued):
  - CI for v1.29 was green on all three jobs.
  - Done: 5.12, the glasses' USB driver (L0 and L1) against fakes.
    - Core `usb/`:
      - `UsbBus` and `UsbLink`: the USB host the driver needs (devices, permission, open, claim, transfers, control transfers), on an injectable clock.
      - `GlassesProtocol`: RayNeo, and XREAL (experimental), over the existing parsers.
      - `UsbGlassesTracker`, a `HeadTracker`: L0, then the L1 alternatives (claim again and re-request; other interfaces; `GET_REPORT` polling; putting short reads back together). It keeps the failures met (F1 to F6) with notes and a status line.
    - App:
      - `usb/AndroidUsb` over `UsbManager`: the permission answer comes by a broadcast to the app only, with a mutable, explicit `PendingIntent`.
      - The device filter (VIDs `0x1BBB` and `0x3318`) on the activity, which starts the glasses when Android opens it for them.
      - `BridgeSteering` became `LiveSteering`, for any tracker. The service reads the sensor while the config's `tracker` allows, follows it once frames come in, and maps the glasses' buttons through `buttons`.
    - Correction found while porting: the core's RayNeo command and notification values weren't the desktop driver's. The "2D" command was the desktop's 3D. They now match, and `ProtocolParityTest` reads `rayneo.py` to keep them so. Nothing had sent them yet.
  - Tests against fakes (`UsbGlassesTrackerTest`, 15; virtual time, so they take 0.2 s):
    - The fakes stream frames made from the captured RayNeo frame, numbered, so each sample is checked as one whole frame, in order, with the right dt.
    - L0: interrupt reads at 500 Hz; commands on the OUT endpoint, or by `SET_REPORT` without one; device info read back. Stopping sends IMU off, releases and closes.
    - F1: no device is reported, and glasses plugged in later are picked up.
    - F2: reads that fail right after the claim lead to claim-again, then `GET_REPORT` polling at 500 Hz with no frame missed (L1).
    - F3: a refused claim, or a device that can't be opened, is reported; the glasses are taken once let go.
    - F4: a sensor that wants asking again (claim, IMU on, re-request), and a sensor on another interface, both stream at L1. One that never starts is reported after every alternative.
    - F5: pieces of 32 and 20 bytes, with and without lost pieces, give only whole frames.
    - F6: a refusal is asked once per plug-in; a permission lost on replug is noted; the app can ask again.
    - Also: unplugged mid-stream and found again; a sensor gone quiet is poked, then reopened after 5 s; XREAL streams from interface 3 at 1 kHz.
  - App tests (`AndroidUsbTest`, 3, Robolectric): `UsbDevice` descriptors (built by reflection) as the driver sees them, the permission broadcast, and the service going from F1 to probing the glasses once they appear.
  - On the emulator, which has the glasses' video but no USB: the status says `usbFailures=F1`. That is F1 as the ladder defines it.
  - Finding: status readers merge every line's keys and keep the first, so the first USB status line's `frames=0` hid the renderer's frames, and three checks failed. The USB keys now all start with `usb`.
  - Also fixed: `check-panel.py` took its last picture while the rebuilt presentation was still fading in (0.123 off). It now waits for the picture to hold.
  - Re-run on this build: `compare-render.py` PASS, `check-panel.py` PASS, `check-bridge.py` PASS (simulator; the refactored steering).
  - Tests:
    - Android: 251 JVM (+17: the USB driver and protocol parity), 162 Android host, app 55 (+3), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: C-4 (glasses on the Mac), the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone. Then 7.1: this driver on the XP8 with the glasses. It needs the adapter that passes video and USB data (Q-6).
    - Agent: 1.12 (slow turns taken for gyro bias), or phase 6 work that needs no phone.
- **[v1.31]** As of 2026-12-27 (same session, continued):
  - CI for v1.30 was green on all three jobs.
  - Done: 6.1, the Glasses USB Probe (S11).
    - Core `usb/UsbProbe`: the app's driver run once, down the ladder.
      - It stops once streaming has been measured for 3 s, at a failure, after 3 s without glasses, or after 30 s without a permission answer.
      - It turns the sensor off and lets go at the end.
      - The driver now keeps a list of its tries for this.
    - The report, as JSON and as text, gives:
      - the result, the rung, method and interface, and the rate;
      - each failure F1 to F6 with its note;
      - every try with its outcome and counts;
      - Shizuku and root (L2, only detected);
      - what to try next (index 26.3);
      - every USB device's interfaces and endpoints.
    - App: "Probe the glasses" and "Share report" on the Status tab.
      - The service lets go of the glasses during the probe and takes them back after, even if the probe fails.
      - The report shows on the tab and is kept in the app's files.
      - Sharing sends the text with the JSON after it through Android's share sheet.
      - The `probe` extra runs it too.
  - Tests:
    - `UsbProbeTest`, 9, on fake devices: L0 at 500 Hz, the F1 to F6 cases (F3 twice), and XREAL at 1 kHz. Each checks the result, the tries in order with their outcome, the advice, the JSON read back, and the text line by line. The L0 run also checks that the glasses are left off and let go.
    - App: a Robolectric test that the service lets go and takes the glasses back, and of the files and share intent.
  - `check-probe.py` on the emulator (video, no USB): PASS.
    - The report says "no glasses" with F1 in 3.0 s and describes this phone as `getprop` does. Shizuku and root match what the phone has.
    - The service let go and read again; the glasses' picture was unchanged (0.000).
    - The share sheet opened with the report, and Back returned to the app. The `probe` extra ran a second probe.
    - Its first runs failed on two things in the check itself: the focus of the glasses' display hid the share sheet's, and a black picture counted as settled. Both are fixed.
  - Re-run on this build: `compare-render.py` PASS, `check-panel.py` PASS.
  - Tests:
    - Android: 260 JVM (+9), 162 Android host, app 56 (+1), 102 fuzz seed replays.
    - Python: 37.
  - Next:
    - With the user: the probe on the XP8 with the glasses (7.1). It answers S1 in one tap, and the report can be pasted here. Also C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: 1.12 (slow turns taken for gyro bias), 6.5 (the L4 dongle study, on paper), or 6.4 (the webcam head pose on the Mac).
- **[v1.32]** As of 2026-12-27 (same session, continued):
  - CI for v1.31 was green on all three jobs.
  - Done: 1.12, slow turns taken for gyro bias.
    - Measured first: the sweep joined at eight points, mid-turn and at the slow ends, was off by 26° to 72° over 30 s, with 0.8 to 2.6°/s taken as bias. That is worse than the 11 s figures in 1.12.
    - Cause: the slow part of the sweep is where the turn slows to go back, so the rate changes (about 3°/s² there). Rest detection compared samples with a low-pass value, which lags a ramp by less than its 2°/s limit, so the slowing was taken for rest.
    - Fix, in `fusion.py` and `Fusion.kt` alike: a rest window counts only if its two halves agree within 0.3°/s. A head at rest reads a constant, the bias.
    - Neither proposal in 1.12 was used:
      - A bound on the first estimate would need the RayNeo's real bias. A bound below it would leave the bias unlearned.
      - Taking the first estimate only at startup would leave a bias above the step limit (0.6°/s) unlearned whenever tracking starts in motion.
    - Results, desktop and app alike:
      - The sweep joined at all eight points stays within 0.02° over 30 s.
      - When the head stops after the sweep, the true bias (0.4, -0.3, 0.2 °/s) is learned.
      - A gyro with 0.5°/s noise per sample still learns at rest.
      - The golden files come out byte-identical.
      - With the check disabled, the Kotlin test fails with the desktop's exact numbers (67.24°, the same bias).
    - On the emulator: `check-bridge.py --tracker sim:sweep --seconds 30` PASS. The app's view against the simulator: median 0.0°, p95 0.12°, over 51.7° of rotation. 5.5 had measured 13.5° median.
    - Still open: a turn at a truly constant rate under 4°/s can't be told from bias by a gyro, and the accelerometer can't see yaw. The step limit keeps later estimates within 0.6°/s of the first.
  - Tests:
    - Android: 262 JVM (+2), 164 Android host (+2; the same two common tests), app 56, 102 fuzz seed replays.
    - Python: 47 (+10).
  - Next:
    - With the user: the probe on the XP8 with the glasses (7.1), C-4, the XP8 on Wi-Fi, the 2.5 recordings (they would also give the RayNeo's bias at rest), a mouse with the phone.
    - Agent: 6.5 (the L4 dongle study, on paper) or 6.4 (the webcam head pose on the Mac).
- **[v1.33]** As of 2026-12-27 (same session, continued):
  - CI:
    - v1.31: the Android and Python jobs were green. Its Docker job was cancelled by the v1.32 push, because the workflow cancels a branch's runs in progress. The v1.32 run, which includes v1.31's code, covers it.
    - v1.32: see the next snapshot.
  - Done: 6.5, the L4 dongle design study, `Plans/arcdesk-l4-dongle-study-v1.0.md`, linked from index 26.4 and S14.
    - Board: a straight passthrough, plug to receptacle, pin to pin.
      - It needs no mux, redriver or PD controller, because the phone and the glasses still negotiate Alt Mode end to end.
      - Generic breakouts suit only the bench test (G1). Our own 4-layer controlled-impedance board is the real one. Active redrivers only if it fails after two revisions.
      - The user's pass-through charging adapter (Q-6) is worth a look during 7.6.
    - MCU: the ESP32-S3.
      - It has a full-speed host in hardware and Bluetooth LE built in, and F1 leaves only the radio.
      - The RP2350 (Pico 2 W) with PIO-USB is the alternative if a USB serial link to the phone is wanted. Its PIO-USB is reported to conflict with the Pico W radio driver unless TinyUSB starts first.
    - Link: Bluetooth LE with `.adim` frames, the same client as L5.
      - It needs 17 KB/s at 500 Hz.
      - Android's high priority usually gives 11.25 to 15 ms intervals, so it adds about 6 to 15 ms.
      - 1 kHz XREAL needs 2 notifications per connection event, or 500 Hz, or tighter packing.
    - Go/no-go gates G1 to G6, cheapest first. G1 (full-speed streaming on a development board, about $15, no video) and G2 (the phone loses no USB audio) come before any board.
    - Cost: about $10 to $20 a prototype unit, $6 to $10 at 100 units (estimates). D13 stands.
    - New open questions, answered by hardware the user has: does the glasses' sensor stream at full speed (G1), and does their audio go over USB (G2; the probe's device list on the XP8 shows it).
  - Tests unchanged: Android 262 JVM, 164 Android host, app 56; Python 47.
  - Next:
    - With the user: the probe on the XP8 with the glasses (7.1), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: 6.4 (webcam head pose on the Mac) needs the camera and the user wearing the glasses, so it waits for the user. Otherwise phase 9 work that needs no phone (9.2 web screens, 9.5 PDF screen).
- **[v1.34]** As of 2026-12-27 (same session, continued):
  - CI: v1.32 green on all three jobs, the Docker job included, which covers v1.31's code too. v1.33: see the next snapshot.
  - Done: 9.2, web screens.
    - `web:<url>` screens are built: a WebView in a `Presentation` on a virtual display the app owns. The display renders into the screen's `SurfaceTexture`, so the page reaches the glasses with no copy.
      - The display is private, so the glasses' display chooser never picks it.
      - 160 dpi lays a 1920-pixel screen out as a 1920-pixel desktop page.
      - The page outlives rebuilds of the glasses' picture, which only hand the display a new Surface.
      - A change of address reloads it: `ConfigChange` now counts web sources as connections. Before, a switch to `web:` would have been a live edit, with nothing rebuilt.
    - Input (`WebTarget`):
      - The left button taps as a finger; the pointer hovers as a mouse; the wheel scrolls.
      - Keys go to the page except Back and volume. Alt+Left and Alt+Right go back and forward.
      - Typed text is inserted into the focused field.
      - The pointer is drawn as a local arrow, through the same cursor overlay as VNC, now offered by `SurfaceTextureSource`.
    - The trackpad also takes a mouse's wheel without capturing the mouse.
    - Cleartext HTTP is allowed for intranet and local pages.
  - Tests: `WebTargetTest` (7: tap, hover and cursor, drag, wheel, keys and the phone's keys, history, text) and a `ConfigChange` case.
  - `check-web.py` on the emulator: PASS. A test site served from the Mac's loopback reports in its page title what it received.
    - The page shows on the glasses.
    - A trackpad tap clicked at (960, 540), the pointer's start.
    - "hello desk" typed on the phone went into the focused field; F2 reached the page.
    - A 50×25 drag then a tap clicked at (1060, 590), gain 2 (within 3 px wanted).
    - The wheel scrolled 192 px for 3 notches down and back to 128 px for 1 up.
    - A link navigated, and Alt+Left went back.
    - Rebuilding the glasses' picture kept the page: the same address and no new load.
    - The done-when ("a web page can be browsed with the trackpad and keyboard") is met.
  - Re-run: `compare-render.py` PASS (all 8 layouts match the desktop), `check-panel.py` PASS (after a restart the same picture, 0.000). A second `check-web.py` run passed too (the drag clicked at 1057, 588). Not re-run: `check-input.py`, which needs Docker. The trackpad change only adds the wheel without capture.
  - Tests: Android 262 JVM, 164 Android host, app 63 (+7); Python 47.
  - Next:
    - With the user: the probe on the XP8 with the glasses (7.1), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: 9.5 (PDF screen, on the same virtual-display path), 9.3 (video screens), or 9.4 (workspaces).
- **[v1.35]** As of 2026-12-27 (same session, continued):
  - CI: v1.33 and v1.34 green on all three jobs.
  - Done: 9.5, the PDF screen.
    - `pdf:<uri>` screens: content://, http(s), file:// or a path. `PdfRenderer` draws pages into bitmaps on one thread, and another draws them onto the screen's `SurfaceTexture`. No virtual display was needed, unlike the plan's note in v1.34.
    - Core `PdfLayout`: pages fit to the screen's width at zoom 1, stacked; scrolling, page steps, zoom about the pointer (0.25 to 4), fit-page. A page over 12 MP is rendered only around what shows.
    - `PdfTarget`: the wheel (96 px a notch), a drag with the button, Page Up/Down and Space, arrows (Left/Right turn pages), Home/End, + - 0 P.
    - The panel's "PDF…" button opens the system picker and keeps the read grant.
    - `ConfigChange` counts PDF sources as connections.
  - Why the default size reads well: fit to width, 11 pt Helvetica's x-height on the default screen (1.0 m at 1.6 m) is about 18 texture px, 19.6 arcmin (0.33°). That is above the critical print size of about 0.2°, where reading speed stops depending on print size.
  - `check-pdf.py` on the emulator: PASS, with a three-page PDF written by the check.
    - Measured on the glasses' picture, 11 pt text's x-height is 15 display px (15.3 expected from the square) = 19.3 arcmin (0.32°). The ink is black on white paper, and the page fills the screen's width.
    - The wheel scrolled 288 then 192 px. Page Down went 972 px; Right turned to page 2 (red block on the picture); End to page 3 (green block); Home back.
    - + zoomed 1.25 (the square measured 1.246× as big); 0 came back to 1.00; P showed the whole page (zoom 0.43).
    - Rebuilding the glasses' picture kept page 2 at 2501 px, with no new render and the same picture (0.000).
    - A PDF picked from Downloads through the system picker opened (content://), and opened again after a force-stop: the grant is kept.
    - The first page renders in 150 to 210 ms.
    - The done-when ("a PDF reads well at the default size") is met.
  - Found and fixed, earlier than 9.5: the first navigation key after a touch was lost, on every screen.
    - Cause: in touch mode with nothing focused, Android spends the first arrow, Page Up/Down, Home/End, Tab, Space or Enter on leaving touch mode, before the activity sees it. So with a keyboard, the first Enter after touching the trackpad never reached a terminal.
    - Fix: a 1 px view holds focus whenever nothing else does.
    - `check-pdf.py` now checks Page Down straight after the wheel and Space straight after a trackpad tap.
  - Also fixed:
    - The trackpad is focusable in touch mode. "Capture mouse" focuses it after a tap, which failed before. It is still untried with a real mouse.
    - The web status line's keys are prefixed. Its `frames=` had shadowed the renderer's, so `check-web.py`'s wait for the rebuilt picture read the web page's counter instead.
    - A picked PDF reached the activity before its service binding connected, so the edit was lost. It is now held until the binding connects.
  - Re-run on the final build, all PASS:
    - `check-web.py`, `compare-render.py` (all 8 layouts match), `check-panel.py` (0.000 after a restart) and `check-probe.py`.
    - `check-input.py` with Docker (Docker stopped afterwards): typing on the VNC desktop and in a terminal, the drag, and the hand-off between screens.
  - Tests: `PdfLayoutTest` (8, on the JVM and Android host), `PdfTargetTest` (5), source parsing and `ConfigChange` cases. Android 270 JVM, 172 Android host, app 68; Python 47.
  - Next:
    - With the user: the probe on the XP8 with the glasses (7.1), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone (now also mouse capture's focus).
    - Agent: 9.3 (video screens, Media3: a new dependency), then 9.4 (workspaces, which wants 9.3).
- **[v1.36]** As of 2026-12-27 (same session, continued):
  - CI: v1.35 green on all three jobs.
  - Done, the `PF` part of 9.3, video screens.
    - `video:<uri>` screens: the platform `MediaPlayer` decodes into the screen's `SurfaceTexture`. It plays across rebuilds and loops.
      - Not Media3, a deviation from the task's wording: Media3 brings AndroidX and Guava, and the decoder path is the same. Media3 stays the choice for adaptive streaming.
    - `VideoTarget`: a click, Space or K plays and pauses; arrows, J/L and the wheel seek; Home and 0–9 jump; M mutes.
    - The panel's picker ("File…") takes PDFs and videos.
    - `ConfigChange` counts video sources as connections.
  - Found and fixed: after a rebuild of the glasses' picture the video froze. The player made a new decoder for the new Surface but didn't start it. A seek to the current position now follows a new Surface.
  - `check-video.py` on the emulator with `--measure-only`: PASS at 1080p60 (picker included) and at 720p30.
    - It plays, and the picture moves on the glasses, upright with the colours right.
    - Space paused (the position held still) and played. Home went to 0.3–0.7 s, Right +5 s to a keyframe, 5 to 6.0 s. M muted and unmuted. A trackpad click paused and played.
    - A rebuild kept it playing: presentations 1 → 2, the position going on.
    - A video picked from Downloads played over content://.
  - Frame rate on the emulator (not held at these rates):

    | Clip | Renderer | Shown of the clip's | Dropped |
    |---|---|---|---|
    | 720p30 | 55–59 fps | 30/s of 30 | 0 |
    | 1080p30 | 47 fps | 29/s of 30 | 0 |
    | 1080p60 | 28 fps | 18–20/s of 60 | 120–155 in 6 s |

    - With the screens hidden, so nothing is drawn, 1080p60 still held the renderer at 28 fps. The latch cost about 4 ms a frame, 7.6% of the GL thread, and the guest's CPUs were 400% idle.
    - So the limit is the emulator's decoding on its host, not the drawing path.
    - The emulator, up all day, is short of memory (1.2 GB of 1.5 GB swap used), and its 720p30 numbers fell over the session (59.3, 57.9, 55.2 fps).
    - The done-when, 1080p60 without dropping the glasses' frame rate, is judged on the XP8: `check-video.py` without `--measure-only` gates at 58.5 fps, 95% of frames shown and at most 1% dropped.
  - Checks made stricter: the rebuild steps of `check-web.py`, `check-pdf.py` and `check-video.py` now confirm that a rebuild happened (`shows=` went up). The `am start` they use rebuilds only when a test extra changes. They each did rebuild before, but nothing checked it. All three PASS.
  - Tests: `VideoTargetTest` (4) and a `ConfigChange` case. Android 270 JVM, 172 Android host, app 72; Python 47.
  - Next:
    - With the user: the probe and `check-video.py` on the XP8 with the glasses (7.1, the `HW` part of 9.3), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: 9.4 (workspaces).
- **[v1.37]** As of 2026-12-27 (same session, continued):
  - CI: v1.36 green on all three jobs.
  - Done, the `PF` part of 9.1, the phone mirror.
    - A `mirror` screen waits until the user consents. The panel's "Show the phone's screen" button opens the system's dialog.
    - The service then claims the `mediaProjection` foreground type and makes one virtual display. It renders straight into the screen's `SurfaceTexture`, with no copy.
    - A rebuild reuses the display without asking again.
    - Stopping from the status bar, or removing the screen, ends the capture and drops the foreground type.
  - Found and fixed: the mirror's virtual display is a presentation display bigger than the glasses (1080×2400 against 1920×1080). So a rebuild of the glasses' picture moved it onto that display, feeding it back into itself.
    - The display chooser now skips the app's own displays (`arcdesk-`).
    - A new `DisplayChooserTest` case covers it, and `check-mirror.py` checks which display the picture is on.
  - `check-mirror.py` on the emulator: PASS.
    - Before consent the screen waits. After consent it captures, with the foreground types 0x30 (connected device and media projection).
    - The glasses show the phone: the screen's part of the picture correlates 0.971 with a screenshot of the phone.
    - It follows the phone: after a tab change, 0.926 with the new screenshot and 0.308 with the old.
    - No copy: the source is external with 0 MB uploaded.
    - A rebuild keeps capturing without asking again, and the picture stays on the glasses' display.
    - Stopping from the status bar chip stops the mirror. The glasses go on (52–59 fps across runs on the memory-starved emulator), the foreground type is back to 0x10, and the button asks again.
    - Removing the screen ends the capture.
  - Still to do: the mirror on the XP8 with the glasses (the `HW` part: its consent dialog and frame rate). Secure windows (`FLAG_SECURE`) show black, and audio isn't captured.
  - Tests: Android 270 JVM, 172 Android host, app 73; Python 47.
  - Next:
    - With the user: the probe, `check-video.py` and `check-mirror.py` on the XP8 with the glasses (7.1, the `HW` parts of 9.1 and 9.3), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: 9.4 (workspaces).
- **[v1.38]** As of 2026-12-27 (same session, continued):
  - CI: v1.37 green on all three jobs.
  - Done: 9.4, workspaces.
    - The panel has one button per saved workspace. One tap opens it: its screens, every field (sources and placement), and its mode.
      - The connections for the new sources are made, and those no longer needed are closed.
      - The open workspace is highlighted, and given in the status (`workspace=`).
    - A name field with Save (the current layout under that name) and Remove. Core `Config.saveWorkspace`, `removeWorkspace` and `currentWorkspace`.
  - Found and fixed: a screen's source changed in place, with the same name and size, to one that isn't a connection (`test` → `mirror`) counted as a live edit. So the mirror screen was never made.
    - A workspace whose screens differ from the current ones only in such sources would have hit the same thing.
    - Any source change now rebuilds the screens.
  - `check-workspace.py` (Docker VNC and SSH servers, a page served from the Mac): PASS.
    - The app starts on "Reading" (one test screen), shown as open.
    - One tap on "Desk": its five screens came back where the workspace has them.
      - The VNC server made three monitors (5760×1080), and each screen updated.
      - The SSH terminal's shell ran, and the page loaded.
      - 9.8 s after the tap on a cold start: screens 1.1 s, VNC and the page 4.6 s, SSH 9.8 s.
    - One tap on "Reading" closed the connections (0.5 s). "Desk" again: back in 1.9 s.
    - A layout saved under a name typed into the field ("Mine") was kept in the config.
    - After a restart "Desk" was still open and connected (9.2 s).
    - The slow part of a cold start is the SSH connection: about 6.5 s "Connecting", against under 2 s warm. That points to first-use loading of sshj and BouncyCastle on this memory-starved emulator. To measure on the XP8.
  - Rechecked on this build: `check-panel.py` with Docker (Hosts included), `check-mirror.py` and `check-pdf.py` PASS.
  - Tests: `ConfigModelTest` workspaces, a `PanelViewTest` case, a `ConfigChange` case. Android 271 JVM, 173 Android host, app 74; Python 47.
  - Next:
    - With the user: the probe, `check-video.py` and `check-mirror.py` on the XP8 with the glasses (7.1, the `HW` parts of 9.1 and 9.3), C-4, the XP8 on Wi-Fi, the 2.5 recordings, a mouse with the phone.
    - Agent: the next open task with no hardware need.
- **[v1.39]** As of 2026-12-27 (same session, continued):
  - CI: v1.38 green on all three jobs.
  - Done, the X11 part of 11.1: `arcdesk host`.
    - It makes the config's or a preset's virtual screens as virtual displays with no glasses attached, and captures nothing.
    - It prints the layout, and writes it as JSON with `--json` for 11.2: each display's place on the desktop and its screen's place in the room.
    - Ctrl+C, SIGTERM, SIGHUP or `--run-for` put everything back.
    - `LinuxDisplays.create_virtual` and `MacDisplays.create_virtual` reuse the desktop's code.
  - Checked in the Linux test image (Xorg with the dummy driver, as root). `tests/test_host_x11.py` gives 4 PASS:
    - The triple preset made `ArcDesk-1` to `-3` at x 1920, 3840 and 5760, beside the 1920×1080 output and in yaw order, on a 7680×1080 desktop. The JSON matched.
    - A timed run, SIGTERM and Ctrl+C each put it back to 1920×1080 with no ArcDesk monitors.
    - After a kill -9, the monitors stayed, and `arcdesk restore` removed them.
    - CI's Desktop job now runs these in the image.
    - The existing `arcdesk run` X11 test still passes (its monitor made and the layout restored).
  - `tests/test_host.py` (3, any platform): the layout, and that a failure or a signal puts the displays back and restores the old signal handler.
  - Not done: the macOS run. It adds three `CGVirtualDisplay`s to the Mac and moves windows (they come back on exit), so it waits for the user's go-ahead, as 2.4 does.
  - Tests: Python 54 (4 need the X11 image and skip elsewhere); Android unchanged.
  - Next:
    - With the user: `arcdesk host --preset triple` on the Mac (11.1's macOS part); the XP8 checks as before.
    - Agent: 11.2 (`GET /api/host`), then 11.4 (Linux X11 serving).
- **[v1.40]** As of 2026-12-27 (same session, continued):
  - CI: v1.39 green on all three jobs, the new X11 host step included.
  - Done: 11.2, `GET /api/host`.
    - While `arcdesk host` runs, its control server serves the layout: the displays, a `vnc_port` each (null until 11.3 and 11.4), and where each screen floats.
    - `arcdesk run` answers 404 there.
    - It's under the control server's security model:
      - this machine only, so the phone comes through its SSH tunnel;
      - a foreign Host header refused;
      - no CORS header, and `no-store`;
      - while hosting, no panel and no actions (POSTs get 403 without the header, 405 with it).
    - The server starts before the displays are made, so a busy port changes nothing. It stops with hosting. `--port`, `--no-api`.
  - Found and fixed: `ControlServer.stop()` blocked for ever when the server thread hadn't started, and never released the port. It now shuts down only a running server, then closes the socket.
  - Tests (the done-when):
    - `test_host_api_security`: the layout; 127.0.0.1; no CORS; 403 for a foreign Host on every GET; no panel; 403 or 405 for POSTs.
    - The existing control-server test also checks for 404 when not hosting.
    - `test_a_busy_api_port_changes_nothing`.
    - On X11 in Docker: `GET /api/host` during a real run equals the JSON file, and nothing listens once hosting ends.
  - Tests: Python 56 (4 need the X11 image).
  - Next:
    - With the user: `arcdesk host --preset triple` on the Mac (11.1); the XP8 checks.
    - Agent: 11.4 (Linux X11 serving: a VNC server for each display, filling `vnc_port`).
- **[v1.41]** As of 2026-12-27 (same session, continued):
  - CI: v1.40 green on all three jobs.
  - Done: 11.4, Linux X11 serving.
    - `arcdesk host` on X11 starts one `x11vnc -clip` per display, on 127.0.0.1 only and with no password: the phone's SSH tunnel is the access control.
    - Ports run from 5901 in yaw order (`--vnc-port`, `--no-vnc`). They go in the layout (`vnc_port`, `vnc_host`) and in the printed lines.
    - A taken port or a failed server stops hosting cleanly. Stopping hosting stops the servers. Without x11vnc the displays are made but not served.
  - `test_each_display_is_served_on_its_own_port` in the Linux test image (x11vnc added to it), with a minimal RFB 3.8 client: PASS. This is the done-when, N monitors as N surfaces.
    - The layout from `GET /api/host` gave ports 5911 to 5913 for Left, Center and Right.
    - Each port listened on loopback only (from `/proc/net/tcp` and `tcp6`).
    - Each gave a 1920×1080 desktop named "ArcDesk <name>". Its middle showed that monitor's colour: red, green and blue windows were placed on the three.
    - After SIGTERM the desktop was put back, nothing listened on the ports, and no x11vnc was left.
  - Found and fixed in the test: the timed-run test read `host.json` as soon as the monitors appeared, before it was written. It now waits for the file.
  - Tests: Python 57 (5 need the X11 image; CI runs them).
  - Next:
    - With the user: `arcdesk host --preset triple` on the Mac (11.1), then 2.4 and 11.3 (macOS serving), which need Screen Sharing and the Mac's displays; the XP8 checks.
    - Agent: 11.5 (Mode D on Android: fetch `/api/host` over the SSH tunnel and make the screens), `PF` on the emulator against the Docker host.
- **[v1.42]** As of 2026-12-27 (same session, continued):
  - CI: v1.41 green on all three jobs. The X11 step ran 5 tests, the serving test among them.
  - Done, the `PF` part: 11.5, Mode D on Android.
    - Core:
      - `HostLayout` reads the `/api/host` JSON.
      - `Config.withHostLayout` makes one VNC host per served display: `via_ssh` set to the SSH host, the computer's 127.0.0.1 as its address, the display's port, security none. Each display gets a screen where the layout puts it.
        - The made screens replace the current ones.
        - So do the VNC hosts made by an earlier layout of the same SSH host. Other hosts stay.
      - `HostApi.layout` reads the layout with an HTTP/1.0 GET over a direct-tcpip channel. It times out after 15 s and accepts at most 1 MiB. "Not hosting" and "nothing listening" give clear messages.
    - App:
      - Each SSH host on the Hosts tab has an "Its screens" button.
      - The service fetches in the background and applies the config.
      - The host's line on the Hosts tab says how it went ("connected; its screens: 3 placed", or the reason it failed), and so does `modeD=` in the status.
      - VNC hosts with `via_ssh` now connect through their SSH host's connection: the app now uses 4.8's tunnel.
      - The terminals' hub keeps connections to the SSH hosts that tunnels or Mode D need, even with no terminal.
    - Connections:
      - A changed config keeps the connections of SSH hosts whose settings didn't change: `TermHub` hands them over.
      - New secrets log in again, and connections that failed for good are made again.
      - SSH now starts before VNC on every restart path. Before, the first tunnel attempts used the connection that was about to close, and backed off.
  - `check-host.py` (C-10 on the emulator): PASS.
    - The computer is a new Docker test bed, `android/testinfra/host`: Xorg dummy, ArcDesk from the repo, x11vnc, and OpenSSH with keys only and local forwarding only.
    - It runs `arcdesk host --preset triple`, with red, green and blue filling its displays.
    - Before the computer had the app's key, the status said the login was refused.
    - One tap, with no setup:
      - Left, Center and Right appeared at yaw −38, 0 and 38.
      - Each came over VNC from the computer's 127.0.0.1:5901 to 5903, through the SSH connection; nothing else reaches those ports.
      - Every texture's CRC equals its display's solid colour: the pixels arrive exactly through the tunnel.
      - The config keeps desk-left, desk-center and desk-right, each with `via_ssh` desk.
    - Timing on the emulator:
      - Logged in at 1.9 to 2.4 s, layout applied at 2.4 to 3.4 s, VNC connected at 2.9 to 4.1 s, first pixels at about 4.6 s (five runs).
      - All three 1920×1080 textures were complete only after 21 to 30 s. While uploading them the emulator drew about 5 frames a second (qemu at about 900% CPU).
      - The phone will measure the real time (the `HW` part).
    - With hosting stopped: "nothing answers on the computer's port 7700: is `arcdesk host` running?".
    - With `arcdesk host --preset stack` started instead, one tap gave Top and Bottom, with exact pixels. The hosts became desk, desk-top and desk-bottom: the three made before are gone.
  - Found and fixed in 11.4: hosting again within a minute of the phone being connected said the VNC ports were in use.
    - The old servers' sides of the connections wait in TIME_WAIT. The port check bound without SO_REUSEADDR; x11vnc binds with it.
    - The new test `test_a_port_a_client_was_just_using_is_free_again` fails without the fix.
  - Other checks after the SSH changes:
    - `check-workspace.py` PASS: Desk in 12.8 s cold and 3.0 s warm.
    - `check-term.py` and `check-panel.py` fail only on frame rate and timing; every SSH part passes:
      - check-term: tmux sessions, catch-up, the remembered host key.
      - check-panel: trust, password logins, add and remove, no leaks.
    - ~~The cause is today's machine. The Mac was thermally throttled to 53–62% speed, and a single test screen rendered at 11–16 fps (about 55–60 before).~~ **[v1.46]** Wrong: the emulator ran on SwiftShader. Both pass on the Mac's GPU (v1.46 snapshot).
    - The last commit's build gave the same frame rate (11–13 fps against 12–13). It failed `check-term.py` the same way (3.5 fps, see-through 0).
    - Re-run both when the Mac is cool.
  - Tests: JVM 275, Android host 175, app 77; Python 58 (5 need the X11 image).
  - Next:
    - With the user: the macOS run of `arcdesk host --preset triple` (11.1), then 2.4 and 11.3 (macOS serving). 11.5's `HW` part, on the XP8 against a real computer. The XP8 checks.
    - Agent: re-run `check-term.py` and `check-panel.py` when the Mac is cool. Then a task that needs no hardware.

- **[v1.43]** As of 2026-12-27 (same session, continued):
  - CI: v1.42 green on all three jobs.
  - Done: 11.1's macOS part. The user ran `arcdesk host --preset triple`; two timed runs (`--run-for 90` and `120`) followed during the 2.4 probes.
    - It made ArcDesk Left, Center and Right, 1920×1080 at 60 Hz, in a row above the built-in display (x −1984, −64 and 1856; y −1080). `/api/host` served them, with `vnc_port` null.
    - For the session it un-mirrors the built-in display from the glasses: the built-in becomes main and the glasses sit beside it.
    - Ctrl+C and both timers put everything back each time: the glasses main again, the built-in mirroring them, no ArcDesk displays.
  - Done: 2.4 (spike S4), and the answer is no. Checked on macOS 14.7.6 with Screen Sharing already on, using the new `scripts/probe_screen_sharing.py`:
    - There are no per-display ports.
      - Only 5900 answers, on 127.0.0.1 and on the LAN. That holds before and during a logged-in session, at baseline and with the three ArcDesk displays. 5901 to 5910 stay closed.
      - The "5900 primary, 5901 second, 5902 third" rule comes from Apple Remote Desktop's guide and describes non-Apple VNC servers. Between Macs, the display is chosen inside the one connection (Edovia's display-selection notes).
    - 5900 greets with RFB 003.889 and offers security types 30 (ARD), 33, 36, 2 (VNC password, on here) and 35.
    - After a VNC-password login, the one framebuffer is the whole desktop, sized when the client connects:
      - 1920×1080 at baseline (glasses main, built-in mirroring).
      - 7488×4400 with the three ArcDesk displays. Each display is at its own pixel size (the built-in Retina at 3584×2240) and placed by adjacency: 7488 = 1984 + 3584 + 1920 and 4400 = 1080 + 2240 + 1080. These are not the arrangement's point coordinates.
      - It sends no ExtendedDesktopSize screen list when asked, so a client can't tell where each display sits.
    - Every pixel sent to this client was black, in both layouts.
      - The display was awake and the user active. The server's own pixel format gave the same.
      - No incremental updates came in 6 s.
      - The cause is unknown. Logging in with ARD (type 30, 3.9) is the next thing to try.
    - Whether more than one display can be controlled: not answered, with no pixels to check against.
    - No macOS settings changed: Screen Sharing was already on, and the probe only logs in. The VNC password came from a login-Keychain item the user made, and was never printed.
  - Propagated:
    - 11.3 takes the fallback: a native RFB server fed by ScreenCaptureKit, with one port per display on 127.0.0.1 from 5901, as 11.4 serves X11. The layout and Mode D then work as they do with X11.
    - 3.14 is superseded: macOS has no ports to group. Its aim, two Mac displays as two placed screens, comes from 11.3 with Mode D.
    - Index: Mode B for macOS and the Screen Sharing notes are corrected (sections 8.4, 9, 10, 20 and 23).
  - Tests: unchanged (Android JVM 275, Android host 175, app 77; Python 58). The probe is a manual tool for the Mac; CI runs pyflakes on it.
  - Next:
    - With the user: 3.9's ARD half (a login with the macOS account, which may also show whether real pixels come through). 11.5's `HW` part and the XP8 checks.
    - Agent: 11.3, starting with the native RFB server spike. Its checks run `arcdesk host` on the Mac with a timer, as today. Re-run `check-term.py` and `check-panel.py` when the Mac is cool.

- **[v1.44]** As of 2026-12-28 (same session, overnight; the user allowed development actions without asking):
  - CI: v1.43 green on all three jobs.
  - Done: 3.9's Apple Remote Desktop half, so 3.9 is done.
    - Core:
      - `Ard` and the `ArdCrypto` interface are in common code. `JvmArd` implements the interface with BigInteger, MD5, AES/ECB/NoPadding and SecureRandom, on the JVM and Android.
      - The server sends its generator, key length, prime and key. The client answers with AES-128-ECB of two 64-byte fields, keyed by the MD5 of the shared secret, then its own public key. The fields hold the user name and the password, each zero-terminated over random bytes.
      - It refuses key lengths outside 64–512 bytes (macOS uses 128), an even prime, and a generator or server key outside the group. A user name or password over 63 bytes is a clear error.
    - Which login: with a user name, a Mac that offers ARD logs in as that user; otherwise the VNC password.
    - A host's `security` now reaches the client; before, the app ignored it. "none", "vnc", "ard" and "vencrypt" require that type, "auto" chooses, and anything else says which values exist.
    - Tests:
      - `ArdTests` (9, on the JVM and under Robolectric) play a Mac with a 1024-bit group and decrypt the client's answer.
      - `VncSecurityTest` (3, app) checks that the setting and the user name reach the client.
    - On this Mac, the manual `MacScreenSharingLoginTest` logged in with the macOS account: RFB 003.889, 1920×1080. It reads the password from a login-Keychain item the user made, and never prints it.
  - Finding: the account login gets black frames too.
    - The first full frame was 26 KiB on the wire for 1920×1080, every pixel black. A second full frame 3 s later, and one after moving the pointer, were black as well.
    - The same screen captured locally (`screencapture`) has content. The session was unlocked and the display awake.
    - So Screen Sharing's own capture fails on this Mac, whatever the login. Turning Screen Sharing off and on is the usual first fix, left to the user. 11.3's own server doesn't depend on it.
  - Lint: ECB is flagged (`GetInstance`) and suppressed only on `JvmArd.aesEcb`; the protocol needs it for one block of credentials.
  - Tests: JVM 285, Android host 184, app 80; Python 58.
  - Next:
    - Agent: 11.3, starting with the native RFB server spike. Re-run `check-term.py` and `check-panel.py` when the Mac is cool.
    - With the user: 11.5's `HW` part and the XP8 checks. Optionally, Screen Sharing off and on, to see whether its frames come back.

- **[v1.45]** As of 2026-12-28 (same session, overnight):
  - CI: v1.44 green on all three jobs.
  - Done: 11.3, macOS serving.
    - `arcdesk host` on a Mac now serves each display itself, as on X11: ports from 5901 on 127.0.0.1, no password. The SSH tunnel is the access control. The layout's `vnc_port` and `vnc_host` are filled in, so Mode D works unchanged.
    - `arcdesk/rfb_server.py` (platform-neutral):
      - RFB 3.3, 3.7 and 3.8, security None, up to 4 clients a display.
      - Each update carries the 64×64 tiles that changed since the client's last one, merged into rectangles.
      - Encodings: ZRLE (solid or raw tiles), Zlib or Raw, whichever the client lists first.
      - Any true-colour format of 8, 16 or 32 bits, and DesktopSize when a display's size changes.
    - `arcdesk/serve_mac.py`:
      - Frames come from ScreenCaptureKit, the desktop's own capture, and only while a client is connected. The new `ad_cap_copy` in the native helper copies the newest frame out, holding the surface's use count while it does.
      - The pointer (buttons, drags, double clicks, the wheel) and keys are posted as Quartz events. Keys use US key codes, with Shift where the symbol needs it; modifiers stay held; other characters are typed as text.
      - Posting events needs the Accessibility permission; hosting warns once without it. Serving needs Screen Recording, and refuses with a hint without it (`--no-vnc` skips serving).
    - It's built in Python, not in the native helper as the index planned. numpy and zlib make the encoding fast enough for a desktop (see the cost below).
  - Checked on this Mac (macOS 14.7.6) with `arcdesk host --preset triple`, the displays painted red, green and blue (`tests/mac/paint_displays.py`):
    - A Python client: each port shows its own display, every pixel its colour. The first frame came 133–238 ms after connecting, capture start included.
    - Input: a pointer move to the middle of Left put the Mac's cursor at −1024, −540, Left's centre in global points. Keys were checked without posting them, since they would type into whatever had focus.
    - The emulator (`check-host-mac.py`, new): PASS.
      - The app connects to the three ports directly (10.0.2.2 is the Mac's 127.0.0.1). Every framebuffer is 1920×1080.
      - Each texture's CRC equals its display's colour.
      - ~~All three were drawn 45.9 s after start, at the emulator's usual upload pace.~~ **[v1.46]** All three were drawn 45.9 s after start on SwiftShader, and 11.6 s on the Mac's GPU.
      - The Mac's displays were as before afterwards.
    - Cost on a frame of a busy terminal (1920×1080):
      - A full ZRLE update: 60 ms and 167 KiB. Zlib: 37 ms and 220 KiB. Raw: 10 ms and 8,100 KiB.
      - A changed line of text: 9 ms and 12.7 KiB.
    - Hosting stopped cleanly and put the displays back every time (five runs so far).
  - Not checked: Mode D with a Mac over SSH. It needs Remote Login on the Mac, a setting left to the user. The server, the layout and the tunnel are each checked (this run, 11.2, 11.5).
  - Tests:
    - `tests/test_rfb_server.py` (23, any platform): every encoding exact, only changed tiles sent, nothing until something changes, back-to-back requests, pixel formats, RFB 3.3 and 3.7, input, DesktopSize, the feed running only while watched, the port freed.
    - `tests/test_serve_mac.py` (6, macOS only): the Quartz events made.
    - Python 87 (5 need the X11 image; the 6 macOS ones skip on Linux). Android unchanged: JVM 285, Android host 184, app 80.
  - Next:
    - Agent: ~~re-run `check-term.py` and `check-panel.py` now that the Mac is cool~~ **[v1.46]** done on the Mac's GPU, both PASS. Then the next task with no hardware.
    - With the user: 11.5's `HW` part (the XP8 against a computer; for a Mac, Remote Login on), and the XP8 checks.

- **[v1.46]** As of 2026-12-28 (same session, overnight, continued):
  - CI for v1.45: the Python job failed two `rfb_server` tests on Linux. The Android and Docker jobs passed.
    - Cause: on Linux, closing a listening socket doesn't wake a thread blocked in `accept()`. The port stayed taken and the accept thread lived on (macOS wakes it).
    - Fix: `Server.stop()` shuts the socket down before closing it.
    - In the Linux test image (`tests/linux`), the two tests fail without the fix (after a 2-minute hang) and pass with it in 1.7 s.
  - The frame-rate failures of `check-term.py` and `check-panel.py` (v1.42) weren't thermal. ~~The Mac was thermally throttled~~
    - The emulator had been started on SwiftShader (`-gpu swiftshader_indirect`), which renders on the Mac's CPU. Unthrottled, `check-term.py` still got 3.7 fps idle.
    - The baselines are on the Mac's GPU (`-gpu host`, v1.10). Re-run that way, both PASS:
      - `check-term.py`: 58.4–59.5 fps idle, steady and flood; see-through 28.4.
      - `check-panel.py`: every part, with hosts.
    - android/README now says the device checks need `-gpu host`.
  - `check-host-mac.py` re-run on the GPU: PASS. The app showed the Mac's three displays 11.6 s after start, against 45.9 s on SwiftShader.
  - Tests unchanged: Python 87 (5 need the X11 image; the 6 macOS ones skip on Linux). Android: JVM 285, Android host 184, app 80.
  - Next:
    - Agent: the next task with no hardware.
    - With the user: 11.5's `HW` part (the XP8 against a computer; for a Mac, Remote Login on), and the XP8 checks.

- **[v1.47]** As of 2026-12-28 (same session, overnight, continued):
  - CI: v1.46's Python job failed one more `rfb_server` test on Linux, a race in the test itself.
    - The server closes on a colour-map format, sometimes before the client has sent its request, and Linux then reports a broken pipe.
    - The test now accepts a close at either step. It passed 8 of 8 runs in the Linux image; commit 7896bef.
  - Done: 12.5, L7 pan-with-phone, with no head tracking.
    - Look on the trackpad:
      - A **Look** button on the Input tab switches the trackpad so that one finger turns the view, at 0.25° a dp; dragging up looks up. Taps, two fingers and three still work as before.
      - Recenter (the panel, or the glasses' button) undoes the turn.
      - Without head tracking, a three-finger swipe moves focus and turns the view straight to that screen, a snap turn as VR comfort settings do. With tracking, it only moves focus.
    - Tilt the phone:
      - The config's tracker `phone`, set by the panel's "Steer by tilting the phone" under tracking, reads the phone's gyroscope and accelerometer at 200 Hz.
      - The readings go through the same filter and pose as the glasses' sensor, so modes, prediction and recenter work unchanged.
      - The axes follow the phone's screen rotation, so a phone held sideways turns the view the same way.
    - The turn by hand applies on top of whatever steers, locked mode included. Focus by swipe was built in 5.8.
    - New in core: `PanView` and `PhoneMotion` (`Pan.kt`). In the app: `PhoneTracker` (L7), look mode in `TrackpadGestures` and `TrackpadView`, and the router's `onSwipe`. The status gains `pan` and `phoneTracker` lines.
  - Found and fixed: the panel crashed when a screen on the room map was dragged at once while the tracking settings showed (`no screen field "fov_diagonal"`).
    - The map's touch selects the screen and posts the editor's rebuild. A move arriving first synced the old rows as screen fields.
    - The editor now remembers which selection its rows were built for, and rebuilds instead of syncing when they differ.
    - A new test fails without the fix.
  - New check `check-look.py`: PASS on the emulator, on the Mac's GPU.
    - Three web screens, red, green and blue, at yaw −38, 0 and 38. The colour at the middle of the glasses' picture says where the view points.
    - Straight ahead: green.
    - Look mode: a 399 px drag (152 dp) turned the view 38.1° to blue, then −37.8° to red. A 300 px drag up gave 28.6° of pitch, as wanted. The pointer didn't move.
    - Recenter: green again.
    - Three-finger swipes, through the activity's new `swipe` extra, which calls what the trackpad's gesture calls. Focus went to Right (view at 38°, blue), then wrapped to Left (−38°, red). The gesture itself is tested on the JVM.
      - Raw multi-touch through the emulator console (`event send`) also worked. But the emulator's touchscreens declare stylus buttons, so the keyboard (Gboard) went into stylus mode: a floating toolbar, a "Try out your stylus" sheet, and typed text losing keys.
      - That broke typing in later checks (`check-panel.py`'s rename and host form) until the emulator restarted. Clearing Gboard's data didn't help.
      - On a cold boot, `check-look.py` and then `check-panel.py` both PASS with the extra.
    - The phone: the panel's checkbox saved `tracker: phone`. The emulator's virtual gyroscope at 0.5 rad/s turned the view right at 28.5° a second (0.5 rad/s is 28.6°). A swipe then moved focus without turning the view.
  - Re-run on this build: `check-input.py`, `check-panel.py` and `compare-render.py` PASS. Every case renders exactly or within one level.
    - `check-panel.py`'s very first slider edit once missed its picture change on a cold boot, before the first frames came. Earlier runs tonight passed that step, and so did the next run.
  - Tests: JVM 292, Android host 191, app 84 (`PanTest` 7 common; look mode, `onSwipe` and turning to the swiped screen; the panel's phone checkbox and the map race). Python 87.
  - Next:
    - Agent: the next task with no hardware. Phase 13 (beyond) is what remains: 13.2 RDP, 13.3 environments, 13.4 Mosh and a local shell.
    - With the user: 11.5's `HW` part and the XP8 checks. On the XP8, L7's tilt is worth a try with the real sensor.

- **[v1.48]** As of 2026-12-28 (same session, evening): the first session on the XP8 with the glasses, the user wearing them. The report is [`Plans/hardware/xp8-rayneo-2026-12-28.md`](hardware/xp8-rayneo-2026-12-28.md).
  - Done: 7.1. The probe streams at L0 (interrupt, interface 0) with no failure F1 to F6, no permission prompt, in 3.1 s. The ladder level is L0, and rung C-6 passes (report saved, level chosen, the test pattern on the glasses).
  - MT-1 met, after a fix.
    - One synchronous read at a time lost reports between reads: 481/s against the glasses' 500.
    - Reads now keep 16 `UsbRequest`s queued. In alternating rounds of about 60 s, the queue lost 33 and 0 samples, and one read at a time lost 798 and 538.
    - The tracker counts lost samples from the glasses' own timestamps (`usbClockHz=`, `usbLost=`; `clock_hz` and `lost` in the probe's report).
  - 7.2, first part: the glasses offer 1920×1080 at 60 and 59 Hz only, so MT-2 is gated at 60 Hz there.
  - MT-2 at 60 Hz:
    - Two virtual screens: 60.3 fps.
    - Animated pixel screens dip to 32 to 47 fps. On the Adreno 508 each texture update costs about 3 ms whatever its size. Unsynchronised maps with fences and uploads from client memory were both slower and were removed. New task 8.7: pixel sources through a `Surface`.
  - Found by the user, and fixed:
    - The test pattern drew only its top two thirds on the glasses, and a second screen less. The upload budget always started at the top of a screen changing everywhere, so the bottom never came. Uploads now resume from the row where the last frame stopped (`UploadPlan.from`, 2 tests).
    - Dragging on the room map stopped shrinking a narrow screen at 0.2 m wide, so it grew on the glasses, and at 0.4 m it only moved sideways. The drag now has no width limit, only the distance's 0.4 to 6 m, as on the desktop. A dashed ring marks the near limit, on the phone and the desktop panel. A screen dragged past the width slider's range shows its real width. 1 test.
  - Done: 9.1's `HW` part. `check-mirror.py` passes on the XP8. It now compares the picture in 8-pixel blocks: the glasses shrink the phone 2.4 times without mipmaps and small text aliases. 0.939 for the same picture against 0.350 for a stale one.
  - 9.3 on the XP8:
    - Everything but the frame rate passes. The pause step now starts at the clip's beginning.
    - Sharpening cost a full-screen video 12 fps (48 against 60), so video screens skip it. The renderer then held 58.5 to 60 fps, but the screen showed 53.7 of 60 frames a second. Still open.
  - G2 of the L4 study passes. The glasses' audio goes over DisplayPort as HDMI audio, and their only USB interface is the sensor's HID. The user heard music clean on the glasses while ArcDesk streamed the sensor and drew at 60 fps.
  - Power and heat, a first look: the phone powers the glasses and doesn't charge, about 4.4 W, 25 to 35% an hour under test load. CPU about 41 °C, GPU 35 °C.
  - Android 10 fixes on the way:
    - `setText` with unchanged text still sends accessibility events there, and kept `uiautomator dump` from ever seeing the window idle. The panel and hosts views now set only what changed.
    - The checks tolerate the missing `POST_NOTIFICATIONS` and foreground types, the "START NOW" button, unnamed display IDs and a landscape phone. They use `locked` mode, since a real head moves anchored screens away.
  - Tests: JVM 294, Android host 191, app 86 (lost samples counted, 2; the upload resume, 2; the map drag). Python 87.
  - Next:
    - With the user: confirm whether the charging adapter had power (7.6); 7.2's 3D command; the 7.5 battery session; L7's tilt on the real sensor; C-4 and the 2.5 recordings.
    - Agent: 8.7 (uploads through a `Surface`) and the video frames that 9.3 doesn't show, both measured on the XP8.

- **[v1.49]** As of 2026-12-28 (same session, later): two more findings by the user on the glasses, both fixed.
  - A drag in depth on the room map changed nothing to see. v1.48's drag kept the apparent size, scaling the width with the distance, so a 2D picture stayed the same; only stereo would show the depth.
    - The drag now moves a screen as a real one moves, keeping its width: nearer looks bigger. A pinch (the wheel on the desktop) changes the width. The desktop panel matches.
    - This replaces v1.48's drag; the 0.4 to 6 m distance limits and the near ring stay.
    - `PanelTest` and `PanelViewTest` changed; `check-panel.py` now expects the width to stay.
  - The "mirror" layout showed nothing on the glasses. Its screen waits for consent, and the dialog opened only from the screen's own button.
    - The panel now asks at once whenever an edit brings a mirror screen: the layout, a workspace, or "mirror" typed as a source. Not while the phone is already captured. A new `PanelViewTest` test.
  - Tests: JVM 294, Android host 191, app 87. Python 87.

- **[v1.50]** As of 2026-12-28 (same session, late): 8.7 done on the XP8; a reload bug fixed; the charging adapter fails. The user confirmed v1.49's two fixes on the glasses, and said "this is the best it's looked".
  - 8.7: the cause was the pixel buffers' storage, not the texture path. Measured on the XP8 by switching ways on the device (per upload, 200 KB):

    | Way | Map | Transfer | Note |
    |---|---|---|---|
    | A whole frame's storage kept, mapped with "invalidate" (as before) | 1.54 ms | 1.59 ms | the same for 124 KB or 500 KB |
    | Fresh storage of the upload's size (`glBufferData`, no data) | 0.21 ms | 0.29 ms | |
    | Two textures in turn, in case the driver copied one still in use | 1.74 ms | 1.88 ms | no help: it doesn't |

    - On the emulator the order is reversed: whole frames 1.4 ms an upload against 2.3, 52 fps against 47. So neither way can be fixed for every GPU.
    - New `PboStorage`, shared by a scene's sources:
      - Every 1024 uploads it tries both ways for 16 uploads, alternating, and keeps the one with less time per byte.
      - Each way has its own ring of buffers. A buffer's first storage isn't counted against its way.
      - The whole-frame storage is given back while sized storage wins.
      - The status shows `pbo=`, both costs and the number of probes.
    - The choices measured: the XP8 kept sized storage (3.6 µs a KB against 20.6), the emulator whole frames (1.6 against 10.7).
    - Results, `source-fps.py` (three screens):
      - XP8: random rectangles hold 59 to 60 fps at 91 to 103 MB/s. PASS.
      - Emulator: 209 MB/s, as before the change.
    - The user's two animated screens: from 118 deferred uploads a second (their content lagged) to 0.7, at 59 to 60 fps.
    - `compare-render.py` passes on both: exact on the emulator, within 2 levels on the XP8, `pieces` included.
  - Found by `compare-render.py` on the XP8, and fixed: a config reloaded at start (a check writing `config.json` and starting the app) didn't reach a tracker already running. So the glasses kept steering in the old mode: `follow` left the picture turned 0.23° in a `locked` run.
    - The service now hands the reloaded pose settings to every running tracker, as the panel's edits do. The status gains a `steering` line with each tracker's mode.
    - A new service test fails without the fix.
    - `compare-render.py` locks the screens on a phone, as the video and mirror checks do.
  - Seen on the way: `source-fps.py`'s `surface` scene runs at 40 fps on the XP8. Its test producer draws three full 1080p patterns with the GPU canvas every frame; decoded video doesn't pay that.
  - 7.6 done for the user's adapter: it fails. Charging connected for 0.2 to 0.4 s about every 4 s, and the glasses' picture glitched. The user retired it.
  - Tests: JVM 294, Android host 191, app 92 (`PboStorageTest` 4, the reload). Python 87.
  - Next:
    - Agent: 9.3's missing video frames on the XP8.
    - With the user: 7.2's 3D command, the 7.5 battery session, L7's tilt on the real sensor, C-4 and the 2.5 recordings.

- **[v1.51]** As of 2026-12-28 (same session, late): where 9.3's video frames go on the XP8.
  - Logged per latched frame (a build not kept): the frames handed to the app's `SurfaceTexture`, the frames latched, and the gaps between their timestamps.
  - A 1080p60 clip, decoded at 60 a second: about 54.5 a second reached the `SurfaceTexture`, and every one of them was latched.
    - 78 of 600 gaps were two frames wide. So a frame is lost before the app sees it, while the renderer holds 59.6 fps.
  - Cause: when a decoder feeds an app's `SurfaceTexture`, a frame still waiting is replaced by the next. Android makes a buffer queue droppable when the app controls both its ends.
    - The player releases frames on the phone's own display clock; the renderer latches them on the glasses' refresh, a separate 60 Hz clock.
    - When the two are nearly in step, release jitter puts two frames in one glasses frame, and the first is replaced.
  - A 1080p30 clip: 295 of 299 gaps exactly one video frame, 361 of 366 decoded frames shown. Ordinary video (24 or 30 fps) is not affected.
  - The fix, if wanted:
    - A second thread with a GL context shared with the renderer latches each frame as it arrives.
    - It copies the frame into a ring of 2D textures, fenced. The renderer takes them in order, one per display frame, skipping ahead if the queue grows.
    - Cost: a 1080p GPU copy for each video frame.
  - No code change.

- **[v1.52]** As of 2026-12-29: 9.6, the trackpad's gestures and the phone's keyboard.
  - The keyboard wouldn't dismiss on the XP8 (the user). Not reproduced: on the emulator Back hides it, with screens running or not. The XP8 had restarted, and its log didn't reach back far enough.
    - A likely cause: Enter was the field's "next" action, which moved focus to the trackpad and left the keyboard up, typing into nothing.
    - Now `IME_FLAG_NO_ENTER_ACTION`: the keyboard shows a return key, and Enter (sent as a key, an action or a new line) goes to the screen with focus.
    - Showing and hiding is the app's own job:
      - Back hides it before the keyboard app sees it (`onKeyPreIme`) while it is up. Android 10 tells from the window's visible frame, 11 and later from the insets.
      - A Keyboard button, "Hide keys" while it is up.
      - Three fingers up show it, down hide it.
    - No full-screen keyboard in landscape.
  - Gestures, in `TrackpadGestures` (Android-free). Thresholds are now in dp: the old pixel values at the XP8's density.
    - Two fingers:
      - They scroll up and down and across, locked to one axis when the movement starts along it, and coast after the lift (325 ms time constant).
      - Across is wheel buttons 6 and 7 on VNC, the sideways axis on web, across on PDF, and seeking on video.
      - A pinch resizes the screen with focus (else the one in view) by the fingers' spread, saved as the panel's edits.
      - Set to zoom instead, a pinch sends wheel steps with Ctrl held on VNC, `zoomBy` on web, and the PDF's own zoom.
    - Three fingers: across moves focus, as before; up shows the keyboard, down hides it; a tap middle-clicks.
      - Each can do nothing, show, hide or toggle the keyboard, middle-click, recenter, lock focus or look round.
    - One finger, for one hand:
      - The strip along the right edge scrolls along it; across it, the pointer moves.
      - Tap, then touch again and move: drags with the button held. A second tap double-clicks.
      - Hold still, then lift: a right click, with a buzz once it would.
    - Settings on the Input tab, kept in the app's preferences: pointer speed and acceleration, scroll speed, direction and coasting, and each gesture.
      - The defaults keep the old behaviour, and add the new gestures.
  - The Input tab is its own view, `InputTabView`: the trackpad, the field, and the buttons along the bottom (Keyboard, Lock, Look, Mouse, Settings), where the thumb reaches them above the keyboard.
  - Tests:
    - `TrackpadGesturesTest` (21) and `TrackpadViewTest` (6). The view tests send real multi-touch events through the view, coast on display frames, and pass Enter and text through the tab.
    - `check-trackpad.py` (new) passes on the emulator, 12 checks. Its touches are played on the real trackpad view through the activity's new `touches` extra: `adb shell input` has one finger, and the emulator's own multi-touch breaks its keyboard.
  - Found on the way, in the emulator's WebView:
    - It takes the sideways wheel axis positive to the left, where Android's documents say right. The web screen now follows the WebView.
    - On a page wider than the screen, it sometimes takes wheel events without scrolling: for seconds after the page loads, and in some runs for the next few gestures as well. The page receives every event; the cause wasn't found.
    - So `check-trackpad.py` checks the wheel events the page receives; `check-web.py` still checks that the wheel scrolls a page.
  - Installed on the XP8 and not yet tried there: the keyboard's dismissal and the gestures wait for the user.

- **[v1.53]** As of 2026-12-29 (same session, late): 9.3's frame queue.
  - `FrameQueue`: a thread with a GL context shared with the renderer's latches each video frame as it arrives.
    - It copies the frame into a ring of four RGBA textures: the picture's top in the first row, as the 2D shader expects.
    - The renderer takes one a display frame, in order (`FrameRing`, Android-free).
    - When two frames already wait, the oldest is pushed out, so the picture is never more than two frames behind.
    - Fences order each copy before the renderer's read, and the renderer's reads before the next copy into that texture. The GPU waits on them, never a thread, so the latch keeps up however busy the GPU is.
    - The renderer flushes its fence at once. Left for its swap, the fence held the latch thread to the renderer's pace on the emulator, which does `glWaitSync` on its host, and a 1080p60 clip showed nothing.
    - The flush is cheap because the renderer now updates its sources before it clears: on a tiled GPU like the XP8's, nothing splits the frame's pass. This applies to every frame, terminals' drawing into their textures included.
    - A `glFinish` on the latch thread was tried and dropped: it would make the latch wait behind the renderer's frame on a GPU near its limit.
  - Kept only where it pays, since the copy is a 1080p draw a frame on a GPU that has little to spare (sharpening's four samples a pixel cost the XP8 12 fps):
    - Every video starts queued. After 30 frames, the median gap between arrivals gives its rate (`Cadence`; a start-up burst doesn't move it).
    - Above 52 fps the queue stays. Slower video arrives at most once a glasses frame, and on the XP8 latching it directly already showed 361 of 366 frames.
    - So a slower video's SurfaceTexture is detached from the queue's context and attached to the renderer's. The Surface stays, so the decoder doesn't start again, and the last frame stays on screen.
    - A rebuild of the picture then latches directly from the start.
    - If the queue can't start (no shared context, a shader or framebuffer error), frames are latched directly. The status says why.
  - Status fields on the video line:
    - `videoQueue`: on, off, direct, or failed with the reason.
    - `videoFps` (measured), `videoLatched`, `videoSkipped` (pushed out), `videoLatchUs` (the latch thread's time a frame).
    - `videoMissed`: frames missing between those shown, from their timestamps. This counts the 9.3 loss in both modes.
  - A test extra, `videoQueue` = false, latches directly throughout. Changing it rebuilds the picture.
  - `check-video.py`:
    - It checks that the queue is on for a clip over 52 fps and goes back to latching directly for a slower one, and reports the measured rate, frames pushed out, latch cost and frames missing.
    - `--no-queue` latches directly throughout, for comparing.
    - It clears the app's data, so on the XP8 keep `files/config.json` first.
  - On the emulator:
    - 720p30, fresh boot: direct showed 27.8 of 31.8 frames a second (renderer 48 fps), queued 31.3 of 31.5, none missing.
    - 720p60 and 1080p60 can't be judged: the emulator decodes in software on its guest CPU, the decoder drops most frames, and the Mac throttled to 51% CPU speed (`pmset -g therm`) during the runs.
    - The queued picture matches the direct one (orientation, colours). The queue stays on for 60 fps and goes direct for 30 fps every time, and pausing, seeking, a rebuild and a picked file all work queued.
    - `check-video.py` passes at 1080p60 and 720p30 (frame rate measured only), and `check-web.py` passes.
  - Found on the way: `check-look.py` failed after hours of checks. The emulator's every process skipped frames together, input reached the app late (an ANR) and drags turned the view by the wrong amounts. The previous build failed the same way. After a cold boot it passed, 11 of 11. An hour of video checks later it happened again: an idle web screen drew 4 to 5 fps with the clear in either place, and 60 after a cold boot. So emulator frame rates are read only on a fresh boot.
  - Waits for the user: `check-video.py` on the XP8 with the glasses, queued and with `--no-queue`.

## Index Cross-Reference

| Index phase (R§20) | Plan phases |
|---|---|
| Phase 0: Feasibility spikes (S1 to S15) | 0, 2 (S4, S15), 5 (S10), 6 (S11 to S14), 7 (S1, S2, S5, S6, S8) |
| Phase 1: Core | 1, 5, 8 |
| Phase 2: VNC (first-class) | 3, 5.6, 8.6 |
| Phase 3: SSH | 4, 5.7 |
| Phase 4: Local sources | 9 |
| Phase 5: Shizuku virtual displays | 10 |
| Phase 6: Desktop ArcDesk as host | 11 |
| Phase 7: Beyond | 13 |
| Phase 8: Head-tracking fallbacks | 6, 12 |
| Milestones M1 to M7 (R§25.5) | M1 = phase 1, M2 = phase 3, M3 = phase 4, M4 and M5 = phase 5, M6 and M7 = phase 6 |

---

## 0. Phase 0: Groundwork and Decisions

Exit: decisions recorded, project skeleton builds, shared test data in place, emulator running.

- [x] **0.1 Record the foundational decisions.** **[v1.1]** Done 2026-12-15. All 13 decisions were accepted as proposed except D6: GitHub releases now, F-Droid once the repo is public. D4 is settled by task 4.1 and D5 by task 0.2.
  - Accept or amend D1 (repo layout `android/`), D2 (minSdk 29), D3 (GLES 3.0), D6 (distribution), D7 (own RFB client), D8 (gaze focus default), D10 (Kotlin Multiplatform core), D11 (pluggable trackers), D12 (one sample format) and D13 (L5 before L4).
  - Update the index's decision table (R§22) in a version bump.
  - *Refs:* R§22. *Depends:* Q-4. *Done when:* each decision shows Accepted or Amended in R§22. `PF` · User + Agent
- [x] **0.2 License review (S7).** **[v1.2]** Done 2026-12-15. Every library has a primary-source link in R§18 (index v1.4).
  - Shizuku API is MIT, not Apache-2.0. usb-serial-for-android is MIT upstream; its old forks are LGPL. The rest are as expected.
  - Termux's `terminal-emulator`/`terminal-view` could **not** be confirmed as Apache-2.0. The repo licence is "GPLv3 only", with an exception for the jackpal code inside; there are no per-directory licence files and no source headers. So D5 resolves to our own VT parser (affects 4.x terminal tasks), optionally borrowing from jackpal's Apache-2.0 emulator with attribution.
  - Confirm licences from primary sources for: sshj, Apache MINA SSHD, the JSch fork, Termux `terminal-emulator`/`terminal-view`, the Shizuku API, usb-serial-for-android, MediaPipe `tasks-vision`, bleak and Jazzer.
  - Record links in R§18.
  - *Refs:* R§18, P4, R6. *Done when:* every ✓ in R§18 has a primary-source link and no GPL code is planned for the app. `PF` · Agent
- [x] **0.3 Gradle project skeleton in `android/`.** ~~**[v1.2]** In progress: `android/` builds with the Gradle 9.4 wrapper, Kotlin 2.3.0 and JDK 17. `core` has the JVM target and `./gradlew :core:jvmTest` passes. The `android` target, `app` and `testinfra` come next; the local SDK is enough to add them.~~ **[v1.10]** Done 2026-12-15:
  - Toolchain: Gradle 9.9.4, Kotlin 2.5.0, AGP 9.5.3.
  - `core` has `jvm` and `android` targets (minSdk 29, compileSdk 37), with shared Java code in `javaMain`.
  - `app` is a placeholder Activity that links the core.
  - `testinfra/vnc` came with 3.1.
  - `./gradlew check` passes on the Mac: JVM tests, Android host tests under Robolectric, app tests, lint. See the v1.10 snapshot.
  - `core`: Kotlin Multiplatform with `commonMain`, `jvm` and `android` targets; `wasmJs` deferred to 13.6.
  - `app`: Android application.
  - `testinfra`: Docker files for the VNC and SSH servers.
  - Use the current Kotlin and AGP versions.
  - *Refs:* R§4, R§24.3, D1, D10. *Depends:* 0.1. *Done when:* `./gradlew check` passes on the Mac with placeholder tests. `PF` · Agent
- [x] **0.4 Continuous integration.** **[v1.2]** In progress: `.github/workflows/ci.yml` runs the desktop pytest + pyflakes job and the Kotlin JVM tests. Linux only, one Python version, concurrency-cancelled to save metered minutes. Android unit tests are added with the `app` module.
  - A GitHub Actions workflow runs the desktop `pytest`, the Kotlin JVM tests and the Android unit tests.
  - Docker service jobs come in 3.1 and 4.2.
  - Keep it cheap: the repo is private and minutes are metered.
  - **[v1.3]** The trigger was `push: [main]` while the repo's branch is `master`, so no run had happened; now `[master, main]`. First runs green for the desktop and Kotlin JVM jobs (run 49493032624 and the next). Actions moved to checkout v7, setup-python v7, setup-java v6, setup-gradle v6 after deprecation warnings. Still pending: the Android unit-test job, with the `app` module.
  - **[v1.10]** The Android job now runs `./gradlew check :app:assembleDebug`. That covers the core on the JVM and on Android (Robolectric), the app's tests, lint and a debug APK, using the runner's Android SDK, with Robolectric's Android jars cached. Every Gradle job now configures the Android plugin, the Docker one included. Done: all suites are green on the push run; pull requests run the same workflow.
  - *Depends:* 0.3. *Done when:* a pull request shows all three suites green. `PF` · Agent
- [x] **0.5 Shared test data.** **[v1.2]** Done 2026-12-15. Everything is in `testdata/` (see its README): the RayNeo IMU and INFO frames (`rayneo/*.hex`), desktop config files (`config/`), the golden recording and filter outputs (`recordings/`, `golden/`) and a cross-language ADIM fixture. Both the Python and the Kotlin tests read them.
  - Move the captured RayNeo frames (IMU and INFO) from `tests/test_core.py` into `testdata/` files.
  - Both the Python and the Kotlin tests read the same files.
  - *Refs:* R§5. *Done when:* the desktop tests still pass (24) and a Kotlin test reads the same fixtures. `PF` · Agent
- [x] **0.6 Android Studio and emulator on the Mac.** **[v1.2]** Finding: the SDK, emulator 35.4.9 and an x86_64 API 36 AVD already exist (`~/Library/Android/sdk`, `~/.android/avd/Medium_Phone.avd`); only the Studio app is absent. A secondary display can probably be added to that AVD from the command line. Booting it is left for the user to OK, since Q-8 is still open. **[v1.19]** Done 2026-12-26 (Q-8 approved): the existing API 36 AVD boots headless (`-no-window -no-snapshot -gpu swiftshader_indirect`) in about 85 s on the Intel Mac with Hypervisor.Framework. `adb emu multidisplay add 1 1920 1080 240 0` adds a 1920×1080 at 60 Hz display that Android lists as a virtual display with `FLAG_PRESENTATION`. Neither Android Studio nor a new AVD was needed.
  - Install Android Studio and create an x86_64 AVD (API 34 or 35).
  - Add a secondary display (Extended controls → Displays).
  - Confirm Intel Mac host support (R§25.7).
  - *Refs:* R§24.2, R§25.7. *Depends:* Q-8. *Done when:* the AVD boots with a secondary display visible. `PF` `MAC` · User + Agent

## 1. Phase 1: Shared Core

Milestone M1. All code is in `core/commonMain`, tested on the JVM. Exit: rung C-0 passes and metric MT-5 is met.

- [x] **1.1 3D math.** **[v1.2]** Done: `Math3d.kt` (Vec3, Quat, Mat4, column-major export for GL); desktop math tests ported.
  - Vec3, Quat and Mat4: a port of `arcdesk/math3d.py`, with tests mirroring the desktop ones (quaternion vs matrix, yaw/pitch/roll).
  - *Refs:* R§5. *Depends:* 0.3. *Done when:* ported math tests pass. `PF` · Agent
- [x] **1.2 RayNeo protocol.** **[v1.2]** Done: `RayNeoParser` in `Glasses.kt`. The real fixtures decode to the desktop values (accel, temperature 22.84, proximity 468, firmware "Feb 18 2025"). Wraparound, buttons and worn detection are tested.
  - Parse IMU frames (type 0x65) and acks/events (type 0xC8, with the notify-code table).
  - Build the commands: info, IMU on/off, 3D/2D, 60/120 Hz.
  - Handle tick wraparound.
  - *Refs:* R§5. *Depends:* 0.5, 1.1. *Done when:* the shared fixtures decode to the same values as the Python tests (accel, gyro, firmware "Feb 18 2025"). `PF` · Agent
- [x] **1.3 XREAL protocol (experimental).** **[v1.2]** Done: `XrealProtocol` plus a table-driven CRC-32 (checked against the standard `123456789` vector); round trip mirrors the desktop test.
  - Build commands (`AA` header, CRC-32, length, msgid) and parse IMU packets (signature, ns timestamp, i24 axes with multiplier/divisor).
  - *Refs:* R§5. *Depends:* 1.1. *Done when:* the round-trip test mirrors the desktop one. `PF` · Agent
- [x] **1.4 Shared sample format (`.adim`).** **[v1.2]** Done: spec in `docs/adim-format.md`, with Python (`arcdesk/adim.py`) and Kotlin (`Adim.kt`) implementations. Clock, ping and pong frames were added for the bridge. Unknown kinds are skipped. The Kotlin writer reproduces the Python-written `testdata/recordings/crosslang.adim` byte for byte.
  - Binary reader/writer and a JSON-lines variant.
  - A written spec in `docs/adim-format.md`, used by both languages.
  - *Refs:* R§27.3, D12. *Depends:* 1.1. *Done when:* a Kotlin-written file and a Python-written file (2.1) read back identically in both languages. `PF` · Agent
- [x] **1.5 Tracker interface.** **[v1.2]** Done: `HeadTracker`, `TrackerOutput` (Imu, Orientation, Position, Event), `Capability`, `AxisMap`, `ReplayTracker` (`Tracking.kt`). Replay keeps the original sample intervals; pacing to real time is the caller's job.
  - `HeadTracker`, `TrackerSample` (Imu, Orientation, Position), capabilities and status, plus `ReplayTracker` for `.adim` files.
  - *Refs:* R§27.1, D11. *Depends:* 1.4. *Done when:* a replay emits samples with the original timing. `PF` · Agent
- [x] **1.6 Fusion port.** **[v1.2]** Done: `OrientationFilter` in `Fusion.kt`. Tests cover yaw integration, gravity correction, initial alignment (also via golden data), bias learning and prediction. The jitter dead zone lives in the pose controller, as on desktop.
  - Port the Mahony filter, rest-time gyro-bias learning, prediction (`predict_ms`) and the jitter dead zone from `arcdesk/fusion.py`.
  - *Refs:* R§5. *Depends:* 1.1, 1.5. *Done when:* ported tests pass (yaw integration, gravity-correction sign, initial alignment, bias learning, prediction). `PF` · Agent
- [x] **1.7 Pose port.** **[v1.2]** Done: `PoseController` (anchored, follow, locked, deferred recentering, dead zone) and `axesFromPoses`, with the desktop pose, follow and axis tests ported.
  - Anchored, follow and locked modes; recentering; the `imu_axes` remap and the two-pose axis calibration maths (`axes_from_poses`).
  - *Refs:* R§5. *Depends:* 1.6. *Done when:* ported pose, follow and axis tests pass. `PF` · Agent
- [ ] **1.8 Golden tests against the Python implementation.** **[v1.2]** Simulated half done: `scripts/make_golden.py` writes an 11 s recording (still, a look-around, still; gyro bias and noise). The Kotlin filter matches the Python output at all 551 checkpoints with a worst difference of 0.0, so MT-5 holds. CI fails if the Python filter drifts from the committed outputs. The real recordings wait on 2.6.
  - Run the same recordings through the Python and Kotlin filters and compare orientation per sample.
  - Use simulator-generated recordings first, then the real ones from 2.6.
  - *Refs:* R§25.3. *Depends:* 1.6, 1.7, 2.1. *Done when:* MT-5 is met on every recording. `PF` · Agent
- [x] **1.9 Config model.** **[v1.3]** Done 2026-12-15: `Source.parse`/`format` covers every R§17 source string (`vnc:<id>[#n]`, `ssh:`, `web:`, `video:`, `mirror`, `app:`, `display:`, `virtual`, `test`), and malformed strings round-trip verbatim as `Unknown`. `Host` (no secrets; `via_ssh`, `wol_mac`, `security`) and `Workspace` models, `gaze_focus` (D8) and `refresh_cap`, `openWorkspace()`, and `problems()` for broken host references. Keys the model doesn't know (desktop-only or newer) are kept and written back unchanged, so one file can serve both apps. Presets now include `mirror` (the phone screen on Android) and `test`. **[v1.2]** In progress: `Config`/`ScreenConfig` (kotlinx.serialization) parse the desktop `config.json` (fixtures in `testdata/config/`); presets ported; unknown keys ignored. Pending: new source strings, workspaces, Android-only fields round-trip.
  - Settings, screens, presets and workspaces using desktop key names, plus the new source strings (`vnc:`, `ssh:`, `web:`, `video:`, `mirror`, `app:`, `test`).
  - *Refs:* R§17. *Depends:* 0.3. *Done when:* a desktop `config.json` parses, and Android-only fields round-trip. `PF` · Agent
- [x] **1.10 Screen geometry.** **[v1.2]** Done: `Geometry.screenMesh`, `ScreenConfig.model()` placement, and `Resolution.ideal` (48 px/deg, multiple of 8, clamped), with a table-driven test (default screen → 1664×936, "big" → 2552×1432).
  - Curved-mesh generation, placement maths, and the angular-size → ideal-remote-resolution helper (about 48 px per degree).
  - *Refs:* R§6, R§8.5. *Depends:* 1.1. *Done when:* the mesh test matches desktop curvature, and the resolution helper has table-driven tests. `PF` · Agent
- [x] **1.11 Multi-source fusion scaffolding.** **[v1.3]** Done 2026-12-15 (`MultiSource.kt`): `ClockOffsetEstimator` (one-way lower envelope, or NTP-style ping/pong round trips; sliding window for clock drift), `OrientationHistory`, `YawCorrector` (confidence-gated, rate-limited to 0.5°/s, outlier rejection and re-alignment without a jump) and `MultiSourceFusion`, which presents everything as one `OrientationSource`. The reference is compared with the IMU orientation *at its capture time*, so its latency never reaches head motion. Synthetic results: 10-minute session with a 0.02°/s unlearned gyro bias and a 30 Hz reference 80 ms late, corrected drift 0.32° against 11.4° uncorrected (MT-15 ≤ 1°). A 150 ms-late reference moved the view by 0.004° around a 300°/s turn, with zero rejected samples. Caveat recorded in code: one-way clock estimates absorb any constant pipeline delay, so camera sources should stamp frames in host time or answer pings.
  - Blend a secondary absolute yaw reference in with low gain and confidence gating.
  - Add a clock-offset estimator for each source.
  - *Refs:* R§27.2. *Depends:* 1.6. *Done when:* a synthetic drift test shows the corrected yaw drift within MT-15, and a delayed-source test shows no added rotation latency. `PF` · Agent
- [x] **1.12 Slow steady turns taken for gyro bias.** **[v1.32]** Done 2026-12-27; see the v1.32 snapshot. **[v1.23]** New, found in 5.5; desktop and port alike.
  - How it happens: the filter counts the head as still when the gyro varies by less than 2°/s from its low-pass value and turns at under 4°/s. After 0.8 s of that, the first estimate is adopted whole, with no step limit.
  - So a slow, steady turn, such as the start of tracking mid-motion or a slow pan while reading, is learned as bias, and real rotation is subtracted from then on.
  - Measured: the simulator's sweep (turning at up to 8.75°/s, slowly at each end) with tracking started mid-sweep. The view fell about 10% short of the true rotation, 12° after 11 s on the desktop filter and 13.5° median on the app.
  - Proposed:
    - Bound the first estimate to a plausible gyro bias. Measure the RayNeo's at rest; the golden recording simulates 0.4°/s.
    - Or accept the first estimate only during the startup "keep still" window, and use the step limit afterwards.
    - Change `fusion.py` and `Fusion.kt` together and regenerate the golden files (the golden recording's still start is unaffected).
  - *Refs:* R§5. *Depends:* 1.6. *Done when:* the simulator's sweep, joined mid-turn, tracks within 2° over 30 s on both, and the golden tests still pass. `PF` · Agent

## 2. Phase 2: Desktop ArcDesk Additions

All work here is in the existing Python package and is phone-free. Exit: real recordings exist and the IMU bridge streams.

- [x] **2.1 `arcdesk record`.** **[v1.2]** Done: binary `.adim` or text `.jsonl` output, with clock frames every second and tracker metadata. Tested with the simulator; the real glasses wait on 2.5.
  - Record the glasses' IMU to `.adim`, with `--seconds`.
  - *Refs:* R§27.5. *Depends:* 1.4 (spec). *Done when:* a recording replays in both the Python and Kotlin readers; unit test added. `PF` `MAC` · Agent
- [x] **2.2 `--tracker replay:<file>`.** **[v1.18]** Done 2026-12-25: `arcdesk render-replay` renders a recording offscreen on its own clock, and `tests/test_replay_render.py` renders it twice and compares every frame's SHA-256; CI runs it under Xvfb with Mesa. **[v1.2]** Replay tracker done (`arcdesk/devices/replay.py`: real-time pacing, loop, speed) and tested. The renderer snapshot test across two runs is pending.
  - Replay recordings through the desktop renderer.
  - *Refs:* R§27.4. *Depends:* 2.1. *Done when:* a replayed session renders identically across two runs (snapshot test). `PF` · Agent
- [x] **2.3 `arcdesk imu-bridge`.** **[v1.2]** Done: `arcdesk/bridge.py`, TCP 127.0.0.1:7701 by default, warns when listening beyond localhost. Sends the header, IMU frames and clock frames; answers pings with pongs. Loopback round trip measured p50 0.05 ms and p95 0.08 ms with a test asserting under 10 ms; the Mac-to-emulator measurement is in 5.x.
  - Stream live `.adim` frames over TCP (default port 7701), with a ping-based clock-offset exchange.
  - *Refs:* R§27.4. *Depends:* 2.1. *Done when:* a local socket test passes and MT-13 is met on loopback. `PF` `MAC` · Agent
- [x] **2.4 Spike S4: macOS per-display VNC ports.** **[v1.43]** Done 2026-12-27, and there are none: Screen Sharing serves one framebuffer of the whole desktop on 5900 only, and sent the probe only black pixels. See the v1.43 snapshot.
  - With Screen Sharing enabled (Q-5), check whether ArcDesk's virtual displays are served on 5901 and up, in what order, and whether more than one display can be controlled.
  - Write the findings into R§9 and R§10, and propagate them (3.14, 11.3).
  - *Refs:* R§8.4 Mode B, R§10. *Depends:* Q-5. *Done when:* the findings are recorded and macOS settings are restored afterwards. `MAC` · Agent + User
- [ ] **2.5 Real-motion recording library.**
  - While wearing the glasses, record: still periods, slow and fast turns, nods, tilts, and a 10-minute desk session.
  - This also confirms desktop head-motion directions, which were never verified while worn.
  - Store the files compactly in `testdata/recordings/`.
  - *Depends:* 2.1, Q-2. *Done when:* the recordings are committed (size-checked) and their direction checks are noted in the desktop README's verification table. `MAC` · User + Agent
- [ ] **2.6 Golden recordings for 1.8.**
  - Select and label the subset of 2.5 used by the golden tests.
  - *Depends:* 2.5. *Done when:* 1.8 runs on real recordings. `PF` · Agent

## 3. Phase 3: VNC Core

Milestone M2. The RFB client lives in `core` (JVM-testable). Exit: rungs C-1 and C-2 pass, MT-9 is met, and the Docker matrix is green. **[v1.16]** MT-9 is met; the matrix still lacks wayvnc (3.1). **[v1.17]** M2 is reached: the matrix has all five servers and is green in CI. Open in phase 3: 3.9 and 3.14, which need the Mac (Q-5). **[v1.44]** 3.9 is done; 3.14 was superseded in v1.43, so phase 3 has no open task.

- [x] **3.1 VNC server test matrix.** **[v1.17]** Done 2026-12-25: x11vnc `-clip` (`SERVER=x11vnc-clip`) and wayvnc 0.9.1 on headless Sway 1.10 (`android/testinfra/vnc/wayvnc`) joined the matrix; CI runs all five servers.
  - Docker containers for:
    - TigerVNC Xvnc (with multi-screen and SetDesktopSize allowed),
    - x11vnc (including `-clip`),
    - x0vncserver,
    - wayvnc on headless Sway.
  - Add a CI job.
  - *Refs:* VNC-31, R§9. *Depends:* 0.3, 0.4. *Done when:* every container starts with a known desktop image and a password. `PF` · Agent
  - **[v1.4]** TigerVNC Xvnc 1.12 is in: `android/testinfra/vnc` (Debian bookworm; xterm with known text, xclock, xeyes; `SECURITY=none|vncauth`; port on 127.0.0.1 only), `run-integration.sh`, and the CI job `vnc-integration`. Still to add: x11vnc (with `-clip`), x0vncserver and wayvnc on headless Sway.
  - **[v1.5]** x11vnc 0.9.16 and x0vncserver (X0tigervnc 1.12) added to the same image (`SERVER=x11vnc|x0vncserver`); `run-integration.sh` runs all three. Still to add: x11vnc with `-clip` (a per-monitor crop, mode B-like) and wayvnc on headless Sway.
- [x] **3.2 Transport and handshake.** **[v1.17]** Done 2026-12-25: the client connects to every server in the matrix. wayvnc has no VNC Authentication, so it is tested with None and with a password through VeNCrypt X509Plain.
  - RFB 3.3, 3.7 and 3.8; security types None (1) and VNC Authentication (2); ServerInit; pixel-format negotiation (32-bit).
  - *Refs:* VNC-01, VNC-02. *Depends:* 3.1. *Done when:* the client connects to every server in the matrix. `PF` · Agent
  - **[v1.4]** Implemented (`RfbClient.handshake`, `Des`); versions 3.889 (Apple) and 4.x map to 3.8. Scripted-server tests cover all three versions, auth failure with the server's reason, refusal, and no supported security type; DES matches `javax.crypto` on 500 random blocks. Connects to TigerVNC with None and with VNC Authentication; a wrong password is reported. Open until the rest of the matrix (3.1) exists.
  - **[v1.5]** Also connects to x11vnc and x0vncserver, with None and with VNC Authentication. Only wayvnc is left.
- [x] **3.3 Framebuffer model.** **[v1.4]** Done 2026-12-15: `Framebuffer` (ARGB `IntArray`, dirty rectangles merged past 64, overlap-safe copy, size caps, remote screen list, cursor shape, generation counter). Mapping onto `SourceSurface` happens with the renderer (5.6).
  - A CPU staging buffer, a dirty-rectangle accumulator and cursor state.
  - The surfaces list maps onto `SourceSurface` (R§4).
  - *Refs:* R§4, R§8.6. *Depends:* 3.2. *Done when:* unit tests cover partial updates, CopyRect overlaps and resizes. `PF` · Agent
- [x] **3.4 Lossless encodings.** **[v1.5]** Done 2026-12-15, with one caveat: TRLE has no server in the open-source matrix (RealVNC sends it), so it is covered by randomized unit round trips only.
  - Raw (0), CopyRect (1), Hextile (5), Zlib (6), TRLE (15) and ZRLE (16), with bounds checks on every rectangle.
  - *Refs:* VNC-10, R12. *Depends:* 3.3. *Done when:* the decoded output matches a reference capture, per encoding, against the matrix. `PF` · Agent
  - **[v1.4]** All six decoders written, with bounds checks; randomized round trips through independent test encoders pass for every one (ZRLE and Zlib keep one zlib stream across rectangles), and hostile data raises `RfbException` without crashing. Against Xvnc: ZRLE equals the server's screenshot, and Hextile and Raw equal ZRLE. Zlib, TRLE and CopyRect still need a server that sends them (x11vnc, 3.1).
  - **[v1.5]** Zlib verified against x11vnc (same pixels as ZRLE); CopyRect verified against Xvnc (a moved window, then pixel-exact against `xwd`).
- [x] **3.5 Tight encoding with JPEG.** **[v1.6]** Done 2026-12-15: `TightDecoder` with `JpegDecoder` (`ImageIoJpegDecoder` on the JVM); verified against Xvnc, x0vncserver and x11vnc (lossless methods exact; JPEG close to the server's screenshot). The Android `BitmapFactory` decoder is part of 5.6.
  - Hide the JPEG decoder behind an interface: ImageIO on the JVM, `BitmapFactory` on Android.
  - *Refs:* VNC-11. *Depends:* 3.4. *Done when:* Tight sessions decode correctly from Xvnc. `PF` · Agent
- [x] **3.6 Pseudo-encodings.** **[v1.9]** Done 2026-12-15 (see the v1.9 snapshot).
  - Cursor and XCursor; DesktopSize and ExtendedDesktopSize; LastRect; ContinuousUpdates and Fence; compression and quality levels; QEMU extended keys.
  - Verify each encoding number against rfbproto.
  - *Refs:* VNC-20 to VNC-25. *Depends:* 3.4. *Done when:* each is negotiated and exercised against a server that supports it. `PF` · Agent
  - **[v1.4]** Done and exercised against Xvnc: Cursor (-239), ExtendedDesktopSize (-308, including SetDesktopSize status), LastRect (-224). Done, unit-tested only: DesktopSize (-223), DesktopName (-307). Server Fence and EndOfContinuousUpdates messages are parsed, but the client does not yet enable ContinuousUpdates or answer fences. Still to do: XCursor, ContinuousUpdates/Fence, compression and quality levels, QEMU extended keys.
  - **[v1.5]** Cursor also exercised against x11vnc (18×18 shape). ~~x0vncserver sends an empty shape.~~ **[v1.9]** x0vncserver sends an empty shape until the cursor changes during the connection.
  - **[v1.6]** Done and exercised against Xvnc and x0vncserver: ContinuousUpdates (-313; enabled, unrequested updates, disabled with EndOfContinuousUpdates) and Fence (-312; requests answered, client pings echoed). Compression levels (-256 to -247) and JPEG quality levels (-32 to -23) are offered and accepted by all three servers. Still to do: XCursor (-240) and QEMU extended keys (-258).
- [x] **3.7 Multi-screen modes A and C.** **[v1.4]** Done 2026-12-15 on the JVM: the screen list from ExtendedDesktopSize is kept in `Framebuffer.screens`; `setDesktopSize` asks for a layout; against Xvnc a 3×1920×1080 request returns three screens at x = 0, 1920, 3840 with status OK, and `vncShot` writes one crop per screen (rung C-2). Placing the crops as surfaces is 5.6.
  - Split the ExtendedDesktopSize screen list into surface crops.
  - SetDesktopSize layout requests: for example, the `triple` preset asks for three 1920×1080 screens.
  - Default placement comes from the remote layout.
  - *Refs:* R§8.4. *Depends:* 3.6. *Done when:* rung C-2 passes against Xvnc. `PF` · Agent
- [x] **3.8 Input encoding.** **[v1.9]** Done 2026-12-15: the extended clipboard was the last part (see the v1.9 snapshot).
  - Pointer events with button masks, and scrolling as buttons 4 to 7.
  - A keysym mapping table from Android key codes, testable on the JVM.
  - Clipboard via legacy cut text and the extended clipboard (VNC-26, verify its number).
  - *Refs:* R§8.8. *Depends:* 3.2. *Done when:* xdotool-observed events in Xvnc match what was sent. `PF` · Agent
  - **[v1.4]** Message encoding done and byte-tested: KeyEvent, PointerEvent (clamped to the framebuffer), ClientCutText (Latin-1, `?` for anything else), SetDesktopSize. Still to do: the Android keysym table, scrolling as buttons 4 to 7, extended clipboard, the xdotool check, ~~and one pointer event at connect (see the v1.4 status finding)~~ **[v1.5]** (superseded by `placePointer`, see the v1.5 snapshot).
  - **[v1.5]** Done except the extended clipboard: `Keysym` (Android key codes, checked against `android.jar`; text; numpad with Num Lock on and off), `scroll` (buttons 4 to 7, held buttons kept), `typeText` (with the Shift hint), `placePointer`. On all three servers the X server sees exactly what was sent: button 1 and wheel buttons 4 to 7 (4 and 5 only on x11vnc) as XI2 raw events, the pointer position via `xdotool`, and typed text including capitals and symbols in the xterm.
- [x] **3.9 Further security types.** **[v1.44]** Done 2026-12-28: the ARD half logs in to this Mac's Screen Sharing with the macOS account. See the v1.44 snapshot.
  - Apple Remote Desktop (30) and VeNCrypt (19), including certificate pinning.
  - *Refs:* VNC-03, VNC-04. *Depends:* 3.2, Q-5 (for testing against macOS). *Done when:* logs in to macOS Screen Sharing with a user account, and to a VeNCrypt-enabled Xvnc. `PF` `MAC` · Agent
  - **[v1.8]** VeNCrypt half done 2026-12-15: X509None, X509Vnc and X509Plain with pinning or CA plus host-name checks; logs in to VeNCrypt-enabled Xvnc, x0vncserver and x11vnc in the Docker matrix (see the v1.8 snapshot). Still to do: Apple Remote Desktop (30), which needs Q-5 to test against macOS.
  - **[v1.43]** This Mac's Screen Sharing offers 30, 33, 36, 2 and 35. Testing ARD needs a login with the macOS account, the user's call. 2.4 found that a VNC-password session gets only black pixels, so ARD is also the next thing to try for real pixels.
  - **[v1.44]** Built and checked against this Mac: the account login works, and its frames are black too.
- [x] **3.10 Adaptive quality and metrics.** **[v1.11]** Done 2026-12-15: `QualityController` and `AdaptiveQuality`; on a link shaped to 3 Mbit/s in Docker, Xvnc and x11vnc both go from lossless to JPEG quality 4 in 2.3 s and back to lossless in 8–9 s once it recovers (see the v1.11 snapshot). Over Wi-Fi it is measured in 7.8 (MT-6, MT-7).
  - Measure update rate, bandwidth and round-trip time (via Fence).
  - Switch between ZRLE and Tight+JPEG, and set the quality level, from those measurements.
  - *Refs:* R§8.6. *Depends:* 3.5, 3.6. *Done when:* a bandwidth-shaped test (`tc` in Docker) shows the controller adapting. `PF` · Agent
  - **[v1.6]** Building blocks exist: `pingFence`/`lastRttMs`, `configureEncodings` (switch encoding, JPEG quality and compression mid-session), `Update.changedArea`, `bytesReceived`, `tightStats`. See the v1.6 findings on TigerVNC's lossless refresh and x11vnc's JPEG for text.
- [x] **3.11 Decoder fuzzing.** **[v1.16]** Done 2026-12-24: Jazzer 0.30.0, 15 coverage-guided targets in `android/core/src/jvmFuzz`. Every decoder, the message parser and the handshake ran 10⁷ inputs each. One crash found (an RFB 3.3 server choosing VeNCrypt), fixed, with a regression test and its input kept. `check` replays every target's seeds; `testinfra/fuzz/run-fuzz.sh` does the long runs.
  - A JVM fuzzing harness (Jazzer, licence per 0.2) for every decoder and the message parser.
  - *Refs:* VNC-30, R12. *Depends:* 3.4 to 3.6. *Done when:* MT-9 is met and every crash found is fixed with a regression test. `PF` · Agent
  - **[v1.7]** First harness in place without Jazzer: `RfbFuzzTest`, a seeded mutation fuzzer with no coverage guidance (see the v1.7 snapshot). 300,000 runs: no failures. Still to do: Jazzer coverage-guided runs per decoder for MT-9 (10⁷ each), and a long run scheduled off CI.
- [x] **3.12 Recorded session fixtures.** **[v1.7]** Done 2026-12-15: 9 sessions in `testdata/rfb`, replayed by `RfbFixtureReplayTest` in the CI unit job with no Docker; re-recorded with `run-integration.sh --capture`.
  - Capture raw RFB streams from the matrix and replay them in unit tests without servers.
  - *Refs:* VNC-32. *Depends:* 3.4. *Done when:* the CI unit tests run with no Docker. `PF` · Agent
- [x] **3.13 Headless demo tool.** **[v1.4]** Done 2026-12-15: `./gradlew :core:vncShot -Pargs="HOST PORT OUTDIR [--layout NxWxH] [--encodings a,b] [--seconds S]"` (password from `VNC_PASSWORD`). Against Xvnc: first frame in about 80–150 ms on loopback; rungs C-1 and C-2 demonstrated.
  - A JVM command-line tool that connects to a server and writes one PNG per remote screen.
  - *Depends:* 3.7. *Done when:* rungs C-1 and C-2 are demonstrated. `PF` · Agent
- [ ] **3.14 Mode B: one connection per macOS display.** **[v1.43]** Superseded: 2.4 found that macOS has no per-display ports to group. Two Mac displays as two placed screens will come from 11.3's own server with Mode D (11.5).
  - ~~Group several per-port connections into one host, with display ordering from 2.4.~~
  - *Refs:* R§8.4. *Depends:* 2.4, 3.9. *Done when:* two macOS displays are served as two surfaces with the right placement. `MAC` · Agent

## 4. Phase 4: SSH and Terminal Core

Milestone M3. Exit: an interactive session works against Docker `sshd`; recorded `vim` and `tmux` sessions render correctly; VNC works through an SSH tunnel.

- [x] **4.1 SSH library spike (D4).** **[v1.12]** Done 2026-12-15: D4 = sshj 0.50.0 with BouncyCastle 1.87 (companion index v1.5, R§22). Spike and results in `android/spikes/ssh`; see the v1.12 snapshot.
  - Compare sshj and Apache MINA SSHD on Ed25519 keys, local forwarding, keepalive, Android compatibility and API ergonomics.
  - Record the decision in R§22.
  - *Refs:* SSH-01, D4. *Depends:* 0.2, 0.3. *Done when:* D4 is decided, with notes. `PF` · Agent
- [x] **4.2 SSH test container.** **[v1.12]** Done 2026-12-15: `android/testinfra/ssh` (OpenSSH 9.2 on the VNC test image, Xvnc on localhost only, per-run client keys). The Docker CI job brings it up and runs the spike's 12 checks with sshj and BouncyCastle (`run-ssh-spike.sh`). **[v1.13]** Confirmed on GitHub (12/12). CI now runs `run-ssh-tests.sh` (the core's SSH service) in its place; both scripts share `container.sh`.
  - `sshd` with password and key authentication, and a VNC server bound to localhost behind it.
  - *Depends:* 3.1. *Done when:* a CI job brings it up. `PF` · Agent
- [x] **4.3 SSH transport service.** **[v1.13]** Done 2026-12-15: `SshConnection` and `SshHost` in `javaMain`; two shells, an exec and a tunnel share one TCP connection in-process and against OpenSSH. Reconnects after a dropped or frozen connection; see the v1.13 snapshot. **[v1.12]** Use sshj with BouncyCastle in `javaMain`, and avoid the pitfalls in the v1.12 snapshot: keepalive before connect, and BouncyCastle replacing Android's "BC" provider.
  - One connection per host, multiplexing shell sessions and local forwards.
  - Reconnect with backoff.
  - *Refs:* R§12. *Depends:* 4.1, 4.2. *Done when:* two shells and a forward share one connection in tests. `PF` · Agent
- [x] **4.4 Host-key verification.** **[v1.13]** Done 2026-12-15: `HostKeyCheck` and `KnownHosts` (in-memory for now; the app persists them). Tests cover first use, a match, a new key type and a changed key, which blocks without asking and stops reconnecting. Fingerprints equal OpenSSH's.
  - Trust on first use, showing the fingerprint; a changed key is a hard block with an explanation.
  - *Refs:* SSH-07. *Depends:* 4.3. *Done when:* tests cover first use, a match and a mismatch. `PF` · Agent
- [x] **4.5 Key management abstraction.** **[v1.13]** Done 2026-12-15: `SshKeys` behind `SshKeyStorage`. Generated Ed25519 and ECDSA keys, in OpenSSH's format, are read by `ssh-keygen` and log in to OpenSSH; imported `ssh-keygen` keys (Ed25519 with and without a passphrase, ECDSA, RSA) log in.
  - Generate (Ed25519/ECDSA) and import keys, behind a storage interface.
  - The Android Keystore implementation comes in 5.10.
  - *Refs:* SSH-06. *Depends:* 4.3. *Done when:* key-based login works through the abstraction. `PF` · Agent
- [x] **4.6 Terminal emulator (D5).** **[v1.14]** Done 2026-12-15: our own parser and screen model (`dev.arcdesk.core.term`), with widths from glibc. Recordings of bash, vim, htop, tmux and vttest (menus 1 and 2) made in tmux replay to tmux's own screens: 52 of 56 checkpoints exactly, and 4 vttest screens where tmux is wrong to vttest's description. Keyboard and mouse input encoding moves to the app's input work (5.x).
  - Integrate Termux `terminal-emulator` if 0.2 confirms Apache-2.0; otherwise write our own VT parser.
  - Conformance tests: a subset of vttest, and recorded `vim`/`tmux`/`htop` streams.
  - *Refs:* SSH-02, D5. *Depends:* 0.2. *Done when:* the recorded sessions produce the expected cell grids. `PF` · Agent
- [x] **4.7 Terminal text layout.** **[v1.15]** Done 2026-12-15: `TermSizing` (grid and font from the screen's angular size), `TermLayout` (backgrounds, glyphs, shapes, cursor), `TerminalTheme` (SSH-04) and `GlyphAtlas` (slot bookkeeping), in the shared core. Layout tests on eight screen sizes, and every recorded checkpoint laid out on four.
  - Turn the cell grid into glyph quads, with font sizing from angular size (R§8.5 maths).
  - Shared logic only; the GL renderer comes in 5.7.
  - *Refs:* SSH-03. *Depends:* 4.6, 1.10. *Done when:* layout tests pass for several sizes. `PF` · Agent
- [x] **4.8 VNC over SSH.** **[v1.13]** Done 2026-12-15: `SshConnection.tunnel` gives `RfbClient` its transport; the integration test decodes a 1920×1080 frame from the localhost-only Xvnc over the same connection as two shells. Choosing SSH per host is the app's (5.9). **[v1.12]** Shown in the spike: `RfbClient` over an sshj direct-tcpip channel's streams decodes a full frame from the localhost-only Xvnc, with no local listening socket.
  - The VNC client connects through an automatic local forward.
  - *Refs:* SSH-08, R§12. *Depends:* 3.2, 4.3. *Done when:* an integration test reaches the localhost-only VNC server in 4.2. `PF` · Agent

## 5. Phase 5: Android App Shell in the Emulator

Milestones M4 and M5. Exit: rungs C-3, C-4 and C-5 pass in the emulator.

- [x] **5.1 App structure and spike S10.** **[v1.19]** Done 2026-12-26; see the v1.19 snapshot. Spike S10's answer: a `Presentation` shown from a foreground service (type `connectedDevice`) works with no overlay permission.
  - Activity, foreground service, and `Presentation` on the emulator's secondary display (display discovery and mode listing).
  - **[v1.10]** The `app` module exists (0.3): a placeholder Activity, no backups, minSdk 29. The Presentation, the foreground service and the display discovery still wait on an emulator (0.6, Q-8).
  - *Refs:* R§6, R§24.2, S10. *Depends:* 0.3, 0.6. *Done when:* a solid colour shows on the secondary display from a `Presentation`. `PF` · Agent
- [x] **5.2 GLES 3 renderer.** **[v1.20]** Done 2026-12-26; see the v1.20 snapshot. The test pattern renders on the emulator's secondary display and matches the desktop renderer's frame within 0.15 mean difference per channel (48.8 dB).
  - Port the screen shader (adaptive supersampling, sharpening, curvature), meshes from 1.10, the stereo path and the HUD.
  - *Refs:* R§6. *Depends:* 5.1, 1.10. *Done when:* the test pattern renders sharply on the secondary display. `PF` · Agent
- [x] **5.3 Source framework.** **[v1.21]** Done 2026-12-27; see the v1.21 snapshot. Three screens of random rectangles (263 MB/s of uploads) hold 60.0 fps against 60.0 for a still picture. Every upload path matches the desktop renderer's frame exactly on the emulator's host GPU.
  - The `ScreenSource` interface, dirty-rectangle upload through a PBO ring, and the external-OES path.
  - *Refs:* R§4, R§6. *Depends:* 5.2. *Done when:* a synthetic source updating random rectangles holds the emulator's frame rate. `PF` · Agent
- [x] **5.4 Test pattern and replay steering.** **[v1.22]** Done 2026-12-27; see the v1.22 snapshot. Rung C-3 passes on the emulator.
  - *Refs:* R§7. *Depends:* 5.3, 1.5, 1.7. *Done when:* rung C-3 passes. `PF` · Agent
- [ ] **5.5 Bridge tracker.** **[v1.23]** App side done 2026-12-27 and checked with the simulator; see the v1.23 snapshot. Left: rung C-4, the real glasses worn on the Mac (`check-bridge.py --tracker auto --guided`).
  - Connect to `arcdesk imu-bridge` via `adb reverse tcp:7701 tcp:7701`. **[v1.23]** In the emulator, connect to `10.0.2.2:7701` instead: a direct route to the Mac, with a round trip of 1 ms typical against 44 ms through `adb reverse`.
  - *Refs:* R§27.4. *Depends:* 2.3, 5.4. *Done when:* rung C-4 passes and MT-13 is met end to end. `PF` `MAC` · Agent
- [x] **5.6 VNC source on Android.** **[v1.24]** Done 2026-12-27; see the v1.24 snapshot. Each remote monitor gets its own texture, not a crop of one shared texture (index 8.4, as amended in v1.16). Passwords wait for 5.10, so for now only hosts without one connect.
  - Core client plus GL upload, local cursor, surfaces as floating screens, and status.
  - **[v1.21]** Feed `PixelBufferSource` from the decoder, and ask for the next update only once the texture has caught up (`settled`, or no deferred rectangles). The upload budget then slows the server instead of piling up changes.
  - *Refs:* R§8. *Depends:* 3.7, 5.3. *Done when:* a three-screen Xvnc desktop floats in the emulator (part of C-5). `PF` · Agent
- [x] **5.7 SSH terminal source.** **[v1.25]** Done 2026-12-27; see the v1.25 snapshot. Tabs within a screen (SSH-05), scrollback and the clipboard (SSH-09) need input, so they come with 5.8.
  - Glyph-atlas GL text, see-through-aware themes, several sessions as several screens.
  - *Refs:* R§11. *Depends:* 4.6, 4.7, 5.3. *Done when:* `tmux` in the emulator renders and scrolls smoothly (part of C-5). `PF` · Agent
- [x] **5.8 Input and focus.** **[v1.26]** Done 2026-12-27; see the v1.26 snapshot. Not built: the desktop hotkeys (recentering waits for live tracking on the phone) and the optional gaze pointer. The captured-mouse path is built but needs the phone and a mouse to check.
  - Gaze focus with hysteresis and an indicator, the phone trackpad, hardware-keyboard routing, pointer capture and edge hand-off.
  - *Refs:* R§15, D8. *Depends:* 5.6, 5.7. *Done when:* typing reaches the screen you're looking at in the emulator (replay or bridge steering). `PF` · Agent
- [x] **5.9 Phone UI.** **[v1.28]** Done 2026-12-27; see the v1.28 snapshot. Not built: ~~workspaces~~ (**[v1.38]** built in 9.4), exporting and importing presets, a designed status view, and biometric unlock (5.10).
  - Room map, sliders, presets, hosts list and connection status.
  - *Refs:* R§16. *Depends:* 5.4. *Done when:* every screen field in R§17 can be edited live. `PF` · Agent
- [x] **5.10 Keystore-backed secrets.** **[v1.27]** Done 2026-12-27; see the v1.27 snapshot. Biometric unlock is not built: it needs a prompt in the phone UI (5.9).
  - Encrypt SSH keys, passphrases and VNC passwords with Android Keystore keys; optional biometric unlock.
  - *Refs:* R§12, SSH-06. *Depends:* 4.5. *Done when:* secrets survive restart, are absent from exports and backups, and nothing secret appears in the logs. `PF` · Agent
- [x] **5.11 Discovery and Wake-on-LAN.** **[v1.29]** Done 2026-12-27; see the v1.29 snapshot.
  - `_rfb._tcp` discovery through `NsdManager`, and per-host WoL.
  - *Refs:* R§8.9. *Depends:* 5.9. *Done when:* the Mac's Screen Sharing appears in the hosts list from the emulator (network permitting). `PF` · Agent
- [x] **5.12 Glasses USB driver (L0 and L1) against fakes.** **[v1.30]** Done 2026-12-27; see the v1.30 snapshot.
  - `UsbManager` permission, the device filter, interface claim (force), interrupt reads, and the L1 alternatives.
  - Unit-test with fake descriptors and recorded frames. Hardware validation comes in 7.1.
  - *Refs:* R§5, R§26.2. *Depends:* 1.2, 1.3. *Done when:* fake-device tests cover every failure mode F1 to F6. `PF` · Agent

## 6. Phase 6: Fallback Prototypes and First-Phone Readiness

Milestones M6 and M7. Exit: the probe tool is ready; the L5 and L6 prototypes drive desktop ArcDesk; the L4 study is written.

- [x] **6.1 Glasses USB Probe tool (S11).** **[v1.31]** Done 2026-12-27; see the v1.31 snapshot. L2 is only detected (Shizuku, root), since L2 isn't built.
  - A debug screen or small app that:
    - lists devices, interfaces and endpoints,
    - tries levels L0 then L1, then L2 if Shizuku or root is present,
    - measures the sample rate,
    - classifies failures F1 to F6,
    - exports a report as JSON and text.
  - *Refs:* R§26.1, R§26.3. *Depends:* 5.12. *Done when:* fake-device runs produce correct reports, and one tap shares the report. `PF` · Agent
- [ ] **6.2 L5 firmware prototype (S12).**
  - On the XIAO nRF52840 Sense: read the IMU at about 200 Hz with device timestamps, and send batched `.adim` frames as BLE GATT notifications.
  - *Refs:* R§26.2 L5. *Depends:* 1.4, Q-3. *Done when:* the board streams continuously for 30 minutes without gaps. `PF` · Agent + User
- [ ] **6.3 Desktop `--tracker ble:<name>`.**
  - Consume the L5 stream with bleak.
  - Use the two-pose `calibrate` wizard to align the board with the glasses.
  - *Refs:* R§27.5. *Depends:* 6.2. *Done when:* MT-14 is met and the screens stay anchored with the add-on alone. `MAC` · Agent
- [ ] **6.4 L6 webcam head-pose prototype (S13).**
  - MediaPipe Face Landmarker on the Mac webcam produces orientation and position samples, used as a yaw-correction source in desktop ArcDesk.
  - *Refs:* R§26.2 L6, R§27.2. *Depends:* 1.11 (design), 2.2. *Done when:* MT-15 is met with the glasses on, and tracking quality with glasses on is noted (R15). `MAC` · Agent
- [x] **6.5 L4 dongle design study (S14).** **[v1.33]** Done 2026-12-27: [`Plans/arcdesk-l4-dongle-study-v1.0.md`](arcdesk-l4-dongle-study-v1.0.md), linked from index 26.4; see the v1.33 snapshot.
  - A paper study covering:
    - passthrough board options that keep DisplayPort Alt Mode,
    - MCU choice (ESP32-S3 USB OTG vs RP2040 with PIO-USB),
    - BLE vs CDC to the phone,
    - parts cost,
    - go/no-go criteria.
  - *Refs:* R§26.2 L4, R13, D13. *Done when:* the study is in `Plans/` and linked from R§26. `PF` · Agent

## 7. Phase 7: First Hardware Session

Needs the phone and the glasses (Q-1). **[v1.19]** Both are here: the Sonim XP8 (Android 10) drives the glasses over USB-C. Exit: rung C-6 passes; the ladder level is chosen; all findings are propagated across this plan and the index in one version bump.

- [x] **7.1 Spike S1: motion sensor on Android.** **[v1.48]** Done 2026-12-28: L0 works on the XP8, with none of F1 to F6. The report is [`Plans/hardware/xp8-rayneo-2026-12-28.md`](hardware/xp8-rayneo-2026-12-28.md); see the v1.48 snapshot.
  - Run the probe (6.1) with the glasses in DisplayPort Alt Mode.
  - Classify the failure as F1 to F6, or record success.
  - Choose the ladder level.
  - *Refs:* R§26, R1. *Depends:* 6.1, Q-1. *Done when:* the report is stored in `Plans/hardware/`, R§26 is updated, and phases 8 and 12 are re-scoped. `HW` · User + Agent
- [ ] **7.2 Spike S2, part 1: display modes.** **[v1.48]** The modes are recorded on the XP8: 1920×1080 at 60 and 59 Hz only, with no 120 Hz and no 3840×1080 in 2D. Still to do: apply `preferredDisplayModeId`, and see what the glasses offer after the 3D command (`0x06`).
  - List the glasses' modes on the phone, check whether 120 Hz and 3840×1080 are available, and apply `preferredDisplayModeId`.
  - *Refs:* R§6. *Depends:* 5.1, Q-1. *Done when:* the modes are recorded and the chosen mode applies. `HW` · Agent
- [ ] **7.3 Spike S2, part 2: frame pacing on the real path.**
  - Compare Choreographer, `eglPresentationTimeANDROID` and `SurfaceControl` approaches; measure MT-2 and MT-3.
  - *Refs:* R§6, R2, P7. *Depends:* 7.2. *Done when:* a pacing approach is chosen with measurements. `HW` · Agent
- [ ] **7.4 Permission and plug-in flow.**
  - Device-filter auto-launch, the permission prompt, replug and sleep/wake (F6).
  - *Refs:* R§5. *Depends:* 7.1. *Done when:* plugging in launches ArcDesk with the sensor running, with no more than one prompt. `HW` · Agent
- [ ] **7.5 Spike S6: battery and heat baseline.** **[v1.48]** First readings during the XP8 checks: about 4.4 W from the battery, 25 to 35% an hour, CPU about 41 °C. The baseline sessions are still to do.
  - *Refs:* R3. *Depends:* 7.3. *Done when:* MT-11 and MT-12 baselines are recorded. `HW` · User + Agent
- [x] **7.6 Spike S8: pass-through charging adapter.** ~~**[v1.48]** With the glasses on, the XP8 reported no charging: it was the USB power source. Whether the adapter had power then is still to confirm with the user.~~ **[v1.50]** Done 2026-12-28 for the user's adapter: it fails. With power in, charging connected for 0.2 to 0.4 s about every 4 s (9 times in 34 s), and the glasses' picture glitched. The user thinks it is shorted and retired it. Another adapter needs its own test.
  - Check video, the sensor and charging at the same time.
  - *Refs:* R§3, R3. *Depends:* Q-6. *Done when:* the result is recorded per adapter. `HW` · User
- [ ] **7.7 Spike S5: Shizuku basics on the phone.**
  - Create a virtual display, launch an app on it and inject input.
  - *Refs:* R§14, R5. *Depends:* Q-1. *Done when:* the result is recorded with the Android version and phone model. `HW` · Agent
- [ ] **7.8 Real Wi-Fi VNC latency.**
  - *Refs:* R§8.6, R8. *Depends:* 5.6. *Done when:* MT-6 and MT-7 are measured against the Mac and a Linux host. `HW` · Agent

## 8. Phase 8: Android Hardware Integration

Exit: rungs C-7 and C-8 pass; MT-1, MT-2, MT-3, MT-6, MT-7, MT-8, MT-11 and MT-12 are met or explained.

- [ ] **8.1 Production glasses driver** at the ladder level from 7.1, with buttons, 2D/3D, 60/120 Hz, and recentering on wake. **[v1.48]** Re-scoped by 7.1: the level is L0. Reads now keep 16 requests queued, which meets MT-1, and the tracker counts lost samples from the glasses' timestamps. Left: buttons, 2D/3D and recentering on wake. The XP8 offers no 120 Hz mode.
  - *Refs:* R§5, R§26. *Depends:* 7.1. *Done when:* MT-1 is met on the phone. `HW` · Agent
- [ ] **8.2 Pacing, 120 Hz and stereo** as chosen in 7.3, including side-by-side 3D. **[v1.48]** The glasses offer only 60 Hz on the XP8, so there MT-2 is gated at its 60 Hz fallback.
  - *Refs:* R§6. *Depends:* 7.3. *Done when:* MT-2 and MT-3 are met in 2D, and stereo parallax matches desktop. `HW` · Agent
- [ ] **8.3 Calibration on the phone.**
  - Per-device gyro bias persistence, and the two-pose axis wizard in the phone UI.
  - *Refs:* R§5. *Depends:* 8.1. *Done when:* a restart is drift-free within MT-4. `HW` · Agent
- [ ] **8.4 Screen-off operation.**
  - The phone screen off or dimmed while the glasses keep rendering.
  - *Refs:* R§16. *Depends:* 8.2. *Done when:* a 30-minute session runs with the phone screen off. `HW` · Agent
- [ ] **8.5 Battery and heat modes.**
  - A 60 Hz cap, and lower VNC quality in battery saver.
  - *Refs:* R§19, R3. *Depends:* 7.5. *Done when:* MT-11 and MT-12 targets are met or the gap is documented. `HW` · Agent
- [ ] **8.6 End-to-end work session.**
  - The Mac over VNC (three screens) plus SSH, with gaze focus and a Bluetooth keyboard, for 30 minutes.
  - *Refs:* G2, G3, G6. *Depends:* 8.1, 8.2, 5.6 to 5.8. *Done when:* rung C-8 passes. `HW` · User + Agent
- [x] **8.7 Pixel uploads through a `Surface`.** **[v1.48]** New, from the XP8. **[v1.50]** Done 2026-12-28 without a `Surface`: the cost was the buffers' storage. See the v1.50 snapshot.
  - On its Adreno 508, each texture update from a pixel buffer costs about 3 ms (1.5 ms to map, 1.5 ms to unmap and `glTexSubImage2D`), whatever its size. Two animated pixel screens take the glasses to 32 to 47 fps.
  - ~~Give CPU-pixel sources (VNC, the test pattern) an `ImageWriter` into a `SurfaceTexture`, drawn as an external texture as video and the mirror are. Keep the pixel-buffer path where it is faster.~~ **[v1.50]** The cost scaled with the buffer's storage (a whole frame), not the bytes used. Storage of just the upload's size costs about 0.5 ms for 200 KB on the Adreno, but more on the emulator. So `PboStorage` measures both ways on the device and keeps the cheaper.
  - *Refs:* R§6, R§19. *Depends:* 5.3. *Done when:* two 1080p screens changing every frame hold MT-2 on the XP8. `HW` · Agent

## 9. Phase 9: Local Sources and Workspaces

- [x] **9.1 Phone mirror.** ~~**[v1.37]** The `PF` part is done; the `HW` part waits for the XP8 (`check-mirror.py` there). See the v1.37 snapshot.~~ **[v1.48]** Done 2026-12-28: `check-mirror.py` passes on the XP8 with the glasses. See the v1.48 snapshot.
  - MediaProjection, with the `mediaProjection` foreground-service type and per-session consent.
  - *Refs:* R§13, R11. *Depends:* 5.3. *Done when:* the phone screen floats with zero-copy capture. `PF` (emulator) then `HW` · Agent
- [x] **9.2 Web screens.** **[v1.34]** Done 2026-12-27; see the v1.34 snapshot.
  - An app-owned virtual display containing a `Presentation` with a WebView.
  - *Refs:* R§13. *Depends:* 5.3, 5.8. *Done when:* a web page can be browsed with the trackpad and keyboard. `PF` · Agent
- [ ] **9.3 Video screens.** ~~**[v1.36]** The `PF` part is done; the 1080p60 frame rate waits for the XP8 (`check-video.py` there). See the v1.36 snapshot.~~ **[v1.48]** On the XP8 the glasses hold 58.5 to 60 fps with a 1080p60 video, once video screens skip sharpening. But the screen shows only 53.7 of the 60 frames a second, so `check-video.py`'s 95% gate fails. ~~Still to do: find where those frames go.~~ **[v1.51]** Found; see the v1.51 snapshot. A 30 fps video shows every frame. A 60 fps one loses about 10% before the app sees them. Showing them all needs a frame queue: each frame latched on arrival on a second GL context and copied into a ring of textures, shown one per display frame. **[v1.53]** The frame queue is built (`PF`), and kept for video faster than 52 fps; see the v1.53 snapshot. Still to do: `check-video.py` on the XP8 with the glasses, with the queue and with `--no-queue`, for whether the copy costs the glasses' frame rate.
  - ~~Media3 ExoPlayer~~ **[v1.36]** The platform `MediaPlayer` rendering to a SurfaceTexture.
  - *Refs:* R§13. *Depends:* 5.3. *Done when:* 1080p60 video plays without dropping the glasses' frame rate. `PF` then `HW` · Agent
- [x] **9.4 Workspaces.** **[v1.38]** Done 2026-12-27; see the v1.38 snapshot.
  - Named sets of sources plus their layout; one tap connects all of them.
  - *Refs:* R§16. *Depends:* 5.9, 9.1 to 9.3. *Done when:* "Desk" (VNC triple + SSH + a web screen) restores in one tap. `PF` · Agent
- [x] **9.5 PDF screen** using `PdfRenderer`. **[v1.35]** Done 2026-12-27; see the v1.35 snapshot.
  - *Refs:* R§13. *Depends:* 9.2. *Done when:* a PDF reads well at the default size. `PF` · Agent

- [ ] **9.6 Trackpad gestures and the phone's keyboard.** **[v1.52]** Added 2026-12-29 at the user's request ("trackpad controls (two finger scroll, three finger gestures, pinch and configuration)"), after using the trackpad one-handed with the glide keyboard on the XP8, and after they found the keyboard couldn't be dismissed. The `PF` part is done; see the v1.52 snapshot.
  - Two fingers: scroll up, down and across, coasting after the lift; a pinch resizes the screen in view or zooms its content.
  - Three fingers: across moves focus (5.8); up and down show and hide the keyboard; a tap middle-clicks. Each settable.
  - One hand: a scroll strip along an edge, tap then drag, hold then lift to right-click.
  - The keyboard is the app's to show and hide: a Keyboard button, the three-finger swipes, Back. Enter goes to the screen.
  - Settings on the Input tab, kept on the phone.
  - *Refs:* R§15. *Depends:* 5.8. *Done when:* each gesture reaches the screen with focus (`check-trackpad.py`), and on the XP8 the keyboard hides and the gestures feel right to the user. `PF` then `HW` · Agent + User

## 10. Phase 10: Shizuku Virtual Displays

Exit: rung C-9 passes.

- [ ] **10.1 Guided Shizuku setup** (Wireless Debugging pairing, and restart guidance after reboots).
  - *Refs:* R§14. *Depends:* 7.7. *Done when:* a first-time user completes setup from inside the app. `HW` · Agent
- [ ] **10.2 App-display source.**
  - Create a display, launch the app on it, inject input and handle the soft keyboard (IME).
  - *Refs:* R§14, R§15. *Depends:* 10.1, 5.8. *Done when:* two different apps run as two floating screens. `HW` · Agent
- [ ] **10.3 Per-version shims and regression tests.**
  - Run against emulator API levels 29 to 36, following scrcpy's fixes.
  - *Refs:* R§14, R5. *Depends:* 10.2. *Done when:* the CI emulator matrix passes. `PF` · Agent
- [ ] **10.4 Play-safe build flavour** without Shizuku.
  - *Refs:* R§14, R10, D6. *Depends:* 10.2. *Done when:* the flavour builds with no hidden-API references. `PF` · Agent

## 11. Phase 11: Desktop ArcDesk as Host

Exit: rung C-10 passes.

- [x] **11.1 `arcdesk host` command.** **[v1.39]** The X11 part is done; ~~the macOS run waits for the user, because it adds three displays and moves windows~~. See the v1.39 snapshot. **[v1.43]** Done 2026-12-27: on the Mac it made the three displays and put them back, three times. See the v1.43 snapshot.
  - Create virtual displays without glasses attached, and restore on exit.
  - *Refs:* R§10. *Depends:* desktop ArcDesk display code. *Done when:* `arcdesk host --preset triple` creates and restores three displays on macOS and on X11 (Docker). `PF` `MAC` · Agent
- [x] **11.2 `GET /api/host` endpoint.** **[v1.40]** Done 2026-12-27; see the v1.40 snapshot.
  - Publishes displays, VNC ports and layout (with yaw/pitch suggestions), under the existing security model.
  - *Refs:* R§10. *Depends:* 11.1. *Done when:* the endpoint is covered by control-server security tests. `PF` · Agent
- [x] **11.3 macOS serving.** **[v1.45]** Done 2026-12-28: `arcdesk host` serves each Mac display on its own port; the app shows them pixel-exact on the emulator (`check-host-mac.py`). See the v1.45 snapshot.
  - ~~Use the per-display ports if 2.4 is positive; otherwise run a spike for a native RFB server fed by ScreenCaptureKit.~~ **[v1.43]** 2.4 found no per-display ports, so: a spike, then a native RFB server fed by ScreenCaptureKit, with one port per display on 127.0.0.1 from 5901, as 11.4 serves X11. `/api/host` then gives each display's port, and Mode D works unchanged.
  - *Refs:* R§10. *Depends:* 2.4, 11.1. *Done when:* the phone sees each host display separately. `MAC` · Agent
- [x] **11.4 Linux X11 serving.** **[v1.41]** Done 2026-12-27; see the v1.41 snapshot.
  - Orchestrate one `x11vnc -clip` per monitor, or a multi-screen server.
  - *Refs:* R§10. *Depends:* 11.1, 3.1. *Done when:* the Docker test shows N monitors as N surfaces. `PF` · Agent
- [ ] **11.5 Mode D on Android.** **[v1.42]** The `PF` part is done: rung C-10 passes on the emulator against a Linux host in Docker (`check-host.py`). The `HW` part waits for the XP8 and a real computer. See the v1.42 snapshot.
  - Fetch the layout over the SSH tunnel and auto-create screens.
  - *Refs:* R§8.4 Mode D. *Depends:* 11.2, 4.8, 5.6. *Done when:* rung C-10 passes. `PF` then `HW` · Agent

## 12. Phase 12: Head-Tracking Fallbacks, Productized

Scope is set by 7.1. If L0 works, 12.2 and 12.3 remain valuable as other-glasses support and drift correction (R§26.5). **[v1.48]** L0 works on the XP8 (7.1), so 12.1 isn't needed there.

- [ ] **12.1 Harden L1 and L2** (only if 7.1 needs them). **[v1.48]** Not needed on the XP8, where L0 works; kept for other phones.
  - *Refs:* R§26.2. *Depends:* 7.1. *Done when:* the chosen level is reliable across 20 replug and sleep cycles. `HW` · Agent
- [ ] **12.2 L5 add-on product.**
  - Firmware v1, an Android BLE tracker, a mount design and a setup guide.
  - *Refs:* R§26.2 L5, R14. *Depends:* 6.2, 6.3. *Done when:* MT-14 is met on the phone and a 30-minute session holds anchoring. `HW` · Agent + User
- [ ] **12.3 L6 camera tracker on Android.**
  - MediaPipe `tasks-vision` providing yaw correction, follow mode and lean-in depth.
  - *Refs:* R§26.2 L6, R15. *Depends:* 6.4, 1.11. *Done when:* MT-15 is met on the phone. `HW` · Agent
- [ ] **12.4 L4 dongle prototype** (conditional on D13: only if L0 to L3 fail and L5 isn't good enough).
  - *Refs:* R§26.4, R13. *Depends:* 6.5, 7.1. *Done when:* the study's go criteria are met and a prototype passes video and 500 Hz IMU. `HW` · Agent + User
- [x] **12.5 L7 pan-with-phone mode.** **[v1.47]** Done 2026-12-28: look by dragging on the trackpad, by a swipe to a screen, or by tilting the phone (tracker `phone`). `check-look.py` passes on the emulator; see the v1.47 snapshot.
  - *Refs:* R§26.2 L7. *Depends:* 5.8. *Done when:* the workspace is navigable without head tracking. `PF` · Agent

## 13. Phase 13: Beyond

- [ ] **13.1 H.264 path:** Open H.264 encoding (VNC-12) or an `arcdesk host` stream, decoded zero-copy with MediaCodec.
  - *Refs:* R§7, R§8.3. *Depends:* 11.x, 3.x. `PF` then `HW` · Agent
- [ ] **13.2 RDP via FreeRDP.**
  - *Refs:* R§7, R§18. *Depends:* 0.2. `PF` · Agent
- [ ] **13.3 Virtual environments:** 360° backdrops, scenes, glTF rooms, plus a brightness control.
  - *Refs:* R§6. `PF` · Agent
- [ ] **13.4 Mosh (licence-clean) and a Termux local shell.**
  - *Refs:* SSH-12, SSH-13. `PF` · Agent
- [ ] **13.5 Distribution:** GitHub releases, F-Droid and an optional Play flavour. **[v1.1]** F-Droid only once the repo is public (D6 amended); GitHub release APKs can start earlier.
  - *Refs:* D6, R10. *Depends:* 10.4. `PF` · Agent + User
- [ ] **13.6 Kotlin/Wasm browser harness:** WebHID and WebGL2 in desktop Chrome (optional).
  - *Refs:* R§24.3. *Depends:* 1.x. `PF` `MAC` · Agent

## 14. Metrics Register

| ID | Metric | Target | How measured | Refs | Status |
|---|---|---|---|---|---|
| MT-1 | IMU sample rate on the phone | 500 Hz (RayNeo, L0); ≥150 Hz for L5 | probe (6.1), app status | R§19 | ~~not measured~~ **[v1.48]** Met on the XP8 with queued reads: 500/s, 0 to 33 lost a minute (at most 0.1%). One read at a time lost 1.7 to 2.5% |
| MT-2 | Glasses render rate | ≥112 fps median at 120 Hz mode (60 Hz fallback: ≥58) | in-app frame timing on the real path | R§19, R2 | ~~not measured~~ **[v1.48]** XP8 at 60 Hz (no 120 Hz mode): two virtual screens 60.3 fps; a test pattern 58.2 to 58.9; two animated pixel screens 32 to 47 (8.7); a 1080p60 video 58.5 to 60, showing 53.7 frames a second (9.3) **[v1.50]** With storage sized to each upload (8.7): three screens of random rectangles hold 59 to 60 fps while uploading 91 to 103 MB/s, and two animated pixel screens upload everything every frame at 60 fps |
| MT-3 | Render time per frame (GPU) | ≤4 ms on a recent flagship | GPU timer queries | R§19 | not measured |
| MT-4 | Drift at rest after warm start | ≤0.5° per minute of yaw with saved bias | 10-minute still recording | R§5 | not measured |
| MT-5 | Kotlin vs Python filter agreement | ≤0.01° per sample on every golden recording | golden tests (1.8) | R§25.3 | ~~not measured~~ **[v1.2]** met on the simulated recording (max difference 0.0); real recordings pending |
| MT-6 | VNC update rate, 1080p text work over Wi-Fi | 30–60 updates/s | client metrics (3.10) | R§19 | not measured **[v1.11]** the metric exists (`AdaptiveQuality.updateRate`); in Docker at 3 Mbit/s with a photo slideshow: 17.7 updates/s on Xvnc, 3.6 on x11vnc; Wi-Fi waits on 7.8 |
| MT-7 | VNC input-to-update latency on the LAN | ≤80 ms median | Fence round-trip + timestamped echo test | R§19, R8 | not measured |
| MT-8 | Three 1080p remote screens | glasses render rate stays within MT-2 | 8.6 session | R§19 | not measured |
| MT-9 | Decoder robustness | 0 crashes after 10⁷ fuzz iterations per decoder | Jazzer (3.11) | VNC-30, R12 | ~~not measured~~ **[v1.7]** 0 failures in 3×10⁵ mutation runs across all decoders (no coverage guidance; not yet MT-9) **[v1.16]** Met: Jazzer, 10⁷ inputs on each of 12 decoder targets, the message parser and the handshake, with no open findings (one handshake crash found and fixed) |
| MT-10 | Terminal scrolling | full glasses frame rate while scrolling | frame timing during `yes` / `htop` | R§19 | not measured |
| MT-11 | Battery life with glasses and one VNC host | ≥2 h | 7.5, 8.5 | R§19, R3 | ~~not measured~~ **[v1.48]** First reading on the XP8, during the checks: about 4.4 W, 25 to 35% an hour; the 7.5 session is still to do |
| MT-12 | Thermal | ≥60 Hz sustained for 60 min | 7.5, 8.5 | R§19, R3 | ~~not measured~~ **[v1.48]** CPU about 41 °C and GPU 35 °C during the XP8 checks, thermal status 0; the 60-minute run is still to do |
| MT-13 | IMU bridge latency (Mac → emulator) | ≤10 ms p95 | timestamped echo through the bridge | R§27.4 | ~~not measured~~ **[v1.2]** loopback 0.08 ms p95; the emulator path waits on 5.x **[v1.23]** Met on the emulator via `10.0.2.2`: round trip p50 0.9 ms, p95 4.2 ms (three runs: 1.5–7.5 ms). Through `adb reverse`: p50 44 ms, p95 54 ms (not met). |
| MT-14 | L5 add-on latency and rate | ≤20 ms p95, ≥150 Hz | device vs host timestamps | R§26.2, R14 | not measured |
| MT-15 | Yaw drift with camera correction | ≤1° per 10 min | 10-minute session with L6 on | R§26.5, R15 | not measured **[v1.3]** synthetic (1.11): 0.32° per 9.5 min, against 11.4° uncorrected; the real measurement waits on 6.4 |
| MT-16 | Text legibility | 12 pt remote text readable at default screen size and distance | structured reading test with the glasses | R§8.5, R9 | not measured |
| MT-17 | Desktop regression | desktop unit tests pass (24 at plan start) | CI (0.4) | — | ~~24 passing~~ **[v1.2]** 34 passing |

## 15. Curriculum Ladder

Capability demos in rising difficulty. Each rung must pass before work that depends on it is called done.

| Rung | Demonstration | Pass criteria | Tasks | Phone? |
|---|---|---|---|---|
| C-0 | Recorded head motion replays through the Kotlin core | MT-5 met | 1.1–1.8, 2.1 | no |
| C-1 | The JVM client draws a remote Xvnc desktop to PNG | pixel match with a server-side screenshot | 3.2–3.4, 3.13 | no |
| C-2 | A three-screen Xvnc layout splits into three surfaces | three PNGs at the requested sizes; layout from SetDesktopSize | 3.7, 3.13 | no |
| C-3 | A test pattern floats on the emulator's secondary display, steered by replay | turns in the recording move the view correctly. **[v1.22]** Met 2026-12-27 (`check-replay.py`) | 5.1–5.4 | no |
| C-4 | The real glasses on the Mac steer the emulator live | MT-13 met; directions correct | 2.3, 5.5 | no (Mac + glasses) |
| C-5 | The emulator shows a live three-screen VNC desktop plus an SSH terminal, with gaze focus | typing reaches the screen in view; cursor local **[v1.24]** VNC part met (5.6, `check-vnc.py`): three monitors asked for and made, textures equal to the server's pixels, the cursor drawn locally where the app points. ~~The terminal (5.7) and typing (5.8) are next.~~ **[v1.25]** Terminal part met (5.7, `check-term.py`): tmux sessions on two screens, text equal to tmux's, smooth scrolling. ~~Typing (5.8) is next.~~ **[v1.26]** Met 2026-12-27: typing reaches the screen in view (5.8, `check-input.py`). | 5.6–5.8 | no |
| C-6 | First phone: the probe reports sensor status; a test pattern shows on the real glasses | report saved; ladder level chosen | 6.1, 7.1, 7.2 | yes |
| C-7 | Head-tracked screens on the phone at target frame rate | MT-1, MT-2, MT-3 met | 8.1–8.3 | yes |
| C-8 | 30-minute work session: Mac over VNC (three screens) + SSH | MT-6, MT-7, MT-8 met; no reconnect failures | 8.6 | yes |
| C-9 | Two Android apps run as floating screens via Shizuku | input and keyboard work on both | 10.1–10.2 | yes |
| C-10 | `arcdesk host --preset triple` auto-lays out on the phone | screens appear in the host's arrangement with no manual setup **[v1.42]** Met on the emulator against X11 in Docker (11.4, 11.5, `check-host.py`): one tap, three screens where the host puts them, pixels exact. ~~The phone and a macOS host (11.1, 11.3) remain~~ ~~**[v1.43]** The phone and macOS serving (11.3) remain; 11.1 is done on the Mac~~ **[v1.45]** The phone remains. macOS serving (11.3) is done, and checked on the emulator against this Mac (`check-host-mac.py`) | 11.1–11.5 | yes |

**[v1.4]** C-1 and C-2 met on 2026-12-15 against TigerVNC Xvnc 1.12 (`VncServerIntegrationTest`, run in CI by `vnc-integration`). C-0 is met on simulated data only (1.8 waits on Q-2).

## 16. Risk Register

Index risks keep their IDs (R§21); this register adds owners, triggers and the tasks that retire them. Plan-level risks are XR-n.

| ID | Risk (short) | Trigger to watch | Mitigating tasks | Owner | Status |
|---|---|---|---|---|---|
| R1 | Android can't read the glasses' IMU | 7.1 probe shows F1–F6 | 6.1, 7.1, 12.1–12.5 (ladder, R§26) | Agent | Open |
| R2 | Frame pacing tied to the phone panel | MT-2 missed in 7.3 | 7.3, 8.2 | Agent | Open |
| R3 | Battery and heat | MT-11 or MT-12 missed | 7.5, 7.6, 8.5 | Agent | Open |
| R4 | Few phones with DisplayPort Alt Mode | phone choice (Q-1) | Q-1 criteria (R§25.6); compatibility list | User | ~~Open~~ **[v1.19]** Closed for the first hardware session: the Sonim XP8 has it |
| R5 | Shizuku API drift | 10.3 matrix failures | 10.3 | Agent | Open |
| R6 | GPL contamination | 0.2 finds a GPL dependency | 0.2, D7 | Agent | Mitigated by design |
| R7 | VNC server diversity | 3.1 or 3.9 failures | 3.1, 3.9, 3.14 | Agent | Open |
| R8 | Wi-Fi latency and jitter | MT-6 or MT-7 missed | 3.10, 7.8 **[v1.11]** (3.10 done: quality follows the link; a large token bucket could make it climb too early, see the v1.11 snapshot) | Agent | Open |
| R9 | Text legibility | MT-16 missed | 1.10, 5.2, 3.7 | Agent | Open |
| R10 | Play Store policy | Play submission | 10.4, 13.5 | User | Open |
| R11 | MediaProjection rules | 9.1 friction | 9.1 | Agent | Open |
| R12 | Security of server data and credentials | fuzz crashes; secrets in logs | 3.11, 4.4, 5.10 **[v1.12]** (SSH tunnels are channel streams, not local ports other apps could reach; ~~sshj has no post-quantum key exchange yet~~; **[v1.13]** sshj with BouncyCastle negotiates `mlkem768x25519-sha256` with OpenSSH 9.9 and later, curve25519 with older servers; a changed host key is a hard block) **[v1.27]** Stored credentials are encrypted with a Keystore key (5.10, `check-secrets.py`) | Agent | Open |
| R13 | Dongle signal integrity | 6.5 study verdict | 6.5, 12.4 | Agent + User | Open |
| R14 | Add-on latency and alignment | MT-14 missed | 6.2, 6.3, 12.2 | Agent | Open |
| R15 | Camera tracking quality with glasses on | MT-15 missed | 6.4, 12.3 | Agent | Open |
| XR-1 | Phone acquisition delayed | Q-1 open after phases 0–6 | phase order puts all phone-free work first | User | ~~Open~~ **[v1.19]** Closed 2026-12-26 |
| XR-2 | The emulator hides real GPU or pacing problems | C-6/C-7 regressions vs emulator | P7: measure only on the real path (7.3) | Agent | Open |
| XR-3 | Scope creep from phases 9–13 before C-8 | work started past phase 8 before C-8 passes | gate: C-8 before phases 9–13 except 9.2 and 9.3 in the emulator | Agent + User | Open |
| XR-4 | Shared core drifts from desktop behaviour | MT-5 or MT-17 regressions | golden tests (1.8) in CI (0.4) | Agent | Open |
| XR-5 | CI cost on a private repo | Actions minutes warnings | 0.4 keeps Docker jobs on demand **[v1.10]** (the Docker job runs on every push today; Robolectric's Android jars are cached) | User | Open |

## 17. Collaborator Queue

| ID | Item | For | Blocks | Status |
|---|---|---|---|---|
| Q-1 | Get an Android phone with USB-C DisplayPort Alt Mode (criteria in R§25.6) | User | phase 7 onward | ~~Open~~ **[v1.19]** Done 2026-12-26: Sonim XP8 (XP8800, Verizon build, Android 10). The user has used its video out with these glasses and with projectors (R§3, R§25.6) |
| Q-2 | Wear the glasses for recording sessions (2.5), which also confirms desktop head-motion directions | User | 2.5, 2.6, 1.8 (real data) | ~~Open~~ **[v1.19]** Approved 2026-12-26; the session (about 25 minutes) is to be scheduled with the user |
| Q-3 | Buy a Seeed XIAO nRF52840 Sense, a small LiPo battery and mounting material | User | 6.2 | Open. **[v1.19]** Recommended to the user 2026-12-26: the XIAO nRF52840 Sense (or the Sense Plus, same chip and sensor), a 3.7 V LiPo of 150–250 mAh soldered to its pads (or a USB-C power bank at first), foam tape or velcro; without soldering, the larger Adafruit Feather nRF52840 Sense (battery plug, plus a magnetometer) |
| Q-4 | Accept or amend decisions D1–D13 (R§22) | User | 0.1, then most tasks | Done **[v1.1]** 2026-12-15 |
| Q-5 | Allow turning on macOS Screen Sharing temporarily for tests (restored afterwards) | User | 2.4, 3.9, 3.14 | ~~Open~~ **[v1.19]** Approved 2026-12-26 **[v1.43]** Used for 2.4: Screen Sharing was already on and the probe only logged in, so nothing needed restoring |
| Q-6 | Get a pass-through charging adapter that supports DisplayPort Alt Mode and USB data | User | 7.6 | Open. **[v1.19]** The user has a pass-through charging adapter (glasses plus USB-C power to the phone); its model, and whether it passes USB data, still to confirm |
| Q-7 | Optional: find an XREAL owner to run `arcdesk probe` and `arcdesk calibrate` | community | XREAL verification | Open |
| Q-8 | Allow installing Android Studio and the emulator on the Mac (large download) | User | 0.6, phase 5 | Open. **[v1.2]** The SDK, emulator and an API 36 AVD are already installed. What's still needed is the OK to boot the emulator; Studio itself is optional. **[v1.19]** Done 2026-12-26: approved, and the emulator runs (0.6) |
| Q-9 | Decide whether to commit and push the `Plans/` documents to the GitHub repo | User | sharing the plan | ~~Open~~ **[v1.2]** Done: pushed under the user's overnight instruction to push to the repo as needed |

---

## Version History

| Date | Version | Summary |
|---|---|---|
| 2026-12-29 | 1.53 | 9.3: the frame queue built (`PF`): each video frame latched on arrival by a second GL context and copied into a fenced ring, shown in order; kept above 52 fps, otherwise handed back to direct latching with the same Surface. Status counts missing frames in both modes; `check-video.py --no-queue` compares. The XP8 measurement waits for the user. Index v1.43. |
| 2026-12-29 | 1.52 | Added 9.6 (trackpad gestures and the phone's keyboard), `PF` part done: two-finger scroll both ways with coasting, pinch to resize or zoom, three-finger keyboard and actions, one-handed gestures, settings; the keyboard shown and hidden by the app, Enter to the screen. `check-trackpad.py` (new) passes on the emulator. Index v1.42. |
| 2026-12-28 | 1.51 | 9.3 on the XP8: 60 fps video loses about 10% of its frames in the `SurfaceTexture`'s queue (the player's and the glasses' clocks nearly in step); 30 fps video shows every frame. A frame queue would fix it. |
| 2026-12-28 | 1.50 | 8.7 done: pixel-buffer storage sized to each upload or kept whole, whichever `PboStorage` measures as cheaper (XP8: 0.5 ms against 3 ms an upload; the emulator the other way). Fixed: a config reloaded at start didn't reach running trackers. 7.6: the user's charging adapter fails. |
| 2026-12-28 | 1.49 | From the user on the glasses: the room map's drag keeps the width (nearer looks bigger; it kept the apparent size, which shows no change in 2D), on the phone and the desktop. The mirror layout asks for consent at once. |
| 2026-12-28 | 1.48 | The first XP8 session with the glasses. 7.1 done: L0, report in `Plans/hardware/`. MT-1 met after queuing USB reads; MT-2 measured at 60 Hz (the only mode). Fixed: screens drawn only partly (uploads resume where they stopped), the room map's drag at short distances, sharpening on video. 9.1 done on the XP8; 9.3's shown frame rate open; new 8.7 (pixel uploads through a `Surface`). G2 passes: audio over DisplayPort. |
| 2026-12-28 | 1.47 | 12.5 done: L7 looks round without head tracking: the trackpad's Look mode, a swipe that turns to the next screen, and the phone's own sensor as tracker `phone`. `check-look.py` (new) passes. Fixed: a panel crash when the map was dragged while the tracking settings showed; a race in an `rfb_server` test on Linux. Companion index reference updated to v1.38. |
| 2026-12-28 | 1.46 | CI fix: `rfb_server.Server.stop()` shuts the listening socket down so Linux frees the port. The v1.42 frame-rate failures were SwiftShader, not heat: `check-term.py`, `check-panel.py` and `check-host-mac.py` PASS on the Mac's GPU (`-gpu host`). |
| 2026-12-28 | 1.45 | 11.3 done: on macOS `arcdesk host` serves each display on its own port (`rfb_server.py`, `serve_mac.py`; ScreenCaptureKit frames, ZRLE/Zlib/Raw tiles, Quartz input). The app shows the Mac's three displays pixel-exact on the emulator (`check-host-mac.py`, new). Companion index reference updated to v1.37. |
| 2026-12-28 | 1.44 | 3.9 done: Apple Remote Desktop login in the core (`Ard`, `JvmArd`), chosen when a host has a user name; a host's `security` now reaches the client. Logged in to this Mac's Screen Sharing with the macOS account; its frames are black too, while a local capture is not. Companion index reference updated to v1.36. |
| 2026-12-27 | 1.43 | 11.1 done: on the Mac `arcdesk host` made the three displays and put them back. 2.4 done, and negative: macOS Screen Sharing has no per-display ports. It serves one whole-desktop framebuffer on 5900 with no screen list, and sent a VNC-password client only black pixels. 11.3 takes the native RFB server; 3.14 superseded. New `scripts/probe_screen_sharing.py`. Companion index reference updated to v1.35. |
| 2026-12-27 | 1.42 | 11.5 `PF` part done: one tap on an SSH host lays out `arcdesk host`'s screens over its tunnel; C-10 met on the emulator against X11 in Docker (`check-host.py`, new test bed `android/testinfra/host`). SSH connections survive config changes; SSH starts before VNC. 11.4 fix: hosting again right after a client no longer fails on TIME_WAIT. Companion index reference updated to v1.34. |
| 2026-12-27 | 1.41 | 11.4 done: one `x11vnc -clip` per display on 127.0.0.1, ports in the layout; checked with an RFB client in the Linux image (N monitors as N surfaces). Companion index reference updated to v1.33. |
| 2026-12-27 | 1.40 | 11.2 done: `GET /api/host` under the control server's security model; `ControlServer.stop()` no longer hangs before start and releases the port. Companion index reference updated to v1.32. |
| 2026-12-27 | 1.39 | 11.1 X11 part done: `arcdesk host` makes and puts back virtual displays, with the layout as JSON; tested on Xorg dummy in Docker (and in CI); macOS run waits for the user. Companion index reference updated to v1.31. |
| 2026-12-27 | 1.38 | 9.4 done: workspaces (one tap opens a saved set of sources and layout; Save and Remove in the panel; the open one shown). Any source change now rebuilds the screens (a mirror made by a same-index edit never captured). `check-workspace.py` added: "Desk" restores in 9.8 s cold, 1.9 s warm. Companion index reference updated to v1.30. |
| 2026-12-27 | 1.37 | 9.1 `PF` part done: the phone mirror (consent from the panel, a projection's virtual display into the screen's texture, the foreground type claimed and dropped). The display chooser skips the app's own displays; the glasses' picture had moved onto the mirror's. `check-mirror.py` added. Companion index reference updated to v1.29. |
| 2026-12-27 | 1.36 | 9.3 `PF` part done: video screens with the platform `MediaPlayer` (not Media3), `VideoTarget`, a picker for PDFs and videos; a rebuild no longer freezes the video. Emulator frame rates recorded; 1080p60 waits for the XP8. Rebuild checks confirm a rebuild. `check-video.py` added. Companion index reference updated to v1.28. |
| 2026-12-27 | 1.35 | Done: 9.5 (PDF screen): `PdfRenderer` onto the screen's SurfaceTexture, core `PdfLayout`, `PdfTarget`, the panel's picker with a kept grant; 11 pt at 0.32° measured on the default screen. Fixed: the first navigation key after a touch was lost (a focus holder); the trackpad takes focus in touch mode; web status keys prefixed; a picked PDF waits for the service. `check-pdf.py` added. Companion index reference updated to v1.27. |
| 2026-12-27 | 1.34 | Done: 9.2 (web screens): WebView on a private virtual display into the screen's SurfaceTexture, kept across rebuilds; `WebTarget` input with a local arrow; web sources count as connections; mouse wheel on the trackpad; cleartext HTTP allowed. `check-web.py` added. Companion index reference updated to v1.26. |
| 2026-12-27 | 1.33 | Done: 6.5 (the L4 dongle study, `Plans/arcdesk-l4-dongle-study-v1.0.md`): straight passthrough board, ESP32-S3 over Bluetooth LE, go/no-go gates G1 to G6, cost estimates. Companion index reference updated to v1.25. |
| 2026-12-27 | 1.32 | Done: 1.12 (slowing turns no longer taken for gyro bias). A rest window counts only if its halves agree within 0.3°/s, in `fusion.py` and `Fusion.kt`; the sweep joined mid-turn stays within 0.02° over 30 s on both, and within 0.12° (p95) on the app through the bridge. Golden files unchanged. Companion index reference updated to v1.24. |
| 2026-12-27 | 1.31 | Done: 6.1 (the Glasses USB Probe, S11). Core `UsbProbe` with JSON and text reports; tries recorded by the driver; app Status tab "Probe the glasses" and "Share report", with the service letting go meanwhile. `check-probe.py` added. Companion index reference updated to v1.23. |
| 2026-12-27 | 1.30 | Done: 5.12 (the glasses' USB driver, L0 and L1, against fakes covering F1 to F6). Core `usb/` (bus, protocols, `UsbGlassesTracker`); app `AndroidUsb`, device filter, `LiveSteering`, buttons. Correction: the RayNeo command values now match the desktop driver. USB status keys prefixed after they hid the renderer's. `check-panel.py` waits for a settled picture. Companion index reference updated to v1.22. |
| 2026-12-27 | 1.29 | Done: 5.11 (discovery and Wake-on-LAN). App `net/Discovery` (`_rfb._tcp`, `_ssh._tcp`, while the Hosts tab shows; Add fills in the form); core `net/WakeOnLan`, sent before each connection attempt and from a Wake button. New `check-discovery.py`: in the emulator mDNS reaches the Mac one way, so the test server is advertised from the Mac. Fixes: Hosts tab layout and keyboard; `check-panel.py` waits for the restarted picture. Companion index reference updated to v1.21. |
| 2026-12-27 | 1.28 | Done: 5.9 (phone UI). Core `Panel.kt` (sliders, `ConfigChange`, `RoomMap`); live config in the renderer, input router and bridge; the service applies, saves and reconnects; four tabs (panel with room map, trackpad, hosts, status); a dark theme that resizes for the keyboard. New `check-panel.py`. Fixes: rebuilds during focus changes crashed; the keyboard covered fields. Companion index reference updated to v1.20. |
| 2026-12-27 | 1.27 | Done: 5.10 (Keystore-backed secrets). `KeystoreCipher`, `SecretStore`, `SecureSshKeyStorage` (moves 5.7's unencrypted keys in); VNC and SSH passwords from the store; a debug import file until 5.9. New `check-secrets.py`. Biometric unlock waits for 5.9. Companion index reference updated to v1.19. |
| 2026-12-27 | 1.26 | Done: 5.8 (input and focus); rung C-5 met. Core `GazeFocus` (gaze hit, hysteresis, hand moves, lock) and `TermKeys` (xterm key sequences). App `dev.arcdesk.app.input`: `InputRouter` with edge hand-off, VNC and terminal targets, trackpad gestures and view, captured mouse; the activity forwards keys and has focus lock, mouse capture and a typing field; the focused screen is outlined. Core `VncSession.input`. New `check-input.py`. Fix: closing a terminal while its host was unreachable crashed the app. Companion index reference updated to v1.18. |
| 2026-12-27 | 1.25 | Done: 5.7 (SSH terminal source). App `dev.arcdesk.app.term`: `TermSource` draws a terminal into its own texture with a GPU glyph atlas, redrawing only changed rows; `TermSession` and `TermHub` give each `ssh:<host>` screen its own shell on the host's one connection, with the host's new `command` (`{n}` per screen). The app's own Ed25519 key, file-kept key and host-key stores, and the `sshTrust` and `termDump` extras. See-through sources (`premultipliedAlpha`). New `check-term.py` (C-5 terminal part); the SSH test image gains tmux and a UTF-8 locale. Companion index reference updated to v1.17. |
| 2026-12-27 | 1.24 | Done: 5.6 (VNC source). Core `VncSession`: keeps a host connected, asks for more monitors when the config wants them (mode C), and holds each update request until the screens have uploaded the last one. App: each monitor in its own texture, the cursor drawn by the shader, `ScreensDrawer` takes each screen's source from the config. New `check-vnc.py`: three Xvnc monitors in the emulator, textures equal to the server's pixels, local cursor, backpressure under load. Fixes: `vncShot` waited forever on a still desktop; the test image's `slideshow stop` needed pkill, which the image lacks. Companion index reference updated to v1.16. |
| 2026-12-27 | 1.23 | 5.5 app side done: core `BridgeTracker` (ADIM over TCP, pings for round-trip time, reconnects), app `BridgeSteering` and the `bridge` start extra; new `check-bridge.py`. MT-13 met on the emulator via `10.0.2.2` (p95 4.2 ms); `adb reverse` adds about 44 ms. C-4 waits for the glasses worn on the Mac. New task 1.12: the filter can take a slow steady turn for gyro bias. CI fix: the replay golden's tolerance across platforms. Companion index reference updated to v1.15. |
| 2026-12-27 | 1.22 | Done: 5.4 (replay steering; rung C-3 met). Core `ReplayDriver`, a port of the desktop replay loop, now `replay_views` in `replay_render.py`, pinned by `testdata/golden/sim_golden.replay.json`. App: `replay` and `replayStep` start extras, `ReplaySteering`. New `check-replay.py`. Companion index reference updated to v1.14. |
| 2026-12-27 | 1.21 | Done: 5.3 (source framework: `ScreenSource`; `PixelBufferSource` with packed PBO-ring uploads, grid-merged dirty rectangles and a per-frame upload budget; `SurfaceTextureSource` drawn as an external texture; synthetic test sources). `compare-render.py` gains a case per source path; new `source-fps.py`. The emulator now runs on the Mac's GPU, where every comparison case matches the desktop exactly. 5.6 note: VNC backpressure. Companion index reference updated to v1.13. |
| 2026-12-26 | 1.20 | Done: 5.2 (GLES 3 renderer: shaders, curved meshes, stereo, HUD; the test pattern ported byte for byte). New check `compare-render.py`: the emulator's frames against desktop ArcDesk's offscreen frames, five cases, all within 0.25 mean and 44 dB. Desktop fix: `Mesh` counted floats as vertices for flat arrays, so every HUD rectangle read past its vertex buffer and translucent HUD parts were partly drawn twice (`tests/test_renderer_hud.py`). The service shows the presentation again if Android dismisses it (display resize). Companion index reference updated to v1.12. |
| 2026-12-26 | 1.19 | The user answered the queue: Q-1 done (Sonim XP8, video out confirmed), Q-2 and Q-5 approved, Q-8 done; Q-3 board recommended; Q-6 adapter model to confirm. R4 and XR-1 closed. Done: 0.6 (headless emulator with a 1920×1080 presentation display) and 5.1 (foreground service, display choice, `Presentation`, GLES 3 render thread; S10 answered). Finding: on the emulator the secondary display goes dark with the phone screen (R§16). Companion index reference updated to v1.11. |
| 2026-12-25 | 1.18 | Done: 2.2 (`arcdesk render-replay`: deterministic offscreen replay rendering; snapshot test of two runs, in CI under Xvfb and Mesa). The terminal fuzz target passed 10⁷ inputs. Everything left open needs hardware or an answer from the user. |
| 2026-12-25 | 1.17 | Done: 3.1 (x11vnc `-clip` and wayvnc on headless Sway join the Docker matrix; CI runs five servers) and 3.2 (the client connects to every server); milestone M2 reached. Client: ExtendedDesktopSize status 4 (forwarded), from wayvnc. Companion index v1.10. |
| 2026-12-24 | 1.16 | Done: 3.11 (Jazzer: 15 coverage-guided targets, 10⁷ inputs each on every decoder, the message parser and the handshake; MT-9 met). Finding fixed: an RFB 3.3 server choosing VeNCrypt crashed the client. Hardening: tab counts in the terminal. Lint: newer-version checks informational; sshd-core 2.21.0. Companion index v1.9. |
| 2026-12-15 | 1.15 | Done: 4.7 (terminal text layout: sizing from angular size at 1.5× 48 px/deg, layout into backgrounds, glyphs, shapes and cursor, box drawing as rectangles, see-through themes, shelf glyph atlas). Tests: eight screen sizes, exact grids from `screenFor`, all 56 recorded checkpoints laid out on four screens. Companion index v1.8. |
| 2026-12-15 | 1.14 | Done: 4.6 (terminal emulator: own VT parser and screen model in the shared core, widths from glibc's wcwidth). Conformance: tmux recordings of bash, vim, htop, tmux and vttest (56 checkpoints) replayed on the JVM and Android; 52 match tmux cell by cell and 4 vttest screens follow xterm where tmux differs. Findings: three tmux 3.3a differences from xterm, two tmux bugs. Companion index v1.7. |
| 2026-12-15 | 1.13 | Done: 4.3 (SSH connection and per-host service with reconnects), 4.4 (host keys: trust on first use, hard block on change), 4.5 (key generation and import behind a storage interface) and 4.8 (VNC over an SSH tunnel). In-process tests on the JVM and under Robolectric; integration tests against OpenSSH replace the spike in CI. 4.2 confirmed on GitHub. Correction: sshj with BouncyCastle has a post-quantum key exchange (`mlkem768x25519-sha256`, with OpenSSH 10); companion index v1.6, R12. Build: BouncyCastle licence file, a narrow lint suppression for its EST client, TrulyRandom off. |
| 2026-12-15 | 1.12 | Done: 4.1 (D4 = sshj with BouncyCastle; companion index v1.5) and 4.2 (SSH test container in CI). Spike: sshj and MINA SSHD, with and without BouncyCastle, against OpenSSH 9.2 (12 checks, including VNC through a tunnel and keepalives against a frozen server). Android cost and missing classes measured with D8 and R8. Findings: MINA has no Ed25519 without BouncyCastle; MINA references JMX and JAAS, which Android lacks; only MINA offers a post-quantum key exchange; keepalives must be set before connecting. CI for v1.11 was green, and the integration script now prints the adaptive summary. |
| 2026-12-15 | 1.11 | Done: 3.10. `QualityController` and `AdaptiveQuality` pick lossless or JPEG quality from per-update throughput, with fence round trips as a guard. On a link shaped to 3 Mbit/s with `tc` in Docker, Xvnc and x11vnc go to JPEG quality 4 in 2.3 s and back to lossless 8–9 s after the link recovers. Throughput estimates are within 7% of the shaped rate. Findings: continuous updates use 2.9 of 3 Mbit/s, request and answer only 1.1. Docker Desktop's MTU of 65535 breaks `tc` shaping, so the container sets 1500. CI for v1.10 was green. Tests: 113 JVM, 60 Android host, 1 app; 12 integration tests per server. |
| 2026-12-15 | 1.10 | Done: 0.3 and 0.4. The core builds for Android (AGP 9.5.3 KMP library plugin, minSdk 29, compileSdk 37) with shared Java code in `javaMain`; Gradle 9.9.4, Kotlin 2.5.0. Added `AndroidJpegDecoder` and a placeholder `app`. Under Robolectric, recorded sessions replay identically with Android's JPEG decoder, and the TLS tests pass with Conscrypt. Lint covers the core's Android code and refuses calls above minSdk. Findings: three JDK 9 APIs missing on Android in the TLS code; Robolectric's Conscrypt breaks the JDK's TLS. Tests: 102 JVM, 50 Android host, 1 app. |
| 2026-12-15 | 1.9 | Done: 3.6 (XCursor, Cursor With Alpha, QEMU extended key events with an evdev-to-XT table checked against TigerVNC) and 3.8 (extended clipboard, UTF-8 both ways on Xvnc). Findings: TigerVNC uses scancodes only with RawKeyboard=1; libvncserver advertises the extended clipboard that x11vnc cannot use (the client sends Latin-1 first to such servers); x0vncserver 1.12 has no clipboard. Corrected: x0vncserver sends cursor shapes once the cursor changes. `android/core` has 102 tests. |
| 2026-12-15 | 1.8 | 3.9: VeNCrypt half done (X509 subtypes, pinning, CA plus host-name checks, `requireEncryption`), tested against all three Docker servers over TLS 1.3; ARD still waits on Q-5. Findings: no anonymous TLS on the JVM or Android; x11vnc needs RSA and sets up one TLS connection at a time. Fix: the handshake closes the connection on failure. Explained the v1.7 x11vnc CI failure (xterm's text cursor). `android/core` has 91 tests. |
| 2026-12-15 | 1.7 | Done: 3.12 (9 recorded sessions replayed in CI with no server). 3.11 started: mutation fuzzer on every build, 3×10⁵ runs clean, harness proven on a planted bug; Jazzer for MT-9 still to do. Hardening: per-client framebuffer cap (default three 4K screens), JPEG header checked before decoding. Finding: SetDesktopSize answers need an outstanding update request. `android/core` has 82 tests. |
| 2026-12-15 | 1.6 | Done: 3.5 (Tight with JPEG; every Tight method; verified on all three servers). 3.6 now has ContinuousUpdates, Fence, compression and quality levels, all exercised; XCursor and QEMU keys remain. Building blocks for 3.10 noted. Findings: TigerVNC's lossless refresh muddies JPEG bandwidth comparisons; x11vnc uses JPEG for text and has no continuous updates; x11vnc can hold back pointer moves while the client is not reading. `android/core` has 78 tests. |
| 2026-12-15 | 1.5 | Three-server VNC matrix (Xvnc, x11vnc, x0vncserver) in Docker and CI; all pass the five integration tests. Done: 3.4 (TRLE unit-only caveat). 3.8 done except the extended clipboard. Findings: `placePointer` replaces the single connect-time pointer event (corrects v1.4); x0vncserver needs client-sent Shift; x11vnc has no horizontal wheel; x0vncserver sends no cursor shape; Debian's x0vncserver wrapper forces localhost. `android/core` has 71 tests. |
| 2026-12-15 | 1.4 | VNC client core (phase 3 begins). Done: 3.3, 3.7, 3.13. In progress: 3.1 (TigerVNC in Docker plus CI job), 3.2, 3.4, 3.6, 3.8. Rungs C-1 and C-2 met on the JVM: pixel-exact against the server's own screenshot; three-monitor layout via SetDesktopSize. Findings: send a pointer event at connect (TigerVNC otherwise draws the cursor into the image); TigerVNC never sends Zlib or TRLE. `android/core` has 64 tests. |
| 2026-12-15 | 1.3 | Main-session `/loop` takes over from the overnight fork. CI fixed (branch trigger `master`) and green; actions bumped (0.4). Done: 1.9 (sources, hosts, workspaces, key preservation) and 1.11 (multi-source fusion; synthetic MT-15 0.32°). `android/core` has 44 tests. |
| 2026-12-15 | 1.2 | Overnight progress (agent alone). Done: 0.2 (licence review, index v1.4; D5 resolves to our own VT parser), 0.5, 1.1–1.7, 1.10, 2.1, 2.3. In progress: 0.3, 0.4, 1.8 (simulated golden data; MT-5 met with zero difference), 1.9, 2.2. MT-13 measured on loopback; MT-17 is now 34 tests. Found an existing Android SDK, emulator and AVD on the Mac (0.6, Q-8). Q-9 done. Companion index reference updated to v1.4. |
| 2026-12-15 | 1.1 | Decisions D1–D13 recorded after a guided review (index v1.3): task 0.1 done, Q-4 done. D6 amendment propagated to 13.5. Companion index reference updated to v1.3. |
| 2026-12-15 | 1.0 | Created from the companion index v1.2. Phases 0–13 with 101 tasks, ordered phone-free first (R§25); VNC core as phase 3 with multi-screen as an exit criterion; first hardware session as phase 7 with the fallback ladder (R§26) behind it. Metrics MT-1–MT-17, curriculum ladder C-0–C-10, risk register (R1–R15 plus XR-1–XR-5), collaborator queue Q-1–Q-9. |

---

Edit Protocol at the top of the document. Rules: never overwrite, always append, stable task numbers, increment version in header and filename, log changes in a dedicated section, strike-through-with-reason and inline **[vX]** tags rather than deleting, don't renumber existing tasks, propagate companion-index findings across every affected item in one bump.

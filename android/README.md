# ArcDesk for Android (in development)

This directory holds the Android version of ArcDesk:

- [Implementation index](../Plans/arcdesk-android-implementation-v1.4.md): the design.
- [Execution plan](../Plans/arcdesk-android-execution-plan-v1.9.md): the tasks and their status.

## Layout

| Module | What | Status |
|---|---|---|
| `core` | Kotlin Multiplatform core with no Android dependencies, tested on the JVM. Contains the glasses protocols (RayNeo, XREAL), head-tracking fusion and pose, the [ADIM sample format](../docs/adim-format.md), config (the same JSON as desktop ArcDesk), screen geometry, multi-source fusion, and the VNC (RFB) client in `dev.arcdesk.core.vnc`. | JVM target builds; 102 tests |
| `app` | the Android app | not started (execution plan phase 5) |
| `testinfra` | Docker VNC and SSH servers for the protocol tests | [`vnc/`](testinfra/vnc/README.md): TigerVNC Xvnc, x11vnc, x0vncserver; SSH not started (phase 4) |

## Build and test

You need JDK 17. The Gradle wrapper downloads everything else.

```sh
cd android
./gradlew :core:jvmTest
```

The VNC client is also tested against three real VNC servers in Docker (TigerVNC Xvnc, x11vnc, x0vncserver). The decoded desktop must equal the server's own screenshot pixel for pixel, a three-monitor layout must come back on request (Xvnc), and pointer, wheel and typed input must arrive in the X server exactly as sent. Encrypted connections (VeNCrypt over TLS) are tested against all three with a throwaway certificate: an unknown certificate must be refused and its fingerprint reported, and a pinned one must carry a pixel-exact session. Cursor shapes, keyboard scancodes and the clipboard (UTF-8 where the server allows it) are checked inside the X server too:

```sh
android/testinfra/vnc/run-integration.sh          # from the repo root; needs Docker
```

To save a remote desktop as one PNG per remote screen:

```sh
VNC_PASSWORD=... ./gradlew :core:vncShot -Pargs="HOST PORT OUTDIR [--layout 3x1920x1080]"
```

## Shared test data

The tests read the fixtures in [`../testdata`](../testdata), the same files the desktop Python tests use. These include real RayNeo frames, desktop config files and golden head-tracking recordings.

The golden test feeds `testdata/recordings/sim_golden.adim` through the Kotlin filter. The result must match the Python filter's output in `testdata/golden/sim_golden.filter.jsonl`. Today the match is exact.

If the desktop filter changes:

1. Run `scripts/make_golden.py`.
2. Port the same change to `Fusion.kt`.

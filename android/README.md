# ArcDesk for Android (in development)

This directory holds the Android version of ArcDesk:

- [Implementation index](../Plans/arcdesk-android-implementation-v1.4.md): the design.
- [Execution plan](../Plans/arcdesk-android-execution-plan-v1.3.md): the tasks and their status.

## Layout

| Module | What | Status |
|---|---|---|
| `core` | Kotlin Multiplatform core with no Android dependencies, tested on the JVM. Contains the glasses protocols (RayNeo, XREAL), head-tracking fusion and pose, the [ADIM sample format](../docs/adim-format.md), config (the same JSON as desktop ArcDesk) and screen geometry. | JVM target builds; 30 tests |
| `app` | the Android app | not started (execution plan phase 5) |
| `testinfra` | Docker VNC and SSH servers for the protocol tests | not started (phases 3 and 4) |

## Build and test

You need JDK 17. The Gradle wrapper downloads everything else.

```sh
cd android
./gradlew :core:jvmTest
```

## Shared test data

The tests read the fixtures in [`../testdata`](../testdata), the same files the desktop Python tests use. These include real RayNeo frames, desktop config files and golden head-tracking recordings.

The golden test feeds `testdata/recordings/sim_golden.adim` through the Kotlin filter. The result must match the Python filter's output in `testdata/golden/sim_golden.filter.jsonl`. Today the match is exact.

If the desktop filter changes:

1. Run `scripts/make_golden.py`.
2. Port the same change to `Fusion.kt`.

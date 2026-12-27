# Shared test data

The desktop tests (`tests/`) and the Android app's tests (`android/`) both use these files.

| Path | What |
|---|---|
| `rayneo/imu_frame.hex` | one real 64-byte IMU report (type `0x65`) from RayNeo Air-series glasses lying upside down on a desk |
| `rayneo/info_frame.hex` | the same glasses' device-info reply (type `0xC8`, firmware "Feb 18 2025") |
| `recordings/*.adim` | head-tracking recordings in the [ADIM format](../docs/adim-format.md) |
| `golden/*.jsonl` | expected outputs of the desktop orientation filter for those recordings |
| `golden/sim_golden.replay.json` | the golden recording played the way `arcdesk render-replay` plays it (filter and pose at 60 steps a second): the head orientation every 6th step, with an anchored and a follow config |

Regenerate the simulated golden files with `scripts/make_golden.py`. Add real recordings with `arcdesk record testdata/recordings/<name>.adim --seconds N`. Keep files small: at 500 Hz, ADIM is about 17 KB per second.

## `rfb/`: recorded VNC sessions

Server sessions recorded from the Docker VNC servers in `android/testinfra/vnc` (TigerVNC Xvnc, x11vnc, x0vncserver): every byte the client read from the server and wrote to it (`*.rfbrec.gz`, format in `RfbRecording.kt`). `fixtures.json` lists, for each session, how the client was set up, how many server messages it read, and a SHA-256 of the final framebuffer.

- `RfbFixtureReplayTest` replays them with no server: the same messages must produce the same framebuffer.
- `RfbFuzzTest` mutates them (and small synthetic sessions) to fuzz the decoders.
- To record them again (needs Docker): `android/testinfra/vnc/run-integration.sh --capture`.

## `term/`: recorded terminal sessions

Real programs run in a tmux pane of a fixed size, recorded by `android/testinfra/term/record.sh`: bash with readline, vim, htop, tmux inside tmux, and vttest's cursor-movement and screen-feature menus. Each `*.raw.gz` is everything the program wrote. Each `*.json` lists checkpoints: after how many bytes, what tmux showed (`capture-pane -p`, and `-e` with attributes), where the cursor was, and whether the alternate screen was on; plus any resizes.

- `TermFixtureReplayTest` (and `AndroidTermFixtureReplayTest`) replays them through ArcDesk's emulator: each checkpoint must match tmux cell by cell, text and attributes. Where tmux differs from xterm (four vttest screens, listed in `TmuxDeviations` with the reason), the emulator is held to vttest's own description instead.
- To record them again (needs Docker): `android/testinfra/term/record.sh [bash vim htop tmux vttest]`.

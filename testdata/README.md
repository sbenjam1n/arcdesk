# Shared test data

The desktop tests (`tests/`) and the Android app's tests (`android/`) both use these files.

| Path | What |
|---|---|
| `rayneo/imu_frame.hex` | one real 64-byte IMU report (type `0x65`) from RayNeo Air-series glasses lying upside down on a desk |
| `rayneo/info_frame.hex` | the same glasses' device-info reply (type `0xC8`, firmware "Feb 18 2025") |
| `recordings/*.adim` | head-tracking recordings in the [ADIM format](../docs/adim-format.md) |
| `golden/*.jsonl` | expected outputs of the desktop orientation filter for those recordings |

Regenerate the simulated golden pair with `scripts/make_golden.py`. Add real recordings with `arcdesk record testdata/recordings/<name>.adim --seconds N`. Keep files small: at 500 Hz, ADIM is about 17 KB per second.

## `rfb/`: recorded VNC sessions

Server sessions recorded from the Docker VNC servers in `android/testinfra/vnc` (TigerVNC Xvnc, x11vnc, x0vncserver): every byte the client read from the server and wrote to it (`*.rfbrec.gz`, format in `RfbRecording.kt`). `fixtures.json` lists, for each session, how the client was set up, how many server messages it read, and a SHA-256 of the final framebuffer.

- `RfbFixtureReplayTest` replays them with no server: the same messages must produce the same framebuffer.
- `RfbFuzzTest` mutates them (and small synthetic sessions) to fuzz the decoders.
- To record them again (needs Docker): `android/testinfra/vnc/run-integration.sh --capture`.

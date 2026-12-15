# Shared test data

The desktop tests (`tests/`) and the Android app's tests (`android/`) both use these files.

| Path | What |
|---|---|
| `rayneo/imu_frame.hex` | one real 64-byte IMU report (type `0x65`) from RayNeo Air-series glasses lying upside down on a desk |
| `rayneo/info_frame.hex` | the same glasses' device-info reply (type `0xC8`, firmware "Feb 18 2025") |
| `recordings/*.adim` | head-tracking recordings in the [ADIM format](../docs/adim-format.md) |
| `golden/*.jsonl` | expected outputs of the desktop orientation filter for those recordings |

Regenerate the simulated golden pair with `scripts/make_golden.py`. Add real recordings with `arcdesk record testdata/recordings/<name>.adim --seconds N`. Keep files small: at 500 Hz, ADIM is about 17 KB per second.

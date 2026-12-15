# ADIM: ArcDesk head-tracking sample format (version 1)

ADIM carries head-tracking samples between ArcDesk programs:

- recordings made with `arcdesk record`,
- the live stream from `arcdesk imu-bridge`,
- add-on sensors and the planned head-tracking dongle.

The same format is read and written by desktop ArcDesk (`arcdesk/adim.py`) and the Android app (`android/core`). Change both together.

## Binary layout

All integers and floats are little-endian.

### Header

The header is sent once, at the start of a file or stream.

| Offset | Type | Field |
|---|---|---|
| 0 | 4 bytes | magic `ADIM` |
| 4 | u16 | version (currently 1) |
| 6 | u16 | flags (0; reserved) |
| 8 | u32 | `meta_len` |
| 12 | `meta_len` bytes | metadata, UTF-8 JSON object |

Metadata keys written by ArcDesk:

| Key | Meaning |
|---|---|
| `axes` | body axis convention: `"x right, y up, z towards the face"` |
| `units` | `{"gyro": "rad/s", "accel": "m/s^2", "position": "m", "time": "ns"}` |
| `device` | human-readable tracker description |
| `tracker` | tracker kind (`rayneo`, `sim:sweep`, …) |
| `imu_axes` | the axis remap that was applied before recording |
| `created`, `arcdesk` | time stamp and version |

Readers must ignore unknown keys.

### Frames

| Offset | Type | Field |
|---|---|---|
| 0 | u8 | kind |
| 1 | u8 | `payload_len` |
| 2 | u64 | `t_device_ns`: sample time on the tracker's own clock |
| 10 | `payload_len` bytes | payload |

| Kind | Name | Payload |
|---|---|---|
| 1 | imu | 6 × f32: gyro x, y, z (rad/s), accel x, y, z (m/s², reads +g on "up" at rest) |
| 2 | orientation | 5 × f32: quaternion w, x, y, z (body → world), confidence 0–1 |
| 3 | position | 4 × f32: x, y, z (metres, head relative to its recentered position), confidence 0–1 |
| 4 | clock | u64: the sender's monotonic clock (ns) at `t_device_ns` |
| 5 | ping | u64: the client's clock (ns). Client → server, bridge only |
| 6 | pong | 2 × u64: the client clock echoed back, then the server clock (ns). Server → client, bridge only |

How readers handle frames:

- A reader **must skip** frames of unknown kind, or with an unexpected `payload_len`, using `payload_len`. This lets later versions add kinds.
- `t_device_ns` is monotonic within a stream. For IMU frames, the difference between consecutive timestamps is the sample interval (`dt`).

## JSON-lines variant (`.jsonl`)

The JSON-lines variant is for debugging and hand-written test fixtures:

```
{"adim": 1, "meta": {...}}
{"k": "imu", "t": 2000000, "v": [gx, gy, gz, ax, ay, az]}
{"k": "clock", "t": 2000000, "v": [123456789]}
```

Readers convert float values to f32, so a `.jsonl` file and its binary twin decode to identical samples.

## The IMU bridge

`arcdesk imu-bridge` listens on `127.0.0.1:7701` by default (TCP, Nagle disabled). For each client it sends:

1. the header,
2. a clock frame,
3. one IMU frame per sample,
4. a clock frame about once a second.

Clients may send ping frames; each one is answered with a pong. From those, a client can work out:

- the **round-trip time**: its own clock now, minus the echoed client clock;
- the **clock offset** between itself and the server: server clock minus client clock, after correcting for half the round trip;
- the **age of each sample**, by mapping `t_device_ns` to the server's clock through the latest clock frame.

To reach the bridge from the Android emulator, run `adb reverse tcp:7701 tcp:7701`.

## Golden fixtures

`scripts/make_golden.py` writes:

- `testdata/recordings/sim_golden.adim`: simulated head motion with gyro bias and noise.
- `testdata/golden/sim_golden.filter.jsonl`: every 10th output of the Python orientation filter, with a 16 ms prediction.

The Android core must reproduce the second file from the first, within 0.01° per sample (execution plan metric MT-5).

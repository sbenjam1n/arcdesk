# SSH library spike (execution plan 4.1, decision D4)

This spike compares sshj and Apache MINA SSHD, which the companion index (SSH-01, R§22 D4) left open. Each library runs the same checks on its own classpath, once with BouncyCastle and once without. The server is OpenSSH 9.2 in the SSH test container ([`../../testinfra/ssh`](../../testinfra/ssh)), with the VNC test desktop behind it on localhost only.

```sh
android/testinfra/ssh/run-ssh-spike.sh            # from the repo root; needs Docker. Both libraries, with and without BouncyCastle
SPIKE_BC=true android/testinfra/ssh/run-ssh-spike.sh sshj   # what CI runs: the chosen library
android/spikes/ssh/measure-android.sh             # dex size for minSdk 29, and classes missing from Android's API
```

The checks:
- The host key is checked through the library's callback against OpenSSH's SHA256 fingerprint, and an unknown key is refused.
- Password login works, and a wrong password is refused.
- Key login works with Ed25519 (plain, and with a passphrase), ECDSA P-256 and RSA 3072, all in OpenSSH's key format.
- An exec runs, and a PTY shell reports its size and its size after a resize.
- Two shells, an exec and a direct-tcpip channel run at once on one connection.
- A full 1920×1080 Raw VNC frame arrives through a direct-tcpip channel, using ArcDesk's own `RfbClient` over the channel's streams (4.8).
- Keepalives notice a server frozen with `docker pause`: requests every 2 s, closed after 5 without a reply.

## Results (2026-12-15, JDK 17, OpenSSH 9.2p1)

| | sshj 0.50.0 | sshj + BouncyCastle 1.87 | MINA SSHD 2.20.1 | MINA + BouncyCastle |
|---|---|---|---|---|
| Checks passed | 12/12 | 12/12 | 5/12: no Ed25519 at all, so the session needed by the remaining checks could not log in | 12/12 |
| Key exchange, host key, cipher | curve25519-sha256, ssh-ed25519, aes128-gcm | curve25519-sha256, ssh-ed25519, chacha20-poly1305 | curve25519-sha256, ecdsa-sha2-nistp256, chacha20-poly1305 | **sntrup761x25519-sha512** (post-quantum hybrid), ecdsa-sha2-nistp256, chacha20-poly1305 |
| Ed25519 keys | yes, through the JDK's own EdDSA (JDK 15 and later) | yes | **no** (`Unsupported key type (ssh-ed25519)`) | yes |
| VNC Raw frame through the tunnel (loopback, one run each) | 278–304 Mbit/s | 443–549 Mbit/s | n/a | 522 Mbit/s |
| Frozen server noticed after | 12.0 s | 12.0 s | n/a | 12.1 s |

Cost in an Android app: the library, its dependencies and the small harness, dexed for minSdk 29. Kotlin and the ArcDesk core are left out, since the app has them anyway. R8 kept only the harness, so its sizes are a lower bound: BouncyCastle loads its algorithms by class name, and the app will need keep rules for them.

| | D8 (no shrinking) | R8 | Classes R8 finds missing from Android's API |
|---|---|---|---|
| sshj | 246 KB | 116 KB | 15, all BouncyCastle (optional) |
| sshj + BouncyCastle | 2,914 KB | 593 KB | **none** |
| MINA SSHD | 611 KB | 101 KB | 14 (BouncyCastle, `javax.management`, `javax.security.auth.login`) |
| MINA SSHD + BouncyCastle | 3,279 KB | 327 KB | 5: `javax.management` (JMX) and `javax.security.auth.login` (JAAS), which Android does not have, and the SLF4J 1.7 binding |

## Decision: sshj with BouncyCastle

- **Android.** Android's own provider (Conscrypt) gained Ed25519 only in recent releases, around Android 13 or 14 [VERIFY the exact API level]. On minSdk 29 the app must bring its own, so either library needs BouncyCastle. With it, sshj references nothing Android lacks. MINA references JMX and JAAS classes. They are probably unused on a client, but a stray call would crash at run time, and only an Android device or emulator can show which.
- **API.** sshj's channels are plain blocking streams. A direct-tcpip channel becomes an `RfbTransport` in three lines, with no local socket, and VNC over SSH (4.8) needs nothing more. MINA's API is asynchronous with futures. The host-key check, for one, runs during a background key exchange that the caller has to wait for.
- **Size.** sshj is smaller on its own (246 KB against 611 KB of dex). With BouncyCastle, BouncyCastle dominates both.
- **Equal.** Both passed every check with BouncyCastle: password and all key types, PTY and resize, several channels on one connection, the tunnel, and keepalives that notice a dead server in 12 s.
- **In MINA's favour, against OpenSSH 9.2.** ~~Only MINA offered a post-quantum hybrid key exchange (sntrup761x25519-sha512, with BouncyCastle). sshj 0.50.0 negotiated curve25519-sha256. Recorded as a follow-up: watch sshj for `mlkem768x25519-sha256` or `sntrup761x25519-sha512`.~~ Corrected in the addendum below: sshj 0.50.0 with BouncyCastle already offers `mlkem768x25519-sha256`, which OpenSSH 9.2 does not have. MINA stays the fallback if a requirement appears that sshj cannot meet.

## Addendum: post-quantum key exchange with OpenSSH 10 (2026-12-15, execution plan 4.3)

OpenSSH 9.2 offers `sntrup761x25519-sha512` but not `mlkem768x25519-sha256`, which OpenSSH added in 9.9 and made its default in 10.0. Probe: the spike's password-login check against Debian trixie's OpenSSH 10.0p2.

| | sshj 0.50.0 | sshj + BouncyCastle | MINA SSHD 2.20.1 | MINA + BouncyCastle |
|---|---|---|---|---|
| Key exchange with OpenSSH 10.0 | curve25519-sha256 | **mlkem768x25519-sha256** | curve25519-sha256 | sntrup761x25519-sha512 in one run; the other run closed during key exchange (not investigated) |

- sshj ships `MLKEM768X25519SHA256` and takes ML-KEM from BouncyCastle (or from the JDK's own KEM API on JDK 24 and later), so on JDK 17 and on Android it needs BouncyCastle, which D4 includes anyway.
- So sshj with BouncyCastle gets a post-quantum hybrid against OpenSSH 9.9 and later, and MINA against 8.5 and later (sntrup761). Servers between 8.5 and 9.8 (Debian 12, Ubuntu 24.04) give sshj curve25519 only.
- ArcDesk's own SSH tests show the same: against MINA's test server, sshj with BouncyCastle negotiates `mlkem768x25519-sha256`.

## Pitfalls found (for 4.3)

- **Keepalives** must be configured before `connect()` in both libraries. Set afterwards, sshj's keepalive thread never starts and a frozen server goes unnoticed for over 40 s.
- **MINA fingerprints:** `Buffer.putPublicKey` writes the key with a length prefix. OpenSSH's fingerprint is of the raw blob (`putRawPublicKey`).
- **MINA's host-key check** happens inside the asynchronous key exchange. `connect().verify()` returns before it, so the caller must wait for the session to reach authentication.
- **BouncyCastle on Android:** Android registers its own cut-down provider under the name "BC". The app must remove it and insert the bundled BouncyCastle first, before sshj looks up "BC". To be checked on the emulator (5.x, Q-8), since Robolectric does not have Android's provider.
- **Docker:** the spike pauses the container (`docker pause`) to freeze sshd. The TCP connection stays open, as with a phone whose server has hung behind a NAT.

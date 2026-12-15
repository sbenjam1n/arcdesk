# VNC test server

One image, three servers for testing ArcDesk's VNC client: TigerVNC `Xvnc` (default), `x11vnc` on Xvfb, and TigerVNC's scraping `x0vncserver` on Xvfb (`-e SERVER=x11vnc` or `-e SERVER=x0vncserver`). The desktop is fixed: an xterm with known text, which writes whatever is typed into it to `/tmp/typed`, plus a clock, xeyes and a photo-like image (fractal clouds times a rainbow, about 40,000 colours) so servers use JPEG.

```sh
docker build -t arcdesk-vnc-test android/testinfra/vnc
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 arcdesk-vnc-test            # VNC password "arcdesk1"
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 -e SECURITY=none arcdesk-vnc-test
cd android && VNC_PASSWORD=arcdesk1 ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 build/vncshot --layout 3x1920x1080 --seconds 4"
```

`run-integration.sh [xvnc] [x11vnc] [x0vncserver]` runs the integration tests against each server in turn (all three by default); CI runs it too. Each server's JUnit results are kept in `android/build/vnc-it/`. `IT_TESTS='*VncServerIntegrationTest.clipboard* *VncServerIntegrationTest.cursor*'` runs only some (Gradle `--tests` patterns, separated by spaces).

The TigerVNC servers run with `-RawKeyboard=1`, so the scancode test can check the client's evdev-to-XT table against TigerVNC's own; `xclip` reads and sets the X clipboard for the clipboard test.

For the adaptive quality test, `run-integration.sh` starts the container with `NET_ADMIN`. `start.sh` then sets eth0's MTU to 1500, and the test shapes the server's outgoing link with `tc` (a 3 Mbit/s token bucket) while `slideshow start` shows a new photo-like 640×480 image every 300 ms. The MTU matters: Docker Desktop gives containers 65535, and the token bucket drops every packet larger than its burst, so nothing gets through. Without `NET_ADMIN` the test is skipped.

For the VeNCrypt (TLS) tests, `run-integration.sh` makes a throwaway CA and server certificate with `openssl` in `android/build/vnc-it/certs` and mounts it at `/certs`. With a certificate there, Xvnc and x0vncserver offer `X509Vnc` alongside `VncAuth` on port 5901. x11vnc's `-ssl` mode turns every unencrypted type off, so a second x11vnc offers `X509Vnc` on port 5902 (published on the next port up).

What each server does differently, as the tests found:

| | Xvnc | x11vnc | x0vncserver |
|---|---|---|---|
| Encodings sent | ZRLE, Tight, Hextile, Raw; CopyRect for window moves | ZRLE, Tight, Hextile, Zlib, Raw | ZRLE, Tight, Hextile, Raw |
| Tight JPEG used for | photo-like areas only, re-sent losslessly once static | photos and anti-aliased text | photo-like areas only |
| Continuous updates and Fence | yes | no | yes |
| Monitor layout on request (SetDesktopSize) | yes | no | no |
| Cursor shape | yes, once the client points | yes | only after the cursor changes while the client is connected (empty before) |
| Cursor encodings (each offered alone) | Cursor, XCursor, Cursor With Alpha: identical shapes | Cursor, XCursor | Cursor, XCursor, Cursor With Alpha |
| QEMU extended key events (scancodes) | yes, with `-RawKeyboard=1` (otherwise the keysym is used and the scancode ignored) | no | yes, with `-RawKeyboard=1` (otherwise keysym 0 becomes keycode 8) |
| Clipboard | extended (UTF-8) both ways; announces changes, asks for the text (nothing unsolicited) | Latin-1 into `CUT_BUFFER0` only; advertises the extended clipboard (no notify, 1 MiB) but drops UTF-8; served neither PRIMARY nor CLIPBOARD and sent no X selection changes | none in 1.12 (advertises the extended clipboard anyway) |
| Horizontal wheel (buttons 6, 7) | yes | no (buttons 1–5 only) | yes |
| Adds Shift for typed capitals and symbols | yes | yes | no: the client sends Shift |
| Applies a pointer move while the client is not reading updates | yes | not always | yes |
| VeNCrypt subtypes offered (with a certificate) | X509Vnc, X509None, VncAuth (as configured) | X509Vnc only (`-vencrypt nodh:only`), and only in `-ssl` mode | X509Vnc, VncAuth |
| Adaptive quality at 3 Mbit/s (slideshow) | JPEG quality 4 after 2.3 s; uses 2.9 Mbit/s of the link with continuous updates | JPEG quality 4 after 2.3 s; uses 1.1 Mbit/s of the link with request and answer | not run (polling server) |
| TLS details | TLS 1.3, any key type | TLS 1.3; needs an RSA key (0.9.16 fails on EC keys); waits about 1.5 s for a raw TLS client before sending its RFB version; one TLS setup at a time, so a client that leaves a failed connection open blocks the next | TLS 1.3, any key type |

The port is published on 127.0.0.1 only. `--layout 3x1920x1080` asks the server for three monitors (mode C, index R§8.4).

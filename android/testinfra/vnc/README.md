# VNC test server

Two images, five servers for testing ArcDesk's VNC client.

- This directory: TigerVNC `Xvnc` (default), `x11vnc` on Xvfb, and TigerVNC's scraping `x0vncserver` on Xvfb (`-e SERVER=x11vnc` or `-e SERVER=x0vncserver`).
  - `-e SERVER=x11vnc-clip` makes the X screen two monitors wide (3840×1080) and has x11vnc export only the right-hand one (`-clip 1920x1080+1920+0`), as for one monitor of a larger desktop (mode B, index 8.4). The test desktop is drawn on that monitor, so a client sees the same picture as from the other servers; the left one holds a window no client may see.
- `wayvnc/`: wayvnc on headless Sway (below). The desktop is fixed: an xterm with known text, which writes whatever is typed into it to `/tmp/typed`, plus a clock, xeyes and a photo-like image (fractal clouds times a rainbow, about 40,000 colours) so servers use JPEG.

```sh
docker build -t arcdesk-vnc-test android/testinfra/vnc
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 arcdesk-vnc-test            # VNC password "arcdesk1"
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 -e SECURITY=none arcdesk-vnc-test
cd android && VNC_PASSWORD=arcdesk1 ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 build/vncshot --layout 3x1920x1080 --seconds 4"
```

`run-integration.sh [xvnc] [x11vnc] [x11vnc-clip] [x0vncserver] [wayvnc]` runs the integration tests against each server in turn (all five by default); CI runs it too. Each server's JUnit results are kept in `android/build/vnc-it/`. `IT_TESTS='*VncServerIntegrationTest.clipboard* *VncServerIntegrationTest.cursor*'` runs only some (Gradle `--tests` patterns, separated by spaces).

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

x11vnc with `-clip` passes the same tests as whole-screen x11vnc. It moves the pointer by the clip's origin (the client's 480,400 is the X server's 2400,400), and its JPEG, cursor, clipboard and TLS behave as without the clip.

## wayvnc on headless Sway

`wayvnc/` is a Debian trixie image: wayvnc 0.9.1 (neatvnc 0.9.1) on Sway 1.10.1 (wlroots 0.18.2), with the headless backend and the pixman software renderer, so it needs no GPU and has no X. Sway has two outputs, each served by its own wayvnc on its own port: mode B on Wayland.

- Port 5901 serves HEADLESS-1 (1920×1080). It shows a foot terminal with known text, which writes what is typed into it to `/tmp/typed`; a clock; a `wev` window, which logs every pointer and keyboard event it receives to `/tmp/wev.log`; and the photo-like image, as part of the background.
- Port 5902 serves HEADLESS-2 (1280×720): a second terminal with a clock.
- wayvnc has no password without TLS. With a certificate at `/certs`, both servers ask for VeNCrypt X509Plain: user `arcdesk` and password `VNC_PASSWORD`. `-e SECURITY=none` turns authentication off.
- `in-sway CMD` runs a command with Sway's environment (for `swaymsg`), for example `docker exec NAME in-sway swaymsg -t get_tree`.

```sh
docker build -t arcdesk-wayvnc-test android/testinfra/vnc/wayvnc
docker run --rm -d --name arcdesk-wayvnc -p 127.0.0.1:5901:5901 -p 127.0.0.1:5902:5902 -e SECURITY=none arcdesk-wayvnc-test
```

`WayvncIntegrationTest` uses the compositor's own tools: `grim` for the reference screenshot, `wl-copy` and `wl-paste` for the clipboard, and `wev`'s log for input. What it found:

| | wayvnc 0.9.1 on Sway 1.10 |
|---|---|
| Security | VeNCrypt X509Plain (user and password over TLS) when a password is set; None otherwise |
| Encodings sent | ZRLE, Tight, Raw. Offered only Hextile, Zlib or TRLE, it sends Raw. No CopyRect |
| Tight | lossless: every rectangle uses basic compression with no filter ("copy"); with a JPEG quality, every rectangle is JPEG, text included (mean error 0.9 per channel outside the photo at quality 6) |
| Continuous updates and Fence | yes |
| Monitors | one output per server; a second output is a second wayvnc on another port (mode B) |
| Monitor size on request (SetDesktopSize) | one screen: answered "forwarded" (status 4), then Sway changes the headless output's mode and the new size arrives as a change made by the server (mode C, one monitor at a time). Two screens: prohibited |
| Cursor shape | none: wlroots 0.18 cannot capture the cursor separately (`wayvnc -r` draws it into the picture) |
| QEMU extended key events (scancodes) | yes; every scancode tried arrives as the same evdev key |
| Keysyms | mapped through the keyboard layout; adds Shift for capitals and symbols itself |
| Clipboard | extended (UTF-8) both ways, through Sway's data-control protocol |
| Wheel | vertical and horizontal, as axis events of ±15 |
| First client after wayvnc starts | gets a grey frame (#606060) before the first capture, then the desktop |
| Adaptive quality | not run (the slideshow is X-only) |


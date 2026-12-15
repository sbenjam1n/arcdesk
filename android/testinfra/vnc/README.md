# VNC test server

One image, three servers for testing ArcDesk's VNC client: TigerVNC `Xvnc` (default), `x11vnc` on Xvfb, and TigerVNC's scraping `x0vncserver` on Xvfb (`-e SERVER=x11vnc` or `-e SERVER=x0vncserver`). The desktop is fixed: an xterm with known text, which writes whatever is typed into it to `/tmp/typed`, plus a clock, xeyes and a photo-like image (fractal clouds times a rainbow, about 40,000 colours) so servers use JPEG.

```sh
docker build -t arcdesk-vnc-test android/testinfra/vnc
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 arcdesk-vnc-test            # VNC password "arcdesk1"
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 -e SECURITY=none arcdesk-vnc-test
cd android && VNC_PASSWORD=arcdesk1 ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 build/vncshot --layout 3x1920x1080 --seconds 4"
```

`run-integration.sh [xvnc] [x11vnc] [x0vncserver]` runs the integration tests against each server in turn (all three by default); CI runs it too. Each server's JUnit results are kept in `android/build/vnc-it/`.

For the VeNCrypt (TLS) tests, `run-integration.sh` makes a throwaway CA and server certificate with `openssl` in `android/build/vnc-it/certs` and mounts it at `/certs`. With a certificate there, Xvnc and x0vncserver offer `X509Vnc` alongside `VncAuth` on port 5901. x11vnc's `-ssl` mode turns every unencrypted type off, so a second x11vnc offers `X509Vnc` on port 5902 (published on the next port up).

What each server does differently, as the tests found:

| | Xvnc | x11vnc | x0vncserver |
|---|---|---|---|
| Encodings sent | ZRLE, Tight, Hextile, Raw; CopyRect for window moves | ZRLE, Tight, Hextile, Zlib, Raw | ZRLE, Tight, Hextile, Raw |
| Tight JPEG used for | photo-like areas only, re-sent losslessly once static | photos and anti-aliased text | photo-like areas only |
| Continuous updates and Fence | yes | no | yes |
| Monitor layout on request (SetDesktopSize) | yes | no | no |
| Cursor shape | yes, once the client points | yes | empty (the client draws none) |
| Horizontal wheel (buttons 6, 7) | yes | no (buttons 1–5 only) | yes |
| Adds Shift for typed capitals and symbols | yes | yes | no: the client sends Shift |
| Applies a pointer move while the client is not reading updates | yes | not always | yes |
| VeNCrypt subtypes offered (with a certificate) | X509Vnc, X509None, VncAuth (as configured) | X509Vnc only (`-vencrypt nodh:only`), and only in `-ssl` mode | X509Vnc, VncAuth |
| TLS details | TLS 1.3, any key type | TLS 1.3; needs an RSA key (0.9.16 fails on EC keys); waits about 1.5 s for a raw TLS client before sending its RFB version; one TLS setup at a time, so a client that leaves a failed connection open blocks the next | TLS 1.3, any key type |

The port is published on 127.0.0.1 only. `--layout 3x1920x1080` asks the server for three monitors (mode C, index R§8.4).

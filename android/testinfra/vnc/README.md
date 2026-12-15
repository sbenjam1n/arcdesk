# VNC test server

One image, three servers for testing ArcDesk's VNC client: TigerVNC `Xvnc` (default), `x11vnc` on Xvfb, and TigerVNC's scraping `x0vncserver` on Xvfb (`-e SERVER=x11vnc` or `-e SERVER=x0vncserver`). The desktop is fixed: an xterm with known text, which writes whatever is typed into it to `/tmp/typed`, plus a clock, xeyes and a photo-like image (fractal clouds times a rainbow, about 40,000 colours) so servers use JPEG.

```sh
docker build -t arcdesk-vnc-test android/testinfra/vnc
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 arcdesk-vnc-test            # VNC password "arcdesk1"
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 -e SECURITY=none arcdesk-vnc-test
cd android && VNC_PASSWORD=arcdesk1 ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 build/vncshot --layout 3x1920x1080 --seconds 4"
```

`run-integration.sh [xvnc] [x11vnc] [x0vncserver]` runs the integration tests against each server in turn (all three by default); CI runs it too. Each server's JUnit results are kept in `android/build/vnc-it/`.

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

The port is published on 127.0.0.1 only. `--layout 3x1920x1080` asks the server for three monitors (mode C, index R§8.4).

# VNC test server

TigerVNC `Xvnc` with a known desktop (an xterm with text, a clock, xeyes), for testing ArcDesk's VNC client.

```sh
docker build -t arcdesk-vnc-test android/testinfra/vnc
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 arcdesk-vnc-test            # VNC password "arcdesk1"
docker run --rm -d --name arcdesk-vnc -p 127.0.0.1:5901:5901 -e SECURITY=none arcdesk-vnc-test
cd android && VNC_PASSWORD=arcdesk1 ./gradlew :core:vncShot -Pargs="127.0.0.1 5901 build/vncshot --layout 3x1920x1080 --seconds 4"
```

The port is published on 127.0.0.1 only. `--layout 3x1920x1080` asks the server for three monitors (mode C, index R§8.4).

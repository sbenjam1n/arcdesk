#!/usr/bin/env bash
# SERVER: xvnc (default), x11vnc or x0vncserver.
# SECURITY: "none" or "vncauth" (password from VNC_PASSWORD, default "arcdesk1").
# With a certificate mounted at /certs (cert.pem, key.pem and, for x11vnc, combined.pem), the
# servers also offer VeNCrypt X509Vnc: Xvnc and x0vncserver on the same port, x11vnc (whose -ssl
# mode turns everything else off) from a second instance on port 5902.
set -euo pipefail
server="${SERVER:-xvnc}"
# A real link's MTU. Docker Desktop gives containers 65535, and tc's token bucket then drops every
# packet larger than its burst; with NET_ADMIN (run-integration.sh) the adaptive quality test shapes
# this link (3.10). Without NET_ADMIN this does nothing.
ip link set dev eth0 mtu 1500 2>/dev/null || true
geometry="${GEOMETRY:-1920x1080}"
localhost="${VNC_LOCALHOST:-0}"   # 1: TigerVNC servers listen on localhost only (the SSH test image, 4.2)
mkdir -p /root/.vnc
auth_xvnc=(-SecurityTypes None); auth_x11vnc=(-nopw)
if [[ "${SECURITY:-vncauth}" != "none" ]]; then
  echo "${VNC_PASSWORD:-arcdesk1}" | vncpasswd -f > /root/.vnc/passwd
  chmod 600 /root/.vnc/passwd
  auth_xvnc=(-SecurityTypes VncAuth -PasswordFile /root/.vnc/passwd); auth_x11vnc=(-rfbauth /root/.vnc/passwd)
  if [[ -f /certs/cert.pem ]]; then
    auth_xvnc=(-SecurityTypes X509Vnc,VncAuth -PasswordFile /root/.vnc/passwd -X509Cert /certs/cert.pem -X509Key /certs/key.pem)
  fi
fi

case "$server" in
  # RawKeyboard: use the scancodes of QEMU extended key events (off by default, when only keysyms count)
  xvnc) Xvnc :1 -geometry "$geometry" -depth 24 -rfbport 5901 -AcceptSetDesktopSize=1 -AlwaysShared=1 -localhost="$localhost" -RawKeyboard=1 "${auth_xvnc[@]}" & ;;
  x11vnc|x0vncserver) Xvfb :1 -screen 0 "${geometry}x24" -nolisten tcp & ;;
  *) echo "unknown SERVER $server" >&2; exit 2 ;;
esac
for i in $(seq 1 100); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.1; done

xsetroot -solid '#203048'
xterm -geometry 90x24+60+60 -fa Monospace -fs 13 -bg '#101820' -fg '#e0e8f0' \
      -e bash -c 'echo "ArcDesk VNC test server ('"$server"')"; echo; for i in $(seq 1 12); do echo "line $i: The quick brown fox jumps over the lazy dog 0123456789"; done; exec cat > /tmp/typed' &
xclock -geometry 260x260+1500+700 -update 1 &
xeyes -geometry 200x150+1600+100 &
# a photo-like area (fractal clouds, thousands of colours) so servers use JPEG and the gradient filter
ppmforge -clouds -seed 7 -width 400 -height 300 > /tmp/clouds.ppm 2>/dev/null
ppmrainbow -width 400 -height 300 red orange yellow green cyan magenta > /tmp/rainbow.ppm 2>/dev/null
pamarith -multiply /tmp/clouds.ppm /tmp/rainbow.ppm | pnmtoxwd > /tmp/photo.xwd 2>/dev/null
xwud -noclick -in /tmp/photo.xwd -geometry +1050+300 &

case "$server" in
  x11vnc) x11vnc -display :1 -rfbport 5901 -forever -shared -noipv6 -quiet "${auth_x11vnc[@]}" &
          if [[ -f /certs/combined.pem && "${SECURITY:-vncauth}" != "none" ]]; then
            # x11vnc 0.9.16 needs an RSA key; no anonymous TLS
            x11vnc -display :1 -rfbport 5902 -forever -shared -noipv6 -quiet "${auth_x11vnc[@]}" \
                   -ssl /certs/combined.pem -vencrypt nodh:only -anontls never &
          fi ;;
  # Debian's x0vncserver wrapper forces -localhost=1 and its own password file; call the binary.
  x0vncserver) X0tigervnc -display :1 -rfbport 5901 -AlwaysShared=1 -localhost="$localhost" -RawKeyboard=1 "${auth_xvnc[@]}" & ;;
esac
wait

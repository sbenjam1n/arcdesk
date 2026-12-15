#!/usr/bin/env bash
# SECURITY selects the auth: "none" or "vncauth" (password from VNC_PASSWORD, default "arcdesk1").
set -euo pipefail
mkdir -p /root/.vnc
args=(-geometry "${GEOMETRY:-1920x1080}" -depth 24 -rfbport 5901 -AcceptSetDesktopSize=1 -AlwaysShared=1 -localhost=0)
if [[ "${SECURITY:-vncauth}" == "none" ]]; then
  args+=(-SecurityTypes None)
else
  echo "${VNC_PASSWORD:-arcdesk1}" | vncpasswd -f > /root/.vnc/passwd
  chmod 600 /root/.vnc/passwd
  args+=(-SecurityTypes VncAuth -rfbauth /root/.vnc/passwd)
fi
Xvnc :1 "${args[@]}" &
export DISPLAY=:1
for i in $(seq 1 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.1; done
xsetroot -solid '#203048'
xterm -geometry 90x24+60+60 -fa Monospace -fs 13 -bg '#101820' -fg '#e0e8f0' \
      -e bash -c 'echo "ArcDesk VNC test server"; echo; for i in $(seq 1 12); do echo "line $i: The quick brown fox jumps over the lazy dog 0123456789"; done; sleep infinity' &
xclock -geometry 260x260+1500+700 -update 1 &
xeyes -geometry 200x150+1600+100 &
wait

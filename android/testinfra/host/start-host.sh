#!/usr/bin/env bash
# Starts the X server and sshd, then `arcdesk host` with $PRESET (default triple). The container
# stays up when hosting stops, so a check can stop it and start it again (/host.sh).
set -euo pipefail
Xorg :0 -config /etc/arcdesk-xorg.conf -noreset -nolisten tcp -logfile /tmp/xorg.log >/dev/null 2>&1 &
export DISPLAY=:0
for i in $(seq 1 100); do xrandr >/dev/null 2>&1 && break; sleep 0.1; done
xrandr --fb 1920x1080 >/dev/null 2>&1 || true
/usr/sbin/sshd -e
bash /host.sh "${PRESET:-triple}"
exec sleep infinity

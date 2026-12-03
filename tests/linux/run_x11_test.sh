#!/usr/bin/env bash
# Runs inside the container: virtual X server, ArcDesk with a virtual monitor,
# a test window on that monitor, and a snapshot of what the glasses would show.
set -euo pipefail
out=/out
mkdir -p $out
# Xorg + dummy driver: a 1920x1080 "laptop" output inside a framebuffer that
# may grow to 5760x3240, like a real GPU (Xvfb cannot model that).
Xorg :99 -config /src/tests/linux/xorg-dummy.conf -noreset -nolisten tcp -logfile /tmp/xorg.log >/dev/null 2>&1 &
export DISPLAY=:99
for i in $(seq 1 100); do xrandr >/dev/null 2>&1 && break; sleep 0.1; done
xrandr --fb 1920x1080 2>/dev/null || true
echo "--- xrandr before"; xrandr --query; xrandr --listmonitors
cd /src
export XDG_CONFIG_HOME=/tmp/cfg
export LIBGL_ALWAYS_SOFTWARE=1
if [[ "${GLASSES:-}" == "dummy" ]]; then
  # pretend the dummy output is the glasses: exercises the full-screen path
  mkdir -p /tmp/cfg/arcdesk
  echo '{"display_match": "DUMMY0"}' > /tmp/cfg/arcdesk/config.json
fi
/venv/bin/python -m arcdesk -v run --tracker sim:sweep --snapshot $out/x11_render.png --snapshot-after 6 --run-for 9 > $out/x11_run.log 2>&1 &
pid=$!
# wait for the virtual monitor, then put a window on it
for i in $(seq 1 80); do xrandr --listmonitors | grep -q ArcDesk && break; sleep 0.1; done
echo "--- xrandr during"; xrandr --query | head -3; xrandr --listmonitors
geo=$(xrandr --listmonitors | awk '/ArcDesk-1/ {print $3}')
echo "virtual monitor geometry: $geo"
X=$(echo "$geo" | sed -E 's#.*\+([0-9]+)\+([0-9]+)#\1#'); Y=$(echo "$geo" | sed -E 's#.*\+([0-9]+)\+([0-9]+)#\2#')
xterm -geometry 100x30+$((X+100))+$((Y+100)) -fa Monospace -fs 14 -bg '#20304a' -fg white \
      -e bash -c 'echo "Hello from the ArcDesk virtual monitor"; echo; uname -a; echo; ls -la /src; sleep 30' &
xclock -geometry 300x300+$((X+1400))+$((Y+600)) -update 1 &
sleep 2
import -window root $out/x11_desktop.png || true
wait $pid || true
echo "--- xrandr after"; xrandr --query | head -3; xrandr --listmonitors
echo "--- run log"; cat $out/x11_run.log

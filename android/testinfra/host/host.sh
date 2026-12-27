#!/usr/bin/env bash
# `arcdesk host --preset $1` in the background, then each display filled with one colour (red, green,
# blue, yellow, ...): a window bigger than the display, the next display's on top. Writes /tmp/host.json.
set -euo pipefail
export DISPLAY=:0 XDG_CONFIG_HOME=/tmp/cfg PYTHONDONTWRITEBYTECODE=1
for p in /proc/[0-9]*; do [[ "$(cat $p/comm 2>/dev/null)" == xterm ]] && kill "${p#/proc/}" 2>/dev/null || true; done
rm -f /tmp/host.json
cd /src
setsid /venv/bin/python -m arcdesk host --preset "$1" --json /tmp/host.json > /tmp/host.log 2>&1 < /dev/null &
for i in $(seq 1 150); do [[ -s /tmp/host.json ]] && break; sleep 0.1; done
[[ -s /tmp/host.json ]] || { cat /tmp/host.log; exit 1; }
colours=(ff0000 00ff00 0000ff ffff00 ff00ff 00ffff)
i=0
places=$(/venv/bin/python -c 'import json; print(" ".join("%d+%d" % (d["x"], d["y"]) for d in json.load(open("/tmp/host.json"))["displays"]))')
for g in $places; do
  c="#${colours[$i]}"
  setsid xterm -b 0 -w 0 -bg "$c" -fg "$c" -cr "$c" -geometry 2000x600+$g > /dev/null 2>&1 < /dev/null &
  i=$((i + 1))
  sleep 0.5
done
xdotool mousemove 5 5          # the pointer on the laptop's screen, which isn't served
sleep 1

#!/usr/bin/env bash
# slideshow start|stop: a different photo-like image every 300 ms over the middle of the desktop, so the
# server always has something heavy to send (adaptive quality test, execution plan 3.10).
set -euo pipefail
ox=0; oy=0; [[ -f /tmp/origin ]] && read -r ox oy < /tmp/origin     # x11vnc-clip: the exported monitor (start.sh)
case "${1:-start}" in
  start)
    if [[ ! -f /tmp/slide5.xwd ]]; then
      for i in 0 1 2 3 4 5; do
        ppmforge -clouds -seed $((i + 11)) -width 640 -height 480 > /tmp/slide.ppm 2>/dev/null
        ppmrainbow -width 640 -height 480 red orange yellow green cyan magenta > /tmp/slide-rainbow.ppm 2>/dev/null
        pamarith -multiply /tmp/slide.ppm /tmp/slide-rainbow.ppm | pnmtoxwd > /tmp/slide$i.xwd 2>/dev/null
      done
    fi
    # each new window maps on top of the last, then the last one goes
    ox=$ox oy=$oy nohup bash -c 'old=""; while true; do for i in 0 1 2 3 4 5; do
        xwud -noclick -in /tmp/slide$i.xwd -geometry +$((ox + 700))+$((oy + 200)) & new=$!
        sleep 0.3; [[ -n "$old" ]] && kill "$old" 2>/dev/null; old=$new
      done; done' >/dev/null 2>&1 &
    echo $! > /tmp/slideshow.pid ;;
  stop)
    if [[ -f /tmp/slideshow.pid ]]; then kill "$(cat /tmp/slideshow.pid)" 2>/dev/null || true; rm -f /tmp/slideshow.pid; fi
    # the image has no pkill
    for p in /proc/[0-9]*; do
      [[ "$(tr '\0' ' ' < "$p/cmdline" 2>/dev/null)" == "xwud -noclick -in /tmp/slide"* ]] && kill "${p#/proc/}" 2>/dev/null
    done; true ;;
  *) echo "usage: slideshow start|stop" >&2; exit 2 ;;
esac

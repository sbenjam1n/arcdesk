#!/usr/bin/env bash
# SECURITY: "none", or anything else for VeNCrypt X509Plain (user "arcdesk", password from
# VNC_PASSWORD, default "arcdesk1"), which needs the certificate at /certs.
set -euo pipefail
ip link set dev eth0 mtu 1500 2>/dev/null || true    # as in ../start.sh
mkdir -p -m 700 "$XDG_RUNTIME_DIR" /root/.config/sway

# the first output's background: a solid colour with a photo-like image (fractal clouds times a
# rainbow, as in the X image) at 1050,300, so Tight's JPEG has something to do
ppmforge -clouds -seed 7 -width 400 -height 300 > /tmp/clouds.ppm 2>/dev/null
ppmrainbow -width 400 -height 300 red orange yellow green cyan magenta > /tmp/rainbow.ppm 2>/dev/null
pamarith -multiply /tmp/clouds.ppm /tmp/rainbow.ppm > /tmp/photo.ppm
ppmmake '#203048' 1920 1080 > /tmp/bg.ppm
pnmpaste /tmp/photo.ppm 1050 300 /tmp/bg.ppm | pnmtopng > /tmp/desk1.png

cat > /root/.config/sway/config <<'C'
xwayland disable
default_border none
default_floating_border none
focus_follows_mouse yes
output HEADLESS-1 mode 1920x1080 position 0 0 bg /tmp/desk1.png center
output HEADLESS-2 mode 1280x720 position 1920 0 bg #204030 solid_color
# foot sizes its windows in cells (-W); wev takes the size it is given
for_window [app_id="arcdesk-typed"] floating enable, move absolute position 60 60
for_window [app_id="arcdesk-clock"] floating enable, move absolute position 1500 700
for_window [app_id="wev"] floating enable, resize set 400 200, move absolute position 900 750
for_window [app_id="arcdesk-second"] floating enable, move absolute position 2020 100
C
sway > /tmp/sway.log 2>&1 &
for i in $(seq 1 100); do [[ -S "$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" ]] && break; sleep 0.1; done
sleep 0.5

foot --app-id arcdesk-typed -W 90x24 bash -c 'echo "ArcDesk VNC test server (wayvnc)"; echo; for i in $(seq 1 12); do echo "line $i: The quick brown fox jumps over the lazy dog 0123456789"; done; exec cat > /tmp/typed' &
foot --app-id arcdesk-clock -W 14x2 sh -c 'while :; do printf "\r  %s" "$(date +%T)"; sleep 1; done' &
# wev prints every pointer and keyboard event its window receives
stdbuf -oL wev > /tmp/wev.log 2>&1 &
# a clock on the second output too: a static output sends nothing, so clients would wait for an answer forever
foot --app-id arcdesk-second -W 60x12 bash -c 'echo "second output (HEADLESS-2)"; echo; while :; do printf "\r%s" "$(date +%T)"; sleep 1; done' &

auth=(enable_auth=false)
if [[ "${SECURITY:-password}" != "none" ]]; then
  [[ -f /certs/cert.pem ]] || { echo "wayvnc needs /certs/cert.pem and key.pem for a password" >&2; exit 2; }
  auth=(enable_auth=true username=arcdesk "password=${VNC_PASSWORD:-arcdesk1}"
        private_key_file=/certs/key.pem certificate_file=/certs/cert.pem)
fi
for n in 1 2; do
  printf '%s\n' "${auth[@]}" > /tmp/wayvnc$n.conf
  # -S: one control socket each
  wayvnc -C /tmp/wayvnc$n.conf -o HEADLESS-$n -S "$XDG_RUNTIME_DIR/wayvncctl$n" 0.0.0.0 $((5900 + n)) > /tmp/wayvnc$n.log 2>&1 &
done
wait

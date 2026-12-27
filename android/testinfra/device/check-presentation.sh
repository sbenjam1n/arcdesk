#!/usr/bin/env bash
# Execution plan 5.1 (spike S10) on a real Android device or the emulator: install the app, start
# drawing on the external display from the foreground service, and check from a screenshot of that
# display that it shows the test colour, and from the service's dumpsys that frames keep coming.
#
#   ANDROID_SERIAL=emulator-5554 testinfra/device/check-presentation.sh [--no-build] [--screen-off]
#
# On the emulator a 1920x1080 secondary display is added if there is none. With --screen-off it
# also turns the phone's screen off for a few seconds and reports whether the external display keeps
# drawing (R§16). Device settings it changes (stay awake while plugged in) are put back on exit.
set -euo pipefail
cd "$(dirname "$0")/../.."

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
command -v "$ADB" >/dev/null || ADB=adb
build=1; screen_off=0
for a in "$@"; do
  case "$a" in
    --no-build) build=0 ;;
    --screen-off) screen_off=1 ;;
    *) echo "unknown option $a" >&2; exit 2 ;;
  esac
done
serial="${ANDROID_SERIAL:-$("$ADB" devices | awk 'NR>1 && $2=="device"{print $1; exit}')}"
[ -n "$serial" ] || { echo "no device" >&2; exit 2; }
export ANDROID_SERIAL="$serial"
sh() { "$ADB" shell "$@" | tr -d '\r'; }

sdk=$(sh getprop ro.build.version.sdk)
echo "device: $serial, $(sh getprop ro.product.manufacturer) $(sh getprop ro.product.model), Android $(sh getprop ro.build.version.release) (API $sdk)"

if [ $build = 1 ]; then ./gradlew -q :app:assembleDebug; fi
"$ADB" install -r -t app/build/outputs/apk/debug/app-debug.apk >/dev/null
[ "$sdk" -ge 33 ] && sh pm grant dev.arcdesk.app android.permission.POST_NOTIFICATIONS || true

if [[ "$serial" == emulator-* ]] && ! sh dumpsys display | grep -q 'FLAG_PRESENTATION'; then
  "$ADB" emu multidisplay add 1 1920 1080 240 0 >/dev/null
  sleep 3
fi

stay=$(sh settings get global stay_on_while_plugged_in)
restore() { sh settings put global stay_on_while_plugged_in "$stay" >/dev/null || true; }
trap restore EXIT
sh svc power stayon true
sh input keyevent KEYCODE_WAKEUP

status() { sh dumpsys activity service dev.arcdesk.app/.ArcDeskService | sed -E 's/^ +//' | sed -n '/^service=/,$p'; }
field() { grep -oE "(^| )$1=[^ ]+" | head -1 | sed -E "s/^ ?$1=//"; }

sh am start -n dev.arcdesk.app/.MainActivity --ez start true --es scene colour >/dev/null
for _ in $(seq 1 20); do
  s=$(status)
  [ "$(field presentation <<<"$s")" = shown ] && [ "$(field frames <<<"$s")" -gt 0 ] 2>/dev/null && break
  sleep 0.5
done
sleep 3
s=$(status)
echo "$s"
[ "$(field presentation <<<"$s")" = shown ] || { echo "FAIL: no presentation"; exit 1; }
f1=$(field frames <<<"$s"); sleep 2; f2=$(field frames <<<"$(status)")
[ "$f2" -gt "$f1" ] || { echo "FAIL: frames stopped at $f1"; exit 1; }

# SurfaceFlinger's id for the shown display (screencap -d wants that, not the DisplayManager id)
name=$(grep -E "^display $(field display <<<"$s") " <<<"$s" | sed -E 's/^display [0-9]+ "([^"]*)".*/\1/')
sfids=$(sh dumpsys SurfaceFlinger --display-id)
sfid=$(grep -F "\"$name\"" <<<"$sfids" | grep -oE '^Display [0-9]+' | awk '{print $2}' | head -1)
[ -n "$sfid" ] || sfid=$(grep -oE '^Display [0-9]+' <<<"$sfids" | awk 'NR==2{print $2}')
[ -n "$sfid" ] || { echo "FAIL: can't find the display in SurfaceFlinger"; echo "$sfids"; exit 1; }

# The raw screencap is a small header then RGBA rows; the header's size differs between versions.
centre() {
  "$ADB" exec-out screencap -d "$sfid" | python3 -c '
import struct, sys
b = sys.stdin.buffer.read()
w, h = struct.unpack_from("<II", b)
o = len(b) - w * h * 4 + ((h // 2) * w + w // 2) * 4
print("%dx%d #%02X%02X%02X" % ((w, h) + tuple(b[o:o + 3])))'
}
read -r size colour <<<"$(centre)"
echo "screenshot of display \"$name\" (SurfaceFlinger $sfid): $size, centre $colour"
python3 - "$colour" <<'EOF' || { echo "FAIL: expected #2060C0"; exit 1; }
import sys
c = sys.argv[1].lstrip("#")
got = [int(c[i:i + 2], 16) for i in (0, 2, 4)]
sys.exit(0 if all(abs(g - e) <= 3 for g, e in zip(got, (0x20, 0x60, 0xC0))) else 1)
EOF
echo "PASS: the service's Presentation draws #2060C0 at $(field fps <<<"$s") fps on \"$name\""

if [ $screen_off = 1 ]; then
  restore; trap - EXIT          # let the screen really go off
  sh input keyevent KEYCODE_SLEEP
  sleep 3
  a=$(field frames <<<"$(status)"); sleep 3; b=$(field frames <<<"$(status)")
  read -r _ off_colour <<<"$(centre)"
  echo "screen off: interactive=$(sh dumpsys power | grep -oE 'mWakefulness=[A-Za-z]+' | head -1), frames $a -> $b in 3 s, glasses centre $off_colour"
  sh input keyevent KEYCODE_WAKEUP
  sh svc power stayon true; trap restore EXIT
fi

#!/usr/bin/env bash
# Install ArcDesk on Linux: Python venv, udev rule for the glasses' IMU, launcher.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
venv="${ARCDESK_VENV:-$repo/.venv}"
py="${PYTHON:-python3}"

need=()
command -v xrandr >/dev/null || need+=("xrandr (x11-xserver-utils / xorg-xrandr)")
"$py" -c 'import venv' 2>/dev/null || need+=("python3-venv")
if ((${#need[@]})); then
  echo "Please install: ${need[*]}"
  echo "  Debian/Ubuntu: sudo apt install python3-venv x11-xserver-utils libhidapi-hidraw0"
  echo "  Fedora:        sudo dnf install python3 xrandr hidapi"
  echo "  Arch:          sudo pacman -S python xorg-xrandr hidapi"
fi
if [[ "${XDG_SESSION_TYPE:-}" == "wayland" ]]; then
  "$py" -c 'import gi; gi.require_version("Gst","1.0"); from gi.repository import Gst; Gst.init(None); assert Gst.ElementFactory.find("pipewiresrc")' 2>/dev/null || {
    echo "Wayland session: virtual monitors use the ScreenCast portal + PipeWire. Install:"
    echo "  Debian/Ubuntu: sudo apt install python3-gi gir1.2-gstreamer-1.0 gstreamer1.0-pipewire gstreamer1.0-plugins-base"
    echo "  Fedora:        sudo dnf install python3-gobject gstreamer1-plugins-base pipewire-gstreamer"
    echo "  Arch:          sudo pacman -S python-gobject gst-plugins-base gst-plugin-pipewire"
  }
fi

echo "==> virtualenv: $venv (with system site-packages, for PyGObject)"
[[ -x "$venv/bin/python" ]] || "$py" -m venv --system-site-packages "$venv"
"$venv/bin/python" -m pip install -q --upgrade pip
"$venv/bin/python" -m pip install -q -e "$repo"

rules=/etc/udev/rules.d/99-arcdesk-glasses.rules
if [[ ! -f "$rules" ]]; then
  echo "==> udev rule (needs sudo) so ArcDesk can read the glasses' head tracking"
  as_root=sudo; [[ $EUID -eq 0 ]] && as_root=
  $as_root install -m 644 "$repo/scripts/99-arcdesk-glasses.rules" "$rules" && \
  { $as_root udevadm control --reload-rules && $as_root udevadm trigger || true; } || \
  echo "   (skipped; later run: sudo install -m 644 scripts/99-arcdesk-glasses.rules $rules)"
fi

mkdir -p "$HOME/.local/bin" "$HOME/.local/share/applications"
cat > "$HOME/.local/bin/arcdesk" <<EOS
#!/usr/bin/env bash
exec "$venv/bin/python" -m arcdesk "\$@"
EOS
chmod +x "$HOME/.local/bin/arcdesk"
cat > "$HOME/.local/share/applications/arcdesk.desktop" <<EOS
[Desktop Entry]
Type=Application
Name=ArcDesk
Comment=Virtual monitors for display glasses
Exec=$HOME/.local/bin/arcdesk run
Terminal=false
Categories=Utility;
EOS

cat <<'MSG'

Done. Replug the glasses, then run:  arcdesk
Control panel: http://127.0.0.1:7700
Undo display changes after a crash: arcdesk restore
MSG

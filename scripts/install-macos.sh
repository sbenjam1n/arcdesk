#!/usr/bin/env bash
# Install ArcDesk on macOS: Python venv, native helper, `arcdesk` command, ArcDesk.app.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
venv="${ARCDESK_VENV:-$repo/.venv}"
py="${PYTHON:-python3}"

command -v "$py" >/dev/null || { echo "python3 not found (install from python.org or Homebrew)"; exit 1; }
"$py" -c 'import sys; assert sys.version_info >= (3, 9), "Python 3.9+ required"'

echo "==> virtualenv: $venv"
[[ -x "$venv/bin/python" ]] || "$py" -m venv "$venv"
"$venv/bin/python" -m pip install -q --upgrade pip
"$venv/bin/python" -m pip install -q -e "$repo"

dylib="$repo/arcdesk/_native/libarcdesk_mac.dylib"
if lipo -info "$dylib" 2>/dev/null | grep -qw "$(uname -m)"; then
  echo "==> native helper: using the prebuilt $(lipo -archs "$dylib" | tr ' ' '+') library"
else
  echo "==> native helper: building"
  xcode-select -p >/dev/null 2>&1 || { echo "Installing Xcode Command Line Tools (needed to build the native helper)..."; xcode-select --install || true; echo "Re-run this script when that finishes."; exit 1; }
  bash "$repo/native/macos/build.sh"
fi

echo "==> command: ~/.local/bin/arcdesk"
mkdir -p "$HOME/.local/bin"
cat > "$HOME/.local/bin/arcdesk" <<EOS
#!/usr/bin/env bash
exec "$venv/bin/python" -m arcdesk "\$@"
EOS
chmod +x "$HOME/.local/bin/arcdesk"

bash "$repo/scripts/make-macos-app.sh" "$venv"

cat <<'MSG'

Done. Next steps
  1. Plug in the glasses (USB-C, DisplayPort alt mode).
  2. Start:   arcdesk            (or open ~/Applications/ArcDesk.app)
     Panel:   http://127.0.0.1:7700
  3. macOS asks for Screen Recording permission the first time
     (System Settings > Privacy & Security > Screen Recording). Allow it
     for ArcDesk (or your terminal), then start ArcDesk again.

  Add ~/.local/bin to PATH if `arcdesk` is not found.
MSG

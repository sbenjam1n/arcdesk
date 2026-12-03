#!/usr/bin/env bash
# Create ~/Applications/ArcDesk.app (a tiny launcher, so macOS permissions and the
# Dock/Spotlight show "ArcDesk" instead of your terminal). Logs: ~/Library/Logs/ArcDesk.log
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
venv="${1:-$repo/.venv}"
app="$HOME/Applications/ArcDesk.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cat > "$app/Contents/Info.plist" <<PL
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>CFBundleName</key><string>ArcDesk</string>
  <key>CFBundleDisplayName</key><string>ArcDesk</string>
  <key>CFBundleIdentifier</key><string>local.arcdesk.launcher</string>
  <key>CFBundleVersion</key><string>0.1.0</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleExecutable</key><string>ArcDesk</string>
  <key>LSUIElement</key><true/>
  <key>NSScreenCaptureUsageDescription</key><string>ArcDesk shows your virtual displays inside the glasses.</string>
</dict></plist>
PL
cat > "$app/Contents/MacOS/ArcDesk" <<SH
#!/usr/bin/env bash
# Toggle: a second launch while running stops ArcDesk.
if curl -s -m 1 http://127.0.0.1:7700/api/status >/dev/null 2>&1; then
  curl -s -m 2 -X POST -H 'X-ArcDesk: 1' http://127.0.0.1:7700/api/action/quit >/dev/null
  exit 0
fi
cd "$repo"
exec "$venv/bin/python" -m arcdesk run >> "\$HOME/Library/Logs/ArcDesk.log" 2>&1
SH
chmod +x "$app/Contents/MacOS/ArcDesk"
echo "==> app: $app (launch it again to stop ArcDesk)"

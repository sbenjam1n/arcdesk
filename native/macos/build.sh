#!/usr/bin/env bash
# Build the macOS helper library used by ArcDesk (needs Xcode Command Line Tools).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="$here/../../arcdesk/_native/libarcdesk_mac.dylib"
mkdir -p "$(dirname "$out")"
archs=(-arch "$(uname -m)")
if [[ "${UNIVERSAL:-0}" == "1" ]]; then archs=(-arch x86_64 -arch arm64); fi
xcrun clang -O2 -fobjc-arc -dynamiclib -mmacosx-version-min=12.3 "${archs[@]}" \
  -Wno-deprecated-declarations -fvisibility=hidden \
  -framework Foundation -framework AppKit -framework CoreGraphics -framework ScreenCaptureKit \
  -framework CoreMedia -framework CoreVideo -framework IOSurface -framework OpenGL -framework Carbon -framework QuartzCore \
  -o "$out" "$here/arcdesk_mac.m"
echo "built $out"

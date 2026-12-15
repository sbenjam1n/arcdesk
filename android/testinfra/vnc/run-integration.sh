#!/usr/bin/env bash
# Run the VNC client integration tests against a real TigerVNC Xvnc in Docker (execution plan 3.1,
# rungs C-1 and C-2). Used by CI and locally:  android/testinfra/vnc/run-integration.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
name=arcdesk-vnc-it
port="${VNC_PORT:-5911}"
docker build -q -t arcdesk-vnc-test "$here" >/dev/null
docker rm -f "$name" >/dev/null 2>&1 || true
docker run --rm -d --name "$name" -p "127.0.0.1:$port:5901" -e VNC_PASSWORD=arcdesk1 arcdesk-vnc-test >/dev/null
trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
for i in $(seq 1 50); do docker logs "$name" 2>&1 | grep -q "Listening for VNC" && break; sleep 0.2; done
sleep 2   # let the xterm draw
cd "$android"
ARCDESK_VNC_SERVER="127.0.0.1:$port" VNC_PASSWORD=arcdesk1 \
ARCDESK_VNC_SCREENSHOT="docker exec $name sh -c 'xwd -root -silent -display :1 | xwdtopnm 2>/dev/null | pnmtopng'" \
  ./gradlew :core:jvmTest --tests 'dev.arcdesk.core.vnc.VncServerIntegrationTest' --console=plain --rerun-tasks -q
echo "VNC integration tests passed against $(docker exec "$name" sh -c "Xvnc -version 2>&1 | grep -m1 -i tigervnc")"

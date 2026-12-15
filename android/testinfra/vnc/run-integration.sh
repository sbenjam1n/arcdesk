#!/usr/bin/env bash
# Run the VNC client integration tests against real VNC servers in Docker (execution plan 3.1, 3.8;
# rungs C-1 and C-2). Used by CI and locally:
#   android/testinfra/vnc/run-integration.sh [xvnc] [x11vnc] [x0vncserver]     (default: all three)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
port="${VNC_PORT:-5911}"
servers=("$@"); [[ ${#servers[@]} -gt 0 ]] || servers=(xvnc x11vnc x0vncserver)
docker build -q -t arcdesk-vnc-test "$here" >/dev/null
name=""
cleanup() { [[ -n "$name" ]] && docker rm -f "$name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
for server in "${servers[@]}"; do
  name="arcdesk-vnc-it-$server"
  docker rm -f "$name" >/dev/null 2>&1 || true
  docker run --rm -d --name "$name" -p "127.0.0.1:$port:5901" -e SERVER="$server" -e VNC_PASSWORD=arcdesk1 arcdesk-vnc-test >/dev/null
  ok=""
  for i in $(seq 1 100); do
    docker exec "$name" bash -c 'exec 3<>/dev/tcp/127.0.0.1/5901' 2>/dev/null && { ok=1; break; }
    sleep 0.2
  done
  [[ -n "$ok" ]] || { docker logs "$name" | tail -20; echo "$server did not start" >&2; exit 1; }
  sleep 2   # let the xterm draw
  version="$(docker exec "$name" sh -c "case $server in xvnc) Xvnc -version 2>&1 | grep -m1 -i tigervnc;; x0vncserver) x0vncserver -version 2>&1 | grep -m1 -i tigervnc;; x11vnc) x11vnc -version 2>/dev/null | head -1;; esac")"
  status=0
  (cd "$android" && ARCDESK_VNC_SERVER="127.0.0.1:$port" ARCDESK_VNC_KIND="$server" ARCDESK_VNC_EXEC="docker exec $name" VNC_PASSWORD=arcdesk1 \
     ./gradlew :core:jvmTest --tests 'dev.arcdesk.core.vnc.VncServerIntegrationTest' --rerun --console=plain -q) || status=$?
  # keep each server's results: the next run overwrites Gradle's
  mkdir -p "$android/build/vnc-it"
  cp "$android/core/build/test-results/jvmTest/TEST-dev.arcdesk.core.vnc.VncServerIntegrationTest.xml" "$android/build/vnc-it/$server.xml" 2>/dev/null || true
  if [[ $status -ne 0 ]]; then
    echo "VNC integration tests FAILED against $server: $version (results in android/build/vnc-it/$server.xml)" >&2
    docker logs "$name" 2>&1 | tail -20 >&2
    exit $status
  fi
  echo "VNC integration tests passed against $server: $version"
  docker rm -f "$name" >/dev/null 2>&1 || true
done
name=""

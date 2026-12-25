#!/usr/bin/env bash
# Run the VNC client integration tests against real VNC servers in Docker (execution plan 3.1, 3.8;
# rungs C-1 and C-2). Used by CI and locally:
#   android/testinfra/vnc/run-integration.sh [xvnc] [x11vnc] [x11vnc-clip] [x0vncserver] [wayvnc]   (default: all)
# With --capture first, it records sessions into testdata/rfb instead (execution plan 3.12; X servers only).
set -euo pipefail
tests_x="${IT_TESTS:-dev.arcdesk.core.vnc.VncServerIntegrationTest}"   # IT_TESTS narrows it: patterns separated by spaces
tests_wayvnc="${IT_TESTS:-dev.arcdesk.core.vnc.WayvncIntegrationTest}"
capture_dir=""
all=(xvnc x11vnc x11vnc-clip x0vncserver wayvnc)
if [[ "${1:-}" == "--capture" ]]; then shift; tests_x='dev.arcdesk.core.vnc.RfbFixtureCapture'; all=(xvnc x11vnc x0vncserver); capture_dir="$(cd "$(dirname "$0")/../../.." && pwd)/testdata/rfb"; fi
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
port="${VNC_PORT:-5911}"
tlsport=$((port + 1))
# A throwaway CA and server certificate for the VeNCrypt tests (x11vnc needs an RSA key).
certs="$android/build/vnc-it/certs"
rm -rf "$certs"; mkdir -p "$certs"
(cd "$certs"
 openssl req -x509 -newkey rsa:2048 -nodes -days 7 -subj "/CN=ArcDesk test CA" -keyout ca.key -out ca.pem \
   -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign
 openssl req -newkey rsa:2048 -nodes -subj "/CN=arcdesk-test-server" -keyout key.pem -out server.csr
 printf "subjectAltName=DNS:localhost,IP:127.0.0.1\nextendedKeyUsage=serverAuth\nkeyUsage=critical,digitalSignature,keyEncipherment\n" > ext.cnf
 openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -days 7 -out cert.pem -extfile ext.cnf
 cat key.pem cert.pem > combined.pem; chmod 644 ./*.pem) >/dev/null 2>&1
fingerprint="$(openssl x509 -in "$certs/cert.pem" -noout -fingerprint -sha256 | cut -d= -f2)"
servers=("$@"); [[ ${#servers[@]} -gt 0 ]] || servers=("${all[@]}")
docker build -q -t arcdesk-vnc-test "$here" >/dev/null
[[ " ${servers[*]} " == *" wayvnc "* ]] && docker build -q -t arcdesk-wayvnc-test "$here/wayvnc" >/dev/null
name=""
cleanup() { [[ -n "$name" ]] && docker rm -f "$name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
for server in "${servers[@]}"; do
  name="arcdesk-vnc-it-$server"
  docker rm -f "$name" >/dev/null 2>&1 || true
  # NET_ADMIN: the adaptive quality test shapes the container's link with tc. Port 5902 is x11vnc's
  # TLS instance, or wayvnc's second output.
  image=arcdesk-vnc-test; [[ "$server" == wayvnc ]] && image=arcdesk-wayvnc-test
  docker run --rm -d --name "$name" --cap-add NET_ADMIN -p "127.0.0.1:$port:5901" -p "127.0.0.1:$tlsport:5902" -v "$certs:/certs:ro" \
    -e SERVER="$server" -e VNC_PASSWORD=arcdesk1 "$image" >/dev/null
  tls_server="127.0.0.1:$port"; probe='exec 3<>/dev/tcp/127.0.0.1/5901'; second=""; origin=""; tests="$tests_x"
  case "$server" in
    x11vnc|x11vnc-clip) tls_server="127.0.0.1:$tlsport"; probe="$probe && exec 4<>/dev/tcp/127.0.0.1/5902" ;;
    wayvnc) second="127.0.0.1:$tlsport"; probe="$probe && exec 4<>/dev/tcp/127.0.0.1/5902"; tests="$tests_wayvnc" ;;
  esac
  [[ "$server" == x11vnc-clip ]] && origin="1920,0"     # the clip's origin in the X screen (start.sh)
  ok=""
  for i in $(seq 1 100); do
    docker exec "$name" bash -c "$probe" 2>/dev/null && { ok=1; break; }
    sleep 0.2
  done
  [[ -n "$ok" ]] || { docker logs "$name" | tail -20; echo "$server did not start" >&2; exit 1; }
  sleep 2   # let the xterm draw
  version="$(docker exec "$name" sh -c "case $server in xvnc) Xvnc -version 2>&1 | grep -m1 -i tigervnc;; x0vncserver) x0vncserver -version 2>&1 | grep -m1 -i tigervnc;; x11vnc*) x11vnc -version 2>/dev/null | head -1;; wayvnc) wayvnc -V 2>&1 | tr '\n' ' '; sway -v;; esac")"
  status=0
  (cd "$android" && ARCDESK_VNC_SERVER="127.0.0.1:$port" ARCDESK_VNC_KIND="$server" ARCDESK_VNC_EXEC="docker exec $name" VNC_PASSWORD=arcdesk1 \
     ARCDESK_VNC_VERSION="$version" ARCDESK_RFB_CAPTURE_DIR="$capture_dir" \
     ARCDESK_VNC_TLS_SERVER="$tls_server" ARCDESK_VNC_TLS_CA="$certs/ca.pem" ARCDESK_VNC_TLS_SHA256="$fingerprint" \
     ARCDESK_VNC_SECOND="$second" ARCDESK_VNC_ORIGIN="$origin" \
     ./gradlew :core:jvmTest $(for t in $tests; do printf -- "--tests %s " "$t"; done) --rerun --console=plain -q) || status=$?
  # keep each server's results: the next run overwrites Gradle's
  mkdir -p "$android/build/vnc-it"
  newest="$(ls -t "$android"/core/build/test-results/jvmTest/TEST-*.xml 2>/dev/null | head -1)"
  [[ -n "$newest" ]] && cp "$newest" "$android/build/vnc-it/$server.xml"
  if [[ $status -ne 0 ]]; then
    echo "VNC integration tests FAILED against $server: $version (results in android/build/vnc-it/$server.xml)" >&2
    docker logs "$name" 2>&1 | tail -20 >&2
    exit $status
  fi
  echo "VNC integration tests passed against $server: $version"
  # what the shaped-link test saw (or why it was skipped), so the CI log shows it
  grep -A3 "adaptive quality" "$android/build/vnc-it/$server.xml" 2>/dev/null | sed 's/^/  /' || true
  docker rm -f "$name" >/dev/null 2>&1 || true
done
name=""

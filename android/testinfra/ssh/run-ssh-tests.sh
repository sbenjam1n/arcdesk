#!/usr/bin/env bash
# ArcDesk's SSH service against OpenSSH in the SSH test container (execution plan 4.3, 4.4, 4.5, 4.8):
# host keys, keys from ssh-keygen and keys ArcDesk generates, shells, VNC over SSH, reconnecting.
# From the repo root: android/testinfra/ssh/run-ssh-tests.sh. Exits non-zero if a test failed.
set -euo pipefail
source "$(dirname "$0")/container.sh"
status=0
ARCDESK_SSH_SERVER="127.0.0.1:$port" ARCDESK_SSH_KEYS="$keys" ARCDESK_SSH_HOSTKEYS="$hostkeys" ARCDESK_SSH_CONTAINER="$name" \
  "$android/gradlew" -q -p "$android" :core:jvmTest --tests 'dev.arcdesk.core.ssh.SshServerIntegrationTest' --rerun --console=plain || status=1
xml="$android/core/build/test-results/jvmTest/TEST-dev.arcdesk.core.ssh.SshServerIntegrationTest.xml"
if [[ -f "$xml" ]]; then
  grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' "$xml" | head -1 || true
  sed -e 's/.*CDATA\[//' "$xml" | grep -E "^(SSH|VNC over SSH)" || true
fi
[[ $status == 0 ]] && echo "== SSH integration tests passed" || echo "== SSH integration tests FAILED"
exit $status

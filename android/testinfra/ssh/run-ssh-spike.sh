#!/usr/bin/env bash
# The SSH library spike (execution plan 4.1, decision D4): sshj and Apache MINA SSHD, each with and
# without BouncyCastle, against the SSH test container (4.2). From the repo root:
#   android/testinfra/ssh/run-ssh-spike.sh [sshj|mina ...]
# SPIKE_BC="true" runs only the BouncyCastle variants (CI: sshj + BouncyCastle, the choice for D4).
# Exits non-zero if any check failed.
set -euo pipefail
source "$(dirname "$0")/container.sh"
(cd "$android" && ./gradlew -q :core:jvmJar --console=plain)
libs=("$@"); [[ ${#libs[@]} -gt 0 ]] || libs=(sshj mina)
status=0
for lib in "${libs[@]}"; do
  for bc in ${SPIKE_BC:-false true}; do
    ARCDESK_SSH_SERVER="127.0.0.1:$port" ARCDESK_SSH_KEYS="$keys" ARCDESK_SSH_HOSTKEYS="$hostkeys" ARCDESK_SSH_CONTAINER="$name" \
      "$android/gradlew" -q -p "$android/spikes/ssh" -Plib="$lib" -Pbc="$bc" ${SPIKE_GRADLE_ARGS:-} run --args="$lib" --console=plain \
      || { echo "== $lib$([[ $bc == true ]] && echo " + BC" || true): FAILED"; status=1; }
  done
done
exit $status

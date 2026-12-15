#!/usr/bin/env bash
# The SSH library spike (execution plan 4.1, decision D4): sshj and Apache MINA SSHD, each with and
# without BouncyCastle, against the SSH test container (4.2). From the repo root:
#   android/testinfra/ssh/run-ssh-spike.sh [sshj|mina ...]
# SPIKE_BC="true" runs only the BouncyCastle variants (CI: sshj + BouncyCastle, the choice for D4).
# Exits non-zero if any check failed.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
port="${SSH_PORT:-2222}"
keys="$android/build/ssh-it/keys"
rm -rf "$keys"; mkdir -p "$keys"
ssh-keygen -q -t ed25519 -N "" -C ed25519 -f "$keys/id_ed25519"
ssh-keygen -q -t ed25519 -N "correct horse" -C ed25519-passphrase -f "$keys/id_ed25519_pass"
ssh-keygen -q -t ecdsa -b 256 -N "" -C ecdsa -f "$keys/id_ecdsa"
ssh-keygen -q -t rsa -b 3072 -N "" -C rsa -f "$keys/id_rsa"
cat "$keys"/*.pub > "$keys/authorized_keys"; chmod 644 "$keys"/*
docker build -q -t arcdesk-vnc-test "$android/testinfra/vnc" >/dev/null
docker build -q -t arcdesk-ssh-test "$here" >/dev/null
name=arcdesk-ssh-it
docker rm -f "$name" >/dev/null 2>&1 || true
trap 'docker unpause "$name" >/dev/null 2>&1 || true; docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
docker run --rm -d --name "$name" -p "127.0.0.1:$port:22" -v "$keys:/keys:ro" arcdesk-ssh-test >/dev/null
for i in $(seq 1 100); do
  docker exec "$name" bash -c 'exec 3<>/dev/tcp/127.0.0.1/22 && exec 4<>/dev/tcp/127.0.0.1/5901' 2>/dev/null && break
  sleep 0.2
done
hostkeys="$(docker exec "$name" sh -c 'for t in ed25519 ecdsa rsa; do printf "%s=%s," $t "$(ssh-keygen -lf /etc/ssh/ssh_host_${t}_key.pub | cut -d" " -f2)"; done')"
(cd "$android" && ./gradlew -q :core:jvmJar --console=plain)
libs=("$@"); [[ ${#libs[@]} -gt 0 ]] || libs=(sshj mina)
status=0
for lib in "${libs[@]}"; do
  for bc in ${SPIKE_BC:-false true}; do
    ARCDESK_SSH_SERVER="127.0.0.1:$port" ARCDESK_SSH_KEYS="$keys" ARCDESK_SSH_HOSTKEYS="${hostkeys%,}" ARCDESK_SSH_CONTAINER="$name" \
      "$android/gradlew" -q -p "$android/spikes/ssh" -Plib="$lib" -Pbc="$bc" ${SPIKE_GRADLE_ARGS:-} run --args="$lib" --console=plain \
      || { echo "== $lib$([[ $bc == true ]] && echo " + BC" || true): FAILED"; status=1; }
  done
done
exit $status

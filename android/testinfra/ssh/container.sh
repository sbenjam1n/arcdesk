# Sourced by run-ssh-tests.sh and run-ssh-spike.sh: makes client keys, builds the images and starts the
# SSH test container on 127.0.0.1:$port. Sets keys, name and hostkeys (type=SHA256:..., comma-separated);
# the container is removed on exit.
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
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
hostkeys="${hostkeys%,}"

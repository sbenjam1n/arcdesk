#!/usr/bin/env bash
# Starts the VNC test desktop (Xvnc on localhost only) and sshd. The client's public keys come from
# /keys/authorized_keys when mounted (run-ssh-tests.sh makes them per run).
set -euo pipefail
if [[ -f /keys/authorized_keys ]]; then
  install -o arcdesk -g arcdesk -m 600 /keys/authorized_keys /home/arcdesk/.ssh/authorized_keys
fi
SERVER=xvnc VNC_LOCALHOST=1 bash /start.sh &
exec /usr/sbin/sshd -D -e

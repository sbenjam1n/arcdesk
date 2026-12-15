#!/usr/bin/env bash
# Records the terminal sessions in testdata/term (execution plan 4.6) with real programs in tmux.
# From the repo root:  android/testinfra/term/record.sh [bash vim htop tmux vttest]
# The tests replay the recordings with no Docker; re-record only to add or change a scenario.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../../.." && pwd)"
out="$repo/android/build/term-rec"; rm -rf "$out"; mkdir -p "$out"; chmod 777 "$out"
docker build -q -t arcdesk-term-rec "$here" >/dev/null
docker run --rm -v "$here:/rec:ro" -v "$out:/out" arcdesk-term-rec python3 /rec/record.py /out "$@"
mkdir -p "$repo/testdata/term"
for j in "$out"/*.json; do
  n="$(basename "$j" .json)"
  gzip -9 -n -c "$out/$n.raw" > "$repo/testdata/term/$n.raw.gz"
  cp "$j" "$repo/testdata/term/$n.json"
  echo "$n: $(wc -c < "$out/$n.raw") bytes, $(grep -c '"label"' "$j") checkpoints"
done

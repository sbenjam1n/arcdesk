#!/usr/bin/env bash
# Coverage-guided fuzzing of the VNC decoders, the RFB parser and the terminal with Jazzer
# (execution plan 3.11, MT-9: no finding in 10⁷ inputs per target). Runs targets in parallel,
# one JVM each; every target stops after 10⁷ inputs or 3 hours.
#
#   android/testinfra/fuzz/run-fuzz.sh                 # every target, 4 at a time
#   JOBS=6 android/testinfra/fuzz/run-fuzz.sh hextile tight messages
#
# Logs: android/core/build/fuzz/logs/<target>.log. The corpus grows in android/core/.cifuzz-corpus
# (git-ignored); findings are saved as crash-* files and named in the summary.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
cd "$android"
./gradlew -q :core:fuzzClasspath
java="$(sed -n 1p core/build/fuzz/classpath.txt)"
cp="$(sed -n 2p core/build/fuzz/classpath.txt)"
all="DecoderFuzz#raw DecoderFuzz#copyRect DecoderFuzz#hextile DecoderFuzz#trle DecoderFuzz#zrle DecoderFuzz#zrleWire
DecoderFuzz#zlib DecoderFuzz#tight DecoderFuzz#tightStructured DecoderFuzz#cursor DecoderFuzz#xCursor DecoderFuzz#alphaCursor
StreamFuzz#messages StreamFuzz#handshake StreamFuzz#terminal"
targets=()
if [ $# -eq 0 ]; then targets=($all); else for t in "$@"; do targets+=("$(echo $all | tr ' ' '\n' | grep "#$t\$")"); done; fi
mkdir -p core/build/fuzz/logs
export JAZZER_FUZZ=1
JAVA="$java" CP="$cp" TESTDATA="$(cd "$android/.." && pwd)/testdata"
export JAVA CP TESTDATA
run() {
    local t="$1" log="core/build/fuzz/logs/${1#*#}.log"
    (cd core && "$JAVA" -Xmx1g -XX:-OmitStackTraceInFastThrow -Darcdesk.testdata="$TESTDATA" -Djazzer.instrument='dev.arcdesk.**' \
        -cp "$CP" dev.arcdesk.core.fuzz.RunFuzzTargetKt "$t") > "$log" 2>&1 && status=ok || status=FINDING
    printf '%-28s %-8s %s\n' "$t" "$status" "$(grep -ao 'Done [0-9]* runs in [0-9]* second(s)' "$log" | tail -1)"
}
export -f run
printf '%s\n' "${targets[@]}" | xargs -P "${JOBS:-4}" -I{} bash -c 'run "$@"' _ {}

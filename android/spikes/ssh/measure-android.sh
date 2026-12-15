#!/usr/bin/env bash
# What each SSH library costs in an Android app (execution plan 4.1): the spike harness plus the
# library, dexed for minSdk 29 with D8 (no shrinking) and shrunk with R8 (keeping the harness), and
# the classes R8 finds missing from Android's API (a library calling something Android lacks).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
bt="$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)"
androidJar="$(ls -d "$sdk"/platforms/android-3[5-9]* | head -1)/android.jar"
out="$android/build/ssh-it/android"; rm -rf "$out"; mkdir -p "$out"
cat > "$out/keep.pro" <<'RULES'
-keep class dev.arcdesk.spike.ssh.MainKt { public static void main(java.lang.String[]); }
-keep class dev.arcdesk.spike.ssh.SshjLib { <init>(); }
-keep class dev.arcdesk.spike.ssh.MinaLib { <init>(); }
-ignorewarnings
-dontobfuscate
RULES
for lib in sshj mina; do
  for bc in false true; do
    tag="$lib$([[ $bc == true ]] && echo -bc || true)"
    "$android/gradlew" -q -p "$here" -Plib="$lib" -Pbc="$bc" runtimeJars --console=plain
    # measured: the library and its dependencies (and the small harness); the ArcDesk core and the
    # Kotlin runtime are in the app anyway, so they are only on the class path
    jars=(); cp=()
    for j in "$here"/build/jars-"$tag"/*.jar; do
      case "$(basename "$j")" in core-jvm.jar|kotlin-stdlib-*|annotations-*) cp+=(--classpath "$j") ;; *) jars+=("$j") ;; esac
    done
    java -cp "$bt/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 29 --lib "$androidJar" "${cp[@]}" --output "$out/$tag-d8.zip" "${jars[@]}" 2>"$out/$tag-d8.log" || true
    java -cp "$bt/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 29 --lib "$androidJar" "${cp[@]}" --pg-conf "$out/keep.pro" \
      --output "$out/$tag-r8.zip" "${jars[@]}" 2>"$out/$tag-r8.log" || true
    missing="$(grep -oE "Missing class [^ ]+" "$out/$tag-r8.log" | sort -u || true)"
    printf "%-10s d8 %6d KB  r8 %6d KB  missing classes %3d: %s\n" "$tag" \
      $(( $(stat -f%z "$out/$tag-d8.zip" 2>/dev/null || stat -c%s "$out/$tag-d8.zip") / 1024 )) \
      $(( $(stat -f%z "$out/$tag-r8.zip" 2>/dev/null || stat -c%s "$out/$tag-r8.zip") / 1024 )) \
      "$(printf "%s\n" "$missing" | grep -c . || true)" "$(printf "%s\n" "$missing" | sed 's/Missing class //' | sed 's/\.[A-Za-z0-9_$]*$//' | sort -u | tr '\n' ' ')"
  done
done

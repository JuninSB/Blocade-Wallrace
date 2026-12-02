#!/usr/bin/env bash
set -euo pipefail
here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if [[ $# != 2 ]]; then
  echo "Usage: $0 SPLIT_APK_DIRECTORY OUTPUT_APK" >&2
  exit 2
fi
: "${JAVA_HOME:?JDK 17 path required}"
: "${ANDROID_JAR:?Android SDK platform jar required}"
: "${APKEDITOR_JAR:?APKEditor 1.4.9 jar required}"
: "${HERMES_DECOMP:?hermes-decomp v0.2.2 path required}"
: "${CXX:?Android ARM64 NDK clang++ path required}"
: "${R8_JAR:?D8/R8 jar required}"
: "${APKSIGNER_JAR:?apksigner jar required}"
: "${BLOCADE_KEYSTORE:?Keystore path required}"
: "${BLOCADE_KEY_ALIAS:?Keystore alias required}"
: "${BLOCADE_KEY_PASS:?Keystore password required}"
export BLOCADE_KEY_PASS
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$work/packager"
java="$JAVA_HOME/bin/java"
"$CXX" -O2 -static-libstdc++ -Wl,-z,max-page-size=16384 -std=c++20 \
    -Wall -Wextra -Wpedantic -Werror "$here/../../engine.cpp" "$here/../session.cpp" \
    -o "$work/session.so"
node "$here/validate-session.cjs" "$work/session.so"
"$java" -XX:ActiveProcessorCount=2 -jar "$APKEDITOR_JAR" m -i "$1" -o "$work/merged.apk"
"${UNZIP_BIN:-unzip}" -p "$work/merged.apk" assets/index.android.bundle > "$work/original.bundle"
node "$here/patch-bundle.cjs" "$HERMES_DECOMP" "$work/original.bundle" "$work/patched.bundle"
"$JAVA_HOME/bin/javac" --release 8 -Xlint:all -Werror -encoding UTF-8 -cp "$ANDROID_JAR" -d "$work/classes" \
    "$here/WallraceBridge.java" "$here/WallraceEntryProvider.java"
"$JAVA_HOME/bin/jar" cf "$work/classes.jar" -C "$work/classes" .
"$java" -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 32 --lib "$ANDROID_JAR" \
    --output "$work/dex" "$work/classes.jar"
"$JAVA_HOME/bin/javac" -Xlint:all -Werror -cp "$ANDROID_JAR:$APKEDITOR_JAR" -d "$work/packager" "$here/PackageWallrace.java"
"$java" -XX:ActiveProcessorCount=2 -cp "$APKEDITOR_JAR:$work/packager" PackageWallrace \
    "$work/merged.apk" "$work/dex/classes.dex" "$work/session.so" "$work/patched.bundle" "$work/unsigned.apk"
"${ZIPALIGN:-zipalign}" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$java" -jar "$APKSIGNER_JAR" sign --ks "$BLOCADE_KEYSTORE" --ks-pass env:BLOCADE_KEY_PASS \
    --ks-key-alias "$BLOCADE_KEY_ALIAS" --out "$work/signed.apk" "$work/aligned.apk"
"$java" -jar "$APKSIGNER_JAR" verify --verbose "$work/signed.apk"
cp -- "$work/signed.apk" "$2"

#!/usr/bin/env bash
set -euo pipefail

src="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
: "${ANDROID_JAR:?Informe o caminho de android.jar}"
: "${R8_JAR:?Informe o caminho de r8.jar}"
: "${JAVA_HOME:?Informe o caminho do JDK}"
: "${APKSIGNER_JAR:?Informe o caminho de apksigner.jar}"

output="${1:-$src/wallrace-lab-arm64.apk}"
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$work/lib/arm64-v8a"

if [[ -n "${SESSION_BINARY:-}" ]]; then
  cp -- "$SESSION_BINARY" "$work/lib/arm64-v8a/libwallrace-session.so"
else
  : "${CXX:?Informe um compilador C++ para Android ARM64, ou SESSION_BINARY}"
  "$CXX" -O2 -static-libstdc++ -Wl,-z,max-page-size=16384 -std=c++20 -Wall -Wextra -Wpedantic \
    "$src/../engine.cpp" "$src/session.cpp" -o "$work/lib/arm64-v8a/libwallrace-session.so"
fi

"$JAVA_HOME/bin/javac" --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" \
  -d "$work/classes" "$src/LabActivity.java"
"$JAVA_HOME/bin/jar" cf "$work/classes.jar" -C "$work/classes" .
"$JAVA_HOME/bin/java" -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 23 \
  --lib "$ANDROID_JAR" --output "$work/dex" "$work/classes.jar"
"${AAPT:-aapt}" package -f -M "$src/AndroidManifest.xml" -I "$ANDROID_JAR" -F "$work/unsigned.apk"
cp "$work/dex/classes.dex" "$work/classes.dex"
(cd "$work" && "${AAPT:-aapt}" add unsigned.apk classes.dex lib/arm64-v8a/libwallrace-session.so)
"${ZIPALIGN:-zipalign}" -f 4 "$work/unsigned.apk" "$work/aligned.apk"

key="${LAB_KEYSTORE:-$work/lab.p12}"
if [[ ! -f "$key" ]]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -alias wallrace-lab -keyalg RSA -keysize 2048 \
    -validity 3650 -storetype PKCS12 -keystore "$key" -storepass android \
    -dname 'CN=Wallrace Lab Test' -noprompt
fi
"$JAVA_HOME/bin/java" -jar "$APKSIGNER_JAR" sign --ks "$key" --ks-pass pass:android \
  --ks-key-alias wallrace-lab --out "$work/signed.apk" "$work/aligned.apk"
"$JAVA_HOME/bin/java" -jar "$APKSIGNER_JAR" verify --verbose "$work/signed.apk"
cp -- "$work/signed.apk" "$output"

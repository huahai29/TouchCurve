#!/usr/bin/env bash
# Optional offline Linux route, using an installed Android SDK and JDK 17+.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$sdk" ]]; then echo 'Set ANDROID_HOME to your Android SDK path.' >&2; exit 2; fi
bt="$sdk/build-tools/35.0.0"
jar="$sdk/platforms/android-35/android.jar"
[[ -r "$jar" && -x "$bt/aapt2" ]] || { echo 'Install Android SDK Platform 35 and Build-Tools 35.0.0.' >&2; exit 2; }
out="$PWD/app/build/sdk-debug"
mkdir -p "$out"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/gen" "$tmp/classes" "$tmp/dex"
"$bt/aapt2" compile --dir app/src/main/res -o "$tmp/res.zip"
sed 's|<manifest xmlns:android=|<manifest package="com.touchcurve.app" xmlns:android=|' app/src/main/AndroidManifest.xml > "$tmp/AndroidManifest.xml"
"$bt/aapt2" link --manifest "$tmp/AndroidManifest.xml" -I "$jar" \
    --rename-manifest-package com.touchcurve.app --min-sdk-version 23 --target-sdk-version 35 \
    --version-code 2 --version-name 0.2.0 --java "$tmp/gen" -o "$tmp/resources.apk" "$tmp/res.zip"
mapfile -d '' -t sources < <(find app/src/main/java "$tmp/gen" -name '*.java' -print0)
javac --release 17 -encoding UTF-8 -classpath "$jar" -d "$tmp/classes" "${sources[@]}"
jar --create --file "$tmp/classes.jar" -C "$tmp/classes" .
"$bt/d8" --lib "$jar" --min-api 23 --output "$tmp/dex" "$tmp/classes.jar"
(cd "$tmp/dex" && zip -q -j "$tmp/resources.apk" ./*.dex)
"$bt/zipalign" -f 4 "$tmp/resources.apk" "$tmp/aligned.apk"
key="$out/debug.keystore"
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android \
        -alias androiddebugkey -dname 'CN=Android Debug,O=Android,C=US' -keyalg RSA -keysize 2048 -validity 10000
fi
apk="$out/TouchCurve-v0.2-debug.apk"
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$apk" "$tmp/aligned.apk"
"$bt/apksigner" verify "$apk"
echo "$apk"
